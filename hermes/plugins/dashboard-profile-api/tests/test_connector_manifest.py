"""dashboard-profile-api 가 `assistant.json` 을 읽어 카탈로그로 내는 규칙을 검사한다(ADR-20261026 / plugin-standard-format)."""

import asyncio
import base64
import hashlib
import json
import logging
import os
import pathlib
import shutil
import sys
import tempfile
import threading
import time
import types
import unittest
from concurrent.futures import ThreadPoolExecutor
from unittest import mock

import shared_path  # noqa: F401
from plugin_loading import load_plugin, set_plugin
from dashboard_profile_api_support import REMOTE, REMOTE_URL, remote_connector


ROOT = pathlib.Path(__file__).resolve().parents[3]
PLUGIN = ROOT / "plugins/dashboard-profile-api/__init__.py"
DEMO_CONNECTOR = ROOT / "plugins/dashboard-profile-api/tests/fixtures/demo-connector"
ROOTS_ENV = "FOS_ASSISTANT_CONNECTOR_ROOTS"
COMMAND_ENV = "FOS_ASSISTANT_CONNECTOR_COMMAND"
DEMO = "demo-notes"
# 운영자가 운영 목록으로 주는 env 값이다. 어느 응답에도 나오면 안 된다.
DEMO_BASE = "http://demo.test/base"
CATALOG = "/api/connectors/catalog"


class ConnectorGateCase(unittest.TestCase):
    """가짜 Hermes 모듈로 plugin 을 불러와 토큰 미들웨어를 거쳐 플러그인 경로를 부른다.

    검사 메서드는 없다. 카탈로그 검사와 도구 호출 검사가 이 준비를 함께 쓴다.
    응답은 실제 starlette 의 것이다. `mcp` SDK 가 starlette 를 함께 설치한다.
    """

    @classmethod
    def setUpClass(cls):
        auth = types.ModuleType("hermes_cli.dashboard_auth")
        for name in ("DashboardAuthProvider", "LoginStart", "Session", "TokenPrincipal"):
            setattr(auth, name, object)
        seam = types.ModuleType("hermes_cli.dashboard_auth.token_auth")
        auth.token_auth = seam
        hermes = types.ModuleType("hermes_cli")
        hermes.dashboard_auth = auth
        modules = {
            "hermes_cli": hermes,
            "hermes_cli.dashboard_auth": auth,
            "hermes_cli.dashboard_auth.token_auth": seam,
        }
        previous = {name: sys.modules.get(name) for name in modules}

        def restore():
            for name, module in previous.items():
                if module is None:
                    sys.modules.pop(name, None)
                else:
                    sys.modules[name] = module

        cls.addClassCleanup(restore)
        sys.modules.update(modules)
        # 틀린 manifest 는 경고 로그를 남긴다. 검사 출력에는 결과만 둔다.
        logging.disable(logging.CRITICAL)
        cls.addClassCleanup(logging.disable, logging.NOTSET)

        async def original(request, call_next):
            return await call_next(request)

        seam.token_auth_middleware = original
        seam.authenticate_token = lambda request: (
            (types.SimpleNamespace(provider="fos-profile-api"), None) if request.token == "valid" else (None, None)
        )
        cls.plugin = load_plugin("connector_gate_test", PLUGIN, cls.addClassCleanup)
        # gateway 를 살피는 뒤쪽 작업의 로그가 다른 검사의 기록에 섞이지 않게 한다.
        set_plugin(cls.plugin, "ensure_watching", lambda lock: None)
        assert cls.plugin._install_gate()
        cls.gate = staticmethod(seam.token_auth_middleware)

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        # macOS 의 임시 디렉터리는 심볼릭 링크 아래에 있다. plugin 이 링크를 거절하므로 푼 경로를 쓴다.
        self.base = pathlib.Path(tmp.name).resolve()
        self.connector_root = self.base / "demo-connector"
        shutil.copytree(DEMO_CONNECTOR, self.connector_root)
        self.operator_list({DEMO: {"root": str(self.connector_root), "command": sys.executable,
                                   "env": {"DEMO_BASE": DEMO_BASE}}})

    def operator_list(self, roots, command=None):
        """운영 목록과 기본 실행 파일을 바꿔 끼운다. 검사가 끝나면 되돌린다."""
        patch = mock.patch.dict(os.environ, {ROOTS_ENV: json.dumps(roots)})
        patch.start()
        self.addCleanup(patch.stop)
        if command is None:
            os.environ.pop(COMMAND_ENV, None)
        else:
            os.environ[COMMAND_ENV] = command

    def rewrite(self, name, change):
        """시험 플러그인 사본의 JSON 파일 하나를 고쳐 쓴다."""
        path = self.connector_root / name
        value = json.loads(path.read_text(encoding="utf-8"))
        change(value)
        path.write_text(json.dumps(value), encoding="utf-8")

    async def send(self, path, method, body=None, token="valid"):
        """미들웨어를 한 번 거친다. 답은 `(상태 코드, JSON 본문)` 이다."""
        request = types.SimpleNamespace(
            url=types.SimpleNamespace(path=path), method=method, token=token,
            state=types.SimpleNamespace(), query_params=None,
        )

        async def read_json():
            return body

        request.json = read_json

        async def call_next(current):
            # 우리가 열지 않은 요청이 닿는 자리다. 쿠키가 없으므로 대시보드는 401 로 답한다.
            return types.SimpleNamespace(status_code=401, body=b"null")

        response = await self.gate(request, call_next)
        return response.status_code, json.loads(response.body)

    def request(self, path, method, body=None, token="valid"):
        return asyncio.run(self.send(path, method, body, token))

    def catalog(self):
        status, body = self.request(CATALOG, "GET")
        self.assertEqual(status, 200)
        return body


class ConnectorRecoveryTest(ConnectorGateCase):
    def setUp(self):
        super().setUp()
        logging.disable(logging.NOTSET)
        self.addCleanup(logging.disable, logging.CRITICAL)

    def assert_missing_once(self):
        with self.assertLogs(level="WARNING") as logs:
            for _ in range(2):
                self.assertIsNone(self.plugin._connector_manifest(DEMO))
        self.assertEqual(len(logs.output), 1)
        self.assertIn("설치 디렉터리 부재", logs.output[0])
        self.assertNotIn(str(self.base), logs.output[0])

    def test_recovered_root_warns_again_on_removal(self):
        """정상 설치를 확인하고 다시 사라진 폴더는 부재가 이어지는 동안 한 번만 새로 경고한다."""
        saved = self.connector_root.rename(self.base / "saved")
        self.assert_missing_once()
        saved.rename(self.connector_root)
        self.assertIsNotNone(self.plugin._connector_manifest(DEMO))
        self.connector_root.rename(saved)
        self.assert_missing_once()

    def test_late_success_keeps_newer_missing_warning(self):
        """정상 검증이 끝난 조회가 뒤늦게 돌아와도 그사이 기록한 폴더 부재를 지우지 않는다."""
        self.check_late_success(already_missing=False)

    def test_late_recovery_keeps_repeated_absence(self):
        """복구 확인 도중 다시 부재가 확인되면 기존 경고를 유지한다."""
        saved = self.connector_root.rename(self.base / "saved")
        self.assert_missing_once()
        saved.rename(self.connector_root)
        self.check_late_success(already_missing=True)

    def check_late_success(self, already_missing):
        module = sys.modules[self.plugin.__name__ + ".connector_manifest"]
        guard = module._guard_manifest
        validated = threading.Event()
        resume = threading.Event()

        def pause_after_validation(*args):
            result = guard(*args)
            validated.set()
            self.assertTrue(resume.wait(timeout=10))
            return result

        with mock.patch.object(module, "_guard_manifest", pause_after_validation), ThreadPoolExecutor(1) as pool:
            pending = pool.submit(self.plugin._connector_manifest, DEMO)
            try:
                self.assertTrue(validated.wait(timeout=10))
                saved = self.connector_root.rename(self.base / "saved")
                if already_missing:
                    with self.assertNoLogs(level="WARNING"):
                        self.assertIsNone(self.plugin._connector_manifest(DEMO))
                else:
                    self.assert_missing_once()
            finally:
                resume.set()
            self.assertIsNotNone(pending.result(timeout=10))
        with self.assertNoLogs(level="WARNING"):
            self.assertIsNone(self.plugin._connector_manifest(DEMO))
        saved.rename(self.connector_root)
        self.assertIsNotNone(self.plugin._connector_manifest(DEMO))
        self.connector_root.rename(saved)
        self.assert_missing_once()

    def test_recovery_only_resets_the_matching_registration(self):
        """같은 이름의 다른 경로와 무관한 점검은 한 폴더가 복구돼도 다시 경고하지 않는다."""
        common = sys.modules[self.plugin.__name__ + ".common"]
        other = self.base / "other"
        with mock.patch.dict(os.environ, {ROOTS_ENV: json.dumps({DEMO: str(other)})}):
            self.assert_missing_once()
        with self.assertLogs(level="WARNING"):
            common._warn_once("별도 점검", ValueError())
        saved = self.connector_root.rename(self.base / "saved")
        self.assert_missing_once()
        saved.rename(self.connector_root)
        self.assertIsNotNone(self.plugin._connector_manifest(DEMO))
        self.operator_list({DEMO: str(other)})
        with self.assertNoLogs(level="WARNING"):
            self.assertIsNone(self.plugin._connector_manifest(DEMO))
            common._warn_once("별도 점검", ValueError())


