"""dashboard-profile-api 의 connector_install_plugin 분기를 검사한다."""

import hashlib
import json
import shutil
import yaml
import shared_path  # noqa: F401
from plugin_loading import load_plugin, patch_plugin, set_plugin
from dashboard_profile_api_support import DEMO, OTHER
import dashboard_profile_api_support as support


class ProfileApiConnectorInstallPluginTest(support.ProfileApiRouteTest):
    def test_tool_map_without_declared_errors_is_not_seen_as_drift(self):
        """`errors` 칸이 없는 옛 대응 파일도 설치가 끝난 것으로 본다. 그 칸은 실행 기록의 오류 종류에만 쓰인다."""
        self.bind_fixture()
        self.assertEqual(self.bind().status_code, 200)
        map_path = self.root / "alice" / self.plugin.CONNECTOR_TOOL_MAP
        old = self.tool_map()
        del old["servers"]["demo"]["errors"]
        del old["servers"]["demo"]["payment_tools"]
        map_path.write_text(json.dumps(old), encoding="utf-8")

        status = self.connector_status()
        self.assertIs(status.body["policy_hook"], True)
        self.assertIs(status.body["connectors"][0]["configured"], True)
        # 다음 붙이기가 칸을 다시 쓴다.
        self.assertIs(self.bind().body["changed"], True)
        self.assertIn("errors", self.tool_map()["servers"]["demo"])
        self.assertEqual(self.tool_map()["servers"]["demo"]["payment_tools"], [])

    def test_binding_install_writes_tool_name_map(self):
        """설치는 Hermes 등록 이름과 원래 도구 이름의 대응을 쓰고, 제거는 그 대응을 비운다."""
        root, _ = self.bind_fixture()
        self.assertFalse((self.root / "alice" / self.plugin.CONNECTOR_TOOL_MAP).exists())
        installed = self.bind()
        self.assertEqual(installed.status_code, 200)
        self.assertIs(installed.body["plugin_updated"], False)
        # 선언한 오류 코드도 함께 쓴다. fos-ctx 의 실행 기록이 이 목록에 있는 코드만 오류 종류로 읽는다.
        self.assertEqual(self.tool_map(), {"v": 1, "isolated": False, "servers": {"demo": {
            "connector": DEMO, "prefix": "mcp__demo__", "tools": {"mcp__demo__list_scopes": "list_scopes"},
            "payment_tools": [], "errors": ["DEMO_FORBIDDEN", "DEMO_UNAUTHORIZED", "DEMO_UNAVAILABLE", "DEMO_UNKNOWN"], "credential": True}}})
        self.assertIs(self.policy_hook(), True)
        # 늘 승인이 필요한 도구가 없으면 서버 정의에 `tools` 를 넣지 않는다.
        self.assertNotIn("tools", self.alice_config()["mcp_servers"]["demo"])

        self.declare_tools(root, {"list_scopes": {"risk": "READ"}, "env_view": {"risk": "SENSITIVE", "outbound": False},
                                  "write_note": {"risk": "WRITE", "outbound": False}})
        # manifest 가 바뀌면 다시 설치하기 전까지 대응의 그 서버 `tools` 가 옛것이다. 서버 목록과 접두사는 같으므로
        # hook 은 접두사로 서버를 잡아 묻는다. 그 플러그인 항목만 설치가 덜 된 것이고 `policy_hook` 은 참이다.
        status = self.connector_status()
        self.assertEqual(status.body["connectors"], [
            {"plugin": DEMO, "enabled": True, "configured": False, "mode": "bind", "skipped_skills": []},
            {"plugin": OTHER, "enabled": False, "configured": False, "mode": "bind"},
        ])
        self.assertIs(status.body["policy_hook"], True)
        repeated = self.bind()
        self.assertEqual(repeated.status_code, 200)
        self.assertIs(repeated.body["changed"], True)
        self.assertIs(repeated.body["plugin_updated"], False)
        self.assertEqual(self.tool_map()["servers"]["demo"]["tools"], {
            "mcp__demo__list_scopes": "list_scopes", "mcp__demo__env_view": "env_view",
            "mcp__demo__write_note": "write_note"})
        self.assertNotIn("tools", self.alice_config()["mcp_servers"]["demo"])
        status = self.connector_status()
        self.assertEqual(status.body["connectors"][0]["configured"], True)
        self.assertIs(status.body["policy_hook"], True)
        unchanged = self.bind()
        self.assertIs(unchanged.body["changed"], False)
        self.assertIs(unchanged.body["plugin_updated"], False)

        soul = (self.root / "alice/SOUL.md").read_bytes()
        removed = self.bind(enabled=False)
        self.assertEqual(removed.status_code, 200)
        self.assertIs(removed.body["plugin_updated"], False)
        self.assertEqual(self.tool_map(), {"v": 1, "isolated": False, "servers": {
            "demo": {"connector": DEMO, "prefix": "mcp__demo__", "tools": {}}}})
        self.assertEqual((self.root / "alice/SOUL.md").read_bytes(), soul)

    def test_tool_name_map_follows_hermes_renaming_of_long_and_dashed_names(self):
        """글자가 바뀌거나 64자를 넘어 줄어든 등록 이름도 원래 도구 이름으로 되찾는다."""
        root, _ = self.bind_fixture()
        long_name = "note-" + "a" * 60
        self.declare_tools(root, {"list_scopes": {"risk": "READ"}, "env-view": {"risk": "READ"},
                                  long_name: {"risk": "READ"}})
        self.assertEqual(self.bind().status_code, 200)
        full = "mcp__demo__note_" + "a" * 60
        shortened = full[:55] + "_" + hashlib.sha256(full.encode("utf-8")).hexdigest()[:8]
        self.assertEqual(len(shortened), 64)
        self.assertEqual(self.tool_map()["servers"]["demo"]["tools"], {
            "mcp__demo__list_scopes": "list_scopes", "mcp__demo__env_view": "env-view", shortened: long_name})

    def test_policy_hook_is_reported_only_when_the_profile_plugin_and_config_are_intact(self):
        """조회는 hook plugin 이 켜져 있고 묶음의 판과 같고 대응 파일이 맞을 때만 `policy_hook` 을 참으로 답한다."""
        self.bind_fixture()
        self.assertEqual(self.bind().status_code, 200)
        self.assertIs(self.policy_hook(), True)

        installed = self.root / "alice/plugins/fos-ctx/__init__.py"
        bundled = (self.profile_plugins / "fos-ctx/__init__.py").read_bytes()
        installed.write_bytes(bundled + b"# changed\n")
        self.assertIs(self.policy_hook(), False)
        # 다시 보낸 설치가 묶음의 판으로 되돌리고, 파일이 바뀌었다고 따로 답한다.
        repaired = self.bind()
        self.assertEqual(repaired.status_code, 200)
        self.assertIs(repaired.body["changed"], True)
        self.assertIs(repaired.body["plugin_updated"], True)
        self.assertEqual(installed.read_bytes(), bundled)
        self.assertEqual(installed.stat().st_mode & 0o777, 0o644)
        self.assertIs(self.policy_hook(), True)
        again = self.bind()
        self.assertIs(again.body["changed"], False)
        self.assertIs(again.body["plugin_updated"], False)

        config_path = self.root / "alice/config.yaml"
        intact = config_path.read_bytes()

        def edited(change):
            config = yaml.safe_load(intact)
            change(config["plugins"])
            config_path.write_text(yaml.safe_dump(config, sort_keys=False), encoding="utf-8")
            return self.policy_hook()

        self.assertIs(edited(lambda plugins: plugins["enabled"].remove("fos-ctx")), False)
        self.assertIs(edited(lambda plugins: plugins["disabled"].append("fos-ctx")), False)
        self.assertIs(edited(lambda plugins: plugins["entries"]["fos-ctx"].update(allow_tool_override=True)), False)
        self.assertIs(edited(lambda plugins: plugins["entries"].pop("fos-ctx")), False)
        config_path.write_bytes(intact)
        self.assertIs(self.policy_hook(), True)

        (self.root / "alice" / self.plugin.CONNECTOR_TOOL_MAP).unlink()
        self.assertIs(self.policy_hook(), False)
        # 대응 파일만 없어도 설치가 다시 쓴다. plugin 파일은 그대로라 바뀌었다고 답하지 않는다.
        rewritten = self.bind()
        self.assertIs(rewritten.body["changed"], True)
        self.assertIs(rewritten.body["plugin_updated"], False)
        self.assertIs(self.policy_hook(), True)

    def test_policy_hook_is_on_without_tool_map_only_when_no_plugin_server_is_expected(self):
        """연결이 하나도 없는 profile 은 대응 파일이 없어도 `policy_hook` 이 참이고, 붙인 서버가 있는데 파일이 없으면 거짓이다.

        연결이 없는 사용자의 아침 브리핑과 비서 제안이 hook 꺼짐으로 막혔던 회귀를 막는다. 판정할 플러그인 서버가 없으면
        hook 을 거치지 않는 플러그인 도구도 없다. 서버가 있는데 파일이 없으면 hook 이 그 도구를 묻지 않으므로 거짓이어야 한다.
        """
        self.bind_fixture()
        map_path = self.root / "alice" / self.plugin.CONNECTOR_TOOL_MAP
        # 연결을 한 번도 붙이지 않은 profile 이다.
        self.assertFalse(map_path.exists())
        self.assertIs(self.policy_hook(), True)

        # hook plugin 이 꺼져 있으면 연결이 없어도 거짓이다. 대응 파일이 없다는 것만으로 다른 조건을 건너뛰지 않는다.
        config_path = self.root / "alice/config.yaml"
        intact = config_path.read_bytes()
        config = yaml.safe_load(intact)
        config["plugins"]["enabled"].remove("fos-ctx")
        self.write_config("alice", config)
        self.assertIs(self.policy_hook(), False)
        config_path.write_bytes(intact)

        # 대응 파일이 링크이면 연결이 없어도 거짓이다. hook 이 링크 너머의 파일을 대응으로 읽을 수 있다.
        target = self.root / "elsewhere.json"
        target.write_text(json.dumps({"v": 1, "isolated": False, "servers": {}}), encoding="utf-8")
        map_path.symlink_to(target)
        self.assertIs(self.policy_hook(), False)
        map_path.unlink()

        # 붙인 서버가 있는데 대응 파일이 없으면 거짓이다.
        self.assertEqual(self.bind().status_code, 200)
        map_path.unlink()
        self.assertIs(self.policy_hook(), False)

    def test_policy_hook_is_off_when_plugin_server_remains_without_tool_map(self):
        """대응 파일이 없어도 플러그인 서버가 설정이나 뗀 서버 기록에 남아 있으면 `policy_hook` 은 거짓이다.

        붙이기는 설정을 소유 기록과 대응 파일보다 먼저 쓰므로, 그 사이 멈추면 설정에만 플러그인 서버가 남는다.
        뗀 서버만 남은 profile 도 떼기 전에 시작한 실행이 그 서버를 쥐고 있을 수 있다. 두 경우 모두 hook 이 그 도구를 묻지 않는다.
        """
        self.bind_fixture()
        alice = self.root / "alice"
        map_path = alice / self.plugin.CONNECTOR_TOOL_MAP
        state_path = alice / self.plugin.CONNECTOR_STATE
        config_path = alice / "config.yaml"
        # 연결을 모두 뗀 profile 은 뗀 서버 기록이 남아 있는 동안 대응 파일이 없으면 거짓이다.
        self.assertEqual(self.bind().status_code, 200)
        self.assertEqual(self.bind(enabled=False).status_code, 200)
        self.assertNotIn("demo", self.alice_config()["mcp_servers"])
        self.assertIs(self.policy_hook(), True)
        map_path.unlink()
        self.assertIs(self.policy_hook(), False)
        # 뗀 서버 기록까지 비면 연결을 붙인 적 없는 profile 과 같다.
        (alice / self.plugin.CONNECTOR_DETACHED).unlink()
        self.assertIs(self.policy_hook(), True)

        # 설정을 쓴 뒤 소유 기록과 대응 파일을 쓰기 전에 멈춘 profile 이다.
        before = config_path.read_bytes()
        self.assertEqual(self.bind().status_code, 200)
        state_path.unlink()
        map_path.unlink()
        self.assertIn("demo", self.alice_config()["mcp_servers"])
        self.assertIs(self.policy_hook(), False)
        # 설정에서 그 서버가 빠지면 판정할 플러그인 서버가 없으므로 참이다.
        config_path.write_bytes(before)
        self.assertIs(self.policy_hook(), True)

    def test_policy_hook_checks_and_repairs_every_python_module(self):
        """하위 모듈이 바뀌거나 없어져도 hook 조회가 거짓이고 설치가 모두 복원한다."""
        self.bind_fixture()
        self.assertEqual(self.bind().status_code, 200)
        source = self.profile_plugins / "fos-ctx"
        installed = self.root / "alice/plugins/fos-ctx"
        expected = {"plugin.yaml"} | {module.name for module in source.glob("*.py")}
        self.assertEqual(set(self.plugin.PROFILE_PLUGIN_FILES), expected)
        for name in sorted(expected):
            original = (source / name).read_bytes()
            for change in ("changed", "missing"):
                with self.subTest(module=name, change=change):
                    target = installed / name
                    if change == "changed":
                        target.write_bytes(original + b"# changed\n")
                    else:
                        target.unlink()
                    self.assertIs(self.policy_hook(), False)
                    repaired = self.bind()
                    self.assertEqual(repaired.status_code, 200)
                    self.assertIs(repaired.body["plugin_updated"], True)
                    self.assertEqual(target.read_bytes(), original)
                    self.assertIs(self.policy_hook(), True)

    def test_existing_profile_gets_model_diagnostic_module_before_import(self):
        """옛 profile 이 빠진 모듈을 복원한 뒤 새 hook 과 도구 판정 hook 을 함께 적재한다."""
        self.bind_fixture()
        self.assertEqual(self.bind().status_code, 200)
        installed = self.root / "alice/plugins/fos-ctx"
        (installed / "model_diagnostics.py").unlink()
        self.assertIs(self.policy_hook(), False)
        (installed / "__init__.py").write_bytes(b"# previous plugin\n")

        repaired = self.bind()
        self.assertEqual(repaired.status_code, 200)
        self.assertIs(repaired.body["plugin_updated"], True)
        self.assertEqual((installed / "model_diagnostics.py").read_bytes(),
                         (self.profile_plugins / "fos-ctx/model_diagnostics.py").read_bytes())
        ctx = load_plugin("fos_ctx_diagnostic_installed", installed / "__init__.py", self.addCleanup)
        hooks = {}

        class Context:
            def register_tool(self, **kwargs):
                pass

            def register_hook(self, name, callback):
                hooks[name] = callback

        with patch_plugin(ctx, "watch_provider_checks"), patch_plugin(ctx, "ensure_stdout_log_policy"):
            ctx.register(Context())
        for name in ("pre_tool_call", "transform_tool_result", "api_request_error", "on_session_end"):
            self.assertIs(hooks[name], getattr(ctx, name))
        self.assertIs(self.policy_hook(), True)

    def test_binding_install_writes_profile_entrypoint_after_modules(self):
        self.bind_fixture()
        self.assert_profile_entrypoint_is_written_last(self.bind)

    def test_binding_install_restores_a_missing_profile_plugin(self):
        """profile 에 hook plugin 디렉터리가 없으면 설치가 묶음의 판으로 만든다."""
        self.bind_fixture()
        shutil.rmtree(self.root / "alice/plugins")
        installed = self.bind()
        self.assertEqual(installed.status_code, 200)
        self.assertIs(installed.body["plugin_updated"], True)
        for name in ("plugin.yaml", "__init__.py"):
            target = self.root / "alice/plugins/fos-ctx" / name
            self.assertEqual(target.read_bytes(), (self.profile_plugins / "fos-ctx" / name).read_bytes())
            self.assertEqual(target.stat().st_mode & 0o777, 0o644)
        self.assertEqual((self.root / "alice/plugins/fos-ctx").stat().st_mode & 0o777, 0o755)
        self.assertIs(self.policy_hook(), True)

    def test_binding_install_leaves_profile_plugin_alone_without_bundled_copy(self):
        """묶음에 hook plugin 이 없으면 설치는 되지만 profile 의 plugin 을 건드리지 않고 `policy_hook` 이 거짓이다."""
        self.bind_fixture()
        installed = self.root / "alice/plugins/fos-ctx/__init__.py"
        installed.write_bytes(b"# kept\n")
        set_plugin(self.plugin, "PROFILE_PLUGIN_DIR", self.root.parent / "no-profile-plugins")
        response = self.bind()
        self.assertEqual(response.status_code, 200)
        self.assertIs(response.body["changed"], True)
        self.assertIs(response.body["plugin_updated"], False)
        self.assertEqual(installed.read_bytes(), b"# kept\n")
        self.assertIn("demo", self.tool_map()["servers"])
        self.assertIs(self.policy_hook(), False)

    def test_binding_install_rejects_a_linked_profile_plugin(self):
        """profile 의 hook plugin 디렉터리가 링크이면 설치하지 않는다. 링크 밖의 파일을 덮어쓰지 않는다."""
        self.bind_fixture()
        outside = self.root.parent / "outside-plugin"
        shutil.move(str(self.root / "alice/plugins/fos-ctx"), outside)
        (self.root / "alice/plugins/fos-ctx").symlink_to(outside)
        (outside / "__init__.py").write_bytes(b"# outside\n")
        self.assertEqual(self.bind().status_code, 503)
        self.assertEqual((outside / "__init__.py").read_bytes(), b"# outside\n")
        self.assertNotIn("demo", self.alice_config()["mcp_servers"])

    def test_only_money_tools_are_excluded_from_the_server_definition(self):
        """금융과 구매 도구는 서버 정의의 `tools.exclude` 에 이름 순으로 들어가고 소유 기록도 같다."""
        root, _ = self.bind_fixture()
        self.declare_tools(root, {"list_scopes": {"risk": "READ"}, "purge": {"risk": "WRITE", "outbound": False}})
        self.assertEqual(self.bind().status_code, 200)
        self.assertNotIn("tools", self.alice_config()["mcp_servers"]["demo"])
        self.assertIs(self.policy_hook(), True)

        # 금융 도구 `purge` 와 구매 도구 `erase` 가 직접 호출 목록에서 빠진다. 서버 정의의 `tools.exclude` 와 대응의 그 서버 `tools` 가 옛것이다.
        # 둘 다 그 플러그인 항목만 거짓으로 만든다. 대응의 서버 목록과 접두사는 같으므로 `policy_hook` 은 참이다.
        self.declare_tools(root, {"list_scopes": {"risk": "READ"}, "purge": {"risk": "FINANCIAL"},
                                  "erase": {"risk": "PURCHASE"},
                                  "archive": {"risk": "DESTRUCTIVE"}})
        status = self.connector_status()
        self.assertEqual(status.status_code, 200)
        self.assertEqual(status.body["connectors"], [
            {"plugin": DEMO, "enabled": True, "configured": False, "mode": "bind", "skipped_skills": []},
            {"plugin": OTHER, "enabled": False, "configured": False, "mode": "bind"},
        ])
        self.assertIs(status.body["policy_hook"], True)

        self.assertEqual(self.bind().status_code, 200)
        server = self.alice_config()["mcp_servers"]["demo"]
        self.assertEqual(server["tools"], {"exclude": ["erase", "purge"]})
        record_path = self.root / "alice" / self.plugin.CONNECTOR_STATE
        record = json.loads(record_path.read_text(encoding="utf-8"))
        self.assertEqual(record[DEMO]["server"], server)
        # 모델에게서 뺀 도구도 대응에는 있다. 다른 경로로 불리면 hook 이 정책을 찾아야 한다.
        self.assertEqual(self.tool_map()["servers"]["demo"]["tools"]["mcp__demo__purge"], "purge")
        status = self.connector_status()
        self.assertEqual(status.body["connectors"][0]["configured"], True)
        self.assertIs(status.body["policy_hook"], True)
        self.assertIs(self.bind().body["changed"], False)

        # 소유 기록의 `tools` 는 `exclude` 문자열 목록만 받는다.
        for tools in ({"exclude": "purge"}, {"exclude": ["purge", 1]}, {"include": []}, ["purge"]):
            with self.subTest(tools=tools):
                broken = json.loads(json.dumps(record))
                broken[DEMO]["server"]["tools"] = tools
                record_path.write_text(json.dumps(broken), encoding="utf-8")
                self.assertEqual(self.connector_status().status_code, 503)
        record_path.write_text(json.dumps(record) + "\n", encoding="utf-8")
        self.assertEqual(self.bind(enabled=False).status_code, 200)
        self.assertNotIn("demo", self.alice_config()["mcp_servers"])

    def test_binding_install_rolls_back_tool_map_and_profile_plugin_when_the_last_write_fails(self):
        """마지막 파일의 쓰기가 실패하면 먼저 쓴 설정, 소유 기록, 대응 파일, plugin 파일을 모두 되돌린다."""
        root, _ = self.bind_fixture()
        self.assertEqual(self.bind().status_code, 200)
        profile = self.root / "alice"
        plugin_dir = profile / "plugins/fos-ctx"
        for name in ("plugin.yaml", "__init__.py"):
            with open(plugin_dir / name, "ab") as handle:
                handle.write(b"# old version\n")
        # 설정, 소유 기록, 대응 파일이 모두 바뀌는 설치다.
        self.declare_tools(root, {"list_scopes": {"risk": "READ"}, "purge": {"risk": "FINANCIAL"}})
        watched = [profile / "config.yaml", profile / self.plugin.CONNECTOR_STATE,
                   profile / self.plugin.CONNECTOR_TOOL_MAP, plugin_dir / "plugin.yaml", plugin_dir / "__init__.py"]
        before = {path: path.read_bytes() for path in watched}
        write = self.plugin._atomic_private_write
        attempted = []

        def failing_write(target, value):
            if "connector-backups" in target.parts or None in attempted:
                return write(target, value)
            if target == plugin_dir / "__init__.py":
                attempted.append(None)
                raise OSError("injected")
            attempted.append(target)
            return write(target, value)

        with patch_plugin(self.plugin, "_atomic_private_write", side_effect=failing_write):
            self.assertEqual(self.bind().status_code, 503)
        # 실패한 쓰기가 마지막이었다. 그 앞에 나머지 파일을 모두 썼어야 되돌리기를 검사한 것이다.
        self.assertEqual(attempted[-1], None)
        self.assertLessEqual(set(watched[:-1]), set(attempted[:-1]))
        for path in watched:
            self.assertEqual(path.read_bytes(), before[path], "%s 가 되돌아오지 않았다" % path.name)
        self.assertEqual((plugin_dir / "plugin.yaml").stat().st_mode & 0o777, 0o644)

    def test_binding_install_failure_removes_the_plugin_directory_it_created(self):
        """첫 설치가 마지막 쓰기에서 실패하면 새로 만든 대응 파일과 plugin 디렉터리를 남기지 않는다."""
        self.bind_fixture()
        profile = self.root / "alice"
        shutil.rmtree(profile / "plugins")
        write = self.plugin._atomic_private_write

        def failing_write(target, value):
            if target == profile / "plugins/fos-ctx/__init__.py":
                raise OSError("injected")
            return write(target, value)

        with patch_plugin(self.plugin, "_atomic_private_write", side_effect=failing_write):
            self.assertEqual(self.bind().status_code, 503)
        self.assertFalse((profile / "plugins").exists())
        self.assertFalse((profile / self.plugin.CONNECTOR_TOOL_MAP).exists())
        self.assertFalse((profile / self.plugin.CONNECTOR_STATE).exists())
        self.assertNotIn("demo", self.alice_config()["mcp_servers"])
