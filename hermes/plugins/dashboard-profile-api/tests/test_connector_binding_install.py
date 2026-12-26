"""dashboard-profile-api 의 connector_binding_install 분기를 검사한다."""

import json
import os
import shutil
import yaml
from unittest import mock
import shared_path  # noqa: F401
from plugin_loading import patch_plugin
from dashboard_profile_api_support import (DEMO, DEMO_BASE, DEMO_VALUE, OTHER, OTHER_BASE, OTHER_VALUE, REMOTE,
                                           REMOTE_URL, REMOTE_VALUE, remote_connector)
import dashboard_profile_api_support as support


class ProfileApiConnectorBindingInstallTest(support.ProfileApiRouteTest):
    def test_binding_two_connectors_adds_their_names_and_keeps_the_profile(self):
        """두 플러그인을 차례로 붙이면 도구 목록에 서버 이름만 더해지고 Control Plane MCP 와 SOUL.md 는 그대로이며 스킬이 생긴다."""
        demo, other = self.bind_fixture()
        before = self.alice_config()
        catalog = {entry["id"]: entry["skills"] for entry in
                   self.request("/api/connectors/catalog", "GET", token="valid", full_response=True).body}
        self.assertEqual(catalog, {DEMO: ["demo"], OTHER: ["other"]})

        for plugin, vault in ((DEMO, "c1"), (OTHER, "c2")):
            with self.subTest(plugin):
                response = self.bind(plugin, vault)
                self.assertEqual(response.status_code, 200, response.body)
                self.assertIs(response.body["changed"], True)
                # 새 서버 이름은 공유 gateway 의 MCP 설정 맞추기가 연결한다. 재시작을 기다리지 않는다.
                self.assertIs(response.body["restart_required"], False)
                self.assertIs(response.body["reload_pending"], True)
        config = self.alice_config()
        self.assertEqual(config["platform_toolsets"]["api_server"],
                         ["delegation", "fos-assistant", "terminal", "demo", "other"])
        markers = config["skills"]["disabled"]
        self.assertEqual(len(markers), 1, markers)
        self.assertTrue(markers[0].startswith("fos-skill-index-"), markers)
        self.assertEqual(config["mcp_servers"]["fos-assistant"], before["mcp_servers"]["fos-assistant"])
        self.assertEqual(config["agent"], before["agent"])
        # 로컬 플러그인은 실행기 정의다. 칸 env 는 정의에도 `.env` 에도 없고, 실행기가 보관 파일에서 풀어 자식에게만 준다.
        self.assertEqual(config["mcp_servers"]["demo"]["env"], {"DEMO_BASE": DEMO_BASE, **self.launcher_env("c1")})
        self.assertEqual(config["mcp_servers"]["other"]["env"], {"OTHER_BASE": OTHER_BASE, **self.launcher_env("c2", OTHER)})
        demo_args = config["mcp_servers"]["demo"]["args"]
        self.assertEqual(demo_args[2:7], ["c1", DEMO, "token=DEMO_TOKEN", "scope=DEMO_SCOPE", "--"])
        self.assertEqual(demo_args[7], self.connector_command)
        self.assertEqual((self.root / "alice/SOUL.md").read_text(encoding="utf-8"), "사용자의 성격\n")
        self.assertEqual(self.env_text(), "")
        for server, expected in (("demo", {"DEMO_TOKEN": DEMO_VALUE, "DEMO_SCOPE": "", "DEMO_BASE": DEMO_BASE}),
                                 ("other", {"OTHER_TOKEN": OTHER_VALUE, "OTHER_SCOPE": "a", "OTHER_BASE": OTHER_BASE})):
            code, child = self.launched(server)
            self.assertEqual(code, 0, server)
            self.assertEqual(child["command"], self.connector_command)
            self.assertEqual({name: child["env"][name] for name in expected}, expected)
            self.assertFalse([name for name in child["env"] if name.startswith("FOS_ASSISTANT_CONNECTOR_VAULT_")])
        for target, source in (("skills/demo/SKILL.md", demo / "skills/demo/SKILL.md"),
                               ("skills/demo/references/guide.md", demo / "skills/demo/references/guide.md"),
                               ("skills/other/SKILL.md", other / "skills/other-dir/SKILL.md")):
            installed = self.root / "alice" / target
            self.assertEqual(installed.read_bytes(), source.read_bytes(), target)
            self.assertEqual(installed.stat().st_mode & 0o777, 0o644, target)
        record = json.loads((self.root / "alice/.fos-connectors.json").read_text(encoding="utf-8"))
        self.assertEqual(record[DEMO], {"server": config["mcp_servers"]["demo"], "allowlist_added": True,
                                        "mcp_server": "demo", "mode": "bind", "vault": "c1", "skills": ["demo"]})
        self.assertEqual(record[OTHER]["skills"], ["other"])
        self.assertEqual(self.tool_map(), {"v": 1, "isolated": False, "servers": {
            "demo": {"connector": DEMO, "prefix": "mcp__demo__", "tools": {"mcp__demo__list_scopes": "list_scopes"},
                     "payment_tools": [], "errors": ["DEMO_FORBIDDEN", "DEMO_UNAUTHORIZED", "DEMO_UNAVAILABLE", "DEMO_UNKNOWN"], "credential": True},
            "other": {"connector": OTHER, "prefix": "mcp__other__",
                      "tools": {"mcp__other__list_scopes": "list_scopes"}, "payment_tools": [], "errors": ["DEMO_FORBIDDEN", "DEMO_UNAUTHORIZED", "DEMO_UNAVAILABLE", "DEMO_UNKNOWN"],
                      "credential": True}}})
        status = self.status_of()
        self.assertEqual(status["connectors"], [
            {"plugin": DEMO, "enabled": True, "configured": True, "mode": "bind", "skipped_skills": []},
            {"plugin": OTHER, "enabled": True, "configured": True, "mode": "bind", "skipped_skills": []}])
        self.assertIs(status["policy_hook"], True)
        # 사건 실행의 도구 판정을 하는 fos-ctx 가 묶음과 같다. Control Plane 은 이 칸이 참일 때만 사건 실행을 연다.
        self.assertIs(status["tool_guard"], True)

        repeated = self.bind()
        self.assertIs(repeated.body["changed"], False)
        self.assertIs(repeated.body["restart_required"], False)
        # 스킬 본문이 plugin 과 달라지면 설치가 덜 된 것으로 답하고, 다시 붙이면 plugin 의 본문으로 돌린다.
        (self.root / "alice/skills/demo/SKILL.md").write_text("바뀐 본문\n", encoding="utf-8")
        self.assertEqual(self.status_of()["connectors"][0]["configured"], False)
        self.assertIs(self.bind().body["changed"], True)
        self.assertEqual(self.status_of()["connectors"][0]["configured"], True)
        # 칸 값은 응답에도 설정 백업에도 없다.
        for path in (self.root / "alice/connector-backups").rglob("*"):
            if path.is_file():
                self.assertNotIn(DEMO_VALUE.encode(), path.read_bytes(), path.name)
        self.assertNotIn(DEMO_VALUE, json.dumps(status))

    def test_rebinding_with_changed_values_keeps_the_definition(self):
        """값을 바꾼 뒤 다시 설치해도 중계 정의가 그대로라 재시작을 기다리지 않는다. 실행기가 다음 호출에서 새 값을 받는다(설계 DECISION13)."""
        self.bind_fixture()
        self.assertEqual(self.bind(DEMO, "c1").status_code, 200)
        before = (self.root / "alice/config.yaml").read_bytes()

        self.store_values("c1", DEMO, {"token": "demo_new_9876543210"})
        changed_value = self.bind(DEMO, "c1")
        self.assertEqual(changed_value.status_code, 200, changed_value.body)
        self.assertEqual({key: changed_value.body[key] for key in ("changed", "restart_required", "reload_pending")},
                         {"changed": False, "restart_required": False, "reload_pending": False})
        self.assertEqual((self.root / "alice/config.yaml").read_bytes(), before)
        self.assertEqual(self.launched()[1]["env"]["DEMO_TOKEN"], "demo_new_9876543210")
        self.assertEqual(self.env_text(), "")

    def test_rebinding_with_the_same_values_changes_nothing(self):
        """같은 값으로 다시 붙이면 모든 칸이 거짓이고 `config.yaml` 이 그대로다. 표식도 새로 쓰지 않는다."""
        self.bind_fixture()
        self.assertEqual(self.bind(DEMO, "c1").status_code, 200)
        before = (self.root / "alice/config.yaml").read_bytes()

        repeated = self.bind(DEMO, "c1")
        self.assertEqual(repeated.status_code, 200, repeated.body)
        self.assertEqual({key: repeated.body[key]
                          for key in ("changed", "restart_required", "plugin_updated", "reload_pending")},
                         {"changed": False, "restart_required": False, "plugin_updated": False,
                          "reload_pending": False})
        self.assertEqual((self.root / "alice/config.yaml").read_bytes(), before)

    def test_mapping_skills_disabled_rejects_binding_but_detaching_still_removes_env(self):
        """`skills.disabled` 가 사전이면 붙이기는 409 로 파일을 바꾸지 않고, 떼기는 표식 없이 칸 값을 지운다."""
        self.bind_fixture()
        self.assertEqual(self.bind(DEMO, "c1").status_code, 200)
        config = self.alice_config()
        config["skills"] = {"disabled": {"operator": True}}
        self.write_config("alice", config)
        before = self.tree("alice")

        rejected = self.bind(OTHER, "c2")
        self.assertEqual(rejected.status_code, 409, rejected.body)
        self.assertEqual(self.tree("alice"), before)

        removed = self.bind(DEMO, enabled=False)
        self.assertEqual(removed.status_code, 200, removed.body)
        self.assertIs(removed.body["changed"], True)
        self.assertNotIn("DEMO_TOKEN", self.env_text())
        self.assertNotIn("demo", self.alice_config()["mcp_servers"])
        self.assertEqual(self.alice_config()["skills"], {"disabled": {"operator": True}})

    def test_string_skills_disabled_is_rewritten_as_the_list_hermes_reads(self):
        """문자열 `skills.disabled` 는 Hermes 가 읽는 대로 목록으로 바꿔 표식과 함께 쓴다. 쉼표로 나누지 않는다."""
        self.bind_fixture()
        for plugin, vault, written, kept in ((DEMO, "c1", "['a', 'b']", ["a", "b"]),
                                             (OTHER, "c2", "a,b", ["a,b"])):
            with self.subTest(written):
                config = self.alice_config()
                config["skills"] = {"disabled": written}
                self.write_config("alice", config)
                response = self.bind(plugin, vault)
                self.assertEqual(response.status_code, 200, response.body)
                disabled = self.alice_config()["skills"]["disabled"]
                self.assertEqual(disabled[:-1], kept)
                self.assertTrue(disabled[-1].startswith("fos-skill-index-"), disabled)

    def test_changing_one_connector_leaves_the_other_binding_of_the_profile_usable(self):
        """한 플러그인의 실행 정의가 바뀌어도 같은 profile 의 다른 바인딩은 조회, probe, 실행, 다시 붙이기가 되고 바뀐 항목만 쓸 수 없다."""
        _, other = self.bind_fixture()
        self.assertEqual(self.bind(DEMO, "c1").status_code, 200)
        self.assertEqual(self.bind(OTHER, "c2").status_code, 200)
        declared = json.loads((other / ".mcp.json").read_text(encoding="utf-8"))
        declared["mcpServers"]["other"]["args"].append("--verbose")
        (other / ".mcp.json").write_text(json.dumps(declared), encoding="utf-8")

        expected = [{"plugin": DEMO, "enabled": True, "configured": True, "mode": "bind", "skipped_skills": []},
                    {"plugin": OTHER, "enabled": True, "configured": False, "mode": "bind", "skipped_skills": []}]
        self.assertEqual(self.status_of()["connectors"], expected)
        self.assertEqual(self.connector_probe("demo"), 204)
        self.assertEqual(self.connector_probe("other"), 503)

        ran = []

        async def runner(manifest, hermes_tool, args, env, progress, timeout, diagnostics=None):
            ran.append(manifest["id"])
            return None

        with patch_plugin(self.plugin, "_mcp_sdk_problem", return_value=None), \
                patch_plugin(self.plugin, "_run_connector_execute", side_effect=runner):
            for plugin, tool in ((DEMO, "mcp__demo__write_note"), (OTHER, "mcp__other__write_note")):
                self.request("/api/connectors/%s/execute" % plugin, "POST", token="valid", full_response=True,
                             body={"profile": "alice", "hermes_tool": tool, "args": {}, "values": {"token": "t"}})
        # 바뀐 플러그인은 자식을 띄우기 전에 멈춘다.
        self.assertEqual(ran, [DEMO])

        # 다른 연결로 다시 붙이면 정의가 바뀐다.
        self.store_values("c5", DEMO, {"token": "demo_new_0123456789"})
        rebound = self.bind(DEMO, "c5")
        self.assertEqual(rebound.status_code, 200, rebound.body)
        self.assertIs(rebound.body["changed"], True)
        # 바뀐 항목은 대응에 빈 `tools` 로 남아 모든 호출을 묻는다. 다시 쓴 대응으로 hook 상태가 참이 된다.
        self.assertEqual(self.tool_map()["servers"]["other"]["tools"], {})
        status = self.status_of()
        self.assertEqual(status["connectors"], expected)
        self.assertIs(status["policy_hook"], True)

    def warnings_of_status(self, profile="alice"):
        """상태 조회의 본문과, 그 조회가 남긴 경고 줄을 인자를 채운 문자열로 돌려준다."""
        with mock.patch.object(self.plugin.logger, "warning") as warning:
            status = self.status_of(profile)
        return status, [call.args[0] % call.args[1:] for call in warning.call_args_list]

    def test_stale_tools_exclude_marks_only_that_connector_unconfigured(self):
        """승인 방식만 올라 서버 정의의 `tools.exclude` 만 어긋나면 그 플러그인 항목만 거짓이고 같은 profile 의 다른 바인딩과 hook 은 참이다."""
        demo, _ = self.bind_fixture()
        self.declare_tools(demo, {"list_scopes": {"risk": "READ"}, "purge": {"risk": "WRITE", "outbound": False}})
        self.assertEqual(self.bind(DEMO, "c1").status_code, 200)
        self.assertEqual(self.bind(OTHER, "c2").status_code, 200)
        self.assertNotIn("tools", self.alice_config()["mcp_servers"]["demo"])
        tool_map = self.tool_map()

        # 도구 이름이 같아 이름 대응은 그대로다. 늘 승인이 필요해진 `purge` 가 서버 정의에서 빠져 있지 않다.
        self.declare_tools(demo, {"list_scopes": {"risk": "READ"}, "purge": {"risk": "FINANCIAL"}})
        status, warnings = self.warnings_of_status()
        self.assertEqual(status["connectors"], [
            {"plugin": DEMO, "enabled": True, "configured": False, "mode": "bind", "skipped_skills": []},
            {"plugin": OTHER, "enabled": True, "configured": True, "mode": "bind", "skipped_skills": []}])
        self.assertIs(status["policy_hook"], True)
        self.assertEqual(warnings, [])
        self.assertEqual(self.tool_map(), tool_map)

        # 다시 붙이면 서버 정의가 바뀌므로 gateway 를 재시작해야 반영된다.
        rebound = self.bind(DEMO, "c1")
        self.assertEqual(rebound.status_code, 200, rebound.body)
        self.assertIs(rebound.body["restart_required"], True)
        self.assertEqual(self.alice_config()["mcp_servers"]["demo"]["tools"], {"exclude": ["purge"]})
        status = self.status_of()
        self.assertEqual([entry["configured"] for entry in status["connectors"]], [True, True])
        self.assertIs(status["policy_hook"], True)

    def test_added_tool_marks_only_that_connector_unconfigured(self):
        """도구가 더해져 이름 대응의 그 서버 `tools` 만 계산한 것과 다르면 그 플러그인 항목만 거짓이고 hook 은 참이다."""
        demo, _ = self.bind_fixture()
        self.assertEqual(self.bind(DEMO, "c1").status_code, 200)
        self.assertEqual(self.bind(OTHER, "c2").status_code, 200)
        tool_map = self.tool_map()

        # 확인 도구 `list_scopes` 를 남겨야 manifest 가 유효하다. 늘 승인이 필요한 도구가 없어 서버 정의는 그대로다.
        self.declare_tools(demo, {"list_scopes": {"risk": "READ"}, "list_tags": {"risk": "READ"}})
        self.assertEqual(self.tool_map(), tool_map)
        self.assertEqual(tool_map["servers"]["demo"]["tools"], {"mcp__demo__list_scopes": "list_scopes"})
        self.assertNotIn("tools", self.alice_config()["mcp_servers"]["demo"])
        status, warnings = self.warnings_of_status()
        self.assertEqual(status["connectors"], [
            {"plugin": DEMO, "enabled": True, "configured": False, "mode": "bind", "skipped_skills": []},
            {"plugin": OTHER, "enabled": True, "configured": True, "mode": "bind", "skipped_skills": []}])
        self.assertIs(status["policy_hook"], True)
        self.assertEqual(warnings, [])

        self.assertEqual(self.bind(DEMO, "c1").status_code, 200)
        self.assertEqual(self.tool_map()["servers"]["demo"]["tools"], {
            "mcp__demo__list_scopes": "list_scopes", "mcp__demo__list_tags": "list_tags"})
        self.assertEqual(self.tool_map()["servers"]["other"], tool_map["servers"]["other"])
        status = self.status_of()
        self.assertEqual([entry["configured"] for entry in status["connectors"]], [True, True])
        self.assertIs(status["policy_hook"], True)

    def test_tool_map_missing_a_server_turns_the_policy_hook_off(self):
        """이름 대응에서 서버가 빠지면 그 서버의 호출이 판정 없이 나가므로 profile 단위 `policy_hook` 이 거짓이고 조건 이름을 남긴다."""
        self.bind_fixture()
        self.assertEqual(self.bind(DEMO, "c1").status_code, 200)
        self.assertEqual(self.bind(OTHER, "c2").status_code, 200)
        tool_map = self.tool_map()
        del tool_map["servers"]["other"]
        (self.root / "alice" / self.plugin.CONNECTOR_TOOL_MAP).write_text(json.dumps(tool_map), encoding="utf-8")

        status, warnings = self.warnings_of_status()

        self.assertIs(status["policy_hook"], False)
        self.assertIs(status["tool_guard"], False)
        self.assertEqual(warnings, ["dashboard-profile-api: policy_hook 거짓 조건=tool_map"])

    def test_disabled_policy_plugin_is_logged_by_condition_name_only(self):
        """`plugins.disabled` 에 fos-ctx 가 있으면 `policy_hook` 이 거짓이고 조건 이름만 경고 한 줄로 남긴다. profile 이름은 남기지 않는다."""
        self.bind_fixture()
        self.assertEqual(self.bind(DEMO, "c1").status_code, 200)
        config = self.alice_config()
        config["plugins"]["disabled"] = ["fos-ctx"]
        self.write_config("alice", config)

        status, warnings = self.warnings_of_status()

        self.assertIs(status["policy_hook"], False)
        self.assertEqual(warnings, ["dashboard-profile-api: policy_hook 거짓 조건=plugin_config"])
        self.assertNotIn("alice", warnings[0])

    def test_binding_needs_the_policy_hook_plugin_turned_on(self):
        """profile 설정에서 fos-ctx 가 켜져 있지 않거나 도구 덮어쓰기를 허용하면 바인딩 설치는 409 이고 아무것도 바꾸지 않는다."""
        self.bind_fixture()
        original = self.alice_config()
        for label, change in (
            ("not enabled", lambda plugins: plugins.update(enabled=[])),
            ("disabled", lambda plugins: plugins.update(disabled=["fos-ctx"])),
            ("override allowed", lambda plugins: plugins["entries"]["fos-ctx"].update(allow_tool_override=True)),
            ("no plugins", None),
        ):
            with self.subTest(label):
                config = json.loads(json.dumps(original))
                if change is None:
                    config.pop("plugins")
                else:
                    change(config["plugins"])
                self.write_config("alice", config)
                before = self.tree("alice")
                self.assertEqual(self.bind().status_code, 409)
                self.assertEqual(self.tree("alice"), before)
        self.write_config("alice", original)
        self.assertEqual(self.bind().status_code, 200)

    def test_binding_a_vision_connector_leaves_builtin_tools_and_terminal_to_the_agent(self):
        """사진 도구를 선언한 플러그인도 바인딩은 실행 공간 정책 없이 붙고 내장 도구와 `terminal:` 을 바꾸지 않는다."""
        self.bind_fixture()
        manifest = self.root.parent / "demo-connector/connector.json"
        declared = json.loads(manifest.read_text(encoding="utf-8"))
        declared["toolsets"] = ["vision"]
        manifest.write_text(json.dumps(declared), encoding="utf-8")
        os.environ.pop("FOS_ASSISTANT_SANDBOX", None)
        before = self.alice_config()

        response = self.bind()

        self.assertEqual(response.status_code, 200, response.body)
        config = self.alice_config()
        self.assertEqual(config["platform_toolsets"]["api_server"], ["delegation", "fos-assistant", "terminal", "demo"])
        self.assertEqual(config.get("terminal"), before.get("terminal"))

    def test_sandbox_required_connector_is_rejected_without_a_policy(self):
        """실행 공간 정책이 없으면 `sandbox_required` 플러그인의 바인딩 설치는 409 `sandbox_unavailable` 이고 profile 파일이 그대로다."""
        demo, _ = self.bind_fixture()
        self.declare_sandbox_required(demo)
        before = self.tree("alice")

        with self.without_environment("FOS_ASSISTANT_SANDBOX"):
            response = self.bind()

        self.assertEqual(response.status_code, 409, response.body)
        self.assertEqual(response.body["code"], "sandbox_unavailable")
        self.assertEqual(self.tree("alice"), before)
        self.assertFalse((self.root / "alice/.fos-connectors.json").exists())

    def test_sandbox_required_connector_is_rejected_on_a_profile_outside_the_policy(self):
        """정책은 있어도 그 profile 이 `profiles` 에 없으면 같은 409 이고 profile 파일이 그대로다."""
        demo, _ = self.bind_fixture()
        self.declare_sandbox_required(demo)
        policy = self.sandbox_policy()
        policy["profiles"].pop("alice")
        self.set_sandbox_policy(policy)
        before = self.tree("alice")

        response = self.bind()

        self.assertEqual(response.status_code, 409, response.body)
        self.assertEqual(response.body["code"], "sandbox_unavailable")
        self.assertEqual(self.tree("alice"), before)
        self.assertFalse((self.root / "alice/.fos-connectors.json").exists())

    def test_sandbox_required_connector_binds_on_a_profile_covered_by_default(self):
        demo, _ = self.bind_fixture()
        self.declare_sandbox_required(demo)
        self.set_sandbox_policy(self.sandbox_policy(isolate_unlisted=True, profiles={}))

        response = self.bind()

        self.assertEqual(response.status_code, 200, response.body)
        self.assertIs(response.body["changed"], True)

    def test_sandbox_required_connector_is_rejected_when_isolate_unlisted_is_false(self):
        demo, _ = self.bind_fixture()
        self.declare_sandbox_required(demo)
        self.set_sandbox_policy(self.sandbox_policy(isolate_unlisted=False, profiles={}))
        before = self.tree("alice")

        response = self.bind()

        self.assertEqual(response.status_code, 409, response.body)
        self.assertEqual(response.body["code"], "sandbox_unavailable")
        self.assertEqual(self.tree("alice"), before)

    def test_sandbox_required_connector_binds_on_a_profile_in_the_policy(self):
        """그 profile 이 정책에 있으면 셸이 켜져 있지 않아도 설치가 성공한다."""
        demo, _ = self.bind_fixture()
        self.declare_sandbox_required(demo)
        self.set_sandbox_policy(self.sandbox_policy())

        response = self.bind()

        self.assertEqual(response.status_code, 200, response.body)
        self.assertIs(response.body["changed"], True)
        self.assertEqual(self.alice_config()["platform_toolsets"]["api_server"],
                         ["delegation", "fos-assistant", "terminal", "demo"])
        record = json.loads((self.root / "alice/.fos-connectors.json").read_text(encoding="utf-8"))
        self.assertEqual(record[DEMO]["mode"], "bind")
        self.assertIs(self.status_of()["connectors"][0]["configured"], True)

    def test_connector_without_the_declaration_binds_without_a_policy(self):
        """`sandbox_required` 를 선언하지 않은 플러그인은 정책이 없어도 지금처럼 붙는다."""
        self.bind_fixture()

        with self.without_environment("FOS_ASSISTANT_SANDBOX"):
            response = self.bind()

        self.assertEqual(response.status_code, 200, response.body)
        self.assertIs(response.body["changed"], True)
        self.assertEqual(self.status_of()["connectors"][0],
                         {"plugin": DEMO, "enabled": True, "configured": True, "mode": "bind", "skipped_skills": []})

    def test_rebinding_an_owned_connector_is_accepted_while_the_policy_hook_is_off(self):
        """이미 붙은 플러그인을 다시 설치하는 것은 fos-ctx 가 꺼져 있어도 받고, hook 상태는 거짓으로 남는다."""
        self.bind_fixture()
        self.assertEqual(self.bind().status_code, 200)
        config = self.alice_config()
        config["plugins"]["disabled"] = ["fos-ctx"]
        self.write_config("alice", config)
        self.assertEqual(self.bind().status_code, 200)
        self.assertIs(self.status_of()["policy_hook"], False)

    def test_profile_with_only_the_connector_marker_takes_bindings_only(self):
        """플러그인 표식만 있는 사람이 만든 profile 은 조회, 바인딩 설치와 떼기만 받는다."""
        self.bind_fixture()
        self.host_profile()

        self.assertEqual(self.status_of("human")["connectors"][0],
                         {"plugin": DEMO, "enabled": False, "configured": False, "mode": "bind"})
        before = self.tree("human")
        self.assertEqual(self.connector(profile="human").status_code, 400)
        self.assertEqual(self.tree("human"), before)

        installed = self.bind(profile="human")
        self.assertEqual(installed.status_code, 200, installed.body)
        # 새 서버만으로는 재시작이 필요 없지만 `fos-ctx` plugin 파일을 처음 복사했으므로 그것으로 재시작을 기다린다.
        self.assertIs(installed.body["restart_required"], False)
        self.assertIs(installed.body["plugin_updated"], True)
        self.assertIs(installed.body["reload_pending"], False)
        self.assertFalse((self.root / "human/SOUL.md").exists())
        self.assertEqual(self.request("/api/connectors", "GET", token="valid", query_profiles=["human"],
                                      full_response=True).body["policy_hook"], True)
        self.assertEqual(self.status_of("human")["connectors"][0],
                         {"plugin": DEMO, "enabled": True, "configured": True, "mode": "bind", "skipped_skills": []})
        self.assertEqual(self.connector_probe(profile="human"), 204)

        removed = self.bind(profile="human", enabled=False)
        self.assertEqual(removed.status_code, 200)
        self.assertEqual(self.request("/api/connectors", "GET", token="valid", query_profiles=["human"],
                                      full_response=True).body["connectors"][0]["enabled"], False)
        self.assertEqual(yaml.safe_load((self.root / "human/config.yaml").read_text())["platform_toolsets"],
                         {"api_server": ["web", "fos-assistant"]})