class ConnectorCatalogTest(ConnectorGateCase):
    def test_private_snapshot_activation_is_not_an_install_manifest_parameter(self):
        """snapshot 선언이 없어도 private 인자와 예약 env는 공개 설치에서 거절한다."""
        reader = sys.modules[self.plugin.__name__ + ".connector.declaration.snapshot"]
        for name in reader.SNAPSHOT_ENV:
            with self.assertRaises(ValueError):
                reader._snapshot_manifest({}, {"args": [], "env": {name: ""}}, {}, {name})
        for flag in ("--content-snapshot-operation", "--content-snapshot-operation=compile"):
            with self.assertRaises(ValueError):
                reader._snapshot_manifest({}, {"args": [flag], "env": {}}, {}, set())

    def test_snapshot_declaration_has_exact_capabilities_and_no_public_tools(self):
        """snapshot은 별도 카탈로그 칸이고 이름·키·boolean 계약이 틀리면 선언 전체를 거절한다."""
        declaration = {"protocol": "content-snapshot-v1", "compile_tool": "compile_snapshot",
                       "start_tool": "start_snapshot", "status_tool": "snapshot_status",
                       "capabilities": {"compile": True, "start": False, "status": False}}
        self.rewrite("connector.json", lambda value: value.update(snapshot=declaration))
        self.assertEqual(self.catalog()[0]["snapshot"], declaration)
        self.assertNotIn("compile_snapshot", self.catalog()[0]["tools"])
        for changed in [{"extra": True}, {"protocol": "content-snapshot-v2"}, {"start_tool": "compile_snapshot"},
                        {"compile_tool": "list_scopes"}, {"compile_tool": "../tool"},
                        {"capabilities": {"compile": 1, "start": False, "status": False}},
                        {"capabilities": {"compile": True, "start": True, "status": False}},
                        {"capabilities": {"compile": True, "start": False}},
                        {"capabilities": {"compile": True, "start": False, "status": False, "extra": False}}]:
            self.rewrite("connector.json", lambda value: value.update(snapshot={**declaration, **changed}))
            self.assertEqual(self.catalog(), [])
        self.rewrite("connector.json", lambda value: value.update(snapshot={k: v for k, v in declaration.items()
                                                                          if k != "capabilities"}))
        self.assertEqual(self.catalog(), [])

    def test_catalog_lists_the_validated_connector_without_operator_values(self):
        """시험 플러그인이 카탈로그에 나오고, 칸의 env 와 확인 도구가 있고, 운영자 env 의 이름과 값이 없다."""
        body = self.catalog()
        self.assertEqual(len(body), 1)
        entry = body[0]
        self.assertEqual(set(entry), {"id", "schema", "title", "description", "icon", "link", "readme_url", "link_kind", "tier", "fields", "verify",
                                      "mcp_server", "transport", "single_binding", "owner_browser",
                                      "owner_browser_login_url", "tools", "skills", "unknown_errors"})
        # Control Plane 이 바인딩 설치에 값 받기 주소와 값 가운데 무엇을 보낼지 고르는 칸이다(사용자 비밀값 보관 PR1b).
        self.assertEqual(entry["transport"], "stdio")
        # 글로 선언한 `outcome_unknown` 코드는 재시도 식별자 칸이 없다.
        self.assertEqual(entry["unknown_errors"], {"DEMO_UNKNOWN": None})
        # `icon` 과 `link` 를 선언하지 않은 플러그인은 두 칸이 null 이다.
        self.assertIsNone(entry["icon"])
        self.assertIsNone(entry["link"])
        self.assertIsNone(entry["readme_url"])
        self.assertEqual(entry["link_kind"], "service")
        # 등급을 선언하지 않은 플러그인은 실험이다.
        self.assertEqual(entry["tier"], "experimental")
        self.assertEqual(entry["id"], DEMO)
        self.assertEqual(entry["title"], "검사용 메모")
        self.assertEqual(entry["mcp_server"], "demo")
        self.assertEqual(entry["verify"], {"tool": "list_scopes"})
        declared = json.loads((DEMO_CONNECTOR / "connector.json").read_text(encoding="utf-8"))
        # 칸은 manifest 그대로다. Control Plane 이 env 로 쓸 key 를 정하고 options 로 선택지를 채운다.
        self.assertEqual(entry["fields"], declared["fields"])
        self.assertEqual([field["env"] for field in entry["fields"]], ["DEMO_TOKEN", "DEMO_SCOPE"])
        text = json.dumps(body)
        for hidden in (DEMO_BASE, "DEMO_BASE", "DEMO_UNAUTHORIZED", "credential_rejected", sys.executable,
                       str(self.connector_root)):
            self.assertNotIn(hidden, text)

    def test_catalog_needs_the_service_token(self):
        """카탈로그는 Control Plane 토큰으로만 읽는다. 다른 메서드는 열지 않는다."""
        self.assertEqual(self.request(CATALOG, "GET", token=None)[0], 401)
        self.assertEqual(self.request(CATALOG, "GET", token="wrong")[0], 401)
        self.assertEqual(self.request(CATALOG, "POST")[0], 401)

    def test_catalog_is_empty_without_operator_list(self):
        """운영 목록이 없으면 플러그인이 하나도 없다."""
        self.operator_list({})
        self.assertEqual(self.catalog(), [])
        self.assertIsNone(self.plugin._connector_manifest(DEMO))

    def test_catalog_carries_declared_retry_key_of_unknown_codes(self):
        """`outcome_unknown` 객체 항목의 `retry_key` 는 카탈로그의 `unknown_errors` 에 실린다. 다른 어휘의 코드는 싣지 않는다."""
        self.rewrite("connector.json", lambda value: value["errors"].update(
            DEMO_UNKNOWN={"category": "outcome_unknown", "retry_key": "attemptId"}))
        self.assertEqual(self.catalog()[0]["unknown_errors"], {"DEMO_UNKNOWN": "attemptId"})

    def test_invalid_manifest_is_left_out_without_raising(self):
        """manifest 검증이 하나라도 실패하면 그 플러그인은 카탈로그에서 빠지고 예외가 나지 않는다."""
        def field(index):
            return lambda value: value["fields"][index]

        cases = (
            ("schema 2", "connector.json", lambda value: value.update(schema=2)),
            ("schema true", "connector.json", lambda value: value.update(schema=True)),
            ("id differs from the list", "connector.json", lambda value: value.update(id="other")),
            ("no title", "connector.json", lambda value: value.pop("title")),
            ("no fields while .mcp.json still references the field env", "connector.json",
             lambda value: value.update(fields=[])),
            ("field env differs from .mcp.json", "connector.json",
             lambda value: field(0)(value).update(env="DEMO_KEY")),
            ("field key repeated", "connector.json", lambda value: field(1)(value).update(key="token")),
            ("field key format", "connector.json", lambda value: field(0)(value).update(key="Token")),
            ("field env is a base key", "connector.json",
             lambda value: field(0)(value).update(env="MCP_FOS_ASSISTANT_API_KEY")),
            ("pattern is not a regex", "connector.json", lambda value: field(0)(value).update(pattern="(")),
            ("options.tool is not a string", "connector.json",
             lambda value: field(1)(value)["options"].update(tool=1)),
            ("verify.tool is not a string", "connector.json", lambda value: value.update(verify={"tool": 1})),
            ("errors value outside the vocabulary", "connector.json",
             lambda value: value["errors"].update(DEMO_FORBIDDEN="denied")),
            ("errors code in lower case", "connector.json",
             lambda value: value["errors"].update(demo_lower="forbidden")),
            ("errors object without category", "connector.json",
             lambda value: value["errors"].update(DEMO_FORBIDDEN={"recovery": "reconnect"})),
            ("errors object with an unknown key", "connector.json",
             lambda value: value["errors"].update(DEMO_FORBIDDEN={"category": "forbidden", "message": "x"})),
            ("errors recovery outside the vocabulary", "connector.json",
             lambda value: value["errors"].update(DEMO_FORBIDDEN={"category": "forbidden", "recovery": "call_us"})),
            ("errors details over the limit", "connector.json",
             lambda value: value["errors"].update(DEMO_FORBIDDEN={"category": "forbidden",
                                                                  "details": ["a", "b", "c", "d", "e"]})),
            ("errors details repeat a name", "connector.json",
             lambda value: value["errors"].update(DEMO_FORBIDDEN={"category": "forbidden", "details": ["a", "a"]})),
            ("errors details name format", "connector.json",
             lambda value: value["errors"].update(DEMO_FORBIDDEN={"category": "forbidden", "details": ["Count"]})),
            ("errors contract on outcome_unknown", "connector.json",
             lambda value: value["errors"].update(DEMO_UNKNOWN={"category": "outcome_unknown",
                                                                "recovery": "recheck"})),
            ("errors retry_key with a recovery on outcome_unknown", "connector.json",
             lambda value: value["errors"].update(DEMO_UNKNOWN={"category": "outcome_unknown",
                                                                "retry_key": "attemptId", "recovery": "recheck"})),
            ("errors upstream declaration must be boolean", "connector.json",
             lambda value: value["errors"].update(DEMO_UNKNOWN={"category": "outcome_unknown", "upstream": "true"})),
            ("errors retry_key format", "connector.json",
             lambda value: value["errors"].update(DEMO_UNKNOWN={"category": "outcome_unknown",
                                                                "retry_key": "attempt-id"})),
            ("errors retry_key outside outcome_unknown", "connector.json",
             lambda value: value["errors"].update(DEMO_FORBIDDEN={"category": "forbidden",
                                                                  "retry_key": "attemptId"})),
            ("operator_env missing from .mcp.json", "connector.json", lambda value: value.update(operator_env=[])),
            ("operator_env repeats a field env", "connector.json",
             lambda value: value.update(operator_env=["DEMO_BASE", "DEMO_TOKEN"])),
            ("server env is not declared", ".mcp.json",
             lambda value: value["mcpServers"]["demo"]["env"].update(DEMO_EXTRA="${DEMO_EXTRA}")),
            ("required field uses an empty default", ".mcp.json",
             lambda value: value["mcpServers"]["demo"]["env"].update(DEMO_TOKEN="${DEMO_TOKEN:-}")),
            ("operator env uses an empty default", ".mcp.json",
             lambda value: value["mcpServers"]["demo"]["env"].update(DEMO_BASE="${DEMO_BASE:-}")),
            ("two servers", ".mcp.json",
             lambda value: value["mcpServers"].update(other=value["mcpServers"]["demo"])),
            ("server named after the Control Plane MCP", ".mcp.json",
             lambda value: value.update(mcpServers={"fos-assistant": value["mcpServers"]["demo"]})),
            ("server whose registered prefix equals the Control Plane MCP", ".mcp.json",
             lambda value: value.update(mcpServers={"fos_assistant": value["mcpServers"]["demo"]})),
            ("server that differs from the Control Plane MCP only by case", ".mcp.json",
             lambda value: value.update(mcpServers={"FOS-Assistant": value["mcpServers"]["demo"]})),
            ("plugin name differs from the list", ".claude-plugin/plugin.json",
             lambda value: value.update(name="other")),
            ("skills outside the plugin", ".claude-plugin/plugin.json", lambda value: value.update(skills="..")),
        )
        originals = {name: (self.connector_root / name).read_bytes()
                     for name in ("connector.json", ".mcp.json", ".claude-plugin/plugin.json")}
        for label, name, change in cases:
            with self.subTest(label):
                self.rewrite(name, change)
                self.assertEqual(self.catalog(), [])
                self.assertIsNone(self.plugin._connector_manifest(DEMO))
                (self.connector_root / name).write_bytes(originals[name])
        # 되돌리면 다시 나온다. 위의 빈 목록이 고친 내용 때문이었음을 확인한다.
        self.assertEqual([entry["id"] for entry in self.catalog()], [DEMO])

    def test_server_name_length_boundary(self):
        """등록 이름의 앞부분이 40자인 서버 이름은 받고, 41자가 되는 이름은 카탈로그에서 뺀다."""
        def rename(name):
            return lambda value: value.update(mcpServers={name: next(iter(value["mcpServers"].values()))})

        longest = "s" * (40 - len("mcp____"))
        self.rewrite(".mcp.json", rename(longest))
        self.assertEqual(len(self.plugin._hermes_tool_name(longest, "")), 40)
        self.assertEqual([entry["mcp_server"] for entry in self.catalog()], [longest])
        self.rewrite(".mcp.json", rename(longest + "s"))
        self.assertEqual(self.catalog(), [])
        self.assertIsNone(self.plugin._connector_manifest(DEMO))

    def test_server_name_is_compared_with_the_control_plane_mcp_in_canonical_form(self):
        """MCP 서버 이름은 등록 규칙으로 바꾸고 소문자로 맞춰 Control Plane MCP 와 견준다."""
        original = (self.connector_root / ".mcp.json").read_bytes()
        for name in ("fos-assistant", "fos_assistant", "FOS-Assistant", "Fos_Assistant", "fos.assistant"):
            with self.subTest(name=name):
                self.rewrite(".mcp.json", lambda value, name=name: value.update(
                    mcpServers={name: value["mcpServers"]["demo"]}))
                self.assertEqual(self.catalog(), [], "%s 가 카탈로그에 남았다" % name)
                self.assertIsNone(self.plugin._connector_manifest(DEMO))
                (self.connector_root / ".mcp.json").write_bytes(original)
        # 이름이 다른 서버는 대문자가 섞여도 받는다. 위의 거절이 대문자 때문이 아님을 확인한다.
        for name in ("demo", "Demo-Notes", "fos-assistant-notes"):
            with self.subTest(name=name):
                self.rewrite(".mcp.json", lambda value, name=name: value.update(
                    mcpServers={name: value["mcpServers"]["demo"]}))
                self.assertEqual([entry["id"] for entry in self.catalog()], [DEMO], "%s 가 거절됐다" % name)
                self.assertEqual(self.plugin._connector_manifest(DEMO)["mcp_server"], name)
                (self.connector_root / ".mcp.json").write_bytes(original)

    def test_operator_secrets_are_rejected_as_unsupported(self):
        """`operator_secrets` 를 선언한 플러그인은 카탈로그에서 빠지고 까닭이 경고 로그에 남는다. 빈 목록은 통과한다."""
        original = (self.connector_root / "connector.json").read_bytes()
        self.rewrite("connector.json", lambda value: value.update(operator_secrets=["DEMO_SERVICE_KEY"]))
        # 준비가 로그를 꺼 둔다. 경고를 읽는 동안만 켠다.
        logging.disable(logging.NOTSET)
        self.addCleanup(logging.disable, logging.CRITICAL)
        with self.assertLogs(self.plugin.logger, level="WARNING") as logs:
            self.assertEqual(self.catalog(), [])
        logging.disable(logging.CRITICAL)
        self.assertIn("operator_secrets 는 아직 지원하지 않는다", "\n".join(logs.output))

        (self.connector_root / "connector.json").write_bytes(original)
        self.rewrite("connector.json", lambda value: value.update(operator_secrets=[]))
        self.assertEqual([entry["id"] for entry in self.catalog()], [DEMO])

        for label, wrong in (("string", "X"), ("non-string item", [1])):
            with self.subTest(label):
                self.rewrite("connector.json", lambda value: value.update(operator_secrets=wrong))
                self.assertEqual(self.catalog(), [])


    def test_binding_guard_declarations_reach_the_catalog_and_the_manifest(self):
        """두 바인딩 제한 칸을 선언하지 않으면 거짓이고, 선언하면 `single_binding` 만 카탈로그에 참으로 나온다(ADR-20261008 connector-binding-guards)."""
        entry = self.catalog()[0]
        self.assertIs(entry["single_binding"], False)
        manifest = self.plugin._connector_manifest(DEMO)
        self.assertIs(manifest["single_binding"], False)
        self.assertIs(manifest["sandbox_required"], False)
        self.rewrite("connector.json", lambda value: value.update(single_binding=True, sandbox_required=True))
        entry = self.catalog()[0]
        self.assertIs(entry["single_binding"], True)
        # `sandbox_required` 는 대시보드가 설치에서 판정한다. Control Plane 이 쓰지 않으므로 카탈로그에 싣지 않는다.
        self.assertNotIn("sandbox_required", entry)
        manifest = self.plugin._connector_manifest(DEMO)
        self.assertIs(manifest["single_binding"], True)
        self.assertIs(manifest["sandbox_required"], True)

    def test_binding_guard_declaration_that_is_not_a_boolean_leaves_the_connector_out(self):
        """두 칸 가운데 하나라도 boolean 이 아니면 그 플러그인은 카탈로그에서 빠지고 예외가 나지 않는다."""
        original = (self.connector_root / "connector.json").read_bytes()
        for label, change in (
            ("single_binding is a string", lambda value: value.update(single_binding="true")),
            ("sandbox_required is a string", lambda value: value.update(sandbox_required="true")),
            ("single_binding is a number", lambda value: value.update(single_binding=1)),
            ("sandbox_required is null", lambda value: value.update(sandbox_required=None)),
        ):
            with self.subTest(label):
                self.rewrite("connector.json", change)
                self.assertEqual(self.catalog(), [])
                self.assertIsNone(self.plugin._connector_manifest(DEMO))
                (self.connector_root / "connector.json").write_bytes(original)
        # 되돌리면 다시 나온다. 위의 빈 목록이 고친 내용 때문이었음을 확인한다.
        self.assertEqual([entry["id"] for entry in self.catalog()], [DEMO])




    def test_oversized_or_linked_skill_body_leaves_the_connector_out(self):
        """본문이 상한을 넘거나, 앞머리가 닫히지 않았거나, SKILL.md 나 스킬 디렉터리가 링크이면 카탈로그에서 빠진다."""
        skill = self.connector_root / "skills/demo/SKILL.md"
        original = skill.read_text(encoding="utf-8")
        skill.write_text(original + "가" * self.plugin.CONNECTOR_SKILL_MAX_CHARS, encoding="utf-8")
        self.assertEqual(self.catalog(), [])
        skill.write_text("---\nname: demo\n본문", encoding="utf-8")
        self.assertEqual(self.catalog(), [])
        # plugin 밖의 파일을 가리키는 링크는 읽지 않는다. 그 내용이 지침에 들어가면 안 된다.
        outside = self.base / "outside.md"
        outside.write_text("밖의 비밀", encoding="utf-8")
        skill.unlink()
        skill.symlink_to(outside)
        self.assertEqual(self.catalog(), [])
        skill.unlink()
        skill.write_text(original, encoding="utf-8")
        linked = self.base / "linked-skill"
        linked.mkdir()
        (linked / "SKILL.md").write_text("밖의 비밀", encoding="utf-8")
        (self.connector_root / "skills/outside").symlink_to(linked, target_is_directory=True)
        self.assertEqual(self.catalog(), [])
        (self.connector_root / "skills/outside").unlink()
        self.assertEqual([entry["id"] for entry in self.catalog()], [DEMO])

    def test_missing_or_unreadable_files_leave_the_connector_out(self):
        """`connector.json` 이 없거나, JSON 이 아니거나, 실행할 파일이 링크면 카탈로그에서 빠진다."""
        manifest = self.connector_root / "connector.json"
        original = manifest.read_bytes()
        manifest.unlink()
        self.assertEqual(self.catalog(), [])
        manifest.write_text("{not json", encoding="utf-8")
        self.assertEqual(self.catalog(), [])
        manifest.write_bytes(original)
        self.assertEqual(len(self.catalog()), 1)
        script = self.connector_root / "server.py"
        script.unlink()
        script.symlink_to(manifest)
        self.assertEqual(self.catalog(), [])

    def test_operator_env_value_must_come_from_the_operator_list(self):
        """`operator_env` 의 값이 운영 목록 항목에 없으면 카탈로그에서 빠진다."""
        self.operator_list({DEMO: {"root": str(self.connector_root), "command": sys.executable}})
        self.assertEqual(self.catalog(), [])
        self.operator_list({DEMO: {"root": str(self.connector_root), "command": sys.executable,
                                   "env": {"DEMO_OTHER": "x"}}})
        self.assertEqual(self.catalog(), [])

    def test_command_must_be_executable(self):
        """실행 파일을 받지 못했거나 실행 권한이 없으면 그 플러그인은 쓸 수 없다."""
        entry = {"root": str(self.connector_root), "env": {"DEMO_BASE": DEMO_BASE}}
        self.operator_list({DEMO: entry})
        self.assertEqual(self.catalog(), [])
        plain = self.base / "not-executable"
        plain.write_text("#!/bin/sh\n", encoding="utf-8")
        plain.chmod(0o644)
        self.operator_list({DEMO: {**entry, "command": str(plain)}})
        self.assertEqual(self.catalog(), [])
        # 항목에 실행 파일이 없으면 기본 실행 파일을 쓴다.
        self.operator_list({DEMO: entry}, command=sys.executable)
        self.assertEqual([item["id"] for item in self.catalog()], [DEMO])
        self.assertEqual(self.plugin._connector_manifest(DEMO)["server"]["command"], sys.executable)

    def test_operator_list_accepts_string_and_object_entries(self):
        """운영 목록의 문자열 모양과 object 모양을 둘 다 읽어 카탈로그로 낸다."""
        # 문자열 모양은 운영자 env 를 줄 자리가 없다. 운영자 env 가 없는 플러그인을 하나 더 만든다.
        plain_root = self.base / "plain-connector"
        shutil.copytree(DEMO_CONNECTOR, plain_root)
        for name, change in (
            (".claude-plugin/plugin.json", lambda value: value.update(name="plain-notes")),
            ("connector.json", lambda value: value.update(id="plain-notes", operator_env=[])),
            (".mcp.json", lambda value: value["mcpServers"]["demo"]["env"].pop("DEMO_BASE")),
        ):
            value = json.loads((plain_root / name).read_text(encoding="utf-8"))
            change(value)
            (plain_root / name).write_text(json.dumps(value), encoding="utf-8")
        self.operator_list({
            "plain-notes": str(plain_root),
            DEMO: {"root": str(self.connector_root), "env": {"DEMO_BASE": DEMO_BASE}},
        }, command=sys.executable)
        self.assertEqual(sorted(entry["id"] for entry in self.catalog()), [DEMO, "plain-notes"])
        plain = self.plugin._connector_manifest("plain-notes")
        self.assertEqual(plain["server"]["env"], {"DEMO_TOKEN": "${DEMO_TOKEN}", "DEMO_SCOPE": "${DEMO_SCOPE}"})
        self.assertEqual(plain["server"]["args"], [str(plain_root / "server.py")])
        # 운영자 env 는 참조가 아니라 운영 목록의 값이 서버 정의에 직접 들어간다.
        demo = self.plugin._connector_manifest(DEMO)
        self.assertEqual(demo["server"]["env"]["DEMO_BASE"], DEMO_BASE)


