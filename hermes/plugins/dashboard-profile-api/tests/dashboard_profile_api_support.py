"""Hermes 설치 없이 dashboard-profile-api 의 미들웨어 분기를 검사한다."""

import asyncio
import contextlib
import hashlib
import importlib.util
import json
import logging
import os
import pathlib
import shutil
import sqlite3
import subprocess
import sys
import tempfile
import types
import unittest
from unittest import mock

import yaml
from starlette.responses import Response

import shared_path  # noqa: F401
from plugin_loading import load_plugin, patch_plugin, set_plugin


ROOT = pathlib.Path(__file__).resolve().parents[3]
BUNDLE_SCRIPT = ROOT / "bundle.sh"
# 묶음을 만들 때 주는 검사용 Control Plane MCP 주소다.
MCP_URL = "http://control-plane.test/mcp"
# 시험 플러그인다. 운영 목록의 이름과 운영자가 주는 env 값이다.
DEMO_CONNECTOR = ROOT / "plugins/dashboard-profile-api/tests/fixtures/demo-connector"
DEMO = "demo-notes"
DEMO_BASE = "http://demo.test/base"
# 앞선 판의 plugin 이 이름으로 알던 플러그인다. 그 판이 남긴 소유 기록을 인정하는지 보는 검사만 쓴다.
# 바인딩 설치 검사가 시험 플러그인과 함께 붙이는 두 번째 플러그인다. 시험 플러그인을 복사해 이름과 env 이름만 바꾼다.
OTHER = "other-notes"
OTHER_BASE = "http://other.test/base"
# 보관 파일에 넣는 칸 값이다. 응답과 백업 어디에도 나오면 안 된다.
DEMO_VALUE = "demo_ok_0123456789"
OTHER_VALUE = "other_1234"
# 로컬 바인딩 설치에 Control Plane 이 넣는 값 받기 주소다. 테스트에서는 닿지 않는 주소다.
VALUES_URL = "http://127.0.0.1:9/internal/connector-values"
ATTACH_MARK_ENV = "FOS_ASSISTANT_CONNECTOR_ATTACH_MARK"
# 원격 MCP 시험 플러그인이다. MCP 정의의 서버가 `type: http` 이고 칸 값은 헤더로만 간다.
REMOTE = "remote-notes"
REMOTE_URL = "https://mcp.remote.test/mcp"
REMOTE_VALUE = "remote_0123"

# 설정이 없을 때 API 경로가 떨어지는 복합 toolset 을 줄여 흉내 낸다.
WIDE_TOOLSETS = {"code_execution", "delegation", "file", "memory", "terminal", "web"}


def remote_connector(root: pathlib.Path, url: str | None = REMOTE_URL) -> pathlib.Path:
    """원격 MCP 플러그인 디렉터리를 만든다. 서버 이름은 `remote` 이고 필수 칸 하나가 `Authorization` 헤더를 채운다.

    `url` 이 None 이면 MCP 정의에 주소를 두지 않는다. 금융 도구 `purge` 는 `tools.exclude` 로 빠진다.
    """
    (root / ".claude-plugin").mkdir(parents=True)
    (root / ".claude-plugin/plugin.json").write_text(json.dumps({"name": REMOTE, "skills": "./skills"}),
                                                     encoding="utf-8")
    (root / "assistant.json").write_text(json.dumps({
        "schema": 2, "id": REMOTE, "title": "원격 메모",
        "fields": [{"key": "token", "env": "REMOTE_TOKEN", "label": "토큰", "secret": True, "required": True,
                    "pattern": "^remote_[0-9]{4}$"}],
        "verify": {"tool": "list_items"},
        "tools": {"list_items": {"risk": "READ"}, "purge": {"risk": "FINANCIAL"}},
    }), encoding="utf-8")
    server = {"type": "http", "headers": {"Authorization": "Bearer ${REMOTE_TOKEN}"}}
    if url is not None:
        server["url"] = url
    (root / ".mcp.json").write_text(json.dumps({"mcpServers": {"remote": server}}), encoding="utf-8")
    (root / "skills/remote").mkdir(parents=True)
    (root / "skills/remote/SKILL.md").write_text(
        "---\nname: remote\ndescription: 원격 메모 플러그인의 스킬이다.\n---\n\n# 원격 메모\n", encoding="utf-8")
    return root


# 원격 플러그인의 단추 선언이다. 제공자 이름과 권한만 적는다.
REMOTE_OAUTH = {"provider": "google", "scopes": ["https://www.googleapis.com/auth/demo.readonly"]}


def remote_oauth_connector(root: pathlib.Path, oauth=None) -> pathlib.Path:
    """칸과 헤더 없이 단추로만 연결하는 원격 플러그인으로 바꾼 `remote_connector` 다."""
    remote_connector(root)
    path = root / "assistant.json"
    value = json.loads(path.read_text(encoding="utf-8"))
    value.update(fields=[], oauth=REMOTE_OAUTH if oauth is None else oauth)
    path.write_text(json.dumps(value), encoding="utf-8")
    path = root / ".mcp.json"
    value = json.loads(path.read_text(encoding="utf-8"))
    value["mcpServers"]["remote"].pop("headers")
    path.write_text(json.dumps(value), encoding="utf-8")
    return root


# 대시보드 profile 의 `.env` 를 흉내 낸 가짜 값이다.
LAUNCH_ENV = ("OPENAI_API_KEY=fake-ai\nTAVILY_API_KEY='fake search#1'\nGITHUB_TOKEN=fake-tool\n"
              "EXA_API_KEY=fake-exa # 사람이 적은 메모\n"
              "REFERENCE_KEY=prefix-${OPENAI_API_KEY}\n")
# Hermes 의 `load_env` 가 위 파일을 읽은 결과다. 따옴표와 줄 끝 주석이 풀려 있다.
LAUNCH_VALUES = {"OPENAI_API_KEY": "fake-ai", "TAVILY_API_KEY": "fake search#1", "GITHUB_TOKEN": "fake-tool",
                 "EXA_API_KEY": "fake-exa", "REFERENCE_KEY": "prefix-${OPENAI_API_KEY}"}


def fake_platform_tools(config, platform):
    """허용 목록과 MCP 자동 허용 뒤 disabled_toolsets 를 빼는 순서를 흉내 낸다."""
    listed = (config.get("platform_toolsets") or {}).get(platform)
    enabled = set(listed) if isinstance(listed, list) else set(WIDE_TOOLSETS)
    # `hermes-api-server`, `hermes-discord` 같은 platform 묶음 이름은 넓은 기본 묶음으로 푼다.
    presets = {name for name in enabled if name.startswith("hermes-")}
    if presets:
        enabled -= presets
        enabled.update(WIDE_TOOLSETS)
    mcp_names = set(config.get("mcp_servers") or {})
    if "no_mcp" in enabled:
        enabled.remove("no_mcp")
    elif not (enabled & mcp_names):
        enabled.update(mcp_names)
    return enabled - set((config.get("agent") or {}).get("disabled_toolsets") or [])