# 바인딩 설치가 받는 브라우저 중계 주소의 모양이다. `<gateway-base-url>/<바인딩 표식>` 이다.
BROWSER_ADDRESS = "http://cp.example.test/internal/browser-gateway/b1." + "a" * 64


class ProfileApiConnectorBindingBrowserTest(support.ProfileApiRouteTest):
    """`owner_browser_env` 를 선언한 플러그인의 바인딩 설치를 검사한다(ADR-20261008 browser-gateway-token)."""

    def test_binding_ignores_legacy_relay_address(self):
        """앞 서버가 보낸 중계 주소를 서버 정의와 파일에 쓰지 않는다. 다시 설치해도 재시작이 필요 없다."""
        demo, _ = self.bind_fixture()
        self.declare_owner_browser(demo)

        response = self.bind(browser=BROWSER_ADDRESS)

        self.assertEqual(response.status_code, 200, response.body)
        server = self.alice_config()["mcp_servers"]["demo"]
        self.assertEqual(server["env"]["DEMO_BROWSER_URL"], "")
        record = json.loads((self.root / "alice/.fos-connectors.json").read_text(encoding="utf-8"))
        self.assertEqual(record[DEMO]["server"], server)
        self.assertNotIn("DEMO_BROWSER_URL", self.env_text())
        self.assertEqual(self.launched()[1]["env"]["DEMO_BROWSER_URL"], "")
        self.assertNotIn(BROWSER_ADDRESS, json.dumps(response.body))
        self.assertIs(self.status_of()["connectors"][0]["configured"], True)
        before = (self.root / "alice/config.yaml").read_bytes()

        repeated = self.bind(browser=BROWSER_ADDRESS)

        self.assertEqual(repeated.status_code, 200, repeated.body)
        self.assertEqual({key: repeated.body[key] for key in ("changed", "restart_required")},
                         {"changed": False, "restart_required": False})
        self.assertEqual((self.root / "alice/config.yaml").read_bytes(), before)

    def test_rebinding_clears_the_old_address_and_requires_restart(self):
        """옛 주소가 든 바인딩을 다시 붙이면 서버 정의와 소유 기록을 비우고 재시작을 요청한다."""
        demo, _ = self.bind_fixture()
        self.declare_owner_browser(demo)
        self.assertEqual(self.bind().status_code, 200)
        config = self.alice_config()
        server = config["mcp_servers"]["demo"]
        server["env"]["DEMO_BROWSER_URL"] = BROWSER_ADDRESS
        self.write_config("alice", config)
        state_path = self.root / "alice" / self.plugin.CONNECTOR_STATE
        state = json.loads(state_path.read_text(encoding="utf-8"))
        state[DEMO]["server"] = server
        state_path.write_text(json.dumps(state), encoding="utf-8")

        response = self.bind()

        self.assertEqual(response.status_code, 200, response.body)
        self.assertIs(response.body["restart_required"], True)
        self.assertEqual(self.alice_config()["mcp_servers"]["demo"]["env"]["DEMO_BROWSER_URL"], "")
        stored = json.loads(state_path.read_text(encoding="utf-8"))
        self.assertEqual(stored[DEMO]["server"]["env"]["DEMO_BROWSER_URL"], "")

    def test_binding_without_an_address_writes_an_empty_value(self):
        """중계가 꺼져 주소가 빈 값으로 오거나 오지 않아도 붙이기는 막지 않고 빈 값을 넣는다."""
        demo, _ = self.bind_fixture()
        self.declare_owner_browser(demo)

        for label, browser in (("empty", ""), ("missing", None)):
            with self.subTest(label):
                response = self.bind(browser=browser)

                self.assertEqual(response.status_code, 200, response.body)
                self.assertEqual(self.alice_config()["mcp_servers"]["demo"]["env"]["DEMO_BROWSER_URL"], "")
                self.assertIs(self.status_of()["connectors"][0]["configured"], True)

    def test_connector_without_the_declaration_ignores_the_address(self):
        """선언하지 않은 플러그인은 주소를 받아도 서버 정의 env 에 이름을 더하지 않는다."""
        self.bind_fixture()

        response = self.bind(browser=BROWSER_ADDRESS)

        self.assertEqual(response.status_code, 200, response.body)
        self.assertNotIn("DEMO_BROWSER_URL", self.alice_config()["mcp_servers"]["demo"]["env"])

    def test_malformed_address_is_rejected_before_anything_changes(self):
        """문자열이 아니거나 중계 주소 모양이 아닌 `owner_browser` 는 400 이고 profile 을 바꾸지 않는다."""
        demo, _ = self.bind_fixture()
        self.declare_owner_browser(demo)
        before = self.tree("alice")
        for label, value in (
            ("not a string", 1),
            ("ftp scheme", "ftp://cp.example.test/internal/browser-gateway/b1"),
            ("no path", "http://cp.example.test"),
            ("query", BROWSER_ADDRESS + "?x=1"),
            ("trailing newline", BROWSER_ADDRESS + "\n"),
        ):
            with self.subTest(label):
                self.assertEqual(self.bind(browser=value).status_code, 400)
                self.assertEqual(self.tree("alice"), before)

    def test_rebinding_removes_the_env_line_of_a_field_no_longer_declared(self):
        """옛 소유 기록이 참조하던 칸이 지금 manifest 에 없으면 다시 붙일 때 그 `.env` 줄을 지운다.

        브라우저 주소를 연결 칸으로 받던 플러그인이 중계 주소를 받도록 바뀐 profile 이다. 옛 주소 줄이 남지 않는다.
        """
        demo, _ = self.bind_fixture()
        self.assertEqual(self.bind().status_code, 200)
        state_path = self.root / "alice/.fos-connectors.json"
        record = json.loads(state_path.read_text(encoding="utf-8"))
        record[DEMO]["server"]["env"]["DEMO_OLD_URL"] = "${DEMO_OLD_URL}"
        state_path.write_text(json.dumps(record), encoding="utf-8")
        config = self.alice_config()
        config["mcp_servers"]["demo"] = record[DEMO]["server"]
        self.write_config("alice", config)
        env_path = self.root / "alice/.env"
        env_path.write_text(self.env_text() + "DEMO_OLD_URL=http://192.0.2.1:9222\nOPERATOR_NOTE=x\n", encoding="utf-8")
        self.declare_owner_browser(demo)

        response = self.bind(browser=BROWSER_ADDRESS)

        self.assertEqual(response.status_code, 200, response.body)
        lines = env_path.read_text(encoding="utf-8").splitlines()
        self.assertEqual(lines, ["OPERATOR_NOTE=x"])
        server_env = self.alice_config()["mcp_servers"]["demo"]["env"]
        self.assertNotIn("DEMO_OLD_URL", server_env)
        self.assertEqual(server_env["DEMO_BROWSER_URL"], "")

    def remote_fixture(self):
        """시험 플러그인 하나와 원격 MCP 플러그인을 운영 목록에 올리고 원격 연결 `c3` 의 값을 둔다."""
        self.connector_fixture()
        remote = remote_connector(self.root.parent / "remote-connector")
        roots = json.loads(os.environ["FOS_ASSISTANT_CONNECTOR_ROOTS"])
        roots[REMOTE] = {"root": str(remote), "url": REMOTE_URL}
        patch = mock.patch.dict(os.environ, {"FOS_ASSISTANT_CONNECTOR_ROOTS": json.dumps(roots)})
        patch.start()
        self.addCleanup(patch.stop)
        self.store_values("c3", REMOTE, {"token": REMOTE_VALUE})

    def test_binding_a_remote_plugin_writes_the_url_and_header_definition(self):
        """원격 플러그인을 붙이면 서버 정의가 주소와 헤더이고 칸 값은 `.env` 로만 간다. 다시 붙이면 그대로이고 떼면 지운다."""
        self.remote_fixture()

        response = self.bind(REMOTE, "c3")

        self.assertEqual(response.status_code, 200, response.body)
        self.assertIs(response.body["changed"], True)
        server = self.alice_config()["mcp_servers"]["remote"]
        self.assertEqual(server, {"url": REMOTE_URL, "headers": {"Authorization": "Bearer ${REMOTE_TOKEN}"},
                                  "strict_redirect_headers": True, "enabled": True, "tools": {"exclude": ["purge"]}})
        self.assertIn("remote", self.alice_config()["platform_toolsets"]["api_server"])
        env = self.root / "alice/.env"
        self.assertEqual(env.read_text(encoding="utf-8").splitlines(), ["REMOTE_TOKEN=" + REMOTE_VALUE])
        record = json.loads((self.root / "alice/.fos-connectors.json").read_text(encoding="utf-8"))
        self.assertEqual(record[REMOTE]["server"], server)
        self.assertEqual(self.tool_map()["servers"]["remote"], {
            "connector": REMOTE, "prefix": "mcp__remote__",
            "tools": {"mcp__remote__list_items": "list_items", "mcp__remote__purge": "purge"}, "payment_tools": [], "errors": []})
        self.assertIs(self.bind(REMOTE, "c3").body["changed"], False)

        removed = self.bind(REMOTE, enabled=False)

        self.assertEqual(removed.status_code, 200, removed.body)
        self.assertNotIn("REMOTE_TOKEN", env.read_text(encoding="utf-8"))
        self.assertNotIn("remote", self.alice_config()["mcp_servers"])
        self.assertNotIn(REMOTE, json.loads((self.root / "alice/.fos-connectors.json").read_text(encoding="utf-8")))

    def test_reattaching_a_remote_plugin_with_env_copies_still_cycles(self):
        """값을 `.env` 에 복사하는 원격 플러그인은 끊었다 다시 연결하면 그 서버만 껐다 켜야 한다고 답한다."""
        self.remote_fixture()
        self.assertEqual(self.bind(REMOTE, "c3").status_code, 200)
        self.assertEqual(self.bind(REMOTE, enabled=False).status_code, 200)

        reattached = self.bind(REMOTE, "c3")

        self.assertEqual(reattached.status_code, 200, reattached.body)
        self.assertEqual({key: reattached.body[key] for key in ("restart_required", "cycle_available", "reload_pending")},
                         {"restart_required": True, "cycle_available": True, "reload_pending": False})

    def test_remote_values_with_a_field_no_longer_declared_still_bind(self):
        """원격 바인딩의 값에 지금 manifest 에 없는 칸이 남아 있어도 설치되고 `.env` 에는 지금 칸만 쓴다."""
        self.remote_fixture()
        self.store_values("c3", REMOTE, {"token": REMOTE_VALUE, "retired": "old-value"})
        response = self.bind(REMOTE, "c3")
        self.assertEqual(response.status_code, 200, response.body)
        self.assertEqual(self.env_text().splitlines(), ["REMOTE_TOKEN=" + REMOTE_VALUE])

    def test_remote_record_leaves_the_local_binding_of_the_profile_usable(self):
        """원격과 로컬을 한 profile 에 붙여도 조회, probe, 로컬 다시 붙이기가 된다. 원격 호출은 칸 값만 들고 같은 흐름으로 간다."""
        self.remote_fixture()
        self.assertEqual(self.bind(DEMO, "c1").status_code, 200)
        self.assertEqual(self.bind(REMOTE, "c3").status_code, 200)

        self.assertEqual(self.status_of()["connectors"], [
            {"plugin": DEMO, "enabled": True, "configured": True, "mode": "bind", "skipped_skills": []},
            {"plugin": REMOTE, "enabled": True, "configured": True, "mode": "bind", "skipped_skills": []}])
        self.assertEqual(self.connector_probe("remote"), 204)
        self.assertEqual(self.connector_probe("demo"), 204)
        self.store_values("c5", DEMO, {"token": "demo_new_0123456789"})
        rebound = self.bind(DEMO, "c5")
        self.assertEqual(rebound.status_code, 200, rebound.body)
        self.assertIs(rebound.body["changed"], True)

        ran = []

        async def execute_runner(manifest, hermes_tool, args, values, progress, timeout, diagnostics=None):
            ran.append((manifest["id"], sorted(values)))
            return None

        async def call_runner(manifest, tool, values, timeout):
            ran.append((manifest["id"], sorted(values)))
            return None

        with patch_plugin(self.plugin, "_mcp_sdk_problem", return_value=None), \
                patch_plugin(self.plugin, "_run_connector_execute", side_effect=execute_runner), \
                patch_plugin(self.plugin, "_run_connector_tool", side_effect=call_runner):
            executed = self.request("/api/connectors/%s/execute" % REMOTE, "POST", token="valid", full_response=True,
                                    body={"profile": "alice", "hermes_tool": "mcp__remote__list_items", "args": {},
                                          "values": {"token": REMOTE_VALUE}})
            called = self.request("/api/connectors/%s/call" % REMOTE, "POST", token="valid", full_response=True,
                                  body={"tool": "list_items", "values": {"token": REMOTE_VALUE}})
        # 대역은 도구를 찾지 못한 것처럼 None 을 돌려준다. 원격에는 실행 파일이 없어 `PATH` 를 주지 않는다.
        self.assertEqual(executed.status_code, 400, executed.body)
        self.assertEqual(called.status_code, 400, called.body)
        self.assertEqual(ran, [(REMOTE, ["REMOTE_TOKEN"]), (REMOTE, ["REMOTE_TOKEN"])])