class ConnectorOwnerAttachmentsTest(ConnectorGateCase):
    """사용자 첨부를 읽는 플러그인이 `owner_attachments_env` 를 선언하는 규칙을 검사한다(ADR-20261007 connector-owner-attachments)."""

    NAME = "DEMO_ATTACHMENT_DIR"

    def declare(self, name=NAME, reference=None):
        """`connector.json` 에 선언하고 `.mcp.json` 서버 env 에 그 이름의 참조를 더한다."""
        self.rewrite("connector.json", lambda value: value.update(owner_attachments_env=name))
        self.rewrite(".mcp.json", lambda value: value["mcpServers"]["demo"]["env"].update(
            {name if isinstance(name, str) else self.NAME: reference or "${%s}" % name}))

    def test_declared_name_reaches_the_manifest_but_not_the_catalog(self):
        """바른 선언은 manifest 에 담기고, 서버 정의의 값은 빈 글이며, 카탈로그 응답에는 이름이 없다."""
        self.assertIsNone(self.plugin._connector_manifest(DEMO)["owner_attachments_env"])
        self.declare()
        manifest = self.plugin._connector_manifest(DEMO)
        self.assertEqual(manifest["owner_attachments_env"], self.NAME)
        # 주인을 모르는 설치는 빈 값 그대로라 플러그인이 사용자 첨부를 읽지 않는다. profile `.env` 참조가 아니다.
        self.assertEqual(manifest["server"]["env"][self.NAME], "")
        body = self.catalog()
        self.assertEqual([entry["id"] for entry in body], [DEMO])
        self.assertNotIn(self.NAME, json.dumps(body))
        self.assertNotIn("owner_attachments_env", body[0])

    def test_invalid_declaration_leaves_the_connector_out(self):
        """선언이 칸이나 운영자 env 와 겹치거나, `.mcp.json` 에 없거나, 모양이 틀리면 카탈로그에서 빠진다."""
        originals = {name: (self.connector_root / name).read_bytes() for name in ("connector.json", ".mcp.json")}
        cases = (
            ("overlaps a field env", lambda: self.rewrite(
                "connector.json", lambda value: value.update(owner_attachments_env="DEMO_TOKEN"))),
            ("overlaps an operator env", lambda: self.rewrite(
                "connector.json", lambda value: value.update(owner_attachments_env="DEMO_BASE"))),
            ("missing from .mcp.json", lambda: self.rewrite(
                "connector.json", lambda value: value.update(owner_attachments_env=self.NAME))),
            ("lower case name", lambda: self.declare("demo_attachment_dir")),
            ("starts with an underscore", lambda: self.declare("_DEMO_DIR")),
            ("65 characters", lambda: self.declare("D" * 65)),
            ("not a string", lambda: self.declare(["DEMO_ATTACHMENT_DIR"])),
            ("a base key", lambda: self.declare("API_SERVER_KEY")),
            ("server env is a literal path", lambda: self.declare(reference="/attachments/users/owner")),
            ("server env references another name", lambda: self.declare(reference="${DEMO_TOKEN}")),
            ("server env uses an empty default", lambda: self.declare(reference="${DEMO_ATTACHMENT_DIR:-}")),
        )
        for label, change in cases:
            with self.subTest(label):
                change()
                self.assertEqual(self.catalog(), [])
                self.assertIsNone(self.plugin._connector_manifest(DEMO))
                for name, data in originals.items():
                    (self.connector_root / name).write_bytes(data)
        # 64자는 받는다. 위의 65자 거절이 길이 때문이었음을 확인한다.
        self.declare("D" * 64)
        self.assertEqual(self.plugin._connector_manifest(DEMO)["owner_attachments_env"], "D" * 64)


class ConnectorOwnerOutputTest(ConnectorGateCase):
    """목록을 파일로 내는 플러그인이 `owner_output_env` 를 선언하는 규칙을 검사한다(ADR-20261008 connector-output-files)."""

    NAME = "DEMO_OUTPUT_DIR"

    def declare(self, name=NAME, reference=None):
        self.rewrite("connector.json", lambda value: value.update(owner_output_env=name))
        self.rewrite(".mcp.json", lambda value: value["mcpServers"]["demo"]["env"].update(
            {name if isinstance(name, str) else self.NAME: reference or "${%s}" % name}))

    def test_declared_name_reaches_the_manifest_with_an_empty_value(self):
        """바른 선언은 manifest 에 담기고 서버 정의의 값은 빈 글이며 카탈로그에는 이름이 없다."""
        self.assertIsNone(self.plugin._connector_manifest(DEMO)["owner_output_env"])
        self.declare()
        manifest = self.plugin._connector_manifest(DEMO)
        self.assertEqual(manifest["owner_output_env"], self.NAME)
        self.assertEqual(manifest["server"]["env"][self.NAME], "")
        body = self.catalog()
        self.assertEqual([entry["id"] for entry in body], [DEMO])
        self.assertNotIn(self.NAME, json.dumps(body))

    def test_invalid_declaration_leaves_the_connector_out(self):
        """선언이 다른 env 와 겹치거나, `.mcp.json` 에 없거나, 모양이 틀리면 카탈로그에서 빠진다."""
        originals = {name: (self.connector_root / name).read_bytes() for name in ("connector.json", ".mcp.json")}

        def same_as_attachments():
            self.rewrite("connector.json", lambda value: value.update(owner_attachments_env=self.NAME))
            self.declare()

        cases = (
            ("overlaps a field env", lambda: self.rewrite(
                "connector.json", lambda value: value.update(owner_output_env="DEMO_TOKEN"))),
            ("overlaps an operator env", lambda: self.rewrite(
                "connector.json", lambda value: value.update(owner_output_env="DEMO_BASE"))),
            ("overlaps owner_attachments_env", same_as_attachments),
            ("missing from .mcp.json", lambda: self.rewrite(
                "connector.json", lambda value: value.update(owner_output_env=self.NAME))),
            ("lower case name", lambda: self.declare("demo_output_dir")),
            ("not a string", lambda: self.declare(["DEMO_OUTPUT_DIR"])),
            ("a base key", lambda: self.declare("API_SERVER_KEY")),
            ("server env is a literal path", lambda: self.declare(reference="/output/users/owner")),
        )
        for label, change in cases:
            with self.subTest(label):
                change()
                self.assertEqual(self.catalog(), [])
                self.assertIsNone(self.plugin._connector_manifest(DEMO))
                for name, data in originals.items():
                    (self.connector_root / name).write_bytes(data)


class ConnectorOwnerBrowserTest(ConnectorGateCase):
    """사용자 브라우저를 쓰는 플러그인이 `owner_browser_env` 와 로그인 안내 주소를 선언하는 규칙을 검사한다."""

    NAME = "DEMO_BROWSER_URL"
    LOGIN = "https://login.example.test/sign-in"
    ADDRESS = "http://cp.example.test/internal/browser-gateway/b1." + "a" * 64

    def declare(self, name=NAME, reference=None, **extra):
        self.rewrite("connector.json", lambda value: value.update(owner_browser_env=name, **extra))
        self.rewrite(".mcp.json", lambda value: value["mcpServers"]["demo"]["env"].update(
            {name if isinstance(name, str) else self.NAME: reference or "${%s}" % name}))

    def test_declaration_reaches_the_manifest_and_the_catalog_shows_only_the_flag(self):
        """바른 선언은 manifest 에 담기고 서버 정의의 값은 빈 글이다. 카탈로그는 사용 여부와 로그인 주소만 내고 env 이름은 내지 않는다."""
        manifest = self.plugin._connector_manifest(DEMO)
        self.assertIsNone(manifest["owner_browser_env"])
        self.assertIsNone(manifest["owner_browser_login_url"])
        entry = self.catalog()[0]
        self.assertIs(entry["owner_browser"], False)
        self.assertIsNone(entry["owner_browser_login_url"])

        self.declare(owner_browser_login_url=self.LOGIN)

        manifest = self.plugin._connector_manifest(DEMO)
        self.assertEqual(manifest["owner_browser_env"], self.NAME)
        self.assertEqual(manifest["owner_browser_login_url"], self.LOGIN)
        self.assertEqual(manifest["server"]["env"][self.NAME], "")
        body = self.catalog()
        self.assertEqual([entry["id"] for entry in body], [DEMO])
        self.assertIs(body[0]["owner_browser"], True)
        self.assertEqual(body[0]["owner_browser_login_url"], self.LOGIN)
        self.assertNotIn(self.NAME, json.dumps(body))
        self.assertNotIn("owner_browser_env", body[0])

    def test_declaration_without_a_login_url_is_accepted(self):
        """로그인 안내 주소는 선택이다. 없으면 카탈로그에 null 로 낸다."""
        self.declare()
        self.assertEqual(self.plugin._connector_manifest(DEMO)["owner_browser_env"], self.NAME)
        self.assertIsNone(self.catalog()[0]["owner_browser_login_url"])

    def test_invalid_declaration_leaves_the_connector_out(self):
        """선언이 다른 env 와 겹치거나, `.mcp.json` 에 없거나, 로그인 주소가 틀리면 카탈로그에서 빠진다."""
        originals = {name: (self.connector_root / name).read_bytes() for name in ("connector.json", ".mcp.json")}

        def same_as_output():
            self.rewrite("connector.json", lambda value: value.update(owner_output_env=self.NAME))
            self.declare()

        def same_as_attachments():
            self.rewrite("connector.json", lambda value: value.update(owner_attachments_env=self.NAME))
            self.declare()

        cases = (
            ("overlaps a field env", lambda: self.rewrite(
                "connector.json", lambda value: value.update(owner_browser_env="DEMO_TOKEN"))),
            ("overlaps an operator env", lambda: self.rewrite(
                "connector.json", lambda value: value.update(owner_browser_env="DEMO_BASE"))),
            ("overlaps owner_output_env", same_as_output),
            ("overlaps owner_attachments_env", same_as_attachments),
            ("missing from .mcp.json", lambda: self.rewrite(
                "connector.json", lambda value: value.update(owner_browser_env=self.NAME))),
            ("lower case name", lambda: self.declare("demo_browser_url")),
            ("not a string", lambda: self.declare(["DEMO_BROWSER_URL"])),
            ("a base key", lambda: self.declare("API_SERVER_KEY")),
            ("server env is a literal address", lambda: self.declare(reference=self.ADDRESS)),
            ("login url over http", lambda: self.declare(owner_browser_login_url="http://login.example.test/")),
            ("login url with a space", lambda: self.declare(owner_browser_login_url="https://login.example.test/a b")),
            ("login url with a control character",
             lambda: self.declare(owner_browser_login_url="https://login.example.test/\x7f")),
            ("login url over 512 characters",
             lambda: self.declare(owner_browser_login_url="https://login.example.test/" + "a" * 486)),
            ("login url not a string", lambda: self.declare(owner_browser_login_url=["https://login.example.test/"])),
            ("login url without the env", lambda: self.rewrite(
                "connector.json", lambda value: value.update(owner_browser_login_url=self.LOGIN))),
        )
        for label, change in cases:
            with self.subTest(label):
                change()
                self.assertEqual(self.catalog(), [])
                self.assertIsNone(self.plugin._connector_manifest(DEMO))
                for name, data in originals.items():
                    (self.connector_root / name).write_bytes(data)
        # 512자는 받는다. 위의 513자 거절이 길이 때문이었음을 확인한다.
        self.declare(owner_browser_login_url="https://login.example.test/" + "a" * 485)
        self.assertEqual(len(self.plugin._connector_manifest(DEMO)["owner_browser_login_url"]), 512)

    def test_installed_value_matches_when_empty_or_shaped_like_a_relay_address(self):
        """설치 기록의 값은 빈 값이거나 중계 주소 모양이면 지금 manifest 와 같다고 본다. 참조나 다른 모양은 다르다."""
        self.declare()
        manifest = self.plugin._connector_manifest(DEMO)
        for label, value, expected in (
            ("empty", "", True),
            ("relay address", self.ADDRESS, True),
            ("https relay with a port", "https://cp.example.test:8443/gw/u1.2." + "b" * 64, True),
            ("profile env reference", "${DEMO_BROWSER_URL}", False),
            ("websocket scheme", "ws://cp.example.test/gw/b1", False),
            ("no path", "http://cp.example.test", False),
            ("trailing newline", self.ADDRESS + "\n", False),
        ):
            with self.subTest(label):
                server = {**manifest["server"], "env": {**manifest["server"]["env"], self.NAME: value}}
                self.assertIs(self.plugin._server_matches(manifest, server), expected)


class ConnectorFieldlessAndSkillTest(ConnectorGateCase):
    """입력 칸이 없는 플러그인과, 바인딩 설치가 복사할 스킬을 카탈로그로 내는 규칙을 검사한다(ADR-20261204 / connector-binding)."""

    def without_fields(self):
        """시험 플러그인의 칸을 모두 뺀다. `.mcp.json` 의 env 에는 운영자 env 만 남는다."""
        self.rewrite("connector.json", lambda value: value.update(fields=[]))
        self.rewrite(".mcp.json", lambda value: value["mcpServers"]["demo"].update(env={"DEMO_BASE": "${DEMO_BASE}"}))

    def test_connector_without_fields_reaches_the_catalog(self):
        """빈 `fields` 는 받는다. 확인 도구와 운영자 env 규칙은 그대로 걸린다."""
        self.without_fields()
        entry = self.catalog()[0]
        self.assertEqual(entry["fields"], [])
        self.assertEqual(entry["verify"], {"tool": "list_scopes"})
        manifest = self.plugin._connector_manifest(DEMO)
        self.assertEqual(manifest["server"]["env"], {"DEMO_BASE": DEMO_BASE})
        self.assertEqual(manifest["call_tools"], frozenset({"list_scopes"}))
        # 확인 도구가 없거나 운영자 env 가 `.mcp.json` 과 다르면 칸이 없어도 거절한다.
        self.rewrite("connector.json", lambda value: value.pop("verify"))
        self.assertEqual(self.catalog(), [])
        self.rewrite("connector.json", lambda value: value.update(verify={"tool": "list_scopes"}, operator_env=[]))
        self.assertEqual(self.catalog(), [])
        # `fields` 가 목록이 아니면 받지 않는다.
        self.rewrite("connector.json", lambda value: value.update(operator_env=["DEMO_BASE"], fields={}))
        self.assertEqual(self.catalog(), [])

    def test_catalog_lists_skill_names_from_the_front_matter_without_bodies(self):
        """카탈로그의 `skills` 는 앞머리 `name` 의 이름 순 목록이고, 앞머리에 이름이 없으면 디렉터리 이름이다."""
        self.assertEqual(self.catalog()[0]["skills"], ["demo"])
        other = self.connector_root / "skills/zz-dir"
        other.mkdir()
        (other / "SKILL.md").write_text("---\nname: alpha-notes\ndescription: 다른 스킬\n---\n본문\n", encoding="utf-8")
        plain = self.connector_root / "skills/plain-dir"
        plain.mkdir()
        (plain / "SKILL.md").write_text("앞머리 없는 본문\n", encoding="utf-8")
        self.assertEqual(self.catalog()[0]["skills"], ["alpha-notes", "demo", "plain-dir"])
        text = json.dumps(self.catalog(), ensure_ascii=False)
        self.assertNotIn("앞머리 없는 본문", text)
        self.assertNotIn("다른 스킬", text)

    def test_skill_files_are_read_from_skill_md_references_and_templates_only(self):
        """복사할 파일은 `SKILL.md` 와 `references/`, `templates/` 아래 정규 파일이고 바이트 그대로다."""
        skill = self.connector_root / "skills/demo"
        (skill / "references/deep").mkdir(parents=True)
        (skill / "references/deep/guide.md").write_bytes("안내\r\n".encode("utf-8"))
        (skill / "templates").mkdir()
        (skill / "templates/reply.txt").write_text("답장 틀\n", encoding="utf-8")
        (skill / "NOTES.md").write_text("복사하지 않는 파일\n", encoding="utf-8")
        files = self.plugin._connector_manifest(DEMO)["skills"]["demo"]
        self.assertEqual(sorted(files), ["SKILL.md", "references/deep/guide.md", "templates/reply.txt"])
        self.assertEqual(files["references/deep/guide.md"], "안내\r\n".encode("utf-8"))
        self.assertEqual(files["SKILL.md"], (DEMO_CONNECTOR / "skills/demo/SKILL.md").read_bytes())

    def test_skill_that_cannot_be_copied_safely_leaves_the_connector_out(self):
        """스킬 아래 링크, UTF-8 이 아닌 파일, 상한을 넘는 스킬, 경로로 쓸 수 없거나 겹치는 이름은 카탈로그에서 뺀다."""
        skill = self.connector_root / "skills/demo"
        skill_md = (skill / "SKILL.md").read_text(encoding="utf-8")
        outside = self.base / "outside.md"
        outside.write_text("밖의 비밀", encoding="utf-8")
        (skill / "references").mkdir()

        def link_in_references():
            (skill / "references/link.md").symlink_to(outside)

        def link_outside_copied_parts():
            # 복사하지 않는 자리의 링크도 거절한다. 그 아래 어느 항목이든 링크이면 그 플러그인을 내지 않는다.
            (skill / "notes.md").symlink_to(outside)

        def name(value):
            return lambda: (skill / "SKILL.md").write_text(
                "---\nname: %s\ndescription: 검사\n---\n본문\n" % value, encoding="utf-8")

        def duplicate():
            twin = self.connector_root / "skills/twin"
            twin.mkdir()
            (twin / "SKILL.md").write_text("---\nname: demo\n---\n본문\n", encoding="utf-8")

        def too_many_files():
            for index in range(self.plugin.CONNECTOR_SKILL_MAX_FILES):
                (skill / ("references/%02d.md" % index)).write_text("x", encoding="utf-8")

        cases = (
            ("link in references", link_in_references),
            ("link outside the copied parts", link_outside_copied_parts),
            ("file that is not UTF-8", lambda: (skill / "references/bin.md").write_bytes(b"\xff\xfe\x00")),
            ("file over the size limit", lambda: (skill / "references/big.md").write_text(
                "가" * (self.plugin.CONNECTOR_SKILL_MAX_CHARS + 1), encoding="utf-8")),
            ("more files than the limit", too_many_files),
            ("name with a slash", name("a/b")),
            ("name with two dots", name("a..b")),
            ("name of two dots", name("'..'")),
            ("upper-case name", name("Demo")),
            ("name that is not a string", name("[demo]")),
            ("two skills with one name", duplicate),
        )
        for label, apply in cases:
            with self.subTest(label):
                apply()
                self.assertEqual(self.catalog(), [])
                self.assertIsNone(self.plugin._connector_manifest(DEMO))
                shutil.rmtree(skill / "references")
                (skill / "references").mkdir()
                (skill / "notes.md").unlink(missing_ok=True)
                shutil.rmtree(self.connector_root / "skills/twin", ignore_errors=True)
                (skill / "SKILL.md").write_text(skill_md, encoding="utf-8")
        # 경계 안쪽은 받는다. 파일 20개(SKILL.md 포함)와 파일마다 10만 자다.
        for index in range(self.plugin.CONNECTOR_SKILL_MAX_FILES - 1):
            (skill / ("references/%02d.md" % index)).write_text("x", encoding="utf-8")
        (skill / "references/00.md").write_text("가" * self.plugin.CONNECTOR_SKILL_MAX_CHARS, encoding="utf-8")
        self.assertEqual(self.catalog()[0]["skills"], ["demo"])
        self.assertEqual(len(self.plugin._connector_manifest(DEMO)["skills"]["demo"]),
                         self.plugin.CONNECTOR_SKILL_MAX_FILES)


