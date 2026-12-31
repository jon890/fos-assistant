"""dashboard-profile-api 의 profiles 분기를 검사한다."""

import asyncio
import json
import os
import pathlib
import shutil
import sys
from unittest import mock
import yaml
import shared_path  # noqa: F401
from plugin_loading import set_plugin
from dashboard_profile_api_support import MCP_URL, fake_platform_tools
import dashboard_profile_api_support as support

# 새 profile 에 함께 넣을 env 이름을 운영이 적는 환경 변수다.
SHARED_ENV = "FOS_ASSISTANT_PROFILE_SHARED_ENV"
# 테스트 플러그인이 사용자에게 받는 칸의 env 이름이다.
DEMO_FIELD_ENV = "DEMO_TOKEN"
# Control Plane 이 발급하는 토큰과 같은 base64url 모양이다.
TOKEN = "Abc_def-0123456789abcdefghijklmnopqrstuvwxy"


class ProfileApiProfilesTest(support.ProfileApiRouteTest):
    def test_model_defaults_only_returns_public_fields(self):
        path = self.root / "owner/config.yaml"
        config = yaml.safe_load(path.read_text(encoding="utf-8"))
        config["agent"]["reasoning_effort"] = "medium"
        config["secret"] = "must-not-return"
        path.write_text(yaml.safe_dump(config), encoding="utf-8")
        response = self.request("/api/profiles/owner/model-defaults", "GET", token="valid", full_response=True)
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.body, {"provider": "openai-codex", "model": "gpt-5.6-sol", "reasoningEffort": "medium"})

    def test_model_defaults_requires_control_plane_token(self):
        self.assertEqual(self.request("/api/profiles/owner/model-defaults", "GET", cookie=True), 401)
        self.assertEqual(self.request("/api/profiles/owner/model-defaults", "GET", token="invalid"), 401)

    def test_model_defaults_reads_default_without_allowing_writes(self):
        self.make_profile("default")
        response = self.request("/api/profiles/default/model-defaults", "GET", token="valid", full_response=True)
        self.assertEqual(response.status_code, 200)
        self.assertIsNone(response.body["reasoningEffort"])
        self.assertEqual(self.request("/api/profiles/default", "DELETE", token="valid"), 401)
        self.assertEqual(self.request("/api/profiles/missing/model-defaults", "GET", token="valid"), 404)

    def test_create_writes_template_with_its_default_model(self):
        """새 profile 은 틀의 기본 모델(이름만 있는 제공자)과 내장 위임을 뺀 기본 도구 목록을 쓴다."""
        # 틀을 쓰기 전에는 넓게 열린다. 흉내가 실제로 차이를 내는지 먼저 본다.
        self.assertIn("terminal", fake_platform_tools({}, "api_server"))

        self.assertEqual(self.create(), 200)

        config = yaml.safe_load((self.root / "alice/config.yaml").read_text(encoding="utf-8"))
        template = yaml.safe_load(self.template.read_text(encoding="utf-8"))
        self.assertEqual(config["model"], {"default": "fos-unselected", "provider": "fos-unselected"})
        self.assertIn("fos-unselected", config["providers"])
        self.assertEqual(config["platform_toolsets"], template["platform_toolsets"])
        self.assertEqual(config["agent"], template["agent"])
        self.assertEqual(
            fake_platform_tools(config, "api_server"), {"fos-assistant", "fos-attachments"}
        )
        self.assertTrue((self.root / "alice/.no-bundled-skills").is_file())
        self.assertEqual(self.deleted, [])

    def test_create_registers_control_plane_mcp_and_signing_plugin(self):
        """profile 을 만들면 control plane MCP 와 서명 plugin 을 등록한다."""
        self.assertEqual(self.create(), 200)
        profile = self.root / "alice"
        config = yaml.safe_load((profile / "config.yaml").read_text(encoding="utf-8"))
        server = config["mcp_servers"]["fos-assistant"]
        self.assertEqual(server["url"], MCP_URL)
        # 토큰 원문은 틀에 없다. Control Plane 이 PUT /api/env 로 넣는다.
        self.assertEqual(server["headers"], {"Authorization": "Bearer ${MCP_FOS_ASSISTANT_API_KEY}"})
        self.assertEqual(config["plugins"]["enabled"], ["fos-ctx"])
        self.assertEqual(config["plugins"]["entries"]["fos-ctx"], {"allow_tool_override": False})
        source = self.profile_plugins / "fos-ctx"
        copied = profile / "plugins/fos-ctx"
        self.assertEqual(sorted(p.name for p in copied.iterdir()),
                         sorted(p.name for p in source.iterdir() if p.name != "__pycache__"))
        for name in ("__init__.py", "plugin.yaml"):
            self.assertEqual((copied / name).read_bytes(), (source / name).read_bytes())
            self.assertEqual((copied / name).stat().st_mode & 0o777, 0o644)
        self.assertEqual(copied.stat().st_mode & 0o777, 0o755)
        marker = json.loads((profile / ".fos-assistant-managed").read_text(encoding="utf-8"))
        self.assertEqual(marker["created_by"], "fos-assistant-control-plane")
        self.assertEqual(self.reloads, [("/opt/data", str(profile))])

    def test_create_writes_mcp_token_before_gateway_reload(self):
        """만들기 본문의 mcp_token 은 gateway 가 다시 읽기 전에 .env 에 있어 첫 MCP 연결이 토큰을 쓴다."""
        control = sys.modules["gateway.control_socket"]
        original = control.reload_gateway_plugins
        seen = []

        def reload_and_look(home, profile_home=None):
            # 다시 읽기는 그 자리에서 MCP 에 붙는다. 이때 토큰이 없으면 Hermes 가 다시 붙기를 미룬다.
            env = pathlib.Path(profile_home) / ".env"
            seen.append(env.read_text(encoding="utf-8") if env.exists() else "")
            return original(home, profile_home=profile_home)

        control.reload_gateway_plugins = reload_and_look
        try:
            self.assertEqual(self.create({"name": "alice", "no_skills": True, "mcp_token": TOKEN}), 200)
        finally:
            control.reload_gateway_plugins = original
        self.assertEqual([name for name, _ in self.env_values(seen[0])], ["MCP_FOS_ASSISTANT_API_KEY"])
        self.assertIn("MCP_FOS_ASSISTANT_API_KEY=%s\n" % TOKEN, seen[0])
        env = self.root / "alice/.env"
        self.assertEqual(env.stat().st_mode & 0o777, 0o600)

    def test_create_keeps_other_env_lines_when_writing_mcp_token(self):
        """처리기가 남긴 .env 줄은 두고 같은 이름의 옛 줄만 바꾼다."""
        env_lines = "OTHER=1\nMCP_FOS_ASSISTANT_API_KEY=old\nLAST=2"
        plugin_write = self.plugin._write_mcp_token
        profile = self.root / "bob"
        profile.mkdir()
        (profile / ".env").write_text(env_lines, encoding="utf-8")
        plugin_write(profile, TOKEN)
        self.assertEqual((profile / ".env").read_text(encoding="utf-8"),
                         "OTHER=1\nLAST=2\nMCP_FOS_ASSISTANT_API_KEY=%s\n" % TOKEN)

    def test_create_rejects_bad_mcp_token_before_handler(self):
        """mcp_token 이 모양에 맞지 않거나 판정 profile 에 오면 handler 를 부르기 전에 거절한다."""
        for label, body in (
            ("not string", {"name": "alice", "mcp_token": 1}),
            ("short", {"name": "alice", "mcp_token": "abc"}),
            ("newline", {"name": "alice", "mcp_token": TOKEN + "\nOTHER=x"}),
            ("judge", {"name": "alice", "kind": "judge", "mcp_token": TOKEN}),
        ):
            with self.subTest(label=label):
                self.assertEqual(self.create(body), 400)
                self.assertEqual(sorted(p.name for p in self.root.iterdir()), ["owner"])

    def env_values(self, text):
        """`.env` 본문에서 값이 있는 줄의 이름과 값이다."""
        return [tuple(line.split("=", 1)) for line in text.splitlines() if "=" in line and not line.startswith("#")]

    def created_env(self):
        return self.env_values((self.root / "alice/.env").read_text(encoding="utf-8"))

    def test_create_without_mcp_token_leaves_env_to_control_plane(self):
        """토큰 없이 만들면 .env 에 값을 쓰지 않는다. 옛 Control Plane 이 뒤에 PUT /api/env 로 넣는다."""
        self.assertEqual(self.create(), 200)
        self.assertEqual(self.created_env(), [])

    def test_create_does_not_copy_dashboard_credentials(self):
        """새 에이전트 profile 의 .env 에는 MCP 토큰만 있고 대시보드 profile 의 AI, 검색, 도구 key 는 없다."""
        self.assertEqual(self.create({"name": "alice", "no_skills": True, "mcp_token": TOKEN}), 200)
        self.assertEqual(self.created_env(), [("MCP_FOS_ASSISTANT_API_KEY", TOKEN)])

    def test_create_judge_does_not_copy_dashboard_credentials(self):
        """판정 profile 은 허용 목록이 있어도 key 를 받지 않는다."""
        with mock.patch.dict(os.environ, {SHARED_ENV: "TAVILY_API_KEY"}):
            self.assertEqual(self.create({"name": "alice", "no_skills": True, "kind": "judge"}), 200)
        self.assertEqual(self.created_env(), [])

    def test_create_adds_only_allowed_shared_env(self):
        """운영이 허용한 이름만 대시보드 profile 에서 옮기고, 원본에 없는 이름은 건너뛴다."""
        with mock.patch.dict(os.environ, {SHARED_ENV: "TAVILY_API_KEY, MISSING_KEY"}):
            self.assertEqual(self.create({"name": "alice", "no_skills": True, "mcp_token": TOKEN}), 200)
        self.assertEqual(self.created_env(), [("TAVILY_API_KEY", '"fake search#1"'),
                                              ("MCP_FOS_ASSISTANT_API_KEY", TOKEN)])
        self.assertEqual((self.root / "alice/.env").stat().st_mode & 0o777, 0o600)

    def test_create_reads_shared_env_like_hermes(self):
        """사람이 적은 줄 끝 주석은 값에 들어가지 않는다."""
        with mock.patch.dict(os.environ, {SHARED_ENV: "EXA_API_KEY"}):
            self.assertEqual(self.create(), 200)
        self.assertEqual(self.created_env(), [("EXA_API_KEY", "fake-exa")])

    def test_create_warns_about_skipped_shared_env_without_values(self):
        """원본에 없어 건너뛴 이름은 경고로 남기고, 옮긴 값은 로그에 없다."""
        profiles = sys.modules[self.plugin.__name__ + ".profiles"]
        with mock.patch.dict(os.environ, {SHARED_ENV: "EXA_API_KEY,MISSING_KEY"}), \
                mock.patch.object(profiles.logger, "warning") as warning:
            self.assertEqual(self.create(), 200)
        logged = [call.args[0] % call.args[1:] for call in warning.call_args_list]
        self.assertEqual(len([line for line in logged if "MISSING_KEY" in line]), 1)
        self.assertNotIn("EXA_API_KEY", "".join(logged))
        self.assertNotIn("fake-exa", "".join(logged))

    def test_create_removes_profile_that_got_a_login_file(self):
        """Hermes 가 로그인 파일을 복사했으면 .env 가 비어 있어도 만든 profile 을 지운다."""
        self.handler_copies_login = True
        self.assert_rolled_back(self.create())

    def test_create_refuses_reserved_or_malformed_shared_env(self):
        """profile 마다 달라야 하는 key 나 모양이 틀린 이름을 허용 목록에 적으면 만든 profile 을 지운다."""
        for names in ("API_SERVER_KEY", "API_SERVER_ENABLED", "API_SERVER_HOST", "API_SERVER_PORT",
                      "HERMES_DASHBOARD_PROFILE_API_SECRET", "MCP_FOS_ASSISTANT_API_KEY", "bad-name"):
            with self.subTest(names=names), mock.patch.dict(os.environ, {SHARED_ENV: names}):
                self.deleted.clear()
                self.assert_rolled_back(self.create())

    def refused_shared_env(self, names, declarations=support.ROOT / "model-providers"):
        """허용 목록이 `names` 일 때 만들기가 되돌려지는지 보고, 남은 오류 로그를 돌려준다."""
        profiles = sys.modules[self.plugin.__name__ + ".profiles"]
        self.deleted.clear()
        with mock.patch.dict(os.environ, {SHARED_ENV: names}), \
                mock.patch.object(profiles, "DECLARATION_ROOT", declarations), \
                mock.patch.object(profiles.logger, "error") as error:
            self.assert_rolled_back(self.create())
        return "\n".join(call.args[0] % call.args[1:] for call in error.call_args_list)

    def test_create_refuses_provider_token_in_shared_env(self):
        """개인 구독 토큰의 이름을 허용 목록에 적으면 만들기를 거절하고 까닭을 로그에 남긴다."""
        self.assertIn("넣을 수 없는 이름이 있다", self.refused_shared_env("CLAUDE_CODE_OAUTH_TOKEN"))

    def test_create_refuses_connector_field_in_shared_env(self):
        """플러그인 칸의 이름은 그 플러그인의 운영자 값이 빠져 카탈로그에 없어도 거절하고 까닭을 로그에 남긴다."""
        self.connector_environment({support.DEMO: str(support.DEMO_CONNECTOR)})
        self.assertIn("넣을 수 없는 이름이 있다", self.refused_shared_env(DEMO_FIELD_ENV))

    def broken_connector(self):
        """선언 파일이 JSON 이 아닌 플러그인을 운영 목록에 올린다."""
        broken = self.root.parent / "broken-connector"
        shutil.copytree(support.DEMO_CONNECTOR, broken)
        (broken / "connector.json").write_text("{", encoding="utf-8")
        self.connector_environment({support.DEMO: str(broken)})

    def test_create_refuses_shared_env_when_connector_declaration_is_unreadable(self):
        """플러그인 선언을 읽지 못하면 그 칸의 이름이든 다른 이름이든 확인할 수 없어 거절하고 까닭을 로그에 남긴다."""
        self.broken_connector()
        for names in (DEMO_FIELD_ENV, "TAVILY_API_KEY"):
            with self.subTest(names=names):
                self.assertIn("플러그인 선언을 읽지 못해", self.refused_shared_env(names))

    def bundled_connector(self, name="bundled-notes"):
        """묶음 루트에 manifest 만 있는 플러그인 디렉터리를 두고 그 루트를 환경 변수로 준다."""
        bundle = self.root.parent / "connector-bundle"
        manifest = bundle / name / ".claude-plugin/plugin.json"
        manifest.parent.mkdir(parents=True)
        environ = mock.patch.dict(os.environ, {"FOS_ASSISTANT_CONNECTOR_AGENT_ROOT": str(bundle)})
        environ.start()
        self.addCleanup(environ.stop)
        return manifest

    def test_create_refuses_shared_env_when_bundled_manifest_is_unreadable(self):
        """묶음의 plugin.json 이 깨졌거나 이름이 디렉터리와 다르면 만들기를 거절하고, 카탈로그 목록은 그 플러그인만 뺀다."""
        self.connector_environment({support.DEMO: str(support.DEMO_CONNECTOR)})
        manifest = self.bundled_connector()
        for label, text in (("broken", "{"), ("other name", '{"name": "another"}')):
            with self.subTest(label):
                manifest.write_text(text, encoding="utf-8")
                self.assertIn("플러그인 선언을 읽지 못해", self.refused_shared_env("TAVILY_API_KEY"))
                self.assertEqual(set(self.plugin._connector_roots()), {support.DEMO})

    def test_create_refuses_shared_env_when_bundled_directory_is_linked(self):
        """묶음의 플러그인 디렉터리가 링크라 목록에서 빠지면, 그 링크가 끊어졌어도 만들기를 거절한다."""
        directory = self.bundled_connector().parents[1]
        outside = self.root.parent / "outside"
        directory.rename(outside)
        for label, target in (("linked", outside), ("dangling", self.root.parent / "gone")):
            with self.subTest(label):
                directory.unlink(missing_ok=True)
                directory.symlink_to(target, target_is_directory=True)
                self.assertIn("플러그인 선언을 읽지 못해", self.refused_shared_env("TAVILY_API_KEY"))

    def test_create_refuses_shared_env_when_connector_list_is_unreadable(self):
        """플러그인 목록 전체가 JSON 이 아니거나, 항목 하나의 모양이 틀리거나, 묶음 루트를 열지 못하면 거절한다."""
        for label, values in (
            ("not json", {"FOS_ASSISTANT_CONNECTOR_ROOTS": "not json"}),
            ("bad entry", {"FOS_ASSISTANT_CONNECTOR_ROOTS": '{"x": "relative"}'}),
            ("missing bundle", {"FOS_ASSISTANT_CONNECTOR_AGENT_ROOT": str(self.root.parent / "missing")}),
        ):
            with self.subTest(label), mock.patch.dict(os.environ, values):
                self.assertIn("플러그인 선언을 읽지 못해", self.refused_shared_env("TAVILY_API_KEY"))

    def test_create_refuses_shared_env_when_standard_connector_is_unusable(self):
        """선언 파일이 없는 플러그인은 MCP 정의가 깨졌거나 디렉터리가 없으면 칸을 알 수 없어 거절한다."""
        standard = self.root.parent / "standard-notes"
        (standard / ".claude-plugin").mkdir(parents=True)
        (standard / ".claude-plugin/plugin.json").write_text('{"name": "standard-notes"}', encoding="utf-8")
        (standard / ".mcp.json").write_text("{", encoding="utf-8")
        for label, root in (("broken mcp", standard), ("missing directory", self.root.parent / "gone")):
            with self.subTest(label), mock.patch.dict(
                    os.environ, {"FOS_ASSISTANT_CONNECTOR_ROOTS": json.dumps({"standard-notes": str(root)})}):
                self.assertIn("플러그인 선언을 읽지 못해", self.refused_shared_env("TAVILY_API_KEY"))

    def test_create_reads_fields_of_a_working_standard_connector(self):
        """선언 파일이 없어도 카탈로그에 오른 플러그인이면 만들기에 성공하고, 그 플러그인의 칸 이름은 거절한다."""
        standard = self.root.parent / "standard-notes"
        (standard / ".claude-plugin").mkdir(parents=True)
        (standard / "skills").mkdir()
        (standard / ".claude-plugin/plugin.json").write_text('{"name": "standard-notes"}', encoding="utf-8")
        (standard / ".mcp.json").write_text(json.dumps({"mcpServers": {"notes": {
            "command": "node", "args": [], "env": {"NOTES_TOKEN": "${NOTES_TOKEN}"}}}}), encoding="utf-8")
        self.connector_environment({"standard-notes": str(standard)})
        self.assertIn("넣을 수 없는 이름이 있다", self.refused_shared_env("NOTES_TOKEN"))
        with mock.patch.dict(os.environ, {SHARED_ENV: "TAVILY_API_KEY"}):
            self.assertEqual(self.create(), 200)

    def test_create_refuses_shared_env_when_provider_declaration_is_unreadable(self):
        """provider.json 이 깨졌거나 모양이 틀리거나 선언 디렉터리가 없으면 토큰 이름을 알 수 없어 거절한다."""
        declarations = self.root.parent / "declarations"
        path = declarations / "claude-subscription/provider.json"
        path.parent.mkdir(parents=True)
        source = json.loads((support.ROOT / "model-providers/claude-subscription/provider.json").read_text(encoding="utf-8"))
        del source["modelIdPattern"]
        for label, root, text in (("broken", declarations, "{"), ("malformed", declarations, json.dumps(source)),
                                  ("missing", self.root.parent / "no-declarations", "{")):
            with self.subTest(label):
                path.write_text(text, encoding="utf-8")
                self.assertIn("제공자 선언을 읽지 못해", self.refused_shared_env("CLAUDE_CODE_OAUTH_TOKEN", root))

    def test_create_accepts_shared_env_when_every_declaration_is_read(self):
        """목록과 묶음의 플러그인, 제공자 선언을 모두 읽으면 허용한 이름을 옮기고 만들기에 성공한다."""
        self.connector_environment({support.DEMO: str(support.DEMO_CONNECTOR)})
        manifest = self.bundled_connector()
        manifest.write_text('{"name": "bundled-notes"}', encoding="utf-8")
        (manifest.parents[1] / "assistant.json").write_text(
            '{"fields": [{"env": "BUNDLED_TOKEN"}]}', encoding="utf-8")
        with mock.patch.dict(os.environ, {SHARED_ENV: "TAVILY_API_KEY"}):
            self.assertEqual(self.create(), 200)
        self.assertEqual([name for name, _ in self.created_env()], ["TAVILY_API_KEY"])

    def test_create_ignores_unreadable_connector_declaration_without_shared_env(self):
        """허용 목록이 비어 있으면 읽지 못한 플러그인 선언이 새 profile 만들기를 막지 않는다."""
        self.broken_connector()
        with mock.patch.dict(os.environ, {SHARED_ENV: ""}):
            self.assertEqual(self.create(), 200)

    def test_create_refuses_reference_value_in_shared_env(self):
        """다른 이름을 가리키는 값은 새 profile 에서 비므로 거절하고, 로그에 값은 남기지 않는다."""
        logged = self.refused_shared_env("REFERENCE_KEY")
        self.assertIn("다른 이름의 참조가 있어", logged)
        self.assertNotIn("prefix-", logged)

    def test_create_removes_profile_when_hermes_still_copies_credentials(self):
        """Hermes 가 복사 끄기를 따르지 않으면 key 가 든 profile 을 남기지 않고 지운다."""
        self.handler_reads_mirror = False
        self.assert_rolled_back(self.create())

    def test_create_does_not_accept_mirror_choice_from_caller(self):
        """부르는 쪽은 복사 여부를 고르지 못한다."""
        self.assertEqual(self.create({"name": "alice", "mirror_credentials": True}), 400)
        self.assertFalse((self.root / "alice").exists())

    def test_create_succeeds_when_gateway_does_not_reload(self):
        """gateway 가 다시 읽지 않아도 profile 생성은 성공한다."""
        type(self).reload_fails = True
        self.assertEqual(self.create(), 200)
        self.assertTrue((self.root / "alice/.fos-assistant-managed").is_file())

    def test_create_asks_reload_again_until_gateway_serves_new_profile(self):
        """gateway 가 새 profile 을 아직 받지 않았다고 답하면 다시 물어, 받은 뒤의 다시 읽기로 fos-ctx 가 붙는다."""
        control = sys.modules["gateway.control_socket"]
        original = control.reload_gateway_plugins
        answers = [{"reloaded": False, "error": "home is not served by this gateway"}] * 2

        def not_served_then_reload(home, profile_home=None):
            if answers:
                self.reloads.append((str(home), str(profile_home)))
                return answers.pop(0)
            return original(home, profile_home=profile_home)

        self.addCleanup(set_plugin, self.plugin, "RELOAD_RETRY_INTERVAL", getattr(sys.modules[self.plugin.__name__ + ".profiles"], "RELOAD_RETRY_INTERVAL"))
        set_plugin(self.plugin, "RELOAD_RETRY_INTERVAL", 0)
        control.reload_gateway_plugins = not_served_then_reload
        try:
            self.assertEqual(self.create(), 200)
        finally:
            control.reload_gateway_plugins = original
        self.assertEqual(self.reloads, [("/opt/data", str(self.root / "alice"))] * 3)

    def test_reload_retry_text_matches_hermes_contract(self):
        """다시 묻는 기준 글이 Hermes 소스 계약에 적은 거절 글과 같다. 소스 계약 테스트가 그 글을 Hermes 에서 확인한다."""
        import hermes_contract
        profiles = sys.modules[self.plugin.__name__ + ".profiles"]
        self.assertEqual(profiles.RELOAD_NOT_SERVED, hermes_contract.RELOAD_NOT_SERVED[2])

    def test_create_stops_asking_reload_after_retry_window(self):
        """gateway 가 끝내 새 profile 을 받지 않아도 정한 시간 뒤에는 묻기를 멈추고 만들기는 성공한다."""
        control = sys.modules["gateway.control_socket"]
        original = control.reload_gateway_plugins

        def never_served(home, profile_home=None):
            self.reloads.append((str(home), str(profile_home)))
            return {"reloaded": False, "error": "home is not served by this gateway"}

        self.addCleanup(set_plugin, self.plugin, "RELOAD_RETRY_SECONDS", getattr(sys.modules[self.plugin.__name__ + ".profiles"], "RELOAD_RETRY_SECONDS"))
        set_plugin(self.plugin, "RELOAD_RETRY_SECONDS", 0)
        control.reload_gateway_plugins = never_served
        try:
            self.assertEqual(self.create(), 200)
        finally:
            control.reload_gateway_plugins = original
        self.assertEqual(len(self.reloads), 1)
        self.assertTrue((self.root / "alice/.fos-assistant-managed").is_file())

    def test_create_does_not_ask_reload_again_for_other_refusals(self):
        """받지 않았다는 답 밖의 거절은 다시 묻지 않는다. 다시 물어도 결과가 같다."""
        control = sys.modules["gateway.control_socket"]
        original = control.reload_gateway_plugins

        def other_refusal(home, profile_home=None):
            self.reloads.append((str(home), str(profile_home)))
            return {"reloaded": False, "error": "unknown verb"}

        self.addCleanup(set_plugin, self.plugin, "RELOAD_RETRY_INTERVAL", getattr(sys.modules[self.plugin.__name__ + ".profiles"], "RELOAD_RETRY_INTERVAL"))
        set_plugin(self.plugin, "RELOAD_RETRY_INTERVAL", 0)
        control.reload_gateway_plugins = other_refusal
        try:
            self.assertEqual(self.create(), 200)
        finally:
            control.reload_gateway_plugins = original
        self.assertEqual(len(self.reloads), 1)

    def test_create_removes_profile_when_profile_plugin_is_missing(self):
        """profile 용 plugin 이 없으면 만든 profile 을 지운다."""
        set_plugin(self.plugin, "PROFILE_PLUGIN_DIR", self.root / "missing-plugins")
        self.assert_rolled_back(self.create())

    def test_create_rejects_body_keys_before_handler(self):
        """허용하지 않는 본문 키와 형식은 handler 를 부르기 전에 거절한다."""
        for label, body in (
            ("clone_from", {"name": "alice", "clone_from": "owner"}),
            ("clone_all", {"name": "alice", "clone_all": True}),
            ("no name", {"no_skills": True}),
            ("no_skills type", {"name": "alice", "no_skills": "yes"}),
            ("not object", ["alice"]),
        ):
            with self.subTest(label=label):
                self.assertEqual(self.create(body), 400)
                self.assertEqual(sorted(p.name for p in self.root.iterdir()), ["owner"])
        self.assertEqual(self.create({"name": "alice", "no_skills": True, "description": "x"}), 200)

    def test_create_judge_profile_writes_judge_template_without_plugins(self):
        """kind 가 judge 면 판정 틀을 쓰고 plugin 없이 API 도구가 빈 profile 을 만든다."""
        self.assertEqual(self.create({"name": "alice", "no_skills": True, "kind": "judge"}), 200)

        profile = self.root / "alice"
        config = yaml.safe_load((profile / "config.yaml").read_text(encoding="utf-8"))
        self.assertEqual(config["model"], {"default": "fos-unselected", "provider": "fos-unselected"})
        self.assertEqual(config["mcp_servers"], {})
        self.assertEqual(fake_platform_tools(config, "api_server"), set())
        self.assertFalse((profile / "plugins").exists())
        self.assertTrue((profile / ".no-bundled-skills").is_file())
        self.assertEqual(self.deleted, [])
        readiness = self.request("/api/profiles/alice/judge-readiness", "GET", token="valid", full_response=True)
        self.assertEqual(readiness.body, {"version": 1, "ready": True})

    def scoped_platform_tools(self, seen):
        """공유 gateway 처럼 scope 없이 비밀값을 읽으면 예외를 내는 도구 계산이다. 계산할 때의 scope 를 seen 에 남긴다."""
        class UnscopedSecretError(RuntimeError):
            pass

        def calculate(config, platform):
            seen.append(self.scope["profile"])
            if self.scope["profile"] is None:
                raise UnscopedSecretError("secret read without a profile scope")
            return fake_platform_tools(config, platform)

        return calculate

    def test_judge_profile_computes_tools_inside_its_secret_scope(self):
        """판정 profile 을 만들고 준비를 볼 때 도구 계산을 그 profile 의 secret scope 안에서 부른다(multiplex gateway 의 UnscopedSecretError 회귀)."""
        for name in ("alice", "current"):
            with self.subTest(name=name):
                seen = []
                self.created_by_handler = [name]
                self.tools._get_platform_tools = self.scoped_platform_tools(seen)
                self.assertEqual(self.create({"name": name, "no_skills": True, "kind": "judge"}), 200)
                self.assertEqual(self.deleted, [])
                readiness = self.request("/api/profiles/%s/judge-readiness" % name, "GET", token="valid",
                                         full_response=True)
                self.assertEqual(readiness.status_code, 200)
                self.assertEqual(readiness.body, {"version": 1, "ready": True})
                # `current` 는 Hermes 가 대시보드 자신의 별칭으로 푸는 이름이다. 그래도 설정을 읽은 profile 의 scope 여야 한다.
                self.assertEqual(seen, [name, name])
                self.assertIsNone(self.scope["profile"])

    def test_judge_profile_stays_toolless_when_xai_key_is_visible(self):
        """그 profile 범위에 xAI key 가 보여 Hermes 가 x_search 를 더해도, 판정 틀이 끄므로 판정 profile 이 만들어지고 준비된다."""
        def with_xai(config, platform):
            # Hermes 는 복합 toolset 계산에서 x_search 를 더하고 disabled_toolsets 를 마지막에 뺀다.
            enabled = fake_platform_tools({**config, "agent": {}}, platform) | {"x_search"}
            return enabled - set((config.get("agent") or {}).get("disabled_toolsets") or [])

        self.tools._get_platform_tools = with_xai
        self.assertEqual(self.create({"name": "alice", "no_skills": True, "kind": "judge"}), 200)
        readiness = self.request("/api/profiles/alice/judge-readiness", "GET", token="valid", full_response=True)
        self.assertEqual(readiness.body, {"version": 1, "ready": True})

    def test_judge_readiness_skips_secret_scope_for_agent_profile(self):
        """설정만으로 판정 profile 이 아닌 에이전트 profile 은 비밀값 범위를 열지 않고 준비되지 않았다고 답한다."""
        seen = []
        self.tools._get_platform_tools = self.scoped_platform_tools(seen)
        response = self.request("/api/profiles/owner/judge-readiness", "GET", token="valid", full_response=True)
        self.assertEqual(response.body, {"version": 1, "ready": False})
        self.assertEqual(seen, [])

    def test_judge_scope_restores_outer_scope_after_failure(self):
        """도구 계산이 실패해도 판정 profile 의 scope 를 나가며 바깥 scope 를 되돌린다."""
        config_path = self.root / "owner/config.yaml"
        config_path.write_text(self.judge_template.read_text(encoding="utf-8"), encoding="utf-8")

        def broken(config, platform):
            self.assertEqual(self.scope["profile"], "owner")
            raise KeyError("platform")

        self.tools._get_platform_tools = broken
        self.scope["profile"] = "outer"
        try:
            self.assertEqual(self.request("/api/profiles/owner/judge-readiness", "GET", token="valid"), 503)
            self.assertEqual(self.scope["profile"], "outer")
        finally:
            self.scope["profile"] = None

    def test_create_judge_profile_removes_profile_when_tools_open(self):
        """판정 profile 에 도구가 하나라도 열리면 만든 profile 을 지우고 500 이다."""
        self.tools._get_platform_tools = lambda config, platform: {"web"}
        self.assert_rolled_back(self.create({"name": "alice", "no_skills": True, "kind": "judge"}))

    def test_create_rejects_unknown_kind_before_handler(self):
        """kind 는 judge 만 받는다."""
        self.assertEqual(self.create({"name": "alice", "kind": "agent"}), 400)
        self.assertFalse((self.root / "alice").exists())

    def test_judge_readiness_requires_token_and_reports_unsafe_profile(self):
        """준비 확인은 Control Plane 토큰만 받고, 에이전트 profile 이나 기억이 켜진 profile 은 준비되지 않았다고 답한다."""
        route = "/api/profiles/owner/judge-readiness"
        self.assertEqual(self.request(route, "GET", cookie=True), 401)
        self.assertEqual(self.request(route, "GET", token="invalid"), 401)
        self.assertEqual(self.request(route, "GET", token="valid", full_response=True).body, {"version": 1, "ready": False})
        self.assertEqual(self.request("/api/profiles/missing/judge-readiness", "GET", token="valid"), 404)
        config_path = self.root / "owner/config.yaml"
        template = yaml.safe_load(self.judge_template.read_text(encoding="utf-8"))
        config_path.write_text(yaml.safe_dump(template), encoding="utf-8")
        self.assertTrue(self.request(route, "GET", token="valid", full_response=True).body["ready"])
        for section, key, unsafe in (("memory", "memory_enabled", True), ("memory", "provider", "external"),
                                     ("platform_toolsets", "api_server", ["no_mcp", "web"])):
            changed = json.loads(json.dumps(template))
            changed[section][key] = unsafe
            config_path.write_text(yaml.safe_dump(changed), encoding="utf-8")
            self.assertFalse(self.request(route, "GET", token="valid", full_response=True).body["ready"], key)

    def test_create_with_two_new_names_removes_both(self):
        """새 이름 둘로 만들면 두 profile 을 모두 지운다."""
        self.created_by_handler = ["alice", "carol"]
        self.assert_rolled_back(self.create(), deleted=("alice", "carol"))

    def test_create_without_template_removes_profile(self):
        """템플릿이 없으면 만든 profile 을 지운다."""
        set_plugin(self.plugin, "TEMPLATE_PATH", self.root / "missing.yaml.template")
        self.assert_rolled_back(self.create())

    def test_create_removes_profile_when_forbidden_toolset_remains(self):
        """금지된 toolset 이 남아 있으면 만든 profile 을 지운다."""
        self.tools._get_platform_tools = lambda config, platform: {"delegation", "terminal"}
        self.assert_rolled_back(self.create())

    def test_create_removes_profile_when_calculation_fails(self):
        """유효 toolset 계산이 실패하면 만든 profile 을 지운다."""
        def broken(config, platform):
            raise KeyError("platform")

        self.tools._get_platform_tools = broken
        self.assert_rolled_back(self.create())

    def test_create_removes_profile_when_calculator_cannot_be_imported(self):
        """계산기를 불러오지 못하면 만든 profile 을 지운다."""
        # Hermes 를 올려 내부 함수 이름이 바뀐 경우다. 넓게 열린 profile 을 남기지 않는다.
        del self.tools._get_platform_tools
        self.assert_rolled_back(self.create())

    def test_create_is_refused_before_handler_when_list_fails(self):
        """기존 profile 목록을 읽지 못하면 handler 를 부르기 전에 생성을 거절한다."""
        type(self).list_fails = True
        self.assertEqual(self.create(), 500)
        self.assertEqual(sorted(p.name for p in self.root.iterdir()), ["owner"])
        self.assertEqual(self.deleted, [])

    def failed_creation(self, failure, publish=(), name="alice"):
        original = (self.root / "owner/config.yaml").read_bytes()
        body = {"name": name, "mcp_token": TOKEN, "description": "요청한 설명"}
        saved = {}
        collect = self.plugin.routes._collected_response

        async def fail(*args):
            # 첫 목록 조회와 실패 사이에 다른 프로세스가 profile 을 공개한다.
            for target in publish:
                self.make_profile(target)
                directory = self.root / target
                (directory / "profile.yaml").write_text("description: 다른 사용자의 설명\n", encoding="utf-8")
                for file in directory.iterdir():
                    saved[file] = file.read_bytes()
            if isinstance(failure, int):
                self.handler_status = failure
                return await collect(*args)
            raise failure

        with mock.patch.object(self.plugin.routes, "_collected_response", fail), \
                mock.patch.object(self.plugin.profiles, "logger") as log, \
                mock.patch.object(self.profiles, "delete_profile") as remove:
            if isinstance(failure, int):
                self.assertEqual(self.create(body), failure)
            else:
                with self.assertRaises(type(failure)) as caught:
                    self.create(body)
                self.assertIs(caught.exception, failure)
        remove.assert_not_called()
        self.assertEqual(self.reloads, [])
        self.assertEqual((self.root / "owner/config.yaml").read_bytes(), original)
        for file, content in saved.items():
            self.assertEqual(file.read_bytes(), content)
        logged = str(log.mock_calls)
        for value in (name, TOKEN, "carol", str(self.root), body["description"], "다른 사용자의 설명"):
            self.assertNotIn(value, logged)
        return log

    def test_create_exception_after_publish(self):
        """예외가 나도 다른 프로세스가 만든 동명 profile 의 설정과 설명을 보존한다."""
        log = self.failed_creation(RuntimeError(str(self.root)), ["alice"])
        self.assertIn("생성 주체를 알 수 없다", str(log.warning.call_args))

    def test_create_cancel_after_publish(self):
        """요청이 취소돼도 다른 프로세스가 만든 동명 profile 을 보존하고 원래 취소를 전달한다."""
        log = self.failed_creation(asyncio.CancelledError(TOKEN), ["alice"])
        self.assertIn("생성 주체를 알 수 없다", str(log.warning.call_args))

    def test_create_cancel_with_concurrent_publish(self):
        """취소 때 요청한 이름과 다른 이름이 함께 생기면 경합 가능성을 알리고 모두 보존한다."""
        log = self.failed_creation(asyncio.CancelledError(TOKEN), ["alice", "carol"])
        self.assertIn("여러 이름", str(log.warning.call_args))

    def test_create_duplicate(self):
        """이미 있는 이름으로 다시 요청한 경우 다른 이름이 생겨도 미완성으로 경고하지 않는다."""
        log = self.failed_creation(FileExistsError(TOKEN), ["carol"], name="owner")
        log.warning.assert_not_called()
        self.assertIn("이미 있던", str(log.debug.call_args))

    def test_create_only_unrelated_publish(self):
        """다른 요청의 이름만 새로 보이면 미완성으로 경고하지 않는다."""
        log = self.failed_creation(RuntimeError(TOKEN), ["carol"])
        log.warning.assert_not_called()
        self.assertIn("다른 이름만", str(log.debug.call_args))

    def test_create_list_failure_after_exception(self):
        """생성 예외 뒤 목록을 읽지 못하면 조회 실패를 알리고 처음 예외를 유지한다."""
        with mock.patch.object(self.profiles, "list_profile_names", side_effect=[["owner"], OSError(TOKEN)]):
            log = self.failed_creation(RuntimeError(TOKEN), ["alice"])
        self.assertIn("목록을 읽지 못했다", str(log.error.call_args))
        log.warning.assert_not_called()

    def test_create_diagnostic_failure_preserves_cancel(self):
        """진단 로그를 쓰지 못해도 처음 취소를 그대로 전달한다."""
        failure = asyncio.CancelledError()
        with mock.patch.object(self.plugin.routes, "_collected_response", side_effect=failure), \
                mock.patch.object(self.plugin.profiles.logger, "debug", side_effect=OSError()), \
                self.assertRaises(asyncio.CancelledError) as caught:
            self.create({"name": "owner"})
        self.assertIs(caught.exception, failure)

    def test_create_http_failure_after_publish(self):
        """처리기가 500으로 답하면 동명 profile 을 보존하고 요청값 없이 경고한다."""
        log = self.failed_creation(500, ["alice"])
        self.assertIn("생성 주체를 알 수 없다", str(log.warning.call_args))

    def test_template_cleanup_failure(self):
        """설정 틀 적용 뒤 정리까지 실패하면 오류를 기록하고 500을 유지한다."""
        self.handler_copies_login = True
        with mock.patch.object(self.profiles, "delete_profile", side_effect=OSError()) as remove, \
                mock.patch.object(self.plugin.profiles.logger, "exception") as log:
            self.assertEqual(self.create(), 500)
        remove.assert_called_once_with("alice", yes=True)
        self.assertIn("지우지 못했다", str(log.call_args))
        self.assertTrue((self.root / "alice").is_dir())

    def test_config_exception_restores_original(self):
        """설정 수정 처리기가 예외를 내면 먼저 쓴 설정을 원래대로 복구하고 예외를 유지한다."""
        config = self.disable_code_execution()
        before = config.read_bytes()
        failure = RuntimeError()

        async def fail(*args):
            self.assertNotEqual(config.read_bytes(), before)
            raise failure

        with mock.patch.object(self.plugin.routes, "_collected_response", fail), \
                self.assertRaises(RuntimeError) as caught:
            self.request("/api/config", "PUT", token="valid", body=self.code_execution_body())
        self.assertIs(caught.exception, failure)
        self.assertEqual(config.read_bytes(), before)

    def test_create_passes_handler_rejection_through(self):
        """handler 가 생성을 거절하면 그 응답을 그대로 돌려준다."""
        self.handler_status = 400
        self.assertEqual(self.create(), 400)
        self.assertEqual(self.deleted, [])
        self.assertEqual(self.reloads, [])

    def test_cookie_create_is_left_to_dashboard(self):
        """쿠키 요청의 생성은 dashboard 원래 동작에 맡긴다."""
        # 사람이 대시보드에서 만드는 길은 plugin 이 손대지 않는다.
        self.assertEqual(self.request("/api/profiles", "POST", cookie=True), 200)
        self.assertEqual(self.request("/api/profiles", "POST"), 401)
        self.assertNotIn("platform_toolsets", yaml.safe_load(
            (self.root / "alice/config.yaml").read_text(encoding="utf-8")
        ))
        self.assertFalse((self.root / "alice/.fos-assistant-managed").exists())

    def test_delete_needs_the_managed_marker(self):
        """관리 표지가 있는 profile 만 지울 수 있다."""
        self.assertEqual(self.create(), 200)
        # 사람이 만든 profile 과 기본 profile 에는 표식이 없다.
        self.assertEqual(self.request("/api/profiles/owner", "DELETE", token="valid"), 401)
        self.assertEqual(self.request("/api/profiles/default", "DELETE", token="valid"), 401)
        self.assertEqual(self.request("/api/profiles/..", "DELETE", token="valid"), 401)
        self.assertEqual(self.request("/api/profiles/missing", "DELETE", token="valid"), 404)
        self.assertEqual(self.request("/api/profiles/alice/soul", "DELETE", token="valid"), 401)
        self.assertEqual(self.request("/api/profiles/alice", "DELETE"), 401)
        self.assertEqual(self.request("/api/profiles/alice", "DELETE", token="wrong"), 401)
        self.assertEqual(self.request("/api/profiles/alice", "DELETE", token="valid"), 204)
        # 사람의 쿠키 요청은 표식과 무관하게 대시보드가 판정한다.
        self.assertEqual(self.request("/api/profiles/owner", "DELETE", cookie=True), 200)