class AgentSkillBindingTest(support.ProfileApiRouteTest):
    """플러그인의 에이전트용 스킬을 셸 조건과 이름 겹침에 따라 설치하고 맞춘다(ADR-20261120 plugin-agent-skills)."""

    def setUp(self):
        super().setUp()
        self.demo, _ = self.agent_skill_fixture()
        self.skills = self.root / "alice/skills"

    def configured(self):
        entries = {entry["plugin"]: entry for entry in self.status_of()["connectors"]}
        return entries[DEMO]["configured"]

    def installed(self):
        return sorted(path.name for path in self.skills.iterdir() if (path / "SKILL.md").is_file())

    def test_skill_list_marks_only_installed_skills_as_owned_by_plugin(self):
        """설치되지 않은 스킬과 뗀 스킬에는 같은 이름이 색인에 남아도 설치 출처를 붙이지 않는다."""
        self.set_shell(terminal=False, docker=False)
        self.assertEqual(self.bind().status_code, 200)
        skills = [{"name": "demo-report", "enabled": False}, {"name": "demo-runner", "enabled": True}, {"enabled": True}]

        def read():
            return self.request("/api/skills", "GET", token="valid", query_profiles=("alice",),
                                full_response=True, skills_payload=skills).body

        installed, skipped, missing_name = read()
        self.assertEqual(installed["connector_id"], DEMO)
        self.assertEqual(installed["connector_title"], "검사용 메모")
        self.assertIs(installed["enabled"], False)
        self.assertNotIn("connector_id", skipped)
        self.assertEqual(missing_name, {"enabled": True})
        self.assertEqual(self.bind(enabled=False).status_code, 200)
        self.assertEqual(read(), skills)

    def test_skill_list_preserves_response_when_ownership_record_is_unreadable(self):
        """설치 기록의 값이 잘못돼도 대시보드가 읽은 스킬 목록은 그대로 돌려준다."""
        self.assertEqual(self.bind().status_code, 200)
        recorded = self.root / "alice" / ".fos-connectors.json"
        state = json.loads(recorded.read_text(encoding="utf-8"))
        state[DEMO]["mcp_server"] = None
        recorded.write_text(json.dumps(state), encoding="utf-8")
        skills = [{"name": "demo-report", "enabled": True}]

        response = self.request("/api/skills", "GET", token="valid", query_profiles=("alice",),
                                full_response=True, skills_payload=skills)
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.body, skills)

    def status_entry(self):
        entries = {entry["plugin"]: entry for entry in self.status_of()["connectors"]}
        return entries[DEMO]

    def test_status_reports_agent_skills_skipped_by_an_old_name_taken(self):
        """재설치가 없던 옛 바인딩에서도 이름 겹침으로 빠진 스킬의 까닭이 상태 응답에 나온다.

        운영에서 카테고리 폴더 아래 옛 링크와 이름이 겹친 에이전트용 스킬이 설치되지 않았고, 상태 판정은 그 상태를
        설치됨으로 보아 재설치도 없었다. 그래서 설치 응답에서만 채우는 skipped_skills 가 비어 있었다.
        """
        self.set_shell(env={"CLAUDE_PLUGIN_ROOT": "/plugin"})
        self.assertEqual(self.bind().status_code, 200)
        self.assertEqual(self.status_entry()["skipped_skills"], [])
        shutil.rmtree(self.skills / "demo-report")
        recorded = self.root / "alice" / ".fos-connectors.json"
        state = json.loads(recorded.read_text(encoding="utf-8"))
        state[DEMO]["skills"].remove("demo-report")
        recorded.write_text(json.dumps(state), encoding="utf-8")
        category = self.skills / "category" / "demo-report"
        category.mkdir(parents=True)
        (category / "SKILL.md").write_text("---\nname: demo-report\n---\n옛 스킬\n", encoding="utf-8")

        entry = self.status_entry()
        self.assertIs(entry["configured"], True)
        self.assertEqual(entry["skipped_skills"], [{"name": "demo-report", "reasons": ["name_taken"]}])

    def test_status_clears_skipped_skills_when_the_plugin_no_longer_declares_agent_skills(self):
        """마지막 에이전트용 스킬 선언이 사라지면 빈 목록을 내 Control Plane 이 옛 기록을 비우게 한다."""
        self.set_shell(env={"CLAUDE_PLUGIN_ROOT": "/plugin"})
        self.assertEqual(self.bind().status_code, 200)
        declared = json.loads((self.demo / "connector.json").read_text(encoding="utf-8"))
        del declared["agent_skills"]
        (self.demo / "connector.json").write_text(json.dumps(declared), encoding="utf-8")
        shutil.rmtree(self.demo / "agent-skills")
        recorded = self.root / "alice" / ".fos-connectors.json"
        state = json.loads(recorded.read_text(encoding="utf-8"))
        state[DEMO]["skills"] = ["demo"]
        recorded.write_text(json.dumps(state), encoding="utf-8")
        shutil.rmtree(self.skills / "demo-report")
        shutil.rmtree(self.skills / "demo-runner")

        entry = self.status_entry()
        self.assertIs(entry["configured"], True)
        self.assertEqual(entry["skipped_skills"], [])

    def test_status_omits_skipped_skills_for_a_plugin_that_is_not_installed(self):
        self.assertNotIn("skipped_skills", self.status_entry())

    def test_shell_off_binds_without_the_runner_and_stays_configured(self):
        """셸 조건이 없으면 요구 env 스킬만 빠지고, 조건이 그대로인 동안 상태 판정은 어긋남으로 보지 않는다(REQ2, REQ3, REQ4)."""
        self.set_shell(terminal=False, docker=False)
        before = self.alice_config()["terminal"]
        response = self.bind()
        self.assertEqual(response.status_code, 200, response.body)
        self.assertEqual(response.body["skipped_skills"], [{"name": "demo-runner", "reasons": [
            "terminal_off", "sandbox_unregistered", "sandbox_env_missing"]}])
        self.assertEqual(self.installed(), ["demo", "demo-report"])
        self.assertIs(self.configured(), True)
        # 같은 요청은 바뀐 것이 없어도 판정한 목록을 낸다.
        again = self.bind()
        self.assertIs(again.body["changed"], False)
        self.assertEqual(again.body["skipped_skills"], response.body["skipped_skills"])
        # 붙이기는 셸 설정과 `.env` 를 바꾸지 않는다(REQ7).
        self.assertEqual(self.alice_config()["terminal"], before)
        self.assertEqual(self.env_text(), "")

    def test_full_shell_installs_every_agent_skill(self):
        self.set_shell(env={"CLAUDE_PLUGIN_ROOT": "/plugin"})
        response = self.bind()
        self.assertEqual(response.status_code, 200, response.body)
        self.assertEqual(response.body["skipped_skills"], [])
        self.assertEqual(self.installed(), ["demo", "demo-report", "demo-runner"])
        record = json.loads((self.root / "alice/.fos-connectors.json").read_text(encoding="utf-8"))
        self.assertEqual(record[DEMO]["skills"], ["demo", "demo-report", "demo-runner"])
        self.assertIs(self.configured(), True)

    def test_shell_changes_are_seen_as_drift_and_fixed_by_reinstall(self):
        """조건을 갖추면 어긋남이고 다시 설치가 깔고, 조건을 잃으면 어긋남이고 다시 설치가 지운다(REQ4)."""
        self.set_shell(terminal=False)
        self.assertEqual(self.bind().status_code, 200)
        self.set_shell(env={"CLAUDE_PLUGIN_ROOT": "/plugin"})
        self.assertIs(self.configured(), False)
        self.assertEqual(self.bind().body["skipped_skills"], [])
        self.assertEqual(self.installed(), ["demo", "demo-report", "demo-runner"])
        self.assertIs(self.configured(), True)
        self.set_shell(terminal=False, env={"CLAUDE_PLUGIN_ROOT": "/plugin"})
        self.assertIs(self.configured(), False)
        self.assertEqual(self.bind().body["skipped_skills"], [{"name": "demo-runner", "reasons": ["terminal_off"]}])
        self.assertFalse((self.skills / "demo-runner").exists())
        self.assertIs(self.configured(), True)

    def test_new_plugin_version_is_seen_as_drift_and_installed_by_reinstall(self):
        """새 버전이 에이전트용 스킬을 더하거나 본문을 바꾸면 어긋남이고, 다시 설치가 깐다(REQ4)."""
        self.set_shell(env={"CLAUDE_PLUGIN_ROOT": "/plugin"})
        self.assertEqual(self.bind().status_code, 200)
        added = self.demo / "agent-skills" / "extra"
        added.mkdir()
        (added / "SKILL.md").write_text("---\nname: demo-extra\n---\n새 스킬\n", encoding="utf-8")
        (self.demo / "agent-skills/report/SKILL.md").write_text("---\nname: demo-report\n---\n바뀐 본문\n",
                                                                encoding="utf-8")
        self.assertIs(self.configured(), False)
        self.assertEqual(self.bind().body["skipped_skills"], [])
        self.assertEqual(self.installed(), ["demo", "demo-extra", "demo-report", "demo-runner"])
        self.assertIn("바뀐 본문", (self.skills / "demo-report/SKILL.md").read_text(encoding="utf-8"))
        self.assertIs(self.configured(), True)

    def test_disabled_agent_skill_stays_disabled_after_reinstall(self):
        """관리자가 꺼 둔 에이전트용 스킬은 다시 설치해도 꺼진 채다(REQ2)."""
        self.set_shell(terminal=False)
        self.assertEqual(self.bind().status_code, 200)
        config = self.alice_config()
        config["skills"]["disabled"] = list(config["skills"]["disabled"]) + ["demo-report"]
        self.write_config("alice", config)
        self.set_shell(env={"CLAUDE_PLUGIN_ROOT": "/plugin"})
        self.assertIs(self.bind().body["changed"], True)
        self.assertIn("demo-report", self.alice_config()["skills"]["disabled"])

    def test_detach_removes_the_installed_agent_skills(self):
        """떼면 설치한 에이전트용 스킬도 지운다. 떼기 응답에는 빠진 목록 칸이 없다(REQ5)."""
        self.set_shell(env={"CLAUDE_PLUGIN_ROOT": "/plugin"})
        self.assertEqual(self.bind().status_code, 200)
        response = self.bind(enabled=False)
        self.assertEqual(response.status_code, 200, response.body)
        self.assertNotIn("skipped_skills", response.body)
        self.assertFalse((self.skills / "demo-report").exists())
        self.assertFalse((self.skills / "demo-runner").exists())

    def test_first_bind_refuses_a_taken_name_and_later_overlap_skips_only_that_skill(self):
        """처음 붙일 때 겹치면 409 이고, 붙인 뒤 올린 스킬과 겹치면 그 스킬만 빼고 바인딩은 그대로다(REQ6)."""
        self.set_shell(terminal=False)
        taken = self.skills / "demo-report"
        taken.mkdir(parents=True)
        (taken / "SKILL.md").write_text("---\nname: demo-report\n---\n모델이 만든 스킬\n", encoding="utf-8")
        before = self.tree("alice")
        self.assertEqual(self.bind().status_code, 409)
        self.assertEqual(self.tree("alice"), before)

        (taken / "SKILL.md").unlink()
        taken.rmdir()
        self.assertEqual(self.bind().status_code, 200)
        self.assertEqual(self.installed(), ["demo", "demo-report"])
        uploaded = self.root.parent / "uploaded-skills" / "alice" / "v1"
        (uploaded / "demo-report").mkdir(parents=True)
        (uploaded / "demo-report/SKILL.md").write_text("---\nname: demo-report\n---\n올린 스킬\n", encoding="utf-8")
        config = self.alice_config()
        config["skills"]["external_dirs"] = [str(uploaded)]
        self.write_config("alice", config)
        self.assertIs(self.configured(), False)
        response = self.bind()
        self.assertEqual(response.status_code, 200, response.body)
        self.assertIn({"name": "demo-report", "reasons": ["name_taken"]}, response.body["skipped_skills"])
        self.assertFalse((self.skills / "demo-report").exists())
        self.assertEqual((uploaded / "demo-report/SKILL.md").read_text(encoding="utf-8"),
                         "---\nname: demo-report\n---\n올린 스킬\n")
        self.assertIs(self.configured(), True)