class ConnectorAgentSkillTest(ConnectorGateCase):
    """`agent_skills` 가 선언한 일반 에이전트용 스킬을 읽는 규칙이다(ADR-20261120 plugin-agent-skills)."""

    def agent_skill(self, directory, name, body="본문\n"):
        skill = self.connector_root / "agent-skills" / directory
        skill.mkdir(parents=True)
        (skill / "SKILL.md").write_text("---\nname: %s\ndescription: 검사\n---\n%s" % (name, body), encoding="utf-8")
        return skill

    def declare(self, value):
        self.rewrite("connector.json", lambda declared: declared.update(agent_skills=value))

    def test_agent_skills_reach_the_manifest_and_the_catalog(self):
        """에이전트용 스킬은 `skills` 에 합쳐지고, 요구 env 와 함께 `agent_skills` 로 나온다."""
        self.agent_skill("report", "demo-report")
        self.agent_skill("runner", "demo-runner")
        self.declare({"path": "./agent-skills",
                      "sandbox_env": {"demo-runner": ["CLAUDE_PLUGIN_ROOT", "CAREER_BACKEND_URL"]}})
        manifest = self.plugin._connector_manifest(DEMO)
        self.assertEqual(sorted(manifest["skills"]), ["demo", "demo-report", "demo-runner"])
        self.assertEqual(manifest["agent_skills"], {
            "demo-report": frozenset(), "demo-runner": frozenset({"CLAUDE_PLUGIN_ROOT", "CAREER_BACKEND_URL"})})
        entry = self.catalog()[0]
        self.assertEqual(entry["skills"], ["demo", "demo-report", "demo-runner"])
        self.assertEqual(entry["agent_skills"], [
            {"name": "demo-report", "sandbox_env": []},
            {"name": "demo-runner", "sandbox_env": ["CAREER_BACKEND_URL", "CLAUDE_PLUGIN_ROOT"]}])

    def test_connector_without_agent_skills_keeps_its_catalog(self):
        """칸이 없는 플러그인의 카탈로그에는 `agent_skills` 가 없고 manifest 값은 비었다."""
        self.assertNotIn("agent_skills", self.catalog()[0])
        self.assertEqual(self.plugin._connector_manifest(DEMO)["agent_skills"], {})

    def test_invalid_agent_skills_leave_the_connector_out(self):
        """경로, 키, 요구 env, 이름 겹침, 앞머리, 파일 수 가운데 하나라도 틀리면 카탈로그에서 뺀다."""
        def outside_the_plugin():
            # 사례마다 임시 폴더가 새로 생기므로, plugin 밖 디렉터리도 그 안에서 만든다. 없는 경로와 구분하려는 것이다.
            skill = self.base / "outside-skills" / "report"
            skill.mkdir(parents=True)
            (skill / "SKILL.md").write_text("---\nname: demo-report\n---\n본문\n", encoding="utf-8")
            self.declare({"path": "../outside-skills"})

        def linked():
            outside = self.base / "outside-skills"
            outside.mkdir()
            (self.connector_root / "agent-link").symlink_to(outside)
            self.declare({"path": "./agent-link"})

        def too_many_files():
            skill = self.agent_skill("report", "demo-report")
            (skill / "references").mkdir()
            for index in range(self.plugin.CONNECTOR_SKILL_MAX_FILES):
                (skill / ("references/%02d.md" % index)).write_text("x", encoding="utf-8")
            self.declare({"path": "./agent-skills"})

        def secret():
            skill = self.agent_skill("report", "demo-report")
            (skill / "SKILL.md").write_text(
                "---\nname: demo-report\nrequired_environment_variables: [CAREER_BACKEND_TOKEN]\n---\n본문\n",
                encoding="utf-8")
            self.declare({"path": "./agent-skills"})

        def with_skill(value, name="demo-report", body="본문\n"):
            def change():
                self.agent_skill("report", name, body)
                self.declare(value)
            return change

        cases = (
            ("not an object", lambda: self.declare("./agent-skills")),
            ("path outside the plugin", outside_the_plugin),
            ("missing directory", lambda: self.declare({"path": "./no-such-dir"})),
            ("linked directory", linked),
            ("unknown key", with_skill({"path": "./agent-skills", "extra": True})),
            ("env for a missing skill", with_skill({"path": "./agent-skills", "sandbox_env": {"nope": ["CLAUDE_PLUGIN_ROOT"]}})),
            ("env outside the policy list", with_skill({"path": "./agent-skills", "sandbox_env": {"demo-report": ["HOME"]}})),
            ("empty env list", with_skill({"path": "./agent-skills", "sandbox_env": {"demo-report": []}})),
            ("duplicated env", with_skill({"path": "./agent-skills",
                                            "sandbox_env": {"demo-report": ["CLAUDE_PLUGIN_ROOT", "CLAUDE_PLUGIN_ROOT"]}})),
            ("same name as a plugin skill", with_skill({"path": "./agent-skills"}, name="demo")),
            ("secret request in the front matter", secret),
            ("too many files", too_many_files),
        )
        for label, change in cases:
            with self.subTest(label):
                self.setUp()
                change()
                self.assertEqual(self.catalog(), [])


