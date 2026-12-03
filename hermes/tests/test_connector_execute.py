"""dashboard-profile-api 가 Control Plane 이 승인한 호출을 그 profile 의 값으로 한 번 실행하는 규칙을 검사한다(ADR-050).

시험 플러그인의 MCP 서버를 실제 자식 프로세스로 띄운다. 검사가 끝날 때마다 남은 자식이 없는지 본다.
"""

import asyncio
import json
import os
import pathlib
import subprocess
import sys
import time
import types
import unittest
from unittest import mock
from plugin_loading import patch_plugin


import launcher_support
import test_connector_call as call_base
import test_connector_manifest as base

REPO = pathlib.Path(__file__).resolve().parents[2]

EXECUTE = "/api/connectors/%s/execute" % base.DEMO
PROFILE = "alice"
WRITE_NOTE = "mcp__demo__write_note"
UNAVAILABLE = (200, {"ok": False, "error": "unavailable"})
# 그 profile 의 `.env` 에 함께 있는 다른 값이다. 이 플러그인의 칸이 아니므로 자식에게 가면 안 된다.
PROFILE_ONLY = {"API_SERVER_KEY": "profile-api-key", "OTHER_CONNECTOR_TOKEN": "profile-other"}


class ConnectorExecuteTest(base.ConnectorGateCase):
    @classmethod
    def setUpClass(cls):
        super().setUpClass()
        # 기반은 profile 을 다루지 않는다. profile 디렉터리를 찾는 Hermes 모듈만 대역으로 더한다.
        profiles = types.ModuleType("hermes_cli.profiles")
        profiles.get_profile_dir = lambda name: cls.profile_root / name
        profiles.profile_exists = lambda name: (cls.profile_root / name).is_dir()
        previous = sys.modules.get("hermes_cli.profiles")

        def restore():
            if previous is None:
                sys.modules.pop("hermes_cli.profiles", None)
            else:
                sys.modules["hermes_cli.profiles"] = previous

        cls.addClassCleanup(restore)
        sys.modules["hermes_cli.profiles"] = profiles

    def setUp(self):
        super().setUp()
        type(self).profile_root = self.base / "profiles"
        self.profile_root.mkdir()
        self.install(PROFILE)
        self.addCleanup(self.assert_no_child_left)

    def install(self, name, token=call_base.OK_TOKEN, managed=True, installed=True, host=False, bind=True):
        """플러그인을 설치한 profile 의 파일을 만든다. 표식과 소유 기록은 빼고 만들 수 있다.

        `host` 는 운영자가 사람이 만든 profile 에 두는 플러그인 표식이고, `bind` 는 소유 기록을 바인딩 항목으로 둔다.
        """
        profile = self.profile_root / name
        profile.mkdir()
        lines = ["%s=%s" % item for item in {"DEMO_TOKEN": token, **PROFILE_ONLY}.items()]
        (profile / ".env").write_text("\n".join(lines) + "\n", encoding="utf-8")
        if managed:
            (profile / self.plugin.MANAGED_MARKER).write_text("", encoding="utf-8")
        if host:
            (profile / self.plugin.CONNECTOR_HOST_MARKER).write_text("", encoding="utf-8")
        if installed:
            manifest = self.plugin._connector_manifest(base.DEMO)
            entry = {"server": self.plugin._connector_server(manifest), "allowlist_added": True,
                     "mcp_server": manifest["mcp_server"]}
            if bind:
                entry.update(mode="bind", vault="c1", skills=["demo"])
            (profile / self.plugin.CONNECTOR_STATE).write_text(json.dumps({base.DEMO: entry}), encoding="utf-8")

    def test_binding_on_a_profile_with_only_the_connector_marker_runs(self):
        """플러그인 표식만 있는 profile 에서는 바인딩만 실행하고, 구형 기록과 표식 없는 profile 은 거절한다."""
        self.install("human", managed=False, host=True, bind=True)
        self.install("human-old", managed=False, host=True, bind=False)
        self.install("plain", managed=False, bind=True)
        status, body = self.execute(args={"text": "안녕"}, profile="human")
        self.assertEqual(status, 200, body)
        self.assertEqual(body, {"ok": True, "result": {"written": True, "text": "안녕", "token": "demo"}})
        with patch_plugin(self.plugin, "_run_connector_execute") as runner:
            self.assertEqual(self.execute(profile="human-old"), UNAVAILABLE)
            self.assertEqual(self.execute(profile="plain")[0], 401)
            runner.assert_not_called()
        # 관리 표식이 있는 profile 은 바인딩 항목도 실행한다.
        self.install("managed-bind", bind=True)
        self.assertEqual(self.execute(args={"text": "a"}, profile="managed-bind")[0], 200)

    def children(self):
        """시험 플러그인 사본의 서버를 돌리고 있는 프로세스 번호다."""
        found = subprocess.run(["pgrep", "-f", str(self.connector_root / "server.py")],
                               capture_output=True, text=True)
        return found.stdout.split()

    def assert_no_child_left(self):
        self.assertEqual(self.children(), [], "실행이 끝났는데 자식 프로세스가 남았다")

    async def send(self, path, method, body=None, token="valid"):
        """미들웨어를 한 번 거친다. 기반과 달리 query 를 읽을 수 있게 빈 query 를 준다."""
        request = types.SimpleNamespace(
            url=types.SimpleNamespace(path=path), method=method, token=token,
            state=types.SimpleNamespace(), query_params=types.SimpleNamespace(getlist=lambda key: []),
        )

        async def read_json():
            return body

        request.json = read_json

        async def call_next(current):
            return types.SimpleNamespace(status_code=401, body=b"null")

        response = await self.gate(request, call_next)
        return response.status_code, json.loads(response.body)

    def execute(self, hermes_tool=WRITE_NOTE, args=None, profile=PROFILE, **request):
        body = {"profile": profile, "hermes_tool": hermes_tool, "args": {} if args is None else args}
        return self.request(EXECUTE, "POST", body, **request)

    def declare_schema_two(self):
        """시험 플러그인을 `schema: 2` 로 바꾼다. `env_view` 는 선언하지 않는다."""
        self.rewrite("connector.json", lambda value: value.update(
            schema=2, tools={"list_scopes": {"risk": "READ"}, "write_note": {"risk": "WRITE", "outbound": False}}))

    def test_write_tool_runs_with_the_given_arguments(self):
        """설치한 profile 에서 쓰기 도구를 받은 인자로 부르고 결과를 그대로 돌려준다."""
        status, body = self.execute(args={"text": "안녕"})
        self.assertEqual(status, 200, body)
        # 토큰은 그 profile 의 `.env` 에서 왔다. 시험 도구는 앞 4자만 돌려준다.
        self.assertEqual(body, {"ok": True, "result": {"written": True, "text": "안녕", "token": "demo"}})
        self.assert_no_child_left()

    def test_launcher_binding_runs_with_the_vault_values_not_the_profile_env(self):
        """실행기 정의의 바인딩은 `.env` 가 아니라 소유 기록의 보관 파일 값으로 실행한다(REQ6). 풀지 못하면 자식을 띄우지 않는다."""
        launcher_support.use_vault_root(self, self.base / "hermes")
        profile = self.profile_root / PROFILE
        launcher_support.launcher_entry(self, profile, base.DEMO, {"token": call_base.OK_TOKEN})
        (profile / ".env").write_text("".join("%s=%s\n" % item for item in PROFILE_ONLY.items()), encoding="utf-8")
        status, body = self.execute(args={"text": "안녕"})
        self.assertEqual(status, 200, body)
        self.assertEqual(body, {"ok": True, "result": {"written": True, "text": "안녕", "token": "demo"}})
        (self.base / "hermes/connector-vault/c1.json").write_text("{}", encoding="utf-8")
        with call_base.collected_logs() as logs, patch_plugin(self.plugin, "_run_connector_execute") as runner:
            self.assertEqual(self.execute(), UNAVAILABLE)
            runner.assert_not_called()
        self.assertFalse([line for line in logs if call_base.OK_TOKEN in line or str(self.base) in line])

    def test_child_receives_only_the_connector_fields_of_that_profile(self):
        """자식이 받는 env 는 그 profile 의 칸 값, 운영자 env, MCP SDK 의 기본 env 뿐이다."""
        with mock.patch.dict(os.environ, call_base.PARENT_ONLY):
            inherited = call_base.SDK_DEFAULT_ENV & set(os.environ)
            status, body = self.execute("mcp__demo__env_view")
        self.assertEqual(status, 200, body)
        self.assertTrue(body["ok"], body)
        # 비운 선택 칸(DEMO_SCOPE)은 빈 값으로 간다. profile 의 다른 값과 대시보드의 값은 가지 않는다.
        names = set(body["result"]["names"]) - call_base.INTERPRETER_ENV
        self.assertEqual(names, {"DEMO_TOKEN", "DEMO_SCOPE", "DEMO_BASE", "PATH"} | inherited)
        self.assertEqual(body["result"]["path"], os.path.dirname(sys.executable))

    def declare_owner_attachments(self):
        """시험 플러그인이 주인의 첨부 디렉터리를 `DEMO_ATTACHMENT_DIR` 로 받게 하고 실행 공간 정책을 준다(ADR-20261007 connector-owner-attachments)."""
        self.rewrite("connector.json", lambda value: value.update(owner_attachments_env="DEMO_ATTACHMENT_DIR"))
        self.rewrite(".mcp.json", lambda value: value["mcpServers"]["demo"]["env"].update(
            DEMO_ATTACHMENT_DIR="${DEMO_ATTACHMENT_DIR}"))
        self.agent_root = str(self.base / "agent-attachments")
        policy = {"image": "sandbox-image:test", "workspace_root": str(self.base / "workspace"),
                  "attachment_root": str(self.base / "attachments"), "attachment_agent_root": self.agent_root,
                  "profiles": {}}
        patch = mock.patch.dict(os.environ, {self.plugin.SANDBOX_ENV: json.dumps(policy)})
        patch.start()
        self.addCleanup(patch.stop)

    def install_owner_attachments(self, name, value, config_value=None):
        """설치한 서버 정의(`config.yaml` 과 소유 기록)에 주인의 첨부 디렉터리 값을 둔다.

        `config_value` 를 주면 `config.yaml` 에만 그 값을 둔다. 실행 경로는 `config.yaml` 의 값을 읽는다.
        """
        import yaml
        profile = self.profile_root / name
        state = json.loads((profile / self.plugin.CONNECTOR_STATE).read_text(encoding="utf-8"))
        state[base.DEMO]["server"]["env"]["DEMO_ATTACHMENT_DIR"] = value
        (profile / self.plugin.CONNECTOR_STATE).write_text(json.dumps(state), encoding="utf-8")
        server = state[base.DEMO]["server"]
        if config_value is not None:
            server = {**server, "env": {**server["env"], "DEMO_ATTACHMENT_DIR": config_value}}
        (profile / "config.yaml").write_text(yaml.safe_dump({"mcp_servers": {"demo": server}}), encoding="utf-8")

    def test_child_receives_an_empty_owner_output_directory(self):
        """출력 디렉터리를 선언한 플러그인의 승인 실행은 설치한 값이 있어도 빈 값을 받는다. 승인한 쓰기는 파일을 내지 않는다."""
        self.rewrite("connector.json", lambda value: value.update(owner_output_env="DEMO_OUTPUT_DIR"))
        self.rewrite(".mcp.json", lambda value: value["mcpServers"]["demo"]["env"].update(
            DEMO_OUTPUT_DIR="${DEMO_OUTPUT_DIR}"))
        import yaml
        profile = self.profile_root / PROFILE
        installed = "/output/users/" + "a" * 64 + "/alice/demo"
        state = json.loads((profile / self.plugin.CONNECTOR_STATE).read_text(encoding="utf-8"))
        state[base.DEMO]["server"]["env"]["DEMO_OUTPUT_DIR"] = installed
        (profile / self.plugin.CONNECTOR_STATE).write_text(json.dumps(state), encoding="utf-8")
        (profile / "config.yaml").write_text(yaml.safe_dump({"mcp_servers": {"demo": state[base.DEMO]["server"]}}),
                                             encoding="utf-8")
        with mock.patch.dict(os.environ, {"DEMO_OUTPUT_DIR": installed}):
            status, body = self.execute("mcp__demo__env_view")
        self.assertEqual(status, 200, body)
        self.assertEqual(body["result"]["output"], "")

    def test_child_receives_the_installed_owner_attachments_directory(self):
        """선언한 플러그인의 실행은 그 profile 에 설치한 서버 정의의 주인 디렉터리를 자식 env 에 넣는다."""
        self.declare_owner_attachments()
        self.install("bob")
        alice = self.agent_root + "/users/" + "a" * 64
        bob = self.agent_root + "/users/" + "b" * 64
        self.install_owner_attachments(PROFILE, alice)
        self.install_owner_attachments("bob", bob)
        with mock.patch.dict(os.environ, {"DEMO_ATTACHMENT_DIR": "/parent/users/" + "c" * 64}):
            answers = {name: self.execute("mcp__demo__env_view", profile=name) for name in (PROFILE, "bob")}
        for name, expected in ((PROFILE, alice), ("bob", bob)):
            status, body = answers[name]
            self.assertEqual(status, 200, body)
            self.assertEqual(body["result"]["attachments"], expected, name)

    def test_child_receives_an_empty_value_when_the_installed_directory_is_not_usable(self):
        """설치한 값이 없거나, 정책 루트 밖이거나, 모양이 틀리거나, 정책이 없으면 빈 값이다."""
        self.declare_owner_attachments()
        valid = self.agent_root + "/users/" + "a" * 64
        for label, value in (("outside the policy root", "/elsewhere/users/" + "a" * 64),
                             ("short key", self.agent_root + "/users/" + "a" * 63),
                             ("reference to the profile env", "${DEMO_ATTACHMENT_DIR}"),
                             ("empty", "")):
            with self.subTest(label):
                self.install_owner_attachments(PROFILE, valid, config_value=value)
                status, body = self.execute("mcp__demo__env_view")
                self.assertEqual(status, 200, body)
                self.assertEqual(body["result"]["attachments"], "")
        self.install_owner_attachments(PROFILE, self.agent_root + "/users/" + "a" * 64)
        with mock.patch.dict(os.environ):
            os.environ.pop(self.plugin.SANDBOX_ENV)
            status, body = self.execute("mcp__demo__env_view")
        self.assertEqual(status, 200, body)
        self.assertEqual(body["result"]["attachments"], "")
        # 서버 정의가 없는 profile 도 빈 값이다.
        (self.profile_root / PROFILE / "config.yaml").unlink()
        self.assertEqual(self.execute("mcp__demo__env_view")[1]["result"]["attachments"], "")

    def install_owner_browser(self, name, value, config_value=None):
        """브라우저 중계 주소를 선언하고 그 profile 의 설치한 서버 정의(`config.yaml` 과 소유 기록)에 값을 둔다.

        `config_value` 를 주면 `config.yaml` 에만 그 값을 둔다. 실행 경로는 `config.yaml` 의 값을 읽는다.
        """
        import yaml
        self.rewrite("connector.json", lambda declared: declared.update(owner_browser_env="DEMO_BROWSER_URL"))
        self.rewrite(".mcp.json", lambda declared: declared["mcpServers"]["demo"]["env"].update(
            DEMO_BROWSER_URL="${DEMO_BROWSER_URL}"))
        profile = self.profile_root / name
        state = json.loads((profile / self.plugin.CONNECTOR_STATE).read_text(encoding="utf-8"))
        state[base.DEMO]["server"]["env"]["DEMO_BROWSER_URL"] = value
        (profile / self.plugin.CONNECTOR_STATE).write_text(json.dumps(state), encoding="utf-8")
        server = state[base.DEMO]["server"]
        if config_value is not None:
            server = {**server, "env": {**server["env"], "DEMO_BROWSER_URL": config_value}}
        (profile / "config.yaml").write_text(yaml.safe_dump({"mcp_servers": {"demo": server}}), encoding="utf-8")

    def test_child_receives_the_installed_relay_address(self):
        """선언한 플러그인의 승인 실행은 그 profile 에 설치한 서버 정의의 중계 주소를 자식 env 에 넣는다(ADR-20261008 browser-gateway-token)."""
        self.install("bob")
        alice = "http://cp.example.test/internal/browser-gateway/b1." + "a" * 64
        bob = "http://cp.example.test/internal/browser-gateway/b2." + "b" * 64
        self.install_owner_browser(PROFILE, alice)
        self.install_owner_browser("bob", bob)
        with mock.patch.dict(os.environ, {"DEMO_BROWSER_URL": "http://parent.example.test/gw/x"}):
            answers = {name: self.execute("mcp__demo__env_view", profile=name) for name in (PROFILE, "bob")}
        for name, expected in ((PROFILE, alice), ("bob", bob)):
            status, body = answers[name]
            self.assertEqual(status, 200, body)
            self.assertEqual(body["result"]["browser"], expected, name)

    def test_child_receives_an_empty_relay_address_when_the_installed_value_is_not_usable(self):
        """설치한 값이 비었거나 중계 주소 모양이 아니면 빈 값이다."""
        valid = "http://cp.example.test/internal/browser-gateway/b1." + "a" * 64
        for label, value in (("empty", ""), ("profile env reference", "${DEMO_BROWSER_URL}"),
                             ("websocket scheme", "ws://cp.example.test/gw/b1")):
            with self.subTest(label):
                self.install_owner_browser(PROFILE, valid, config_value=value)
                status, body = self.execute("mcp__demo__env_view")
                self.assertEqual(status, 200, body)
                self.assertEqual(body["result"]["browser"], "")

    def test_token_comes_from_the_requested_profile(self):
        """다른 profile 의 값으로 실행하지 않는다. 토큰이 거절되는 profile 은 그 오류를 받는다."""
        self.install("bob", token=call_base.BAD_TOKEN)
        self.assertEqual(self.execute("mcp__demo__list_scopes", profile="bob"),
                         (200, {"ok": False, "error": "credential_rejected", "code": "DEMO_UNAUTHORIZED"}))
        self.assertEqual(self.execute("mcp__demo__list_scopes"), (200, {"ok": True, "result": call_base.SCOPES}))

    def test_unknown_registered_name_is_refused(self):
        """서버에 없는 도구의 등록 이름은 400 이다."""
        status, body = self.execute("mcp__demo__nope")
        self.assertEqual(status, 400, body)
        # 다른 서버의 접두사를 가진 이름도 이 서버의 도구가 아니다.
        self.assertEqual(self.execute("mcp__other__write_note")[0], 400)

    def test_schema_two_runs_only_declared_tools(self):
        """`schema: 2` 는 `tools` 에 선언한 도구만 실행한다. 선언에 없는 도구는 400 이고 부르지 않는다."""
        from mcp import ClientSession

        self.declare_schema_two()
        called = []
        original = ClientSession.call_tool

        async def recording(session, name, arguments=None, **kwargs):
            called.append(name)
            return await original(session, name, arguments, **kwargs)

        with mock.patch.object(ClientSession, "call_tool", recording):
            status, body = self.execute("mcp__demo__env_view")
            self.assertEqual(status, 400, body)
            self.assertEqual(called, [], "선언에 없는 도구를 불렀다")
            # 선언한 도구는 그대로 실행한다. 위의 400 이 선언이 없어서였음을 확인한다.
            self.assertEqual(self.execute(args={"text": "a"})[0], 200)
            self.assertEqual(called, ["write_note"])

    def test_schema_two_ask_runs_undeclared_tools(self):
        """`default_tool_policy: ask` 이면 선언에 없는 도구도 실행하고 읽기 표시를 더해 답한다."""
        self.declare_schema_two()
        self.rewrite("connector.json", lambda value: value.update(default_tool_policy="ask"))
        status, body = self.execute("mcp__demo__env_view")
        self.assertEqual(status, 200, body)
        self.assertTrue(body["ok"], body)
        self.assertIn("read_only", body)
        # 서버에 없는 이름은 `ask` 여도 부르지 않는다.
        self.assertEqual(self.execute("mcp__demo__nope")[0], 400)
        self.assertEqual(self.execute("mcp__other__write_note")[0], 400)

    def test_profile_and_connector_are_checked_before_the_child_starts(self):
        """설치하지 않았거나 관리 표식이 없는 profile, 모르는 플러그인, 틀린 본문은 4xx 이고 자식을 띄우지 않는다."""
        self.install("plain", installed=False)
        self.install("human", managed=False)
        valid = {"profile": PROFILE, "hermes_tool": WRITE_NOTE, "args": {}}
        with patch_plugin(self.plugin, "_run_connector_execute") as runner:
            for label, path, body, expected in (
                ("not installed", EXECUTE, {**valid, "profile": "plain"}, 404),
                ("no managed marker", EXECUTE, {**valid, "profile": "human"}, 401),
                ("missing profile", EXECUTE, {**valid, "profile": "nobody"}, 404),
                ("default profile", EXECUTE, {**valid, "profile": "default"}, 400),
                ("profile type", EXECUTE, {**valid, "profile": ["alice"]}, 400),
                ("unknown connector", "/api/connectors/unknown/execute", valid, 404),
                ("bad connector id", "/api/connectors/..%2Fdemo/execute", valid, 404),
                ("args is a list", EXECUTE, {**valid, "args": ["안녕"]}, 400),
                ("extra key", EXECUTE, {**valid, "tool": "write_note"}, 400),
                ("no args", EXECUTE, {"profile": PROFILE, "hermes_tool": WRITE_NOTE}, 400),
                ("tool type", EXECUTE, {**valid, "hermes_tool": [WRITE_NOTE]}, 400),
                ("empty tool", EXECUTE, {**valid, "hermes_tool": ""}, 400),
                ("tool of 129 chars", EXECUTE, {**valid, "hermes_tool": "t" * 129}, 400),
                ("not an object", EXECUTE, [WRITE_NOTE], 400),
            ):
                with self.subTest(label):
                    self.assertEqual(self.request(path, "POST", body)[0], expected)
            runner.assert_not_called()

    def test_registered_name_of_the_longest_length_reaches_the_child(self):
        """등록 이름 128자는 본문 검사를 지난다. 서버에 그런 도구가 없어 400 이다."""
        real = self.plugin._run_connector_execute
        with patch_plugin(self.plugin, "_run_connector_execute", wraps=real) as runner:
            self.assertEqual(self.execute("t" * 128)[0], 400)
        runner.assert_called_once()

    def test_service_token_is_required(self):
        """토큰이 없거나 틀리면 401 이고, `POST` 밖의 메서드는 열지 않는다."""
        with patch_plugin(self.plugin, "_run_connector_execute") as runner:
            self.assertEqual(self.execute(token=None)[0], 401)
            self.assertEqual(self.execute(token="wrong")[0], 401)
            self.assertEqual(self.request(EXECUTE, "GET")[0], 401)
            runner.assert_not_called()

    def test_tool_error_is_mapped_to_the_common_vocabulary(self):
        """도구가 오류로 답하면 200 이고 manifest 의 대응 표로 바꾼 공통 어휘를 준다."""
        self.install("bob", token=call_base.BAD_TOKEN)
        self.install("carol", token=call_base.ODD_TOKEN)
        self.assertEqual(self.execute("mcp__demo__list_scopes", profile="bob"),
                         (200, {"ok": False, "error": "credential_rejected", "code": "DEMO_UNAUTHORIZED"}))
        self.assertEqual(self.execute("mcp__demo__list_scopes", profile="carol"), UNAVAILABLE)

    def test_outcome_unknown_code_answers_504(self):
        """도구가 `errors` 표에서 `outcome_unknown` 인 코드로 끝나면 `{ok: false}` 가 아니라 504 다."""
        self.install("lost", token=call_base.LOST_TOKEN)
        self.install("slow", token=call_base.SLOW_TOKEN)
        status, body = self.execute("mcp__demo__list_scopes", profile="lost")
        self.assertEqual(status, 504, body)
        # 시간 초과 때와 같은 상태와 모양이다. Control Plane 이 두 경우를 같은 길로 읽는다. 글만 까닭을 따로 말한다.
        with patch_plugin(self.plugin, "CONNECTOR_EXECUTE_TIMEOUT_SECONDS", 3):
            slow_status, slow_body = self.execute("mcp__demo__list_scopes", profile="slow")
        self.assertEqual(slow_status, status)
        self.assertEqual(set(slow_body), {"detail"})
        # 선언한 코드는 함께 싣는다. 재시도 식별자를 선언하지 않았으므로 `retry` 는 없다.
        self.assertEqual(set(body), {"detail", "code"})
        self.assertEqual(body["code"], "DEMO_UNKNOWN")
        # 다른 코드는 그대로 200 과 공통 어휘다.
        self.install("bob", token=call_base.BAD_TOKEN)
        self.assertEqual(self.execute("mcp__demo__list_scopes", profile="bob"),
                         (200, {"ok": False, "error": "credential_rejected", "code": "DEMO_UNAUTHORIZED"}))
        self.assert_no_child_left()

    def test_plain_text_result_of_a_finished_write_is_a_success(self):
        """오류 없이 끝난 쓰기가 평문만 돌려주면 200 `ok: true` 이고 그 글을 `text` 로 준다."""
        self.assertEqual(self.execute("mcp__demo__append_line"),
                         (200, {"ok": True, "result": {"text": "appended one line"}}))
        # 텍스트 칸이 하나도 없으면 빈 글이다. 오류로 끝난 읽지 못한 결과는 그대로 unavailable 이다.
        for label, result, expected in (
            ("no content", call_base.tool_result(), (200, {"ok": True, "result": {"text": ""}})),
            ("error without code", call_base.tool_result(is_error=True, content=[call_base.text_content("plain")]),
             UNAVAILABLE),
        ):
            with self.subTest(label):
                async def fixed(manifest, hermes_tool, args, env, progress, timeout, diagnostics=None, result=result):
                    return result

                with patch_plugin(self.plugin, "_run_connector_execute", fixed):
                    self.assertEqual(self.execute(), expected)

    def test_plain_text_write_tool_is_still_refused_by_call(self):
        """평문을 돌려주는 쓰기 도구는 manifest 가 확인 도구로 적어도 `call` 에서 400 이다."""
        self.rewrite("connector.json", lambda value: value.update(verify={"tool": "append_line"}))
        status, body = self.request(call_base.CALL, "POST",
                                    {"tool": "append_line", "values": {"token": call_base.OK_TOKEN}})
        self.assertEqual(status, 400, body)
        self.assertNotIn("appended", json.dumps(body))

    def test_slow_tool_answers_504_and_leaves_no_child(self):
        """시간 제한을 넘긴 실행은 결과를 모르므로 504 이고 자식 프로세스가 남지 않는다."""
        self.install("slow", token=call_base.SLOW_TOKEN)
        started = time.monotonic()
        with patch_plugin(self.plugin, "CONNECTOR_EXECUTE_TIMEOUT_SECONDS", 3):
            status, body = self.execute("mcp__demo__list_scopes", profile="slow")
        self.assertEqual(status, 504, body)
        self.assertEqual(set(body), {"detail"})
        # 도구는 60초를 기다린다. 그보다 훨씬 먼저 돌아와야 제한이 실제로 끊은 것이다.
        self.assertLess(time.monotonic() - started, 20)
        self.assert_no_child_left()

    def child_log(self, profile=PROFILE):
        """그 profile 의 MCP 표준 오류 로그. 없으면 None 이다."""
        log = self.profile_root / profile / "logs" / "mcp-stderr.log"
        return log.read_text(encoding="utf-8") if log.exists() else None

    def test_child_diagnostic_lines_reach_the_profile_log_and_nothing_else(self):
        """승인한 실행의 자식 표준 오류에서 진단 줄 모양만 그 profile 의 로그에 더하고 칸 값과 원문은 버린다."""
        logs = self.profile_root / PROFILE / "logs"
        logs.mkdir()
        (logs / "mcp-stderr.log").write_text("hermes line\n", encoding="utf-8")
        status, body = self.execute(args={"text": "diagnose"})
        self.assertEqual(status, 200, body)
        expected = [
            json.dumps({"demo_diagnostic": {"tool": "write_note", "stage": "fill.failed", "missing": [],
                                            "code": "typeerror"}}),
            "connector-launcher: exec_failed",
        ]
        # Hermes 가 쓴 앞 줄은 그대로 두고 뒤에 더한다.
        self.assertEqual(self.child_log(), "hermes line\n" + "".join(line + "\n" for line in expected))
        for secret in (call_base.OK_TOKEN, "secret", "DEMO_TOKEN", "Traceback"):
            self.assertNotIn(secret, self.child_log())
        self.assert_no_child_left()

    def test_child_diagnostic_lines_survive_a_timeout(self):
        """시간 제한으로 끊긴 실행도 그때까지 나온 진단 줄을 남긴다. 실패를 찾을 때 가장 필요한 경우다."""
        (self.profile_root / PROFILE / "logs").mkdir()
        with patch_plugin(self.plugin, "CONNECTOR_EXECUTE_TIMEOUT_SECONDS", 3):
            status, body = self.execute(args={"text": "diagnose-slow"})
        self.assertEqual(status, 504, body)
        self.assertIn("connector-launcher: exec_failed\n", self.child_log())
        self.assertNotIn(call_base.OK_TOKEN, self.child_log())
        self.assert_no_child_left()

    def test_child_diagnostics_need_an_existing_log_directory(self):
        """로그 디렉터리가 없거나 링크면 만들지도 따라가지도 않고, 실행 결과는 그대로다."""
        self.assertEqual(self.execute(args={"text": "diagnose"})[0], 200)
        self.assertFalse((self.profile_root / PROFILE / "logs").exists())
        elsewhere = self.base / "elsewhere"
        elsewhere.mkdir()
        (self.profile_root / PROFILE / "logs").symlink_to(elsewhere)
        self.assertEqual(self.execute(args={"text": "diagnose"})[0], 200)
        self.assertEqual(list(elsewhere.iterdir()), [])

    def test_child_diagnostic_line_shape(self):
        """옮기는 줄의 모양. 낱말 밖의 값, 칸이 둘인 JSON, 긴 목록, 상한을 넘는 줄 수는 옮기지 않는다."""
        lines = sys.modules[self.plugin.__name__ + ".connector_child_log"].diagnostic_lines
        good = json.dumps({"x_diagnostic": {"stage": "a.b", "code": None, "missing": ["c"]}})
        for label, line in (
            ("upper case word", json.dumps({"x_diagnostic": {"stage": "A"}})),
            ("number value", json.dumps({"x_diagnostic": {"stage": 1}})),
            ("nested object", json.dumps({"x_diagnostic": {"stage": {"a": "b"}}})),
            ("long list", json.dumps({"x_diagnostic": {"missing": ["a"] * 11}})),
            ("key without suffix", json.dumps({"x": {"stage": "a"}})),
            ("launcher with path", "connector-launcher: /tmp/a"),
            ("code with space", "SOME CODE"),
            ("upper case word without underscore", "AKIAABCDEFGHIJKLMNOP"),
        ):
            with self.subTest(label):
                self.assertEqual(lines((line + "\n").encode()), [])
        self.assertEqual(lines((good + "\nSERVER_START_FAILED\n").encode()), [good, "SERVER_START_FAILED"])
        many = "".join("A_%d\n" % index for index in range(80)).encode()
        self.assertEqual(lines(many), ["A_%d" % index for index in range(30, 80)])

    def test_failure_after_the_tool_was_called_answers_504(self):
        """도구 호출을 보낸 뒤의 예외는 실행됐는지 모르므로 504 이고 자식 프로세스가 남지 않는다."""
        from mcp import ClientSession

        def failing_call(session, name, arguments=None, **kwargs):
            raise RuntimeError("injected")

        with mock.patch.object(ClientSession, "call_tool", failing_call):
            status, body = self.execute()
        self.assertEqual(status, 504, body)
        self.assertEqual(set(body), {"detail"})
        self.assert_no_child_left()

    def test_failure_before_the_tool_was_called_is_unavailable(self):
        """도구 호출을 보내기 전의 예외는 실행되지 않은 것이므로 unavailable 이다."""
        from mcp import ClientSession

        def failing_list(session, *args, **kwargs):
            raise RuntimeError("injected")

        with mock.patch.object(ClientSession, "list_tools", failing_list):
            self.assertEqual(self.execute(), UNAVAILABLE)
        self.assert_no_child_left()
        # 소유 기록을 읽지 못해도 실행되지 않은 것이다.
        (self.profile_root / PROFILE / self.plugin.CONNECTOR_STATE).write_text("{not json", encoding="utf-8")
        with patch_plugin(self.plugin, "_run_connector_execute") as runner:
            self.assertEqual(self.execute(), UNAVAILABLE)
            runner.assert_not_called()

    def test_sdk_outside_supported_range_is_unavailable_without_starting_child(self):
        """지원 범위 밖의 SDK 판이면 자식을 띄우지 않고 unavailable 이다."""
        with patch_plugin(self.plugin, "_mcp_sdk_version", return_value="1.30.0"), \
                patch_plugin(self.plugin, "_run_connector_execute") as runner:
            self.assertEqual(self.execute(), UNAVAILABLE)
        runner.assert_not_called()

    def test_limit_is_shared_with_call(self):
        """`call` 이 한도를 다 쓰고 있으면 실행은 기다리지 않고 unavailable 이고, 자리가 나면 받는다."""
        call_body = {"tool": "list_scopes", "values": {"token": call_base.OK_TOKEN}}
        execute_body = {"profile": PROFILE, "hermes_tool": WRITE_NOTE, "args": {"text": "a"}}

        async def scenario():
            release = asyncio.Event()
            started = 0

            async def held(manifest, tool, env, timeout):
                nonlocal started
                started += 1
                await release.wait()
                return call_base.tool_result(call_base.SCOPES)

            with patch_plugin(self.plugin, "_run_connector_tool", held):
                running = [asyncio.ensure_future(self.send(call_base.CALL, "POST", call_body))
                           for _ in range(self.plugin.CONNECTOR_CALL_LIMIT)]
                while started < self.plugin.CONNECTOR_CALL_LIMIT:
                    await asyncio.sleep(0)
                refused = await asyncio.wait_for(self.send(EXECUTE, "POST", execute_body), 5)
                release.set()
                await asyncio.gather(*running)
            return refused, await self.send(EXECUTE, "POST", execute_body)

        refused, accepted = asyncio.run(scenario())
        self.assertEqual(refused, UNAVAILABLE)
        self.assertEqual(accepted[0], 200, accepted)
        self.assertTrue(accepted[1]["ok"], accepted)

    def fixed_execute(self, payload, **request):
        """도구가 `payload` 를 오류 결과로 돌려준 것처럼 실행 경로를 한 번 지난다."""
        result = call_base.tool_result(is_error=True, content=[call_base.text_content(json.dumps(payload))])

        async def fixed(manifest, hermes_tool, args, env, progress, timeout, diagnostics=None):
            progress["sent"] = True
            return result

        with patch_plugin(self.plugin, "_run_connector_execute", fixed):
            return self.execute(**request)

    def test_declared_error_code_and_recovery_contract_are_forwarded(self):
        """`errors` 표의 코드는 그대로, 객체 항목은 복구 어휘와 선언한 세부 칸까지 넘긴다(ADR-092).

        세부 칸은 정수와 boolean 만 넘긴다. 선언하지 않은 칸, 원문 메시지, 중첩 값은 넘기지 않는다.
        """
        self.rewrite("connector.json", lambda value: value["errors"].update(
            DEMO_STALE={"category": "invalid_input", "recovery": "recheck",
                        "details": ["actual_count", "retryable", "label", "ratio"]}))
        stale = {"code": "DEMO_STALE", "actual_count": 17, "retryable": True, "label": "raw text",
                 "ratio": 0.5, "message": "provider said no", "nested": {"actual_count": 1}}
        self.assertEqual(self.fixed_execute({"error": stale}), (200, {
            "ok": False, "error": "invalid_input", "code": "DEMO_STALE", "recovery": "recheck",
            "details": {"actual_count": 17, "retryable": True}}))
        for label, value in (("string", "17"), ("float", 17.0), ("over the bound", 1_000_000_001),
                             ("list", [17]), ("object", {"n": 17}), ("null", None)):
            with self.subTest(label):
                self.assertEqual(self.fixed_execute({"error": {"code": "DEMO_STALE", "actual_count": value}}),
                                 (200, {"ok": False, "error": "invalid_input", "code": "DEMO_STALE",
                                        "recovery": "recheck"}))
        self.assertEqual(self.fixed_execute({"error": {"code": "DEMO_STALE", "actual_count": -1_000_000_000}}),
                         (200, {"ok": False, "error": "invalid_input", "code": "DEMO_STALE", "recovery": "recheck",
                                "details": {"actual_count": -1_000_000_000}}))
        # 글로 선언한 코드는 코드만 넘긴다. 다른 칸은 버린다.
        self.assertEqual(self.fixed_execute({"error": {"code": "DEMO_FORBIDDEN", "message": "raw", "actual_count": 1}}),
                         (200, {"ok": False, "error": "forbidden", "code": "DEMO_FORBIDDEN"}))
        # 표에 없는 코드는 지금처럼 unavailable 이고 코드도 넘기지 않는다.
        self.assertEqual(self.fixed_execute({"error": {"code": "DEMO_RAW_403", "actual_count": 1}}), UNAVAILABLE)
        self.assertEqual(self.fixed_execute({"error": "DEMO_STALE"}), UNAVAILABLE)

    def test_top_level_code_and_details_shape_is_read_like_the_error_object(self):
        """`error` 칸이 없는 `{code, message, details}` 오류도 선언한 코드와 세부만 넘긴다(ADR-20261026 remote-mcp-plugin).

        워크벤치 `/mcp` 의 모양이다. 세부는 `details` 객체에서만 꺼내고, 원문 메시지와 맨 위의 다른 칸은 넘기지 않는다.
        """
        self.rewrite("connector.json", lambda value: value["errors"].update(
            PROPOSAL_LIMIT={"category": "unavailable", "recovery": "retry_later", "details": ["max", "pending"]},
            DEMO_UNKNOWN={"category": "outcome_unknown", "retry_key": "attemptId"},
            DEMO_LEAK={"category": "outcome_unknown", "retry_key": "message"}))
        limit = {"code": "PROPOSAL_LIMIT", "message": "대기 중인 제안이 너무 많습니다.",
                 "details": {"max": 200, "pending": 200, "note": "raw"}, "pending": 1}
        self.assertEqual(self.fixed_execute(limit), (200, {
            "ok": False, "error": "unavailable", "code": "PROPOSAL_LIMIT", "recovery": "retry_later",
            "details": {"max": 200, "pending": 200}}))
        # 세부가 객체가 아니면 코드와 복구 어휘만 넘긴다.
        self.assertEqual(self.fixed_execute({"code": "PROPOSAL_LIMIT", "details": [200]}),
                         (200, {"ok": False, "error": "unavailable", "code": "PROPOSAL_LIMIT", "recovery": "retry_later"}))
        # 확인 도구와 선택지 경로(`call`)도 같은 모양에서 선언한 공통 어휘를 읽는다.
        manifest = self.plugin._connector_manifest(base.DEMO)
        result = call_base.tool_result(is_error=True, content=[call_base.text_content(json.dumps(limit))])
        self.assertEqual(self.plugin._connector_call_answer(manifest, result), {"ok": False, "error": "unavailable"})
        undeclared = call_base.tool_result(is_error=True, content=[call_base.text_content(json.dumps(
            {"code": "DEMO_FORBIDDEN", "message": "raw"}))])
        self.assertEqual(self.plugin._connector_call_answer(manifest, undeclared), {"ok": False, "error": "forbidden"})
        # `error` 칸이 있으면 그 객체만 본다. 맨 위 `code` 는 읽지 않는다.
        self.assertEqual(self.fixed_execute({"error": "DEMO_STALE", "code": "PROPOSAL_LIMIT"}), UNAVAILABLE)
        # 선언하지 않은 코드와 글이 아닌 코드는 지금처럼 unavailable 이다.
        self.assertEqual(self.fixed_execute({"code": "VALIDATION_FAILED", "message": "raw"}), UNAVAILABLE)
        self.assertEqual(self.fixed_execute({"code": 403}), UNAVAILABLE)
        # `outcome_unknown` 의 재시도 식별자도 같은 모양에서 읽는다.
        attempt = "0b7f3c1e-5d2a-4c8e-9f61-2a3b4c5d6e7f"
        status, body = self.fixed_execute({"code": "DEMO_UNKNOWN", "message": "raw", "details": {"attemptId": attempt}})
        self.assertEqual(status, 504, body)
        self.assertEqual({key: body[key] for key in body if key != "detail"},
                         {"code": "DEMO_UNKNOWN", "retry": {"attemptId": attempt}})
        self.assertNotIn("raw", json.dumps(body, ensure_ascii=False))
        # 맨 위 모양에서는 재시도 식별자를 `details` 에서만 찾는다. 맨 위의 원문 메시지는 식별자 모양이어도 싣지 않는다.
        status, body = self.fixed_execute({"code": "DEMO_LEAK", "message": "raw-provider-text"})
        self.assertEqual(status, 504, body)
        self.assertNotIn("retry", body)
        self.assertNotIn("raw-provider-text", json.dumps(body, ensure_ascii=False))

    def test_approved_execution_forwards_only_declared_bounded_upstream_errors(self):
        self.rewrite("connector.json", lambda value: value["errors"].update(
            DEMO_REJECTED={"category": "invalid_input", "upstream": True},
            DEMO_UNKNOWN={"category": "outcome_unknown", "upstream": True}))
        upstream = {"code": "confirm-high-value-required", "message": "고액\t\u202e\u200b동의가 필요해요",
                    "data": {"tick": "0.5", "object": {}, "oversize": "x" * 101, "flag": True}}
        for code, expected_status in (("DEMO_REJECTED", 200), ("DEMO_UNKNOWN", 504)):
            with self.subTest(code):
                status, body = self.fixed_execute({"error": {"code": code, "upstream": upstream}})
                self.assertEqual(status, expected_status)
                self.assertEqual(body["code"], code)
                self.assertEqual(body["upstream"], {
                    "code": "confirm-high-value-required", "message": "고액동의가 필요해요",
                    "data": {"tick": "0.5", "flag": True}})
                self.assertNotIn("retry", body)
        _, body = self.fixed_execute({"error": {"code": "DEMO_FORBIDDEN", "upstream": upstream}})
        self.assertNotIn("upstream", body)

    def test_outcome_unknown_forwards_only_code_and_declared_retry_identifier(self):
        """`outcome_unknown` 코드가 `retry_key` 를 선언하면 504 본문에 코드와 그 칸 하나만 싣는다.

        career 의 5xx 모양이다. 식별자는 오류 객체 밖 맨 위 칸에 있다. 원문 메시지와 다른 칸, 인자는 싣지 않는다.
        """
        self.rewrite("connector.json", lambda value: value["errors"].update(
            DEMO_UNKNOWN={"category": "outcome_unknown", "retry_key": "attemptId"}))
        attempt = "0b7f3c1e-5d2a-4c8e-9f61-2a3b4c5d6e7f"
        career = {"error": {"code": "DEMO_UNKNOWN", "message": "저장 여부를 알 수 없습니다."},
                  "attemptId": attempt, "answer": "private answer", "score": "pass"}
        status, body = self.fixed_execute(career)
        self.assertEqual(status, 504, body)
        self.assertEqual({key: body[key] for key in body if key != "detail"},
                         {"code": "DEMO_UNKNOWN", "retry": {"attemptId": attempt}})
        self.assertNotIn("private answer", json.dumps(body, ensure_ascii=False))
        # 오류 객체 안의 칸이 먼저다.
        inner = {"error": {"code": "DEMO_UNKNOWN", "attemptId": "inner-1"}, "attemptId": "outer-1"}
        self.assertEqual(self.fixed_execute(inner)[1]["retry"], {"attemptId": "inner-1"})
        # 식별자 형식이 아닌 값은 버리고 코드만 싣는다.
        for label, value in (("sentence", "저장 여부를 모릅니다"), ("email", "me@example.com"), ("number", 17),
                             ("too long", "a" * 65), ("object", {"id": attempt}), ("missing", None)):
            with self.subTest(label):
                payload = {"error": {"code": "DEMO_UNKNOWN"}}
                if value is not None:
                    payload["attemptId"] = value
                status, body = self.fixed_execute(payload)
                self.assertEqual((status, set(body)), (504, {"detail", "code"}))

    def test_career_github_publish_unknown_answers_504_with_the_real_declaration(self):
        """커리어 플러그인의 실제 `errors` 표로, GitHub 프로필 게시의 결과 불명 코드는 504 이고 앞 단계 장애는 200 실패다.

        branch 를 옮기는 마지막 요청의 응답을 잃은 경우다. Control Plane 은 504 를 `UNKNOWN` 으로 기록한다.
        """
        declared = json.loads((REPO / "connectors/career/plugin/assistant.json").read_text())
        self.rewrite("connector.json", lambda value: value.update(errors=declared["errors"]))
        lost = {"error": {"code": "CAREER_GITHUB_PUBLISH_UNKNOWN", "message": "GitHub 프로필이 갱신됐는지 확인하지 못했습니다."}}
        status, body = self.fixed_execute(lost)
        self.assertEqual(status, 504, body)
        self.assertEqual({key: body[key] for key in body if key != "detail"}, {"code": "CAREER_GITHUB_PUBLISH_UNKNOWN"})
        # branch 를 옮기기 전의 장애는 지금처럼 확정 실패다.
        self.assertEqual(self.fixed_execute({"error": {"code": "CAREER_GITHUB_UNAVAILABLE", "message": "raw"}}),
                         (200, {"ok": False, "error": "unavailable", "code": "CAREER_GITHUB_UNAVAILABLE"}))
        self.assertEqual(self.fixed_execute({"error": {"code": "CAREER_GITHUB_CONFLICT"}}),
                         (200, {"ok": False, "error": "unavailable", "code": "CAREER_GITHUB_CONFLICT"}))
        # 카탈로그도 이 코드를 재시도 식별자 없는 결과 불명으로 낸다.
        self.assertEqual(self.catalog()[0]["unknown_errors"], {"CAREER_GITHUB_PUBLISH_UNKNOWN": None})

    def test_error_contract_stays_out_of_the_call_path(self):
        """선택지와 확인 도구의 `call` 경로는 공통 어휘만 준다. 복구 계약은 승인한 실행의 결과에만 싣는다."""
        self.rewrite("connector.json", lambda value: value["errors"].update(
            DEMO_STALE={"category": "invalid_input", "recovery": "recheck", "details": ["actual_count"]}))
        manifest = self.plugin._connector_manifest(base.DEMO)
        result = call_base.tool_result(is_error=True, content=[call_base.text_content(
            json.dumps({"error": {"code": "DEMO_STALE", "actual_count": 3}}))])
        self.assertEqual(self.plugin._connector_call_answer(manifest, result), {"ok": False, "error": "invalid_input"})

    def test_four_details_are_the_limit(self):
        """세부 칸은 넷까지 선언할 수 있다. 다섯은 manifest 검증이 거절한다."""
        self.rewrite("connector.json", lambda value: value["errors"].update(
            DEMO_STALE={"category": "invalid_input", "details": ["a", "b", "c", "d"]}))
        self.assertEqual(self.fixed_execute({"error": {"code": "DEMO_STALE", "a": 1, "b": 2, "c": 3, "d": False}}),
                         (200, {"ok": False, "error": "invalid_input", "code": "DEMO_STALE",
                                "details": {"a": 1, "b": 2, "c": 3, "d": False}}))
        self.rewrite("connector.json", lambda value: value["errors"].update(
            DEMO_STALE={"category": "invalid_input", "details": ["a", "b", "c", "d", "e"]}))
        self.assertIsNone(self.plugin._connector_manifest(base.DEMO))

    def test_arguments_and_results_are_not_logged(self):
        """인자와 결과와 profile 의 값은 성공과 실패의 어느 로그에도 없다."""
        from mcp import ClientSession

        secret_text = "private-note-body"

        def failing_call(session, name, arguments=None, **kwargs):
            raise RuntimeError(secret_text)

        with call_base.collected_logs() as records:
            self.assertEqual(self.execute(args={"text": secret_text})[0], 200)
            with mock.patch.object(ClientSession, "call_tool", failing_call):
                self.assertEqual(self.execute(args={"text": secret_text})[0], 504)
        log = "\n".join(records)
        self.assertIn("RuntimeError", log, "실패 로그를 모으지 못하면 이 검사는 아무것도 보지 않는다")
        for hidden in (secret_text, call_base.OK_TOKEN, "written"):
            self.assertNotIn(hidden, log)