class FakeInlineNext:
    """Hermes `InlineHTTPMiddleware` 가 주는 `call_next` 의 대역이다.

    안쪽 앱의 응답은 받은 `send` 로 바로 나가고, 부른 쪽은 속성이 없는 객체만 돌려받는다. 실제 것으로 도는 검사는
    `hermes/tests/contract/test_inline_response_contract.py` 가 갖는다.
    """

    SERVED = object()

    def __init__(self, app, scope, receive, send):
        self._app, self._scope, self._receive, self._send = app, scope, receive, send
        self.called = False

    async def __call__(self, request):
        self.called = True
        await self._app({**self._scope, "request": request}, self._receive, self._send)
        return self.SERVED


class StubModelReader:
    """설치된 Claude Code 대신 정한 목록을 내는 대역이다. 답의 칸은 `claude_code_models.Catalog` 와 같다."""

    def __init__(self, *ids, read=True):
        self.set(*ids, read=read)

    def set(self, *ids, read=True):
        self.models = [{"id": name, "label": name, "efforts": ["low", "high"]} for name in ids]
        self.read = read

    def catalog(self, id_pattern, wait=0):
        return types.SimpleNamespace(models=self.models, version="2.1.357" if self.models else None, read=self.read,
                                     omitted=[])


class ProfileApiRouteTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        # 운영과 같은 모양을 검사하려고 설치 묶음을 만들어 그 안의 plugin 을 불러온다.
        cls.bundle_tmp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.bundle_tmp.cleanup)
        bundle = pathlib.Path(cls.bundle_tmp.name).resolve() / "bundle"
        built = subprocess.run([str(BUNDLE_SCRIPT), "--out", str(bundle), "--mcp-url", MCP_URL],
                               capture_output=True, text=True)
        if built.returncode != 0:
            raise AssertionError("bundle.sh 가 %d 로 끝났다: %s" % (built.returncode, built.stderr.strip()))
        cls.template = bundle / "default-config.yaml.template"
        cls.judge_template = bundle / "judge-config.yaml.template"
        cls.profile_plugins = bundle / "profile-plugins"
        auth = types.ModuleType("hermes_cli.dashboard_auth")
        seam = types.ModuleType("hermes_cli.dashboard_auth.token_auth")
        auth.DashboardAuthProvider = object
        auth.LoginStart = object
        auth.Session = object
        auth.TokenPrincipal = object
        auth.token_auth = seam
        cls.profiles = types.ModuleType("hermes_cli.profiles")
        cls.config = types.ModuleType("hermes_cli.config")
        cls.tools = types.ModuleType("hermes_cli.tools_config")
        cls.tools.PLATFORMS = {name: {} for name in ("api_server", "discord", "cli")}
        toolsets = types.ModuleType("tools.toolsets")
        toolsets.TOOLSETS = {name: {} for name in
                            ("delegation", "memory", "web", "terminal", "file", "skills", "code_execution",
                             "vision", "image_gen", "video_gen", "hermes-api-server")}
        cls.web_profiles = types.ModuleType("hermes_cli.web_server_profiles")
        constants = types.ModuleType("hermes_constants")
        gateway = types.ModuleType("gateway")
        control = types.ModuleType("gateway.control_socket")
        gateway.control_socket = control
        cls.gateway_status = types.ModuleType("gateway.status")
        gateway.status = cls.gateway_status
        # 공유 gateway 가 떠 있지 않다. 기동 시각 검사는 이 함수를 바꿔 끼운다.
        cls.gateway_status.get_running_pid = lambda pid_path=None, cleanup_stale=True: None
        responses = types.ModuleType("starlette.responses")
        # 모은 응답은 실제 Starlette `Response` 로 다룬다. 아래 `JSONResponse` 만 본문을 객체로 두는 대역이다.
        responses.Response = Response
        inline = types.ModuleType("hermes_cli.inline_http_middleware")
        inline._InlineNext = FakeInlineNext
        hermes = types.ModuleType("hermes_cli")
        hermes.dashboard_auth = auth
        hermes.profiles = cls.profiles
        hermes.config = cls.config
        hermes.tools_config = cls.tools
        hermes.web_server_profiles = cls.web_profiles
        modules = {
            "hermes_cli": hermes,
            "hermes_cli.dashboard_auth": auth,
            "hermes_cli.dashboard_auth.token_auth": seam,
            "hermes_cli.inline_http_middleware": inline,
            "hermes_cli.profiles": cls.profiles,
            "hermes_cli.config": cls.config,
            "hermes_cli.tools_config": cls.tools,
            "hermes_cli.web_server_profiles": cls.web_profiles,
            "hermes_constants": constants,
            "tools.toolsets": toolsets,
            "starlette.responses": responses,
            "gateway": gateway,
            "gateway.control_socket": control,
            "gateway.status": cls.gateway_status,
        }
        # 실패 분기는 예외를 로그로 남긴다. 검사 출력에는 결과만 둔다.
        logging.disable(logging.CRITICAL)
        cls.previous = {name: sys.modules.get(name) for name in modules}
        sys.modules.update(modules)

        # profile 은 임시 디렉터리 아래 디렉터리 하나다. HERMES_HOME override 는 그 경로를 쥔다.
        cls.home = {"dir": None}
        constants.set_hermes_home_override = lambda path: cls.home.update(dir=path) or "token"
        constants.reset_hermes_home_override = lambda token: cls.home.update(dir=None)
        constants.get_default_hermes_root = lambda: "/opt/data"
        # 대시보드 자기 profile 의 `.env` 를 읽는다. 새 profile 로 복사될 수 있는 key 가 여기 있다.
        # 함수가 Hermes 에 있는지는 계약 검사가 본다.
        cls.config.load_env = lambda: dict(LAUNCH_VALUES)

        # gateway 에 plugin 을 다시 읽으라고 보낸 요청을 남긴다.
        def reload_gateway_plugins(home, profile_home=None):
            cls.reloads.append((str(home), str(profile_home)))
            if cls.reload_fails:
                raise OSError("no gateway")
            return {"reloaded": True, "plugins": ["fos-ctx"]}

        control.reload_gateway_plugins = reload_gateway_plugins

        def save_config(config, strip_defaults=True):
            assert strip_defaults is False
            target = pathlib.Path(cls.home["dir"]) / "config.yaml"
            target.write_text(yaml.safe_dump(config, sort_keys=False), encoding="utf-8")

        def list_profile_names():
            if cls.list_fails:
                raise OSError("list failed")
            return ["default"] + sorted(p.name for p in cls.root.iterdir())

        def delete_profile(name, yes=False):
            assert yes is True
            cls.deleted.append(name)
            shutil.rmtree(cls.root / name)

        # 대시보드의 profile scope 를 흉내 낸다. 계산 함수가 그 안에서 불렸는지 본다.
        # Hermes 처럼 빈 이름과 `current` 는 지금 잡힌 홈의 profile 로 풀고, 홈이 없으면 scope 가 없다. 나갈 때 앞 scope 를 되돌린다.
        cls.scope = {"profile": None}

        @contextlib.contextmanager
        def config_profile_scope(profile):
            previous = cls.scope["profile"]
            if not (profile or "").strip() or profile.strip().lower() == "current":
                home = cls.home["dir"]
                profile = pathlib.Path(home).name if home else None
            cls.scope["profile"] = profile
            try:
                yield
            finally:
                cls.scope["profile"] = previous

        cls.web_profiles._config_profile_scope = config_profile_scope
        cls.config.save_config = save_config
        cls.tools._get_plugin_toolset_keys = lambda: set()
        # 문자열로 저장된 목록(`"[web, delegation]"`)을 목록으로 푸는 Hermes 의 해석을 흉내 낸다.
        cls.tools._coerce_platform_toolsets_value = (
            lambda value, platform: yaml.safe_load(value) if isinstance(value, str) else value)
        cls.tools._get_platform_tools = fake_platform_tools
        cls.profiles.list_profile_names = list_profile_names
        cls.profiles.get_profile_dir = lambda name: cls.root / name
        cls.profiles.profile_exists = lambda name: (cls.root / name).is_dir()
        cls.profiles.delete_profile = delete_profile
        cls.profiles.NO_BUNDLED_SKILLS_MARKER = ".no-bundled-skills"
        responses.JSONResponse = lambda body, status_code=200, headers=None: types.SimpleNamespace(
            status_code=status_code, body=body, headers=headers or {}
        )

        async def original(request, call_next):
            return await call_next(request)

        seam.token_auth_middleware = original
        seam.authenticate_token = lambda request: (
            (types.SimpleNamespace(provider="fos-profile-api"), None) if request.token == "valid" else (None, None)
        )
        cls.plugin = load_plugin("profile_api_route_test", bundle / "__init__.py", cls.addClassCleanup)
        assert cls.plugin._install_gate()
        cls.gate = staticmethod(seam.token_auth_middleware)

    @classmethod
    def tearDownClass(cls):
        logging.disable(logging.NOTSET)
        for name, previous in cls.previous.items():
            if previous is None:
                sys.modules.pop(name, None)
            else:
                sys.modules[name] = previous

    def setUp(self):
        set_plugin(self.plugin, "PROFILE_WRITE_LOCK", asyncio.Lock())
        # gateway 를 살피는 뒤쪽 작업은 요청마다 가짜 gateway 를 불러 다른 검사의 기록에 섞인다. `test_provider_restart.py` 가 따로 본다.
        set_plugin(self.plugin, "ensure_watching", lambda lock: None)
        set_plugin(self.plugin, "TEMPLATE_PATH", self.template)
        set_plugin(self.plugin, "JUDGE_TEMPLATE_PATH", self.judge_template)
        set_plugin(self.plugin, "PROFILE_PLUGIN_DIR", self.profile_plugins)
        self.tools._get_platform_tools = fake_platform_tools
        type(self).list_fails = False
        type(self).deleted = []
        type(self).reloads = []
        type(self).reload_fails = False
        self.tmp = tempfile.TemporaryDirectory()
        # macOS 의 임시 디렉터리는 심볼릭 링크 아래에 있다. 스킬 경로 검사가 링크를 거절하므로 푼 경로를 쓴다.
        base = pathlib.Path(self.tmp.name).resolve()
        type(self).root = base / "profiles"
        self.root.mkdir()
        self.skill_root = base / "skills"
        self.skill_root.mkdir()
        self.sandbox_root = base / "sandbox"
        self.sandbox_root.mkdir()
        self.attachment_root = base / "attachments"
        self.attachment_root.mkdir()
        self.attachment_agent_root = str(base / "agent-attachments")
        pathlib.Path(self.attachment_agent_root).mkdir()
        # 플러그인 출력 루트다. 기본 정책에는 넣지 않는다. 넣는 검사만 `sandbox_policy(connector_output_root=...)` 로 준다.
        self.connector_output_root = str(base / "connector-output")
        # Docker 호스트 쪽 스킬 루트다. 기본 정책에는 넣지 않는다. 넣는 검사만 `sandbox_policy(skill_root=...)` 로 준다.
        # Hermes 쪽 스킬 루트는 `self.skill_root` 다.
        self.skill_host_root = str(base / "host-skills")
        # Control Plane 이 Hermes 를 부르기 전에 주인의 첨부 디렉터리를 만든다. plugin 은 만들지 않는다(ADR-091).
        for owner in ("user-1", "user-2", "user-a", "user-b"):
            self.prepare_attachment_directory(owner)
        # 플러그인 검사도 환경 변수를 바꿔 끼운다. 되돌리는 순서가 엇갈리지 않게 같은 방식으로 건다.
        skill_env = mock.patch.dict(os.environ, {"FOS_ASSISTANT_SKILL_AGENT_ROOT": str(self.skill_root),
                                                 "FOS_ASSISTANT_SANDBOX": json.dumps(self.sandbox_policy())})
        skill_env.start()
        self.addCleanup(skill_env.stop)
        # 운영 profile 하나가 먼저 있다. 되돌리기가 이것을 건드리면 안 된다.
        self.make_profile("owner")
        self.register_memory("owner")
        path = self.root / "owner/config.yaml"
        config = yaml.safe_load(path.read_text(encoding="utf-8"))
        config["platform_toolsets"] = {"discord": ["web"]}
        config["agent"] = {"disabled_toolsets": ["memory", "terminal"]}
        path.write_text(yaml.safe_dump(config), encoding="utf-8")
        self.created_by_handler = ["alice"]
        self.handler_status = 200
        launch = tempfile.TemporaryDirectory()
        self.addCleanup(launch.cleanup)
        type(self).launch_home = launch.name
        (pathlib.Path(launch.name) / ".env").write_text(LAUNCH_ENV, encoding="utf-8")
        # 처리기가 `mirror_credentials` 를 따르는지다. 거짓이면 이 칸이 사라진 Hermes 를 흉내 낸다.
        self.handler_reads_mirror = True
        # 처리기가 로그인 파일을 새 profile 에 복사하는 Hermes 를 흉내 낸다.
        self.handler_copies_login = False

    def tearDown(self):
        self.tmp.cleanup()

    def prepare_attachment_directory(self, owner):
        """Control Plane 이 하는 것처럼 양쪽 첨부 루트에 주인의 사용자 디렉터리를 만든다."""
        key = hashlib.sha256(owner.encode("utf-8")).hexdigest()
        for root in (self.attachment_root, pathlib.Path(self.attachment_agent_root)):
            (root / "users" / key).mkdir(parents=True, exist_ok=True)

    def make_profile(self, name):
        # clone 없이 만든 profile 처럼 model 블록만 둔다.
        (self.root / name).mkdir()
        (self.root / name / "config.yaml").write_text(
            yaml.safe_dump({"model": {"default": "gpt-5.6-sol", "provider": "openai-codex"}}),
            encoding="utf-8",
        )

    def session_store(self, profile="owner", source="subagent", model="m1", provider="p1", usage=(),
                      usage_table=True, wal=False):
        """그 profile 에 session 저장소를 만들고 `child` session 한 줄을 넣는다. 저장소 파일의 경로를 돌려준다.

        저장소는 검사마다 새로 만드는 임시 profile 디렉터리 아래에 있어 다른 검사에 남지 않는다.
        """
        path = self.root / profile / "state.db"
        connection = sqlite3.connect(path)
        try:
            if wal:
                connection.execute("PRAGMA journal_mode=WAL")
            connection.execute("CREATE TABLE sessions (id TEXT PRIMARY KEY, source TEXT, model TEXT,"
                               " billing_provider TEXT, system_prompt TEXT)")
            if usage_table:
                connection.execute("CREATE TABLE session_model_usage (session_id TEXT, model TEXT,"
                                   " billing_provider TEXT, task TEXT)")
            connection.execute("INSERT INTO sessions VALUES ('child', ?, ?, ?, 'must-not-return')",
                               (source, model, provider))
            if usage:
                connection.executemany("INSERT INTO session_model_usage VALUES ('child', ?, ?, ?)", usage)
            connection.commit()
        finally:
            connection.close()
        return path

    def session_provider(self, session="child", profile="owner", **kwargs):
        return self.request("/api/profiles/%s/sessions/%s/provider" % (profile, session), "GET",
                            **{"token": "valid", "full_response": True, **kwargs})

    def connector_environment(self, roots):
        """운영 목록과 기본 실행 파일을 환경 변수로 준다. 검사가 끝나면 되돌린다."""
        # 플러그인 실행 파일은 검사가 만든 파일이다. 실행 정의가 이 경로를 그대로 싣는지 본다.
        command = self.root.parent / "bin/connector-runner"
        command.parent.mkdir()
        command.write_text("#!/bin/sh\n", encoding="utf-8")
        command.chmod(0o755)
        self.connector_command = str(command)
        environ = mock.patch.dict(os.environ, {
            "FOS_ASSISTANT_CONNECTOR_ROOTS": json.dumps(roots),
            "FOS_ASSISTANT_CONNECTOR_COMMAND": self.connector_command,
        })
        environ.start()
        self.addCleanup(environ.stop)

    def connector_fixture(self):
        """일반 바인딩 설치를 검증할 플러그인 하나와 vault를 준비한다."""
        demo, _ = self.bind_fixture()
        roots = json.loads(os.environ["FOS_ASSISTANT_CONNECTOR_ROOTS"])
        roots.pop(OTHER)
        patch = mock.patch.dict(os.environ, {"FOS_ASSISTANT_CONNECTOR_ROOTS": json.dumps(roots)})
        patch.start()
        self.addCleanup(patch.stop)
        return demo

    def binding_install(self, enabled=True, **overrides):
        body = {"profile": "alice", "plugin": DEMO, "enabled": enabled, "sandbox_owner": "user-1"}
        if enabled:
            body["bind"] = {"vault": "c1", "values_url": VALUES_URL}
        body.update(overrides)
        return self.request("/api/connectors", "PUT", token="valid", full_response=True, body=body)

    def connector(self, enabled=True, **overrides):
        return self.request("/api/connectors", "PUT", token="valid", full_response=True, body={
            "profile": "alice", "plugin": DEMO, "enabled": enabled, "sandbox_owner": "user-1", **overrides})

    def connector_status(self):
        return self.request("/api/connectors", "GET", token="valid", query_profiles=["alice"], full_response=True)

    def connector_probe(self, server="demo", profile="alice"):
        return self.request("/api/mcp/servers/%s/test" % server, "POST", token="valid", query_profiles=[profile])

    def alice_config(self):
        return yaml.safe_load((self.root / "alice/config.yaml").read_text(encoding="utf-8"))

    def launcher_env(self, vault="c1", plugin=DEMO):
        """바인딩 설치가 중계 정의의 env 에 넣는 칸이다. 칸 env 와 통로 env 는 빈 값이고 값 받기 주소와 소유 기록의 붙이기 표시가 있다."""
        manifest = self.plugin._connector_manifest(plugin)
        blanks = {field["env"]: "" for field in manifest["fields"]} if manifest is not None else {}
        if manifest is not None and manifest.get("oauth_env") is not None:
            blanks[manifest["oauth_env"]] = ""
        record = json.loads((self.root / "alice/.fos-connectors.json").read_text(encoding="utf-8"))
        return {**blanks, "FOS_ASSISTANT_CONNECTOR_VALUES_URL": VALUES_URL,
                ATTACH_MARK_ENV: record[plugin]["server"]["env"][ATTACH_MARK_ENV]}

    def store_values(self, vault, connector, values):
        """Control Plane 이 그 연결의 암호문 칸에 둔 값이라고 본다. 바인딩 설치와 `launched` 가 읽는다."""
        if not hasattr(self, "connection_values"):
            self.connection_values = {}
        self.connection_values[vault] = (connector, dict(values))

    def bind_values(self, plugin, vault):
        """Control Plane 이 바인딩 설치에 넣는 값의 자리다. 로컬은 값 받기 주소, 원격은 저장한 값이다."""
        manifest = self.plugin._connector_manifest(plugin) if plugin in self.plugin._connector_roots() else None
        if manifest is not None and manifest["transport"] == "http":
            stored = getattr(self, "connection_values", {}).get(vault)
            return {"values": dict(stored[1]) if stored is not None and stored[0] == plugin else {}}
        return {"values_url": VALUES_URL}

    def env_text(self, profile="alice"):
        """그 profile 의 `.env` 본문이다. 파일이 없으면 빈 문자열이다. 로컬 바인딩은 `.env` 를 만들지 않는다."""
        path = self.root / profile / ".env"
        return path.read_text(encoding="utf-8") if path.exists() else ""

    def launched(self, server="demo", profile="alice", base=None):
        """그 profile 의 중계 정의가 값을 받은 뒤 띄울 서버의 command, argv, env 를 돌려준다.

        실행기가 값 받기 경로에서 받을 값은 `store_values` 로 둔 그 연결의 값이다. 이 도우미는 설치가 쓴 정의의 칸 대응이 맞는지 보려고
        실행기가 하는 일(받은 값으로 칸 env 를 채우고 실행기 env 를 빼기)을 다시 한다.
        Hermes 가 하듯 몇 기본 이름(`base`)에 정의의 `env` 를 얹는다. `(종료 코드, {"command", "argv", "env"})` 를 돌려준다.
        그 연결의 값이 없거나 다른 플러그인의 것이면 종료 코드가 78 이고 dict 는 비어 있다.
        """
        definition = yaml.safe_load((self.root / profile / "config.yaml").read_text(encoding="utf-8"))["mcp_servers"][server]
        self.assertEqual(definition["command"], sys.executable)
        self.assertEqual(definition["args"][0], "-I")
        launch = self.plugin.connector.binding.launch
        parts = launch._launcher_parts(definition)
        self.assertIsNotNone(parts)
        stored = getattr(self, "connection_values", {}).get(parts["vault"])
        if stored is None or stored[0] != parts["connector"]:
            return 78, {}
        environ = {"PATH": "/usr/bin:/bin", "HOME": "/home/test", **(base or {}), **definition["env"]}
        env = {name: value for name, value in environ.items() if not name.startswith("FOS_ASSISTANT_CONNECTOR_")}
        for key, env_name in parts["fields"].items():
            value = stored[1].get(key, "")
            env[env_name] = value if isinstance(value, str) else ""
        command_dir = os.path.dirname(parts["command"])
        if command_dir:
            rest = [item for item in env.get("PATH", "").split(os.pathsep) if item and item != command_dir]
            env["PATH"] = os.pathsep.join([command_dir, *rest])
        return 0, {"command": parts["command"], "argv": [parts["command"], *parts["args"]], "env": env}

    @contextlib.contextmanager
    def without_environment(self, *names):
        """그 안에서만 환경 변수를 뺀다. 나오면 플러그인 준비가 준 값으로 돌아간다."""
        with mock.patch.dict(os.environ):
            for name in names:
                os.environ.pop(name, None)
            yield

    def declare_tools(self, root, tools):
        """그 플러그인의 `connector.json` 을 `schema: 2` 로 바꾸고 도구 정책을 선언한다."""
        path = root / "connector.json"
        declared = json.loads(path.read_text(encoding="utf-8"))
        declared.update(schema=2, tools=tools)
        path.write_text(json.dumps(declared), encoding="utf-8")

    def tool_map(self):
        return json.loads((self.root / "alice" / self.plugin.CONNECTOR_TOOL_MAP).read_text(encoding="utf-8"))

    def policy_hook(self):
        status = self.connector_status()
        self.assertEqual(status.status_code, 200)
        return status.body["policy_hook"]

    def assert_profile_entrypoint_is_written_last(self, install):
        """단일 파일 plugin 을 갱신할 때 진입점 교체 전에 하위 모듈이 모두 있어야 한다."""
        installed = self.root / "alice/plugins/fos-ctx"
        modules = {module.name for module in (self.profile_plugins / "fos-ctx").glob("*.py")}
        modules.remove("__init__.py")
        for name in modules:
            (installed / name).unlink()
        (installed / "__init__.py").write_bytes(b"# previous plugin\n")
        original_write = self.plugin._atomic_private_write
        written = []

        def write(target, value):
            if target.parent == installed:
                if target.name == "__init__.py":
                    self.assertTrue(all((installed / name).is_file() for name in modules))
                written.append(target.name)
            return original_write(target, value)

        with patch_plugin(self.plugin, "_atomic_private_write", side_effect=write):
            response = install()
        self.assertEqual(response.status_code, 200)
        self.assertIs(response.body["plugin_updated"], True)
        self.assertEqual(written[-1], "__init__.py")

    def other_connector(self):
        """시험 플러그인을 복사해 이름, 서버 이름, env 이름, 스킬 이름을 바꾼 두 번째 플러그인을 만든다."""
        root = self.root.parent / "other-connector"
        shutil.copytree(DEMO_CONNECTOR, root)
        declared = json.loads((root / "connector.json").read_text(encoding="utf-8"))
        declared.update(id=OTHER, title="다른 메모", operator_env=["OTHER_BASE"])
        declared["fields"][0].update(env="OTHER_TOKEN", pattern="^other_[0-9]{4}$")
        declared["fields"][1].update(env="OTHER_SCOPE")
        (root / "connector.json").write_text(json.dumps(declared), encoding="utf-8")
        (root / ".mcp.json").write_text(json.dumps({"mcpServers": {"other": {
            "command": "python3", "args": ["${CLAUDE_PLUGIN_ROOT}/server.py"],
            "env": {"OTHER_TOKEN": "${OTHER_TOKEN}", "OTHER_SCOPE": "${OTHER_SCOPE:-}", "OTHER_BASE": "${OTHER_BASE}"},
        }}}), encoding="utf-8")
        (root / ".claude-plugin/plugin.json").write_text(json.dumps({"name": OTHER, "skills": "./skills"}),
                                                         encoding="utf-8")
        shutil.rmtree(root / "skills/demo")
        (root / "skills/other-dir").mkdir()
        (root / "skills/other-dir/SKILL.md").write_text(
            "---\nname: other\ndescription: 두 번째 플러그인의 스킬이다.\n---\n\n# 다른 메모\n", encoding="utf-8")
        return root

    def bind_fixture(self):
        """바인딩 설치 검사의 준비다. 플러그인 둘을 운영 목록에 올리고 일반 에이전트의 관리 profile 과 보관 파일 둘을 둔다."""
        self.make_profile("alice")
        self.plugin._apply_template("alice")
        demo = self.root.parent / "demo-connector"
        shutil.copytree(DEMO_CONNECTOR, demo)
        (demo / "skills/demo/references").mkdir()
        (demo / "skills/demo/references/guide.md").write_text("범위를 고르는 법\n", encoding="utf-8")
        other = self.other_connector()
        self.connector_environment({DEMO: {"root": str(demo), "env": {"DEMO_BASE": DEMO_BASE}},
                                    OTHER: {"root": str(other), "env": {"OTHER_BASE": OTHER_BASE}}})
        # 보관 파일은 대시보드의 Hermes 루트 아래에 있다. 검사마다 임시 디렉터리를 루트로 준다.
        self.hermes_root = self.root.parent / "hermes"
        self.hermes_root.mkdir()
        home = mock.patch.object(sys.modules["hermes_constants"], "get_default_hermes_root",
                                 lambda: str(self.hermes_root))
        home.start()
        self.addCleanup(home.stop)
        # 일반 에이전트는 Control Plane MCP 와 내장 도구를 쓰고 사용자의 성격 본문이 있다.
        config = self.alice_config()
        config["platform_toolsets"]["api_server"] = ["delegation", "fos-assistant", "terminal"]
        self.write_config("alice", config)
        (self.root / "alice/SOUL.md").write_text("사용자의 성격\n", encoding="utf-8")
        self.store_values("c1", DEMO, {"token": DEMO_VALUE})
        self.store_values("c2", OTHER, {"token": OTHER_VALUE, "scope": "a"})
        return demo, other

    def agent_skill_fixture(self):
        """`bind_fixture` 의 demo 플러그인에 에이전트용 스킬 둘을 더한다.

        `demo-report` 는 요구 env 가 없고 `demo-runner` 는 셸이 `CLAUDE_PLUGIN_ROOT` 를 넘길 때만 설치된다.
        테스트 플러그인은 옛 이름 `connector.json` 을 쓴다. `assistant.json` 을 함께 두면 거절된다.
        """
        demo, other = self.bind_fixture()
        for directory, name in (("report", "demo-report"), ("runner", "demo-runner")):
            skill = demo / "agent-skills" / directory
            skill.mkdir(parents=True)
            (skill / "SKILL.md").write_text("---\nname: %s\ndescription: 검사\n---\n%s 본문\n" % (name, name),
                                            encoding="utf-8")
        declared = json.loads((demo / "connector.json").read_text(encoding="utf-8"))
        declared["agent_skills"] = {"path": "./agent-skills", "sandbox_env": {"demo-runner": ["CLAUDE_PLUGIN_ROOT"]}}
        (demo / "connector.json").write_text(json.dumps(declared), encoding="utf-8")
        return demo, other

    def set_shell(self, terminal=True, docker=True, env=None, profile="alice"):
        """그 profile 의 API 도구 목록과 셸 설정을 바꾼다. 셸 설정은 도구 저장이 운영 정책으로 쓰는 `terminal` 의 모양이다."""
        config = yaml.safe_load((self.root / profile / "config.yaml").read_text(encoding="utf-8"))
        allowed = [name for name in config["platform_toolsets"]["api_server"] if name != "terminal"]
        if terminal:
            allowed.append("terminal")
        config["platform_toolsets"]["api_server"] = allowed
        config["terminal"] = {"backend": "docker" if docker else "local"}
        if env is not None:
            config["terminal"]["docker_env"] = env
        self.write_config(profile, config)

    def write_config(self, profile, config):
        (self.root / profile / "config.yaml").write_text(
            yaml.safe_dump(config, sort_keys=False, allow_unicode=True), encoding="utf-8")

    def bind(self, plugin=DEMO, vault="c1", profile="alice", enabled=True, owner=None, browser=None, cycle=None):
        body = {"profile": profile, "plugin": plugin, "enabled": enabled}
        if enabled:
            body["bind"] = {"vault": vault, **self.bind_values(plugin, vault)}
            if cycle is not None:
                body["bind"]["cycle"] = cycle
        if owner is not None:
            body["sandbox_owner"] = owner
        if browser is not None:
            body["owner_browser"] = browser
        return self.request("/api/connectors", "PUT", token="valid", full_response=True, body=body)

    def declare_owner_attachments(self, connector, server="demo", name="DEMO_ATTACHMENT_DIR"):
        """시험 플러그인 사본이 주인의 첨부 디렉터리를 받는 env 를 선언하게 한다(ADR-20261007 connector-owner-attachments)."""
        declared = json.loads((connector / "connector.json").read_text(encoding="utf-8"))
        declared["owner_attachments_env"] = name
        (connector / "connector.json").write_text(json.dumps(declared), encoding="utf-8")
        mcp = json.loads((connector / ".mcp.json").read_text(encoding="utf-8"))
        mcp["mcpServers"][server]["env"][name] = "${%s}" % name
        (connector / ".mcp.json").write_text(json.dumps(mcp), encoding="utf-8")

    def declare_owner_output(self, connector, server="demo", name="DEMO_OUTPUT_DIR"):
        """시험 플러그인 사본이 플러그인 출력 디렉터리를 받는 env 를 선언하게 한다(ADR-20261008 connector-output-files)."""
        declared = json.loads((connector / "connector.json").read_text(encoding="utf-8"))
        declared["owner_output_env"] = name
        (connector / "connector.json").write_text(json.dumps(declared), encoding="utf-8")
        mcp = json.loads((connector / ".mcp.json").read_text(encoding="utf-8"))
        mcp["mcpServers"][server]["env"][name] = "${%s}" % name
        (connector / ".mcp.json").write_text(json.dumps(mcp), encoding="utf-8")

    def declare_oauth(self, connector, server="demo", oauth=None):
        """시험 플러그인 사본이 단추 연결(`oauth`)을 선언하게 한다(docs/features/connectors/connector-oauth/design.md 의 「선언」).

        기본은 GitHub 선언이고 비밀 칸 `token` 을 단추로 채우며 통로 주소를 `DEMO_TOKEN_URL` 로 받는다.
        """
        oauth = oauth or {"provider": "github", "fields": ["token"], "token_env": "DEMO_TOKEN_URL"}
        declared = json.loads((connector / "connector.json").read_text(encoding="utf-8"))
        declared["oauth"] = oauth
        (connector / "connector.json").write_text(json.dumps(declared), encoding="utf-8")
        mcp = json.loads((connector / ".mcp.json").read_text(encoding="utf-8"))
        mcp["mcpServers"][server]["env"][oauth["token_env"]] = "${%s}" % oauth["token_env"]
        (connector / ".mcp.json").write_text(json.dumps(mcp), encoding="utf-8")

    def declare_owner_browser(self, connector, server="demo", name="DEMO_BROWSER_URL"):
        """시험 플러그인 사본이 브라우저 중계 주소를 받는 env 를 선언하게 한다."""
        declared = json.loads((connector / "connector.json").read_text(encoding="utf-8"))
        declared["owner_browser_env"] = name
        (connector / "connector.json").write_text(json.dumps(declared), encoding="utf-8")
        mcp = json.loads((connector / ".mcp.json").read_text(encoding="utf-8"))
        mcp["mcpServers"][server]["env"][name] = "${%s}" % name
        (connector / ".mcp.json").write_text(json.dumps(mcp), encoding="utf-8")

    def declare_sandbox_required(self, connector):
        """시험 플러그인 사본이 실행 공간 정책에 등록된 profile 에만 붙게 선언하게 한다(ADR-20261008 connector-binding-guards)."""
        declared = json.loads((connector / "connector.json").read_text(encoding="utf-8"))
        declared["sandbox_required"] = True
        (connector / "connector.json").write_text(json.dumps(declared), encoding="utf-8")

    def owner_attachments(self, owner):
        """정책의 `attachment_agent_root` 아래 그 주인의 첨부 디렉터리다."""
        return "%s/users/%s" % (self.attachment_agent_root, hashlib.sha256(owner.encode("utf-8")).hexdigest())

    def tree(self, profile):
        """profile 디렉터리의 모든 파일 내용이다. 실패한 요청이 아무것도 바꾸지 않았는지 볼 때 쓴다."""
        base = self.root / profile
        return {str(path.relative_to(base)): path.read_bytes() for path in sorted(base.rglob("*"))
                if path.is_file() and "__pycache__" not in path.parts}

    def status_of(self, profile="alice"):
        response = self.request("/api/connectors", "GET", token="valid", query_profiles=[profile],
                                full_response=True)
        self.assertEqual(response.status_code, 200)
        return response.body

    def host_profile(self):
        """플러그인 표식만 있는 사람이 만든 profile `human` 을 만든다. Control Plane MCP 와 정책 hook 이 켜져 있다."""
        self.make_profile("human")
        config = yaml.safe_load((self.root / "human/config.yaml").read_text(encoding="utf-8"))
        config.update(
            mcp_servers={"fos-assistant": {"url": "http://control-plane.test/mcp"}},
            platform_toolsets={"api_server": ["web", "fos-assistant"]},
            plugins={"enabled": ["fos-ctx"], "disabled": [], "entries": {"fos-ctx": {"allow_tool_override": False}}})
        self.write_config("human", config)
        (self.root / "human" / self.plugin.CONNECTOR_HOST_MARKER).write_text("", encoding="utf-8")

    def register_memory(self, name, server="fos-assistant"):
        path = self.root / name / "config.yaml"
        config = yaml.safe_load(path.read_text(encoding="utf-8"))
        config["mcp_servers"] = {server: {"command": "memory"}}
        path.write_text(yaml.safe_dump(config), encoding="utf-8")

    def create(self, body=None):
        return self.request("/api/profiles", "POST", token="valid",
                            body=body if body is not None else {"name": "alice", "no_skills": True})

    def request(self, path, method, token=None, cookie=False, body=None, query_profiles=(), query=None,
                full_response=False, *, skills_payload=None):
        response = asyncio.run(self.send(
            path, method, token, cookie, body, query_profiles, query, skills_payload=skills_payload))
        return response if full_response else response.status_code

    async def send(self, path, method, token=None, cookie=False, body=None, query_profiles=(), query=None,
                   *, skills_payload=None):
        """미들웨어를 한 번 거친 응답이다. 요청 둘을 한 이벤트 루프에서 함께 보낼 때 쓴다."""
        pairs = [("profile", value) for value in query_profiles] + list((query or {}).items())

        class QueryParams:
            def getlist(self, key):
                return [value for name, value in pairs if name == key]

            def keys(self):
                return [name for name, _ in pairs]

        request = types.SimpleNamespace(
            url=types.SimpleNamespace(path=path),
            method=method,
            token=token,
            cookie=cookie,
            state=types.SimpleNamespace(),
            query_params=QueryParams(),
        )

        async def read_json():
            return body

        request.json = read_json

        async def handle(current):
            authenticated = getattr(current.state, "token_authenticated", False)
            if not (authenticated or current.cookie):
                return types.SimpleNamespace(status_code=401)
            if path == "/api/skills" and method == "GET" and skills_payload is not None:
                return types.SimpleNamespace(status_code=200, body=skills_payload)
            if path == "/api/profiles" and method == "POST":
                # 처리기 흉내. 실패 응답이면 아무것도 만들지 않는다.
                if self.handler_status < 400:
                    # Hermes 는 본문에 false 가 없으면 대시보드 profile 의 key 와 모델을 새 profile 로 복사한다.
                    received = json.loads(current._body) if hasattr(current, "_body") else body or {}
                    mirror = not self.handler_reads_mirror or received.get("mirror_credentials", True)
                    for name in self.created_by_handler:
                        self.make_profile(name)
                        env = LAUNCH_ENV if mirror else "# profile secrets\n#OPENAI_API_KEY=\n"
                        (self.root / name / ".env").write_text(env, encoding="utf-8")
                        if self.handler_copies_login:
                            (self.root / name / "auth.json").write_text("{}", encoding="utf-8")
                        if not mirror:
                            (self.root / name / "config.yaml").write_text("{}\n", encoding="utf-8")
                return types.SimpleNamespace(status_code=self.handler_status)
            if path == "/api/config" and method == "PUT":
                if self.handler_status >= 400:
                    return types.SimpleNamespace(status_code=self.handler_status)
                # Hermes 처리기의 deep merge 를 흉내 낸다. 목록은 통째로 바뀐다.
                target = self.root / body["profile"] / "config.yaml"
                saved = yaml.safe_load(target.read_text(encoding="utf-8"))
                for key, value in body["config"].items():
                    saved.setdefault(key, {}).update(value)
                target.write_text(yaml.safe_dump(saved), encoding="utf-8")
                return types.SimpleNamespace(status_code=200)
            if path == "/api/env" and method == "PUT":
                target = self.root / body["profile"] / ".env"
                lines = target.read_text().splitlines() if target.exists() else []
                lines = [line for line in lines if not line.startswith(body["key"] + "=")]
                lines.append(body["key"] + "=" + body["value"])
                target.write_text("\n".join(lines) + "\n", encoding="utf-8")
            return types.SimpleNamespace(status_code=204 if authenticated else 200)

        sent = []

        async def app(scope, receive, send):
            answer = await handle(scope["request"])
            content = json.dumps(answer.body).encode("utf-8") if hasattr(answer, "body") else b""
            await send({"type": "http.response.start", "status": answer.status_code,
                        "headers": [(b"content-length", str(len(content)).encode())]})
            await send({"type": "http.response.body", "body": content})

        async def send(message):
            sent.append(message)

        call_next = FakeInlineNext(app, {"type": "http"}, None, send)
        response = await self.gate(request, call_next)
        if response is FakeInlineNext.SERVED:
            response = Response(sent[1]["body"], status_code=sent[0]["status"])
        elif call_next.called:
            raise RuntimeError("응답을 보낸 뒤 다른 응답을 돌려줬다")
        if isinstance(response, Response):
            # 안쪽 앱의 응답이다. plugin 이 만든 `JSONResponse` 대역처럼 본문을 객체로 읽게 푼다.
            answer = types.SimpleNamespace(status_code=response.status_code, headers=response.headers)
            if response.body:
                answer.body = json.loads(response.body)
            return answer
        return response

    def assert_rolled_back(self, status, deleted=("alice",)):
        self.assertEqual(status, 500)
        self.assertEqual(self.deleted, list(deleted))
        self.assertEqual(sorted(p.name for p in self.root.iterdir()), ["owner"])
        self.assertEqual(self.reloads, [])

    def env_body(self, **overrides):
        body = {"profile": "owner", "key": "MCP_FOS_ASSISTANT_API_KEY", "value": "token-value"}
        body.update(overrides)
        return body

    def toolset_body(self):
        return {
            "profile": "owner",
            "config": {
                # 지금 Control Plane 처럼 web 과 함께 상품 페이지 toolset 을 보낸다.
                "platform_toolsets": {"api_server": ["delegation", "web", "fos-assistant", "fos-product-page"]},
            },
        }

    def disable_code_execution(self, discord=("web",)):
        """운영 owner 처럼 API 목록과 disabled_toolsets 에 code_execution 이 함께 있다."""
        path = self.root / "owner/config.yaml"
        config = yaml.safe_load(path.read_text(encoding="utf-8"))
        config["platform_toolsets"] = {"discord": list(discord),
                                       "api_server": ["code_execution", "delegation", "fos-assistant"]}
        config["agent"] = {"disabled_toolsets": ["memory", "terminal", "code_execution"]}
        path.write_text(yaml.safe_dump(config), encoding="utf-8")
        return path

    def code_execution_body(self, *extra):
        body = self.toolset_body()
        body["config"]["platform_toolsets"]["api_server"] = ["code_execution", "delegation", "fos-assistant", *extra]
        body["sandbox_owner"] = "user-1"
        return body

    def sandbox_policy(self, **changed):
        """검사용 실행 공간 설정이다. 경로와 이름은 모두 임시 값이다."""
        policy = {
            "image": "sandbox-image:test",
            "workspace_root": str(self.sandbox_root),
            "attachment_root": str(self.attachment_root),
            "attachment_agent_root": self.attachment_agent_root,
            "network": "sandbox-net",
            "cpu": 2,
            "memory_mb": 2048,
            "read_only_mounts": ["/srv/shared:/opt/shared"],
            "profiles": {
                "owner": {"read_only_mounts": ["/srv/owner-skills:/opt/owner-skills"]},
                "alice": {"read_only_mounts": ["/srv/alice-skills:/opt/alice-skills"]},
                "blog": {},
            },
        }
        policy.update(changed)
        return {key: value for key, value in policy.items() if value is not None}

    def set_sandbox_policy(self, policy):
        os.environ["FOS_ASSISTANT_SANDBOX"] = policy if isinstance(policy, str) else json.dumps(policy)

    def file_body(self, owner="user-1"):
        body = self.toolset_body()
        body["config"]["platform_toolsets"]["api_server"] = ["delegation", "file", "fos-assistant"]
        if owner is not None:
            body["sandbox_owner"] = owner
        return body

    def connector_output_directory(self, owner, profile, connector=None):
        """정책의 `connector_output_root` 아래 그 profile 의 플러그인 출력 디렉터리다(ADR-20261008 connector-output-files)."""
        directory = "%s/users/%s/%s" % (self.connector_output_root, hashlib.sha256(owner.encode("utf-8")).hexdigest(),
                                        profile)
        return directory if connector is None else "%s/%s" % (directory, connector)

    def expected_terminal(self, owner, mounts, extra_args=("--network=sandbox-net",), cpu=2, memory=2048,
                          profile="owner", connector_output=False, skill_mount=False):
        """`hermes/README.md` 의 「셸 실행 공간」 YAML 을 그대로 옮긴 기대값이다.

        `docker_shared_container_key` 는 그 칸을 뺀 나머지를 키 정렬 JSON 으로 만든 sha256 앞 12자를 붙인다.
        """
        terminal = {
            "backend": "docker",
            "cwd": "/workspace",
            "docker_image": "sandbox-image:test",
            "container_persistent": True,
            "docker_persist_across_processes": True,
            "docker_orphan_reaper": True,
            "docker_mount_cwd_to_workspace": False,
            "docker_run_as_host_user": False,
            "docker_network": True,
            "docker_extra_args": list(extra_args) + ["--label=fos-sandbox-profile=%s" % profile],
            "docker_volumes": [
                "%s/%s:/workspace" % (self.sandbox_root, owner),
                "%s/users/%s:%s/users/%s:ro" % (
                    self.attachment_root,
                    hashlib.sha256(owner.encode("utf-8")).hexdigest(),
                    self.attachment_agent_root,
                    hashlib.sha256(owner.encode("utf-8")).hexdigest(),
                ),
            ] + (["%s:%s:ro" % ((self.connector_output_directory(owner, profile),) * 2)] if connector_output else [])
              + (["%s/%s:%s/%s:ro" % (self.skill_host_root, profile, self.skill_root, profile)] if skill_mount else [])
              + [m + ":ro" for m in mounts],
            "docker_forward_env": [],
            "env_passthrough": [],
            "credential_files": [],
            "container_cpu": cpu,
            "container_memory": memory,
        }
        fingerprint = hashlib.sha256(json.dumps(terminal, sort_keys=True).encode("utf-8")).hexdigest()[:12]
        terminal["docker_shared_container_key"] = "%s-%s-%s" % (profile, owner, fingerprint)
        return terminal

    def save_sandbox_key(self, profile="owner", owner="user-1"):
        """셸 도구를 켜는 저장을 보내고 저장된 컨테이너 키를 돌려준다."""
        body = self.file_body(owner=owner)
        body["profile"] = profile
        self.assertEqual(self.request("/api/config", "PUT", token="valid", body=body), 200)
        saved = yaml.safe_load((self.root / profile / "config.yaml").read_text(encoding="utf-8"))
        return saved["terminal"]["docker_shared_container_key"]

    @staticmethod
    def hermes_save_shape(value):
        """Hermes 의 config 저장이 지우는 빈 dict 를 뺀다. 빈 dict 는 보존할 잎 경로가 아니고 기본값 `{}` 과 같다."""
        if not isinstance(value, dict):
            return value
        return {k: ProfileApiRouteTest.hermes_save_shape(v) for k, v in value.items()
                if not (isinstance(v, dict) and not v)}

    def make_skill_version(self, profile, version, link=None):
        skill = self.skill_root / profile / version / "note"
        skill.mkdir(parents=True)
        (skill / "SKILL.md").write_text("---\nname: note\ndescription: x\n---\nbody\n", encoding="utf-8")
        if link:
            os.symlink(link, skill / "leak.md")
        return str(self.skill_root / profile / version)

    def skills_body(self, dirs, toolsets=None):
        config = {"skills": {"external_dirs": dirs}}
        if toolsets is not None:
            config["platform_toolsets"] = {"api_server": toolsets}
        return {"profile": "owner", "config": config}

    def saved_config(self):
        return yaml.safe_load((self.root / "owner/config.yaml").read_text(encoding="utf-8"))