class ConnectorToolPolicyTest(ConnectorGateCase):
    """`schema: 2` 의 도구 정책을 검증해 카탈로그로 내는 규칙을 검사한다(ADR-049)."""

    def declare(self, change=lambda tools: None, **extra):
        """시험 플러그인을 `schema: 2` 로 바꾼다. 기준 선언에 `change` 를 입히고 `extra` 를 manifest 에 더한다."""
        tools = {"list_scopes": {"risk": "READ"}, "env_view": {"risk": "READ"}, "write_note": {"risk": "WRITE", "outbound": False}}
        change(tools)
        self.rewrite("connector.json", lambda value: value.update(schema=2, tools=tools, **extra))

    def test_schema_one_lists_only_the_read_only_call_tools(self):
        """`schema: 1` 은 그대로 받고, 대시보드가 부르는 도구만 읽기 전용 정책으로 낸다."""
        entry = self.catalog()[0]
        self.assertEqual(entry["schema"], 1)
        self.assertEqual(entry["tools"], {
            "list_scopes": {"risk": "READ", "approval": "none", "grant": False, "outbound": False, "conversation_grant": False, "identifiers": [], "arg_labels": {}}})

    def test_schema_two_fills_the_default_approval(self):
        """`approval` 을 적지 않은 도구는 그 위험도의 기본값으로 채워 낸다. 제목이 없으면 `title` 을 내지 않는다."""
        self.declare()
        entry = self.catalog()[0]
        self.assertEqual(entry["schema"], 2)
        self.assertEqual(entry["tools"], {
            "list_scopes": {"risk": "READ", "approval": "none", "grant": False, "outbound": False, "conversation_grant": False, "identifiers": [], "arg_labels": {}},
            "env_view": {"risk": "READ", "approval": "none", "grant": False, "outbound": False, "conversation_grant": False, "identifiers": [], "arg_labels": {}},
            "write_note": {"risk": "WRITE", "approval": "required", "grant": True, "outbound": False, "conversation_grant": False, "identifiers": [], "arg_labels": {}},
        })

    def test_control_plane_only_hides_tool_and_preserves_the_catalog_policy(self):
        self.declare(lambda tools: tools["env_view"].update(control_plane_only=True))

        manifest = self.plugin._connector_manifest(DEMO)
        self.assertIn("env_view", manifest["server"]["tools"]["exclude"])
        self.assertNotIn("list_scopes", manifest["server"]["tools"]["exclude"])
        self.assertIs(self.catalog()[0]["tools"]["env_view"]["control_plane_only"], True)

        self.declare(lambda tools: tools["env_view"].update(control_plane_only=1))
        self.assertEqual(self.catalog(), [])


    def test_toss_stock_tools_are_read_without_approval_or_grant(self):
        """실제 종목 참조 선언을 카탈로그 reader로 읽어 READ/none을 확인한다."""
        declared = json.loads((ROOT.parent / "connectors/tossinvest/assistant.json").read_text())
        names = {"get_stocks", "list_stocks", "get_stock_warnings"}
        tools = {"list_scopes": {"risk": "READ"}, **{name: declared["tools"][name] for name in names}}
        self.rewrite("connector.json", lambda value: value.update(schema=2, tools=tools))
        policies = self.catalog()[0]["tools"]
        self.assertEqual(set(policies), names | {"list_scopes"})
        for policy in policies.values():
            self.assertEqual(policy["risk"], "READ")
            self.assertEqual(policy["approval"], "none")
            self.assertFalse(policy["grant"])

    def test_toss_read_union_preserves_descriptions_and_read_policy(self):
        """조회 합집합 34개와 브리핑 줄 도구를 실제 reader로 읽어 설명을 보존하고, 금융 도구는 주문 준비와 일반 주문, 조건주문의 만들기와 취소만 둔다."""
        declared = json.loads((ROOT.parent / "connectors/tossinvest/assistant.json").read_text())
        trading = {"prepare_trade": "READ", "create_order": "FINANCIAL", "cancel_order": "FINANCIAL",
                   "create_conditional_order": "FINANCIAL", "cancel_conditional_order": "FINANCIAL"}
        names = {
            "list_accounts", "get_quotes", "get_holdings", "get_buying_power", "list_orders",
            "get_sellable_quantity", "get_stocks", "list_stocks", "get_stock_warnings",
            "get_orderbook", "get_trades", "get_price_limits", "get_candles", "get_exchange_rate",
            "get_market_calendar", "list_sectors", "get_sector_rankings", "get_sector",
            "get_sector_stocks", "get_sector_etfs", "list_conditional_orders", "get_conditional_order",
            "get_rankings", "get_market_indicator_prices", "get_market_indicator_candles",
            "get_market_indicator_investor_trading", "get_order", "get_commissions",
            "get_stock_investor_trading", "get_stock_program_trades", "get_stock_short_selling",
            "get_stock_credit_trades", "get_stock_securities_lending", "get_briefing_lines",
            "list_transactions",
        }
        self.assertEqual({name for name in declared["tools"] if name not in trading}, names)
        self.assertEqual({name: declared["tools"][name]["risk"] for name in trading}, trading)
        self.assertNotIn("modify_order", declared["tools"])
        self.assertNotIn("modify_conditional_order", declared["tools"])
        self.assertEqual(declared["execution_guard"]["operations"], {
            "create_order": "CREATE", "cancel_order": "CANCEL",
            "create_conditional_order": "CREATE", "cancel_conditional_order": "CANCEL"})
        self.assertEqual(declared["execution_guard"]["kinds"], {
            "create_conditional_order": "CONDITIONAL", "cancel_conditional_order": "CONDITIONAL"})
        self.assertTrue(declared["single_binding"])
        self.assertTrue(declared["sandbox_required"])
        self.assertEqual(declared["default_tool_policy"], "deny")
        tools = {"list_scopes": {"risk": "READ"}, **declared["tools"]}
        self.rewrite("connector.json", lambda value: value.update(schema=2, tools=tools))
        policies = self.catalog()[0]["tools"]
        self.assertEqual(set(policies), names | set(trading) | {"list_scopes"})
        for name in names | {"prepare_trade"}:
            policy = policies[name]
            self.assertEqual(policy["risk"], "READ")
            self.assertEqual(policy["approval"], "none")
            self.assertFalse(policy["grant"])
            self.assertFalse(policy["outbound"])
            self.assertEqual(policy["description"], declared["tools"][name]["description"])
            self.assertNotIn("undefined", policy["description"])
        for name in ("create_order", "cancel_order"):
            policy = policies[name]
            self.assertEqual((policy["risk"], policy["approval"]), ("FINANCIAL", "always"))
            self.assertFalse(policy["grant"])
            self.assertFalse(policy["conversation_grant"])
            self.assertFalse(policy["outbound"])
            self.assertEqual(policy["description"], declared["tools"][name]["description"])
        self.rewrite("connector.json", lambda value: value["tools"]["get_order"].update(risk="UNKNOWN"))
        self.assertEqual(self.catalog(), [])

    def test_default_approval_of_every_risk(self):
        """위험도마다의 기본 `approval` 은 계약의 표와 같다."""
        expected = {"READ": "none", "SENSITIVE": "required", "WRITE": "required",
                    "DESTRUCTIVE": "always", "FINANCIAL": "always", "PURCHASE": "always"}
        for risk, approval in expected.items():
            with self.subTest(risk):
                self.declare(lambda tools: tools.update(probe={"risk": risk, "outbound": False}))
                self.assertEqual(self.catalog()[0]["tools"]["probe"],
                                 {"risk": risk, "approval": approval, "grant": approval == "required",
                                  "outbound": False, "conversation_grant": False, "identifiers": [], "arg_labels": {}})

    def test_stricter_approval_and_title_reach_the_catalog(self):
        """하한보다 엄격한 `approval` 과 사람 말 제목은 선언한 그대로 낸다."""
        self.declare(lambda tools: tools.update(
            write_note={"risk": "WRITE", "approval": "always", "title": "메모 쓰기"},
            env_view={"risk": "READ", "approval": "required"}))
        tools = self.catalog()[0]["tools"]
        self.assertEqual(tools["write_note"],
                         {"risk": "WRITE", "approval": "always", "title": "메모 쓰기", "grant": False,
                          "outbound": False, "conversation_grant": False, "identifiers": [], "arg_labels": {}})
        self.assertEqual(tools["env_view"],
                         {"risk": "READ", "approval": "required", "grant": True, "outbound": False, "conversation_grant": False, "identifiers": [], "arg_labels": {}})

    def test_title_length_boundary(self):
        """제목은 80자까지 받는다. 81자와 빈 문자열은 받지 않는다."""
        self.declare(lambda tools: tools["write_note"].update(title="가" * 80))
        self.assertEqual(self.catalog()[0]["tools"]["write_note"]["title"], "가" * 80)
        for label, title in (("81 chars", "가" * 81), ("empty", ""), ("not a string", 1), ("null", None)):
            with self.subTest(label):
                self.declare(lambda tools: tools["write_note"].update(title=title))
                self.assertEqual(self.catalog(), [])

    def test_destructive_tool_defaults_to_always(self):
        """`DESTRUCTIVE` 는 받고 `approval` 이 `always` 다. `required` 로 내려 선언하면 빠진다."""
        self.declare(lambda tools: tools.update(purge={"risk": "DESTRUCTIVE"}))
        self.assertEqual(self.catalog()[0]["tools"]["purge"],
                         {"risk": "DESTRUCTIVE", "approval": "always", "grant": False, "outbound": False, "conversation_grant": False, "identifiers": [], "arg_labels": {}})
        self.declare(lambda tools: tools.update(purge={"risk": "DESTRUCTIVE", "approval": "required"}))
        self.assertEqual(self.catalog(), [])

    def test_closed_grant_keeps_the_tool_visible_to_the_model(self):
        """`"grant": false` 인 도구는 `grant` 만 거짓으로 나오고 서버 정의의 `tools.exclude` 에 들지 않는다(ADR-065)."""
        self.declare(lambda tools: tools.update(send_note={"risk": "WRITE", "grant": False, "outbound": False}))
        tools = self.catalog()[0]["tools"]
        self.assertEqual(tools["send_note"],
                         {"risk": "WRITE", "approval": "required", "grant": False, "outbound": False, "conversation_grant": False, "identifiers": [], "arg_labels": {}})
        # 선언하지 않은 쓰기 도구는 상시 허락을 줄 수 있고, 승인이 없는 읽기 도구는 줄 것이 없다.
        self.assertIs(tools["write_note"]["grant"], True)
        self.assertIs(tools["env_view"]["grant"], False)
        self.assertNotIn("tools", self.plugin._connector_manifest(DEMO)["server"])

    def test_explicit_open_grant_is_the_same_as_no_declaration(self):
        """`"grant": true` 는 선언하지 않은 것과 같은 값을 낸다."""
        self.declare(lambda tools: tools.update(write_note={"risk": "WRITE", "grant": True, "outbound": False}))
        self.assertEqual(self.catalog()[0]["tools"]["write_note"],
                         {"risk": "WRITE", "approval": "required", "grant": True, "outbound": False, "conversation_grant": False, "identifiers": [], "arg_labels": {}})

    def test_outbound_tool_with_closed_grant_reaches_the_catalog(self):
        """`"outbound": true` 는 상시 허락을 닫은 도구에서만 받고 카탈로그에 그대로 나온다."""
        self.declare(lambda tools: tools.update(
            send_note={"risk": "WRITE", "grant": False, "outbound": True, "identifiers": []},
            write_note={"risk": "WRITE", "outbound": False, "identifiers": []}))
        tools = self.catalog()[0]["tools"]
        self.assertEqual(tools["send_note"],
                         {"risk": "WRITE", "approval": "required", "grant": False, "outbound": True, "conversation_grant": False, "identifiers": [], "arg_labels": {}})
        # 거짓으로 적은 것은 적지 않은 것과 같다. 상시 허락은 그대로 열려 있다.
        self.assertEqual(tools["write_note"],
                         {"risk": "WRITE", "approval": "required", "grant": True, "outbound": False, "conversation_grant": False, "identifiers": [], "arg_labels": {}})
        self.assertIs(tools["env_view"]["outbound"], False)

    def test_outbound_may_be_left_out_only_where_it_changes_nothing(self):
        """`READ` 도구와 늘 승인을 받는 도구는 `outbound` 를 빠뜨려도 받고 거짓으로 채운다."""
        self.declare(lambda tools: tools.update(
            read_note={"risk": "READ", "approval": "required"},
            send_note={"risk": "WRITE", "approval": "always"}))
        tools = self.catalog()[0]["tools"]
        self.assertIs(tools["read_note"]["outbound"], False)
        self.assertIs(tools["send_note"]["outbound"], False)

    def test_declared_conversation_grant_reaches_the_catalog(self):
        """`"conversation_grant": true` 는 밖으로 나가지 않는 required 도구에서 받고, 선언하지 않은 도구는 닫힌다."""
        self.declare(lambda tools: tools.update(
            draft_note={"risk": "WRITE", "grant": False, "outbound": False, "conversation_grant": True},
            filter_note={"risk": "WRITE", "grant": False, "outbound": False}))
        tools = self.catalog()[0]["tools"]
        self.assertIs(tools["draft_note"]["conversation_grant"], True)
        self.assertIs(tools["draft_note"]["grant"], False)
        self.assertIs(tools["filter_note"]["conversation_grant"], False)
        self.assertIs(tools["env_view"]["conversation_grant"], False)

    def test_declared_attended_only_reaches_the_catalog_only_when_true(self):
        """`"attended_only": true` 는 위험도와 상관없이 받아 카탈로그에 싣고, 거짓이나 없으면 칸을 내지 않는다."""
        self.declare(lambda tools: tools.update(
            read_note={"risk": "READ", "attended_only": True},
            write_note={"risk": "WRITE", "outbound": False, "attended_only": True},
            list_note={"risk": "READ", "attended_only": False}))
        tools = self.catalog()[0]["tools"]
        self.assertIs(tools["read_note"]["attended_only"], True)
        self.assertIs(tools["write_note"]["attended_only"], True)
        self.assertNotIn("attended_only", tools["list_note"])
        self.assertNotIn("attended_only", tools["env_view"])

    def test_non_boolean_attended_only_leaves_the_connector_out(self):
        """boolean 이 아닌 `attended_only` 는 고쳐 읽지 않고 그 플러그인을 카탈로그에서 뺀다."""
        for value in ("true", 1, None):
            with self.subTest(value=value):
                self.declare(lambda tools: tools.update(read_note={"risk": "READ", "attended_only": value}))
                self.assertEqual(self.catalog(), [])

    def test_declared_payment_context_reaches_the_catalog_only_on_read_when_true(self):
        """`"payment_context": true` 는 READ 도구에서만 받아 카탈로그에 싣고, 거짓이나 없으면 칸을 내지 않는다."""
        self.declare(lambda tools: tools.update(
            check_note={"risk": "READ", "payment_context": True},
            list_note={"risk": "READ", "payment_context": False}))
        tools = self.catalog()[0]["tools"]
        self.assertIs(tools["check_note"]["payment_context"], True)
        self.assertNotIn("payment_context", tools["list_note"])
        self.assertNotIn("payment_context", tools["env_view"])

    def test_invalid_payment_context_leaves_the_connector_out(self):
        """boolean 이 아니거나 READ 가 아닌 도구의 `payment_context` 는 그 플러그인을 카탈로그에서 뺀다."""
        for declared in ({"risk": "READ", "payment_context": "true"},
                         {"risk": "READ", "payment_context": 1},
                         {"risk": "WRITE", "outbound": False, "payment_context": True}):
            with self.subTest(declared=declared):
                self.declare(lambda tools: tools.update(check_note=declared))
                self.assertEqual(self.catalog(), [])

    def test_declared_pending_replace_reaches_the_catalog_only_where_declared(self):
        """`"pending": "replace"` 는 승인 필요 도구에서 받아 카탈로그에 싣고, 선언하지 않은 도구는 칸을 내지 않는다."""
        self.declare(lambda tools: tools.update(
            save_goal={"risk": "WRITE", "approval": "required", "grant": False, "outbound": False,
                       "pending": "replace"},
            write_memo={"risk": "WRITE", "approval": "required", "outbound": False}))
        tools = self.catalog()[0]["tools"]
        self.assertEqual(tools["save_goal"]["pending"], "replace")
        self.assertNotIn("pending", tools["write_memo"])
        self.assertNotIn("pending", tools["env_view"])

    def test_invalid_pending_leaves_the_connector_out(self):
        """`replace` 가 아닌 값이나 승인 필요가 아닌 도구의 `pending` 은 그 플러그인을 카탈로그에서 뺀다."""
        for declared in ({"risk": "WRITE", "approval": "required", "outbound": False, "pending": "keep"},
                         {"risk": "WRITE", "approval": "required", "outbound": False, "pending": True},
                         {"risk": "WRITE", "approval": "always", "outbound": False, "pending": "replace"},
                         {"risk": "READ", "pending": "replace"}):
            with self.subTest(declared=declared):
                self.declare(lambda tools: tools.update(save_goal=declared))
                self.assertEqual(self.catalog(), [])

    def test_identifiers_reach_the_catalog_in_declared_order(self):
        """`identifiers` 는 승인을 받는 도구에서 받고 선언한 순서 그대로 나온다(ADR-089)."""
        self.declare(lambda tools: tools.update(
            write_note={"risk": "WRITE", "grant": False, "identifiers": ["note_id", "folder_id", "a" * 31], "outbound": False}))
        tools = self.catalog()[0]["tools"]
        self.assertEqual(tools["write_note"]["identifiers"], ["note_id", "folder_id", "a" * 31])
        self.assertEqual(tools["env_view"]["identifiers"], [])

    def test_invalid_identifiers_leave_the_connector_out(self):
        """틀린 `identifiers` 는 고쳐 읽지 않고 그 플러그인을 카탈로그에서 뺀다(ADR-089)."""
        cases = (
            ("not a list", "note_id"),
            ("not a string item", [1]),
            ("empty name", [""]),
            ("nested path", ["note.id"]),
            ("starts with a digit", ["1id"]),
            ("32 chars", ["a" * 32]),
            ("trailing newline", ["note_id\n"]),
            ("duplicate", ["note_id", "note_id"]),
            ("secret key", ["api_token"]),
            ("secret key with mixed case", ["ClientSecret"]),
            ("password suffix", ["user_password"]),
        )
        original = (self.connector_root / "connector.json").read_bytes()
        for label, identifiers in cases:
            with self.subTest(label):
                self.declare(lambda tools: tools.update(write_note={"risk": "WRITE", "identifiers": identifiers, "outbound": False}))
                self.assertEqual(self.catalog(), [])
                (self.connector_root / "connector.json").write_bytes(original)
        for label, tool in (("read tool", {"risk": "READ", "identifiers": ["id"]}),
                            ("always tool", {"risk": "WRITE", "approval": "always", "identifiers": ["id"]})):
            with self.subTest(label):
                self.declare(lambda tools: tools.update(probe=tool))
                self.assertEqual(self.catalog(), [])
                (self.connector_root / "connector.json").write_bytes(original)

    def test_secret_arguments_reach_the_catalog_only_where_declared(self):
        """`secret_arguments` 는 위험도와 상관없이 받아 선언한 순서로 싣고, 선언하지 않은 도구는 칸을 내지 않는다."""
        self.declare(lambda tools: tools.update(
            write_note={"risk": "WRITE", "outbound": False, "secret_arguments": ["approvalNumber", "transactionNumber"]},
            read_note={"risk": "READ", "secret_arguments": ["approvalNumber"]}))
        tools = self.catalog()[0]["tools"]
        self.assertEqual(tools["write_note"]["secret_arguments"], ["approvalNumber", "transactionNumber"])
        self.assertEqual(tools["read_note"]["secret_arguments"], ["approvalNumber"])
        self.assertNotIn("secret_arguments", tools["env_view"])

    def test_invalid_secret_arguments_leave_the_connector_out(self):
        """틀린 `secret_arguments` 는 고쳐 읽지 않고 그 플러그인을 카탈로그에서 뺀다."""
        cases = (
            ("not a list", "approvalNumber"),
            ("null", None),
            ("empty list", []),
            ("not a string item", [1]),
            ("empty name", [""]),
            ("path", ["transactions[].approvalNumber"]),
            ("32 chars", ["a" * 32]),
            ("duplicate", ["approvalNumber", "approvalNumber"]),
            ("also an identifier", ["note_id"]),
        )
        for label, names in cases:
            with self.subTest(label):
                self.declare(lambda tools: tools.update(write_note={
                    "risk": "WRITE", "outbound": False, "approval": "required", "identifiers": ["note_id"],
                    "secret_arguments": names}))
                self.assertEqual(self.catalog(), [])

    def test_formula_free_reaches_the_catalog_only_where_declared(self):
        """`formula_free` 는 쓰는 도구에서 받은 인자 이름을 싣고, 틀린 선언은 그 플러그인을 카탈로그에서 뺀다."""
        write = {"risk": "WRITE", "approval": "none", "outbound": False}
        self.declare(lambda tools: tools.update(append_rows={**write, "formula_free": "values"}, write_note=write))
        tools = self.catalog()[0]["tools"]
        self.assertEqual(tools["append_rows"]["formula_free"], "values")
        self.assertNotIn("formula_free", tools["write_note"])
        for label, tool in (
            ("null", {**write, "formula_free": None}),
            ("빈 글", {**write, "formula_free": ""}),
            ("목록", {**write, "formula_free": ["values"]}),
            ("경로", {**write, "formula_free": "rows[].values"}),
            ("읽기", {"risk": "READ", "formula_free": "values"}),
        ):
            with self.subTest(label):
                self.declare(lambda tools: tools.update(append_rows=tool))
                self.assertEqual(self.catalog(), [])

    def test_unmarked_read_reaches_the_catalog_only_when_true(self):
        """`unmarked_read` 는 참으로 적은 읽기 도구에만 싣고, 틀린 선언은 그 플러그인을 카탈로그에서 뺀다."""
        self.declare(lambda tools: tools.update(open_read={"risk": "READ", "unmarked_read": True},
                                                shut_read={"risk": "READ", "unmarked_read": False}))
        tools = self.catalog()[0]["tools"]
        self.assertIs(tools["open_read"]["unmarked_read"], True)
        self.assertNotIn("unmarked_read", tools["shut_read"])
        for label, tool in (
            ("쓰기", {"risk": "WRITE", "approval": "none", "outbound": False, "unmarked_read": True}),
            ("민감", {"risk": "SENSITIVE", "outbound": False, "unmarked_read": True}),
            ("글자", {"risk": "READ", "unmarked_read": "true"}),
            ("수", {"risk": "READ", "unmarked_read": 1}),
            ("null", {"risk": "READ", "unmarked_read": None}),
        ):
            with self.subTest(label):
                self.declare(lambda tools: tools.update(open_read=tool))
                self.assertEqual(self.catalog(), [])

    def test_scheduled_write_reaches_the_catalog_only_where_declared(self):
        """`scheduled_write` 는 되돌릴 수 있는 쓰기에서 받아 적은 칸만 싣고, 선언하지 않은 도구는 칸을 내지 않는다."""
        trash = {"items": "subjects", "ids": "note_ids", "undone_by": "restore_notes"}
        create = {"items": "title"}
        append = {"items": "range", "target": "book_id",
                  "target_link": "https://books.example.com/d/{target}/edit"}
        self.declare(lambda tools: tools.update(
            append_rows={"risk": "WRITE", "outbound": False, "scheduled_write": append},
            trash_notes={"risk": "WRITE", "grant": False, "outbound": False, "scheduled_write": trash},
            restore_notes={"risk": "WRITE", "outbound": False},
            create_note={"risk": "WRITE", "approval": "none", "outbound": False, "scheduled_write": create}))
        tools = self.catalog()[0]["tools"]
        self.assertEqual(tools["trash_notes"]["scheduled_write"], trash)
        self.assertEqual(tools["create_note"]["scheduled_write"], create)
        self.assertEqual(tools["append_rows"]["scheduled_write"], append)
        self.assertNotIn("scheduled_write", tools["restore_notes"])
        self.assertNotIn("scheduled_write", tools["env_view"])

    def test_scheduled_write_on_closed_tools_leaves_the_connector_out(self):
        """결제와 주문, 영구 삭제, 다른 사람에게 보내기, 읽기, 사람이 연 대화 전용 도구의 `scheduled_write` 는 그 플러그인을 카탈로그에서 뺀다."""
        cases = (
            ("결제", {"risk": "FINANCIAL", "outbound": False}),
            ("주문", {"risk": "PURCHASE", "outbound": False}),
            ("영구 삭제", {"risk": "DESTRUCTIVE", "outbound": False}),
            ("다른 사람에게 보내기", {"risk": "WRITE", "grant": False, "outbound": True}),
            ("밖으로 나가는지 적지 않음", {"risk": "WRITE", "approval": "always"}),
            ("읽기", {"risk": "READ", "outbound": False}),
            ("민감한 조회", {"risk": "SENSITIVE", "outbound": False}),
            ("사람이 연 대화 전용", {"risk": "WRITE", "outbound": False, "attended_only": True}),
            ("비밀 인자를 받음", {"risk": "WRITE", "outbound": False, "secret_arguments": ["approvalNumber"]}),
        )
        for label, tool in cases:
            with self.subTest(label):
                # 같은 도구가 그 칸 때문에만 빠지는지 먼저 본다.
                self.declare(lambda tools: tools.update(probe_note=tool))
                self.assertEqual([entry["id"] for entry in self.catalog()], [DEMO])
                self.declare(lambda tools: tools.update(
                    probe_note={**tool, "scheduled_write": {"items": "titles"}}))
                self.assertEqual(self.catalog(), [])

    def test_invalid_scheduled_write_leaves_the_connector_out(self):
        """모양이 틀리거나 모르는 칸이 있는 `scheduled_write` 는 고쳐 읽지 않고 그 플러그인을 카탈로그에서 뺀다."""
        valid = {"items": "subjects", "ids": "note_ids", "undone_by": "restore_notes"}
        cases = (
            ("참", True),
            ("null", None),
            ("빈 객체", {}),
            ("모르는 칸", {**valid, "money": True}),
            ("카드 문장", {**valid, "ask": "메모를 옮기려고 해요"}),
            ("items 없음", {key: value for key, value in valid.items() if key != "items"}),
            ("이름이 아닌 items", {**valid, "items": "notes[].subject"}),
            ("목록 items", {**valid, "items": ["subjects"]}),
            ("비밀로 읽히는 items", {**valid, "items": "access_token"}),
            ("items 와 같은 ids", {**valid, "ids": "subjects"}),
            ("ids 만", {key: value for key, value in valid.items() if key != "undone_by"}),
            ("undone_by 만", {key: value for key, value in valid.items() if key != "ids"}),
            ("없는 undone_by", {**valid, "undone_by": "revive_notes"}),
            ("자기 자신인 undone_by", {**valid, "undone_by": "trash_notes"}),
            ("읽기 도구인 undone_by", {**valid, "undone_by": "env_view"}),
            ("글이 아닌 undone_by", {**valid, "undone_by": ["restore_notes"]}),
            ("이름이 아닌 target", {**valid, "target": "book.id"}),
            ("null 인 target", {**valid, "target": None}),
            ("items 와 같은 target", {**valid, "target": "subjects"}),
            ("ids 와 같은 target", {**valid, "target": "note_ids"}),
            ("target 이 없는 target_link", {**valid, "target_link": "https://books.example.com/d/{target}"}),
            ("https 가 아닌 target_link", {**valid, "target": "book_id", "target_link": "http://books.example.com/{target}"}),
            ("번호 자리가 없는 target_link", {**valid, "target": "book_id", "target_link": "https://books.example.com/d"}),
            ("번호로 호스트를 정하는 target_link", {**valid, "target": "book_id", "target_link": "https://{target}/d"}),
            ("비밀로 읽히는 target", {**valid, "target": "access_token"}),
        )

        def tools_with(value):
            return lambda tools: tools.update(
                trash_notes={"risk": "WRITE", "outbound": False, "scheduled_write": value},
                restore_notes={"risk": "WRITE", "outbound": False})

        self.declare(tools_with(valid))
        self.assertEqual([entry["id"] for entry in self.catalog()], [DEMO])
        for label, value in cases:
            with self.subTest(label):
                self.declare(tools_with(value))
                self.assertEqual(self.catalog(), [])

    def test_explicit_deny_default_policy_is_accepted(self):
        """`default_tool_policy` 는 `deny` 와 `ask` 만 받는다. `deny` 는 카탈로그에 싣지 않는다."""
        self.declare(default_tool_policy="deny")
        entries = self.catalog()
        self.assertEqual([entry["id"] for entry in entries], [DEMO])
        self.assertNotIn("default_tool_policy", entries[0])

    def test_ask_default_policy_is_listed_in_the_catalog(self):
        """`ask` 는 카탈로그에 실리고, 칸이 없는 항목에는 그 칸이 없어 옛 Control Plane 처럼 거절로 읽힌다."""
        self.declare(default_tool_policy="ask")
        entries = self.catalog()
        self.assertEqual([entry["id"] for entry in entries], [DEMO])
        self.assertEqual(entries[0]["default_tool_policy"], "ask")
        # 선언한 도구의 정책은 그대로다.
        self.assertEqual(entries[0]["tools"]["list_scopes"]["approval"], "none")
        self.declare(default_tool_policy="deny")
        self.assertNotIn("default_tool_policy", self.catalog()[0])

    def test_explicit_write_without_approval_is_accepted(self):
        """계정 안에서 되돌릴 수 있는 쓰기는 명시적 none 을 받되 기본값은 required 다."""
        self.declare(lambda tools: tools.update(
            write_note={"risk": "WRITE", "approval": "none", "outbound": False},
            default_write={"risk": "WRITE", "outbound": False}))
        policies = self.catalog()[0]["tools"]
        self.assertEqual(policies["write_note"]["approval"], "none")
        self.assertFalse(policies["write_note"]["grant"])
        self.assertEqual(policies["default_write"]["approval"], "required")

    def test_invalid_tool_policy_leaves_the_connector_out(self):
        """도구 정책이 하나라도 틀리면 고쳐 읽지 않고 그 플러그인을 카탈로그에서 뺀다."""
        cases = (
            ("승인 없는 쓰기의 outbound 선언 누락", lambda: self.declare(
                lambda tools: tools.update(write_note={"risk": "WRITE", "approval": "none"}))),
            ("outbound write without approval", lambda: self.declare(
                lambda tools: tools.update(write_note={"risk": "WRITE", "approval": "none", "outbound": True}))),
            ("sensitive below the floor", lambda: self.declare(
                lambda tools: tools.update(env_view={"risk": "SENSITIVE", "approval": "none", "outbound": False}))),
            ("financial below the floor", lambda: self.declare(
                lambda tools: tools.update(pay={"risk": "FINANCIAL", "approval": "required"}))),
            ("purchase below the floor", lambda: self.declare(
                lambda tools: tools.update(checkout={"risk": "PURCHASE", "approval": "required"}))),
            ("verify tool is not READ", lambda: self.declare(
                lambda tools: tools.update(list_scopes={"risk": "WRITE", "outbound": False}))),
            ("verify tool needs approval", lambda: self.declare(
                lambda tools: tools.update(list_scopes={"risk": "READ", "approval": "required"}))),
            ("verify tool is not declared", lambda: self.declare(lambda tools: tools.pop("list_scopes"))),
            ("no tools", lambda: self.rewrite("connector.json", lambda value: value.update(schema=2))),
            ("empty tools", lambda: self.rewrite("connector.json", lambda value: value.update(schema=2, tools={}))),
            ("tools is a list", lambda: self.rewrite(
                "connector.json", lambda value: value.update(schema=2, tools=["list_scopes"]))),
            ("default policy allow", lambda: self.declare(default_tool_policy="allow")),
            ("default policy upper case", lambda: self.declare(default_tool_policy="ASK")),
            ("default policy list", lambda: self.declare(default_tool_policy=["ask"])),
            ("default policy null", lambda: self.declare(default_tool_policy=None)),
            ("unknown risk", lambda: self.declare(lambda tools: tools.update(write_note={"risk": "DANGEROUS"}))),
            ("lowercase risk", lambda: self.declare(lambda tools: tools.update(write_note={"risk": "write"}))),
            ("no risk", lambda: self.declare(lambda tools: tools.update(write_note={"approval": "always"}))),
            ("risk is not a string", lambda: self.declare(lambda tools: tools.update(write_note={"risk": ["WRITE"]}))),
            ("unknown approval", lambda: self.declare(
                lambda tools: tools.update(write_note={"risk": "WRITE", "approval": "sometimes", "outbound": False}))),
            ("approval null", lambda: self.declare(
                lambda tools: tools.update(write_note={"risk": "WRITE", "approval": None, "outbound": False}))),
            ("unknown key", lambda: self.declare(
                lambda tools: tools.update(write_note={"risk": "WRITE", "note": "x", "outbound": False}))),
            ("grant is a string", lambda: self.declare(
                lambda tools: tools.update(write_note={"risk": "WRITE", "grant": "false", "outbound": False}))),
            ("grant is a number", lambda: self.declare(
                lambda tools: tools.update(write_note={"risk": "WRITE", "grant": 0, "outbound": False}))),
            ("grant on a tool without approval", lambda: self.declare(
                lambda tools: tools.update(env_view={"risk": "READ", "grant": False}))),
            ("grant on a tool that always needs approval", lambda: self.declare(
                lambda tools: tools.update(write_note={"risk": "WRITE", "approval": "always", "grant": True}))),
            ("outbound is a string", lambda: self.declare(
                lambda tools: tools.update(write_note={"risk": "WRITE", "grant": False, "outbound": "true"}))),
            ("outbound is a number", lambda: self.declare(
                lambda tools: tools.update(write_note={"risk": "WRITE", "grant": False, "outbound": 1}))),
            ("outbound with the grant left open", lambda: self.declare(
                lambda tools: tools.update(write_note={"risk": "WRITE", "outbound": True}))),
            ("outbound with the grant declared open", lambda: self.declare(
                lambda tools: tools.update(write_note={"risk": "WRITE", "grant": True, "outbound": True}))),
            ("outbound on a tool without approval", lambda: self.declare(
                lambda tools: tools.update(env_view={"risk": "READ", "outbound": True}))),
            ("outbound on a tool that always needs approval", lambda: self.declare(
                lambda tools: tools.update(write_note={"risk": "WRITE", "approval": "always", "outbound": True}))),
            ("required write without outbound", lambda: self.declare(
                lambda tools: tools.update(write_note={"risk": "WRITE"}))),
            ("required sensitive without outbound", lambda: self.declare(
                lambda tools: tools.update(write_note={"risk": "SENSITIVE"}))),
            ("conversation_grant is a string", lambda: self.declare(
                lambda tools: tools.update(write_note={"risk": "WRITE", "conversation_grant": "true", "outbound": False}))),
            ("conversation_grant is a number", lambda: self.declare(
                lambda tools: tools.update(write_note={"risk": "WRITE", "conversation_grant": 1, "outbound": False}))),
            ("conversation_grant on an outbound tool", lambda: self.declare(
                lambda tools: tools.update(
                    write_note={"risk": "WRITE", "grant": False, "outbound": True, "conversation_grant": True}))),
            ("conversation_grant closed on an outbound tool", lambda: self.declare(
                lambda tools: tools.update(
                    write_note={"risk": "WRITE", "grant": False, "outbound": True, "conversation_grant": False}))),
            ("conversation_grant on a tool that always needs approval", lambda: self.declare(
                lambda tools: tools.update(write_note={"risk": "WRITE", "approval": "always", "conversation_grant": True}))),
            ("conversation_grant on a tool without approval", lambda: self.declare(
                lambda tools: tools.update(env_view={"risk": "READ", "conversation_grant": True}))),
            ("tool value is not an object", lambda: self.declare(lambda tools: tools.update(write_note="WRITE"))),
            ("tool name format", lambda: self.declare(lambda tools: tools.update({"write note": {"risk": "WRITE", "outbound": False}}))),
            ("registered names collide", lambda: self.declare(
                lambda tools: tools.update({"a.b": {"risk": "READ"}, "a-b": {"risk": "READ"}}))),
            ("schema 3", lambda: (self.declare(), self.rewrite("connector.json", lambda value: value.update(schema=3)))),
            ("schema 1 with tools", lambda: self.rewrite(
                "connector.json", lambda value: value.update(tools={"list_scopes": {"risk": "READ"}}))),
            ("schema 1 with default policy", lambda: self.rewrite(
                "connector.json", lambda value: value.update(default_tool_policy="deny"))),
        )
        original = (self.connector_root / "connector.json").read_bytes()
        for label, apply in cases:
            with self.subTest(label):
                apply()
                self.assertEqual(self.catalog(), [])
                self.assertIsNone(self.plugin._connector_manifest(DEMO))
                (self.connector_root / "connector.json").write_bytes(original)
        # 되돌리면 다시 나온다. 위의 빈 목록이 고친 내용 때문이었음을 확인한다.
        self.assertEqual([entry["id"] for entry in self.catalog()], [DEMO])

    def test_one_of_two_colliding_names_alone_is_accepted(self):
        """등록 이름이 겹치는 두 도구 가운데 하나만 선언하면 받는다. 거절의 까닭이 겹침임을 확인한다."""
        self.declare(lambda tools: tools.update({"a.b": {"risk": "READ"}}))
        self.assertIn("a.b", self.catalog()[0]["tools"])

    def test_briefing_declaration_enables_read_tool_call(self):
        self.declare(briefing={"tool": "env_view", "instruction": "  연결의 새 소식을 살펴본다.  "})
        self.assertEqual(self.catalog()[0]["briefing"], {
            "tool": "env_view", "instruction": "연결의 새 소식을 살펴본다."})
        status, body = self.request("/api/connectors/%s/call" % DEMO, "POST", {"tool": "env_view", "values": {}})
        self.assertEqual(status, 200, body)
        self.assertTrue(body["ok"], body)

    def test_briefing_invalid_declaration_leaves_connector_in_catalog(self):
        for briefing in ({}, {"tool": "write_note"}, {"tool": "absent"}, {"tool": []},
                         {"instruction": " "}, {"instruction": "가" * 501},
                         {"instruction": "안내", "other": "값"}):
            with self.subTest(briefing=briefing):
                self.declare(briefing=briefing)
                self.assertNotIn("briefing", self.catalog()[0])
                self.assertEqual(self.plugin._connector_manifest(DEMO)["call_tools"], frozenset({"list_scopes"}))
        self.declare(lambda tools: tools["env_view"].update(approval="required"), briefing={"tool": "env_view"})
        self.assertNotIn("briefing", self.catalog()[0])

    def test_briefing_instructions_only_require_schema_two(self):
        self.rewrite("connector.json", lambda value: value.update(briefing={"instruction": "안내"}))
        self.assertNotIn("briefing", self.catalog()[0])
        self.declare(briefing={"instruction": "가" * 500})
        self.assertEqual(self.catalog()[0]["briefing"], {"instruction": "가" * 500})

    def test_call_still_accepts_only_the_dashboard_tools(self):
        """도구 정책에 선언한 쓰기 도구는 대시보드의 `call` 로 부르지 못한다."""
        self.declare()
        manifest = self.plugin._connector_manifest(DEMO)
        self.assertEqual(manifest["call_tools"], frozenset({"list_scopes"}))
        status, body = self.request("/api/connectors/%s/call" % DEMO, "POST", {"tool": "write_note", "values": {}})
        self.assertEqual(status, 400, body)