class GmailErrorContractTest(base.ConnectorGateCase):
    """저장소의 Gmail manifest 로 Gmail 서버가 내는 오류 모양을 실행 결과로 바꿔 본다(ADR-092)."""

    def answer(self, error):
        manifest = self.plugin._load_connector(
            "gmail", {"root": REPO / "connectors/gmail", "command": sys.executable, "env": {}})
        result = call_base.tool_result(is_error=True, content=[call_base.text_content(json.dumps({"error": error}))])
        return self.plugin._connector_execute_answer(manifest, result)

    def test_target_count_change_carries_the_actual_count(self):
        self.assertEqual(self.answer({"code": "GMAIL_TARGET_COUNT_CHANGED", "actual_count": 17}), {
            "ok": False, "error": "invalid_input", "code": "GMAIL_TARGET_COUNT_CHANGED", "recovery": "recheck",
            "details": {"actual_count": 17}})

    def test_filter_scope_is_a_reconnect_and_differs_from_a_plain_403(self):
        self.assertEqual(self.answer({"code": "GMAIL_FILTER_SCOPE_REQUIRED"}), {
            "ok": False, "error": "forbidden", "code": "GMAIL_FILTER_SCOPE_REQUIRED", "recovery": "reconnect"})
        # 일반 403 은 코드만 넘긴다. 서버가 실수로 원문을 실어도 옮기지 않는다.
        self.assertEqual(self.answer({"code": "GMAIL_FORBIDDEN", "message": "Request had insufficient scopes"}),
                         {"ok": False, "error": "forbidden", "code": "GMAIL_FORBIDDEN"})


if __name__ == "__main__":
    unittest.main()