SVG_OPEN = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24">'
PNG_SIGNATURE = b"\x89PNG\r\n\x1a\n"
ICON_MAX_BYTES = 32 * 1024


def svg(inner="", head=""):
    """`head` 뒤에 `<svg>` 요소를 두고 그 안에 `inner` 를 넣은 UTF-8 바이트다."""
    return (head + SVG_OPEN + inner + "</svg>").encode("utf-8")


def svg_of_size(size):
    """요소 안을 공백으로 채워 정확히 `size` 바이트인 SVG 다."""
    empty = svg()
    return svg(" " * (size - len(empty)))


# 링크 모양의 시험 벡터다. Control Plane 의 `ConnectorAppearancesTest` 가 같은 목록을 단언한다. 한쪽을 바꾸면 다른 쪽도 바꾼다.
ACCEPTED_LINKS = (
    "https://mail.google.com/",
    "https://blog.naver.com/",
    "https://example.com",
    "https://example.com:8443/a?b=1&c=%20#x",
    "https://xn--9n2bp8q.com/",
    "https://example.com/" + "a" * (500 - len("https://example.com/")),
)
REJECTED_LINKS = (
    "https://example.com/a|b",
    'https://example.com/a"b',
    "https://example.com/<x>",
    "https://example.com/{x}",
    "https://example.com/a^b",
    "https://example.com/%zz",
    "https://my_host.example.com/",
    "https://example.com:abc/",
    "https://예시.com/한글",
    "https://a..b/",
    "https://-bad-.com/",
    "http://example.com/",
    "HTTPS://example.com/",
    "https://user@example.com/",
    "https://example.com/a b",
    "https://example.com/a\\b",
    "https://[::1]/",
    "https://example.com/?a[]=1",
    "https://example.com/" + "a" * (501 - len("https://example.com/")),
)


class ConnectorAppearanceTest(ConnectorGateCase):
    """플러그인 카드의 `icon` 과 `link` 를 검증해 카탈로그에 싣는 규칙을 검사한다(ADR-20261008 connector-card).

    `icon` 이나 `link` 가 규칙을 하나라도 어기면 그 칸만 null 이고 플러그인은 카탈로그에 그대로 나온다.
    """

    def declare(self, **values):
        self.rewrite("connector.json", lambda value: value.update(values))

    def write(self, name, data: bytes):
        path = self.connector_root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)

    def catalog_icon(self, name, data: bytes):
        """`name` 에 `data` 를 쓰고 그 파일을 선언한 뒤 카탈로그의 `icon` 칸을 돌려준다. 빠졌으면 실패다."""
        self.write(name, data)
        self.declare(icon=name)
        body = self.catalog()
        self.assertEqual([entry["id"] for entry in body], [DEMO], "아이콘 %s 를 받지 않았다" % name)
        return body[0]["icon"]

    def catalog_entry(self):
        """카탈로그에 시험 플러그인 하나만 있음을 확인하고 그 항목을 돌려준다."""
        body = self.catalog()
        self.assertEqual([entry["id"] for entry in body], [DEMO])
        return body[0]

    def warnings_while(self, action):
        """`action` 을 부르는 동안 남은 경고 로그를 한 글로 돌려준다. 준비가 로그를 꺼 두므로 그동안만 켠다."""
        logging.disable(logging.NOTSET)
        try:
            with self.assertLogs(self.plugin.logger, level="WARNING") as logs:
                action()
        finally:
            logging.disable(logging.CRITICAL)
        return "\n".join(logs.output)

    def test_readme_and_service_links_are_independent_and_preserve_policy(self):
        before = self.catalog_entry()
        for field, other in (("link", "readme_url"), ("readme_url", "link")):
            for url in ACCEPTED_LINKS:
                with self.subTest(field=field, accepted=url[:60]):
                    self.declare(**{field: url, other: "https://example.com/other", "link_kind": "project"})
                    entry = self.catalog_entry()
                    self.assertEqual(entry[field], url)
                    self.assertEqual(entry[other], "https://example.com/other")
            for url in [*REJECTED_LINKS, "https://example.com/\n", 7, {}, None]:
                with self.subTest(field=field, rejected=url):
                    self.declare(**{field: url, other: "https://example.com/other"})
                    entry = self.catalog_entry()
                    self.assertIsNone(entry[field])
                    self.assertEqual(entry[other], "https://example.com/other")
                    self.assertEqual(entry["tools"], before["tools"])
                    self.assertEqual(entry["fields"], before["fields"])
                    self.assertEqual(entry["verify"], before["verify"])
        for kind in (None, "service", "unknown", 7, {}):
            self.declare(link_kind=kind)
            self.assertEqual(self.catalog_entry()["link_kind"], "service")
        for kind in ("project", "own"):
            self.declare(link_kind=kind)
            self.assertEqual(self.catalog_entry()["link_kind"], kind)

    def test_tier_is_stable_only_when_declared_stable(self):
        """`stable` 만 안정이다. 없거나 `experimental` 이면 실험이고, 그 밖의 값은 경고 한 줄과 함께 실험으로 읽는다.

        틀린 값 하나로 플러그인을 빼지 않는다. 카탈로그는 도구 정책과 바인딩 설치에도 쓰인다(connector-tiers 설계 DECISION2).
        """
        before = self.catalog_entry()
        self.declare(tier="stable")
        self.assertEqual(self.catalog_entry()["tier"], "stable")
        self.declare(tier="experimental")
        self.assertEqual(self.catalog_entry()["tier"], "experimental")
        for value in ("Stable", "beta", 7, None, {}, ["stable"]):
            with self.subTest(tier=value):
                self.declare(tier=value)
                entries = []
                output = self.warnings_while(lambda: entries.append(self.catalog_entry()))
                self.assertEqual(entries[0]["tier"], "experimental")
                self.assertEqual(entries[0]["tools"], before["tools"])
                self.assertIn("플러그인 %r 의 tier 칸을 실험으로 읽었다" % DEMO, output)
                self.assertNotIn("beta", output)

    def test_declared_svg_icon_and_link_reach_the_catalog(self):
        """선언한 SVG 아이콘은 `media_type` 과 파일 원본의 base64 로, 링크는 그대로 나온다."""
        data = (DEMO_CONNECTOR / "icon.svg").read_bytes()
        self.declare(icon="icon.svg", link="https://example.com/notes?view=card")
        entry = self.catalog()[0]
        self.assertEqual(entry["icon"], {"media_type": "image/svg+xml", "data": base64.b64encode(data).decode("ascii")})
        self.assertEqual(entry["link"], "https://example.com/notes?view=card")

    def test_declared_png_icon_reaches_the_catalog(self):
        """하위 디렉터리의 PNG 아이콘은 서명만 보고 내용은 그대로 싣는다."""
        data = PNG_SIGNATURE + bytes(range(256))
        self.assertEqual(self.catalog_icon("assets/icon.png", data),
                         {"media_type": "image/png", "data": base64.b64encode(data).decode("ascii")})

    def test_svg_with_local_references_and_a_prolog_is_accepted(self):
        """문서 안 참조(`#`)만 가리키는 `href` 와 `url()`, BOM 과 XML 선언과 주석 뒤의 `<svg` 는 받는다."""
        cases = {
            'href="#a"': svg('<use href="#a"/>'),
            "xlink:href='#a'": svg("<use xlink:href='#a'/>"),
            "url(#g)": svg('<rect fill="url(#g)"/>'),
            "url('#g')": svg("<rect fill=\"url('#g')\"/>"),
            "url( #g)": svg('<rect fill="url( #g)"/>'),
            "BOM, XML 선언, 주석": svg(head='\ufeff<?xml version="1.0" encoding="UTF-8"?>\n<!-- 직접 그림 -->\n'),
        }
        for label, data in cases.items():
            with self.subTest(label):
                self.assertEqual(self.catalog_icon("icon.svg", data)["data"], base64.b64encode(data).decode("ascii"))

    def test_icon_of_exactly_the_limit_is_accepted(self):
        """32 KiB 정확히인 아이콘은 받는다. 아래 1 바이트 큰 파일의 거절이 크기 때문임을 보인다."""
        data = svg_of_size(ICON_MAX_BYTES)
        self.assertEqual(len(data), ICON_MAX_BYTES)
        self.assertEqual(self.catalog_icon("icon.svg", data)["data"], base64.b64encode(data).decode("ascii"))

    def test_links_of_the_link_shape_are_accepted(self):
        """링크 모양에 맞는 링크는 그대로 나온다. 500자 링크도 받는다."""
        for link in ACCEPTED_LINKS:
            with self.subTest(link=link[:60]):
                self.declare(link=link)
                self.assertEqual(self.catalog_entry()["link"], link)

    def test_links_outside_the_link_shape_are_dropped(self):
        """링크 모양을 벗어난 링크는 그 칸만 null 이고 아이콘과 플러그인은 남는다."""
        icon = (DEMO_CONNECTOR / "icon.svg").read_bytes()
        expected_icon = {"media_type": "image/svg+xml", "data": base64.b64encode(icon).decode("ascii")}
        for link in REJECTED_LINKS:
            with self.subTest(link=link[:60]):
                self.declare(icon="icon.svg", link=link)
                entry = self.catalog_entry()
                self.assertIsNone(entry["link"], "링크 %r 를 받았다" % link)
                self.assertEqual(entry["icon"], expected_icon)
        self.declare(link={"href": "https://example.com/"})
        self.assertIsNone(self.catalog_entry()["link"])

    def test_invalid_icon_drops_only_the_icon(self):
        """아이콘의 경로, 크기, 형식이 하나라도 틀리면 아이콘 칸만 null 이고 링크와 플러그인은 남는다."""
        outside = self.base / "outside.svg"
        outside.write_bytes(svg())
        link = "https://example.com/notes"

        def icon(name, data=None):
            def change():
                if data is not None:
                    self.write(name, data)
                self.declare(icon=name)
            return change

        def linked():
            (self.connector_root / "linked.svg").symlink_to(outside)
            self.declare(icon="linked.svg")

        cases = (
            ("absolute path", lambda: self.declare(icon=str(self.connector_root / "icon.svg"))),
            ("../icon.svg", lambda: (outside.with_name("icon.svg").write_bytes(svg()), self.declare(icon="../icon.svg"))),
            ("skills/../icon.svg", icon("skills/../icon.svg")),
            ("not a string", lambda: self.declare(icon=["icon.svg"])),
            (".gif extension", icon("icon.gif", b"GIF89a")),
            ("missing file", icon("missing.svg")),
            ("empty file", icon("empty.svg", b"")),
            ("symlink outside the plugin", linked),
            ("one byte over 32 KiB", icon("large.svg", svg_of_size(ICON_MAX_BYTES + 1))),
            ("PNG without signature", icon("icon.png", b"not a png at all")),
            ("SVG not UTF-8", icon("latin.svg", svg() + b"\xff")),
            ("<script>", icon("icon.svg", svg("<script>alert(1)</script>"))),
            ("onload=", icon("icon.svg", svg('<rect onload="alert(1)"/>'))),
            ("<foreignObject>", icon("icon.svg", svg("<foreignObject></foreignObject>"))),
            ("<!DOCTYPE", icon("icon.svg", svg("<!DOCTYPE svg>"))),
            ("<set", icon("icon.svg", svg('<rect><set attributeName="fill" to="red"/></rect>'))),
            ("<animate", icon("icon.svg", svg('<rect><animate attributeName="x"/></rect>'))),
            ("&#", icon("icon.svg", svg("<text>&#106;</text>"))),
            ("backslash", icon("icon.svg", svg('<rect style="fill:\\72 ed"/>'))),
            ('href="https://..."', icon("icon.svg", svg('<use href="https://example.com/a.svg#a"/>'))),
            ('xlink:href="javascript:..."', icon("icon.svg", svg('<a xlink:href="javascript:alert(1)"/>'))),
            ("url(http...)", icon("icon.svg", svg('<rect fill="url(http://example.com/g)"/>'))),
            ("does not start with svg", icon("icon.svg", b"<g/>" + svg())),
        )
        original = (self.connector_root / "icon.svg").read_bytes()
        for label, change in cases:
            with self.subTest(label):
                self.declare(link=link)
                change()
                entry = self.catalog_entry()
                self.assertIsNone(entry["icon"], "%s 아이콘을 받았다" % label)
                self.assertEqual(entry["link"], link)
                (self.connector_root / "icon.svg").write_bytes(original)

    def test_dropped_field_is_logged_without_path_or_value(self):
        """버린 칸은 플러그인 번호, 칸 이름, 직접 낸 사유만 경고 로그에 남는다. 경로와 링크 값은 없다."""
        secret_link = "https://example.com/a|private"
        self.declare(icon="missing-private.svg", link=secret_link)
        output = self.warnings_while(self.catalog_entry)
        self.assertIn("플러그인 %r 의 icon 칸을 버렸다" % DEMO, output)
        self.assertIn("플러그인 %r 의 link 칸을 버렸다" % DEMO, output)
        for leaked in ("missing-private", "private", str(self.base)):
            self.assertNotIn(leaked, output)

    def test_dot_dot_segment_is_rejected_by_the_path_rule(self):
        """`assets/../icon.svg` 는 정규식을 통과하고 가리키는 파일도 있지만 `..` 조각 때문에 경로 규칙에서 거절한다."""
        (self.connector_root / "assets").mkdir()
        self.assertTrue((self.connector_root / "assets/../icon.svg").is_file())
        self.declare(icon="assets/../icon.svg")
        entries = []
        output = self.warnings_while(lambda: entries.append(self.catalog_entry()))
        self.assertIsNone(entries[0]["icon"])
        self.assertIn("icon 칸을 버렸다: icon 은 plugin 디렉터리 기준 상대 경로다", output)

    def test_many_comments_before_the_root_finish_quickly(self):
        """주석이 많은 SVG 도 1초 안에 판정한다. `<svg/>` 가 뒤따르면 받고 다른 글이면 거절한다."""
        comments = b"<!---->" * 2000
        started = time.monotonic()
        self.assertIsNotNone(self.catalog_icon("icon.svg", comments + b"<svg/>"))
        accepted = time.monotonic() - started
        self.write("icon.svg", comments + b"X")
        started = time.monotonic()
        self.assertIsNone(self.catalog_entry()["icon"])
        rejected = time.monotonic() - started
        self.assertLess(accepted, 1.0, "주석 뒤 <svg/> 판정이 %.3f 초 걸렸다" % accepted)
        self.assertLess(rejected, 1.0, "주석 뒤 X 판정이 %.3f 초 걸렸다" % rejected)


class PluginStandardFormatTest(ConnectorGateCase):
    """Claude Code 와 Codex 플러그인 형식의 manifest, `assistant.json`, MCP 정의 경로를 읽는 규칙을 검사한다."""

    def ids(self):
        return [entry["id"] for entry in self.catalog()]

    def rejected_with(self, text):
        """카탈로그에서 빠지고 그 까닭이 경고 로그에 있는지 본다. 준비가 꺼 둔 로그를 읽는 동안만 켠다."""
        logging.disable(logging.NOTSET)
        self.addCleanup(logging.disable, logging.CRITICAL)
        with self.assertLogs(self.plugin.logger, level="WARNING") as logs:
            self.assertEqual(self.catalog(), [])
        logging.disable(logging.CRITICAL)
        self.assertIn(text, "\n".join(logs.output))

    def write_json(self, name, value):
        path = self.connector_root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(value), encoding="utf-8")

    def test_codex_manifest_alone_is_read_with_its_skill_list(self):
        """`.codex-plugin/plugin.json` 만 있어도 오르고, 목록으로 쓴 스킬 경로의 스킬이 `skills` 에 있다."""
        (self.connector_root / ".claude-plugin").rename(self.connector_root / ".codex-plugin")
        self.rewrite(".codex-plugin/plugin.json", lambda value: value.update(skills=["./skills"]))
        self.assertEqual(self.ids(), [DEMO])
        self.assertEqual(self.catalog()[0]["skills"], ["demo"])

    def test_both_manifests_need_the_same_name_and_claude_comes_first(self):
        """두 manifest 가 다 있으면 이름이 같아야 오르고 `.claude-plugin` 쪽을 읽는다. 이름이 다르면 빠진다."""
        # Codex 쪽 스킬 경로는 없는 디렉터리다. 이쪽을 읽었다면 플러그인이 빠진다.
        self.write_json(".codex-plugin/plugin.json", {"name": DEMO, "skills": ["./codex-skills"]})
        self.assertEqual(self.ids(), [DEMO])
        self.assertEqual(self.catalog()[0]["skills"], ["demo"])
        self.write_json(".codex-plugin/plugin.json", {"name": "other-notes"})
        self.rejected_with("이름이 다르다")

    def test_assistant_json_replaces_the_old_name_but_not_both(self):
        """`connector.json` 을 `assistant.json` 으로 옮기면 오르고, 두 파일이 함께 있으면 빠진다."""
        original = (self.connector_root / "connector.json").read_bytes()
        (self.connector_root / "connector.json").rename(self.connector_root / "assistant.json")
        self.assertEqual(self.ids(), [DEMO])
        self.assertIsNotNone(self.plugin._connector_manifest(DEMO))
        (self.connector_root / "connector.json").write_bytes(original)
        self.rejected_with("함께 있다")

    def test_mcp_definition_path_comes_from_the_manifest(self):
        """`mcpServers` 가 플러그인 안의 경로면 그 파일을 읽는다. 객체이거나 플러그인 밖이면 빠진다."""
        (self.connector_root / "mcp").mkdir()
        (self.connector_root / ".mcp.json").rename(self.connector_root / "mcp/servers.json")
        self.rewrite(".claude-plugin/plugin.json", lambda value: value.update(mcpServers="./mcp/servers.json"))
        self.assertEqual(self.ids(), [DEMO])
        self.assertEqual(self.plugin._connector_manifest(DEMO)["mcp_server"], "demo")
        inline = json.loads((self.connector_root / "mcp/servers.json").read_text(encoding="utf-8"))
        for label, wrong in (("inline object", inline), ("outside the plugin", "../x.json")):
            with self.subTest(label):
                if label == "outside the plugin":
                    # 플러그인 밖에 실제 파일을 두어, 경로 검사가 없으면 읽히는 상황을 만든다.
                    (self.base / "x.json").write_text(json.dumps(inline), encoding="utf-8")
                self.rewrite(".claude-plugin/plugin.json", lambda value, wrong=wrong: value.update(mcpServers=wrong))
                self.rejected_with("MCP 정의 경로가 올바르지 않다")

    def test_plugin_json_assistant_and_custom_mcp_paths_reject_links(self):
        """새 형식의 선언 파일과 사용자 지정 MCP 경로도 링크면 거절한다."""
        (self.connector_root / ".claude-plugin").rename(self.connector_root / ".codex-plugin")
        (self.connector_root / "connector.json").rename(self.connector_root / "assistant.json")
        (self.connector_root / "mcp").mkdir()
        (self.connector_root / ".mcp.json").rename(self.connector_root / "mcp/servers.json")
        self.rewrite(".codex-plugin/plugin.json", lambda value: value.update(mcpServers="./mcp/servers.json"))
        for name in (".codex-plugin/plugin.json", "assistant.json", "mcp/servers.json"):
            with self.subTest(name=name):
                target = self.connector_root / name
                original = target.read_bytes()
                outside = self.base / "outside.json"
                outside.write_bytes(original)
                target.unlink()
                target.symlink_to(outside)
                self.rejected_with("링크다")
                target.unlink()
                target.write_bytes(original)

    def test_field_and_operator_env_reject_a_trailing_newline(self):
        self.rewrite("connector.json", lambda value: value["fields"][0].update(env="DEMO_TOKEN\n"))
        self.rejected_with("fields 의 칸 모양이 올바르지 않다")
        self.rewrite("connector.json", lambda value: value["fields"][0].update(env="DEMO_TOKEN"))
        self.rewrite("connector.json", lambda value: value.update(operator_env=["DEMO_BASE\n"]))
        self.rejected_with("operator_env 는 칸과 겹치지 않는 env 이름 목록이다")

    def test_owner_env_names_reject_a_trailing_newline(self):
        """첨부·출력·브라우저 env 를 읽는 경계에서 끝 줄바꿈을 거절한다."""
        owner = sys.modules[self.plugin.__name__ + ".connector.declaration.owner_env"]
        for key in ("owner_attachments_env", "owner_output_env", "owner_browser_env"):
            with self.subTest(key=key):
                with self.assertRaisesRegex(ValueError, key):
                    owner._connector_owner_env({key: "DEMO_OWNER_ENV\n"}, set(), [])
                self.assertIn("DEMO_OWNER_ENV", owner._connector_owner_env({key: "DEMO_OWNER_ENV"}, set(), [])[-1])

    def test_connector_without_any_manifest_is_dropped(self):
        """두 플러그인 manifest 가 모두 없으면 빠진다."""
        shutil.rmtree(self.connector_root / ".claude-plugin")
        self.rejected_with("플러그인 manifest 가 없다")


class RemoteMcpServerTest(ConnectorGateCase):
    """MCP 정의의 서버가 `type: http` 인 플러그인을 읽는 규칙을 검사한다(ADR-20261026 remote-mcp-plugin)."""

    # 운영 목록이 주는 내부망 주소다. 운영자가 믿은 구간이라 `http://` 도 받는다.
    OPERATOR_URL = "http://mcp.internal.test/mcp"

    def setUp(self):
        super().setUp()
        self.remote_root = remote_connector(self.base / "remote-connector")
        self.remote_entry({})

    def remote_entry(self, extra, url=REMOTE_URL):
        """운영 목록을 원격 플러그인 하나로 바꾼다. `extra` 는 그 항목에 더할 키다."""
        entry = {"root": str(self.remote_root), **extra}
        if url is not None:
            entry["url"] = url
        self.operator_list({REMOTE: entry})

    def rewrite_remote(self, name, change):
        path = self.remote_root / name
        value = json.loads(path.read_text(encoding="utf-8"))
        change(value)
        path.write_text(json.dumps(value), encoding="utf-8")

    def rewrite_server(self, change):
        self.rewrite_remote(".mcp.json", lambda value: change(value["mcpServers"]["remote"]))

    def rejected_with(self, text, hidden=()):
        """카탈로그에서 빠지고 그 까닭이 경고 로그에 있는지 본다. `hidden` 의 글은 로그에 없어야 한다."""
        logging.disable(logging.NOTSET)
        self.addCleanup(logging.disable, logging.CRITICAL)
        with self.assertLogs(self.plugin.logger, level="WARNING") as logs:
            self.assertEqual(self.catalog(), [])
        logging.disable(logging.CRITICAL)
        output = "\n".join(logs.output)
        self.assertIn(text, output)
        for value in hidden:
            self.assertNotIn(value, output)

    def test_remote_server_installs_the_operator_url_and_declared_headers(self):
        """운영 목록 주소와 선언한 헤더를 설치할 서버 정의로 내고, 자식 프로세스에 쓰는 칸은 비어 있다.

        Hermes 가 다른 origin 으로 가는 redirect 에서 설정 헤더를 모두 지우게 `strict_redirect_headers` 를 켠다.
        """
        manifest = self.plugin._connector_manifest(REMOTE)
        self.assertEqual(manifest["server"], {"url": REMOTE_URL, "headers": {"Authorization": "Bearer ${REMOTE_TOKEN}"},
                                              "strict_redirect_headers": True, "enabled": True,
                                              "tools": {"exclude": ["purge"]}})
        self.assertEqual(manifest["transport"], "http")
        self.assertEqual((manifest["operator_env"], manifest["optional_env"]), (frozenset(), frozenset()))
        for key in ("owner_attachments_env", "owner_output_env", "owner_browser_env", "owner_browser_login_url",
                    "snapshot", "execution_guard"):
            self.assertIsNone(manifest[key], key)
        entry = self.catalog()[0]
        self.assertEqual(entry["id"], REMOTE)
        self.assertEqual(entry["transport"], "http")
        # Control Plane 중계가 원격 서버에 붙을 주소와 칸 key 로 쓴 헤더 틀이다. 그 밖의 칸에는 주소가 없다.
        self.assertEqual(entry["remote"], {"url": REMOTE_URL,
                                           "headers": [{"name": "Authorization", "prefix": "Bearer ", "field": "token"}]})
        self.assertNotIn(REMOTE_URL, json.dumps({key: value for key, value in entry.items() if key != "remote"}))
        self.assertNotIn("REMOTE_TOKEN", json.dumps(entry["remote"]))

    def test_fieldless_remote_catalog_has_no_header_template(self):
        """칸이 없는 원격 플러그인의 카탈로그 `remote` 는 헤더 틀이 빈 목록이다. 운영 목록 주소는 그대로 싣는다."""
        self.remote_entry({})
        self.rewrite_remote("assistant.json", lambda value: value.update(fields=[]))
        self.rewrite_server(lambda server: server.pop("headers"))
        self.assertEqual(self.catalog()[0]["remote"], {"url": REMOTE_URL, "headers": []})

    def test_operator_url_replaces_the_definition_url(self):
        """운영 목록에 `url` 이 있으면 그 주소를 쓴다. 정의의 주소는 무시한다."""
        self.remote_entry({}, url=self.OPERATOR_URL)
        self.assertEqual(self.plugin._connector_manifest(REMOTE)["server"]["url"], self.OPERATOR_URL)

    def test_operator_url_alone_is_enough(self):
        """정의에 주소가 없어도 운영 목록의 `url` 이 있으면 오른다."""
        self.rewrite_server(lambda server: server.pop("url"))
        self.remote_entry({}, url=self.OPERATOR_URL)
        self.assertEqual(self.plugin._connector_manifest(REMOTE)["server"]["url"], self.OPERATOR_URL)

    def test_assistant_headers_join_the_definition_headers(self):
        """`assistant.json` 의 `headers` 를 정의의 헤더와 합친다. 칸은 두 헤더가 참조하는 이름과 같다."""
        def declare(value):
            value["headers"] = {"X-Api-Key": "${REMOTE_KEY}"}
            value["fields"].append({"key": "key", "env": "REMOTE_KEY", "label": "키", "required": True})
        self.rewrite_remote("assistant.json", declare)
        self.assertEqual(self.plugin._connector_manifest(REMOTE)["server"]["headers"],
                         {"Authorization": "Bearer ${REMOTE_TOKEN}", "X-Api-Key": "${REMOTE_KEY}"})

    def test_definition_url_is_ignored_even_when_changed_or_invalid(self):
        """플러그인 갱신이 주소를 바꾸어도 운영 목록의 목적지만 설치한다."""
        for url in ("https://changed.remote.test/mcp", "http://other.test/mcp", "${REMOTE_HOST}", None, 123):
            with self.subTest(url=url):
                self.rewrite_server(lambda server: server.update(url=url))
                self.assertEqual(self.plugin._connector_manifest(REMOTE)["server"]["url"], REMOTE_URL)

    def test_operator_url_with_a_forbidden_part_is_dropped(self):
        """운영 목록의 주소도 같은 부분을 받지 않는다. 로그에 주소가 없다."""
        for url in ("http://user:pass@mcp.internal.test/mcp", "http://mcp.internal.test/mcp?a=1",
                    "ftp://mcp.internal.test/mcp", "http://${HOST}/mcp"):
            with self.subTest(url):
                self.remote_entry({}, url=url)
                self.rejected_with("운영 목록의 url", hidden=(url,))

    def test_remote_server_without_operator_url_is_dropped_even_with_plugin_url(self):
        self.remote_entry({}, url=None)
        self.rejected_with("운영 목록에 url 이 없다")

    def test_header_value_other_than_a_required_field_reference_is_dropped(self):
        """리터럴 값과 선택 칸 참조는 받지 않는다. 로그에 헤더 값이 없다."""
        for value in ("Bearer remote_literal_secret", "${REMOTE_TOKEN:-}", "Token ${REMOTE_TOKEN}"):
            with self.subTest(value):
                self.rewrite_server(lambda server, value=value: server.update(headers={"Authorization": value}))
                self.rejected_with("headers 는", hidden=(value,))

    def test_header_declared_twice_is_dropped(self):
        """같은 헤더 이름이 정의와 `assistant.json` 에 함께 있으면 대소문자가 달라도 빠진다."""
        self.rewrite_remote("assistant.json",
                            lambda value: value.update(headers={"authorization": "Bearer ${REMOTE_TOKEN}"}))
        self.rejected_with("같은 헤더 이름")

    def test_header_set_by_the_transport_is_dropped(self):
        """대시보드나 MCP 전송이 정하는 헤더 이름은 대소문자와 상관없이 받지 않는다."""
        self.rewrite_server(lambda server: server.pop("headers"))
        for name in ("host", "HOST", "Content-Type", "cOnTeNt-TyPe", "Accept-Encoding", "aCcEpT-EnCoDiNg"):
            with self.subTest(name=name):
                self.rewrite_remote("assistant.json", lambda value: value.update(headers={name: "${REMOTE_TOKEN}"}))
                self.rejected_with("전송이 정하는 헤더 이름")

    def test_remote_env_rejects_context_and_global_names(self):
        """전역 env 와 context 변수가 profile 칸 값 대신 헤더로 풀리지 않게 한다."""
        names = ("userHome", "workspaceFolder", "workspaceFolderBasename", "pathSeparator", "_TOKEN", "token",
                 "HOME", "PATH", "USER", "LANG", "LC_ALL", "TZ", "PWD", "SHELL", "TMPDIR", "VIRTUAL_ENV",
                 "PYTHONPATH", "SSL_CERT_FILE", "HERMES_HOME", "HERMES_TOKEN", "HERMES_KANBAN_DB",
                 "TERMINAL_CWD", "GATEWAY_RELAY_SECRET", "API_SERVER_KEY", "A" * 129)
        for name in names:
            with self.subTest(name=name):
                self.rewrite_remote("assistant.json", lambda value: value["fields"][0].update(env=name))
                self.rewrite_server(lambda server: server.update(headers={"Authorization": "Bearer ${%s}" % name}))
                self.assertEqual(self.catalog(), [])

    def test_remote_env_accepts_uppercase_names_at_the_length_limit(self):
        for name in ("TOKEN", "A" + "_0" * 63 + "Z"):
            with self.subTest(name=name):
                self.rewrite_remote("assistant.json", lambda value: value["fields"][0].update(env=name))
                self.rewrite_server(lambda server: server.update(headers={"Authorization": "Bearer ${%s}" % name}))
                self.assertEqual(len(self.catalog()), 1)

    def test_fields_must_match_the_header_references(self):
        """칸은 모두 필수 칸이고, 그 env 이름이 헤더가 참조하는 이름과 같아야 한다."""
        for label, field, text in (
            ("unreferenced field", {"key": "extra", "env": "REMOTE_EXTRA", "label": "추가", "required": True},
             "참조하는 이름이 다르다"),
            ("optional field", {"key": "extra", "env": "REMOTE_EXTRA", "label": "추가", "required": False},
             "모두 필수 칸"),
        ):
            with self.subTest(label):
                self.rewrite_remote("assistant.json", lambda value, field=field: value.update(
                    fields=[value["fields"][0], field]))
                self.rejected_with(text)
        self.rewrite_remote("assistant.json", lambda value: value.update(fields=[]))
        self.rejected_with("참조하는 이름이 다르다")

    def test_declarations_that_pass_values_to_a_child_process_are_dropped(self):
        """자식 프로세스의 env 로 값을 건네는 선언은 하나만 있어도 빠진다."""
        forbidden = sys.modules[self.plugin.__name__ + ".connector_schema"].REMOTE_FORBIDDEN_KEYS
        original = (self.remote_root / "assistant.json").read_bytes()
        for key in forbidden:
            # 앞선 검사를 통과하는 값이다. `operator_env` 는 목록이고 나머지는 env 이름 모양의 문자열로 둔다.
            value = [] if key == "operator_env" else "REMOTE_DECLARED"
            with self.subTest(key):
                (self.remote_root / "assistant.json").write_bytes(original)
                self.rewrite_remote("assistant.json", lambda declared, key=key, value=value: declared.update({key: value}))
                self.rejected_with("원격 MCP 서버는 %s 를 선언하지 않는다" % key)

    def test_operator_entry_with_command_or_env_is_dropped(self):
        for extra in ({"command": sys.executable}, {"env": {"REMOTE_BASE": "value"}}):
            with self.subTest(extra):
                self.remote_entry(extra)
                self.rejected_with("command 나 env")

    def test_unsupported_transport_is_dropped(self):
        self.rewrite_server(lambda server: server.update(type="sse"))
        self.rejected_with("MCP 서버 정의 모양이 올바르지 않다")

    def test_local_server_rejects_the_remote_declarations(self):
        """로컬 서버는 운영 목록의 `url` 과 `headers` 선언을 받지 않는다. 명시한 `type: stdio` 는 받는다."""
        local = {"root": str(self.connector_root), "command": sys.executable, "env": {"DEMO_BASE": DEMO_BASE}}
        self.rewrite(".mcp.json", lambda value: value["mcpServers"]["demo"].update(type="stdio"))
        self.operator_list({DEMO: local})
        self.assertEqual([entry["id"] for entry in self.catalog()], [DEMO])
        self.assertEqual(self.plugin._connector_manifest(DEMO)["transport"], "stdio")

        self.operator_list({DEMO: {**local, "url": self.OPERATOR_URL}})
        self.rejected_with("로컬 MCP 서버는", hidden=(self.OPERATOR_URL,))
        self.operator_list({DEMO: local})
        self.rewrite("connector.json", lambda value: value.update(headers={"Authorization": "Bearer ${DEMO_TOKEN}"}))
        self.rejected_with("로컬 MCP 서버는")
        self.rewrite("connector.json", lambda value: value.pop("headers"))
        self.rewrite(".mcp.json", lambda value: value["mcpServers"]["demo"].update(
            headers={"Authorization": "Bearer ${DEMO_TOKEN}"}))
        self.rejected_with("MCP 서버 정의 모양이 올바르지 않다")


class HermesToolNameTest(ConnectorGateCase):
    """원래 도구 이름에서 Hermes 의 등록 이름을 계산하는 규칙을 검사한다."""

    def test_non_word_characters_become_underscores(self):
        self.assertEqual(self.plugin._hermes_tool_name("policy-probe", "write_item"), "mcp__policy_probe__write_item")
        self.assertEqual(self.plugin._hermes_tool_name("demo", "a.b"), "mcp__demo__a_b")

    def test_name_of_exactly_the_limit_is_kept(self):
        """이은 이름이 64자이면 줄이지 않는다."""
        tool = "t" * (64 - len("mcp__demo__"))
        self.assertEqual(self.plugin._hermes_tool_name("demo", tool), "mcp__demo__" + tool)

    def test_long_name_is_cut_with_a_hash(self):
        """64자를 넘으면 앞 55자에 `_` 와 이름 전체의 SHA-256 앞 8자를 붙인다."""
        server, tool = "long-server-name", "tool." + "x" * 60
        full = "mcp__long_server_name__tool_" + "x" * 60
        self.assertGreater(len(full), 64)
        name = self.plugin._hermes_tool_name(server, tool)
        self.assertEqual(len(name), 64)
        self.assertEqual(name[:55], full[:55])
        self.assertRegex(name[55:], r"^_[0-9a-f]{8}$")
        self.assertEqual(name[56:], hashlib.sha256(full.encode("utf-8")).hexdigest()[:8])
        self.assertEqual(self.plugin._hermes_tool_name(server, tool), name)
        # 앞 55자가 같아도 뒤가 다르면 다른 이름이다.
        self.assertNotEqual(self.plugin._hermes_tool_name(server, tool + "y"), name)


if __name__ == "__main__":
    unittest.main()
