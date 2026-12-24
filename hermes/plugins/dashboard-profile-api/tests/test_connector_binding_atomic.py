"""바인딩 설치의 부분 쓰기와 소유 기록 복구를 합성 오류로 검사한다."""

import contextlib
import json
import os
import stat
import sys
from types import SimpleNamespace
from unittest.mock import patch
from dashboard_profile_api_support import DEMO, OTHER
import dashboard_profile_api_support as support
import shared_path  # noqa: F401
from plugin_loading import patch_plugin


class ProfileApiConnectorBindingAtomicTest(support.ProfileApiRouteTest):
    def files(self):
        return {name: value for name, value in self.tree("alice").items()
                if not name.startswith("connector-backups")}

    def add_excluded_tool(self, connector):
        manifest = connector / "connector.json"
        declared = json.loads(manifest.read_text(encoding="utf-8"))
        declared["schema"] = 2
        declared["tools"] = {"list_scopes": {"risk": "READ"},
                             "place_order": {"risk": "PURCHASE"}}
        manifest.write_text(json.dumps(declared), encoding="utf-8")

    def test_binding_preserves_config_metadata_and_creates_private_state(self):
        self.bind_fixture()
        config = self.root / "alice/config.yaml"
        config.chmod(0o640)
        original = config.stat()

        self.assertEqual(self.bind().status_code, 200)

        saved = config.stat()
        self.assertNotEqual(saved.st_ino, original.st_ino)
        self.assertEqual((saved.st_uid, saved.st_gid), (original.st_uid, original.st_gid))
        self.assertEqual(stat.S_IMODE(saved.st_mode), 0o640)
        state = config.with_name(".fos-connectors.json")
        self.assertEqual(stat.S_IMODE(state.stat().st_mode), 0o600)

    def test_replace_applies_existing_owner_and_group_to_temporary_file(self):
        config = self.root / "owner/config.yaml"
        original = config.stat()
        temporary = SimpleNamespace(st_uid=original.st_uid + 1, st_gid=original.st_gid + 1)
        replace = os.replace

        with patch.object(os, "fstat", return_value=temporary), patch.object(os, "fchown") as chown:
            def check_before_replace(source, target):
                chown.assert_called_once()
                fd, uid, gid = chown.call_args.args
                self.assertIsInstance(fd, int)
                self.assertEqual((uid, gid), (original.st_uid, original.st_gid))
                self.assertEqual(source.read_bytes(), b"updated: true\n")
                replace(source, target)

            with patch.object(os, "replace", side_effect=check_before_replace):
                self.plugin._atomic_private_write(config, b"updated: true\n")

    def test_owner_change_failure_keeps_original_and_removes_temporary_file(self):
        config = self.root / "owner/config.yaml"
        original = config.read_bytes()
        files = set(config.parent.iterdir())
        metadata = config.stat()
        temporary = SimpleNamespace(st_uid=metadata.st_uid + 1, st_gid=metadata.st_gid)

        with patch.object(os, "fstat", return_value=temporary), patch.object(os, "fchown", side_effect=PermissionError):
            with self.assertRaises(PermissionError):
                self.plugin._atomic_private_write(config, b"updated: true\n")

        self.assertEqual(config.read_bytes(), original)
        self.assertEqual(set(config.parent.iterdir()), files)

    def test_state_write_failure_restores_config_and_retry_succeeds(self):
        """설정만 쓴 뒤 소유 기록 쓰기가 실패하면 이전 파일을 복원하고 재시도할 수 있다."""
        self.bind_fixture()
        config = self.root / "alice/config.yaml"
        config.chmod(0o640)
        before = self.files()
        write = self.plugin._atomic_private_write
        state = self.root / "alice/.fos-connectors.json"

        def fail(target, value):
            if target == state:
                raise OSError("injected")
            return write(target, value)

        with patch_plugin(self.plugin, "_atomic_private_write", side_effect=fail):
            self.assertEqual(self.bind().status_code, 503)
        self.assertEqual(self.files(), before)
        self.assertEqual(stat.S_IMODE(config.stat().st_mode), 0o640)
        self.assertEqual(self.bind().status_code, 200)

    def test_error_after_config_replace_restores_the_replaced_file(self):
        """교체 함수가 파일을 바꾸고 예외를 내도 그 파일을 복원한다."""
        self.bind_fixture()
        before = self.files()
        write = self.plugin._atomic_private_write
        config = self.root / "alice/config.yaml"
        failed = False

        def fail(target, value):
            nonlocal failed
            write(target, value)
            if target == config and not failed:
                failed = True
                raise OSError("injected after replace")

        with patch_plugin(self.plugin, "_atomic_private_write", side_effect=fail):
            self.assertEqual(self.bind().status_code, 503)
        self.assertTrue(failed)
        self.assertEqual(self.files(), before)

    def test_one_restore_failure_does_not_skip_config_and_state_restore(self):
        """이름 대응 파일의 복원이 실패해도 설정과 소유 기록의 복원을 계속한다. 로컬 붙이기는 `.env` 를 쓰지 않는다."""
        connector, _ = self.bind_fixture()
        self.assertEqual(self.bind().status_code, 200)
        profile = self.root / "alice"
        before = self.files()
        self.add_excluded_tool(connector)
        self.store_values("c1", DEMO, {"token": "demo_new_9876543210"})
        write = self.plugin._atomic_private_write
        failed = False

        def fail(target, value):
            nonlocal failed
            if target == profile / self.plugin.CONNECTOR_TOOL_MAP:
                if failed:
                    raise OSError("injected restore failure")
                write(target, value)
                failed = True
                raise OSError("injected after tool map replace")
            return write(target, value)

        with patch_plugin(self.plugin, "_atomic_private_write", side_effect=fail):
            self.assertEqual(self.bind().status_code, 503)
        after = self.files()
        self.assertEqual(after["config.yaml"], before["config.yaml"])
        self.assertEqual(after[".fos-connectors.json"], before[".fos-connectors.json"])
        self.assertEqual(self.bind().status_code, 200)

    def test_rebind_repairs_only_the_owned_exclusion_difference(self):
        """설정만 새 exclude이고 소유 기록은 옛 정의이면 같은 설치로 복구한다."""
        connector, _ = self.bind_fixture()
        self.assertEqual(self.bind().status_code, 200)
        self.add_excluded_tool(connector)
        config = self.alice_config()
        config["mcp_servers"]["demo"]["tools"] = {"exclude": ["place_order"]}
        self.write_config("alice", config)
        response = self.bind()
        self.assertEqual(response.status_code, 200, response.body)
        self.assertTrue(response.body["restart_required"])
        state = json.loads((self.root / "alice/.fos-connectors.json").read_text(encoding="utf-8"))
        self.assertEqual(state[DEMO]["server"], self.alice_config()["mcp_servers"]["demo"])
        self.assertTrue(self.status_of()["connectors"][0]["configured"])
        self.assertEqual(self.connector_probe(), 204)
        self.assertFalse(self.bind().body["changed"])

    def test_rebind_repairs_a_changed_or_removed_exclusion(self):
        """옛 exclude가 있던 기록도 새 목록이나 목록 제거만 차이 나면 복구한다."""
        connector, _ = self.bind_fixture()
        self.assertEqual(self.bind().status_code, 200)
        state_path = self.root / "alice/.fos-connectors.json"
        original = json.loads(state_path.read_text(encoding="utf-8"))
        for excluded in (["place_order"], None):
            with self.subTest(excluded=excluded):
                state = json.loads(json.dumps(original))
                state[DEMO]["server"]["tools"] = {"exclude": ["old_tool"]}
                state_path.write_text(json.dumps(state), encoding="utf-8")
                declared = json.loads((connector / "connector.json").read_text(encoding="utf-8"))
                if excluded:
                    self.add_excluded_tool(connector)
                else:
                    declared.pop("tools")
                    declared["schema"] = 1
                    (connector / "connector.json").write_text(json.dumps(declared), encoding="utf-8")
                config = self.alice_config()
                if excluded:
                    config["mcp_servers"]["demo"]["tools"] = {"exclude": excluded}
                else:
                    config["mcp_servers"]["demo"].pop("tools")
                self.write_config("alice", config)
                response = self.bind()
                self.assertEqual(response.status_code, 200, response.body)
                state = json.loads(state_path.read_text(encoding="utf-8"))
                self.assertEqual(state[DEMO]["server"], self.alice_config()["mcp_servers"]["demo"])

    def test_recovery_rejects_other_differences_and_missing_ownership(self):
        """tools가 새 정의여도 다른 변경과 소유 기록 없는 서버는 받아들이지 않는다."""
        connector, _ = self.bind_fixture()
        self.assertEqual(self.bind().status_code, 200)
        self.add_excluded_tool(connector)
        original = self.alice_config()
        cases = ({"command": "operator-command"}, {"args": ["operator-arg"]},
                 {"env": {}}, {"enabled": False},
                 {"tools": {"exclude": ["operator-tool"]}},
                 {"tools": {"exclude": ["place_order"], "include": ["list_scopes"]}})
        for changes in cases:
            with self.subTest(changes=changes):
                config = json.loads(json.dumps(original))
                config["mcp_servers"]["demo"].update(tools={"exclude": ["place_order"]})
                config["mcp_servers"]["demo"].update(changes)
                self.write_config("alice", config)
                before = self.tree("alice")
                self.assertEqual(self.bind().status_code, 409)
                self.assertEqual(self.tree("alice"), before)
        original["mcp_servers"]["demo"].update(tools={"exclude": ["place_order"]}, enabled=False)
        self.write_config("alice", original)
        (self.root / "alice/.fos-connectors.json").unlink()
        before = self.tree("alice")
        self.assertEqual(self.bind().status_code, 409)
        self.assertEqual(self.tree("alice"), before)


class Stopped(BaseException):
    """대시보드 프로세스가 강제 종료된 자리다. `Exception` 이 아니라 설치의 되돌리기가 돌지 않는다."""


class ProfileApiConnectorBindingStoppedTest(support.ProfileApiRouteTest):
    """붙이기와 떼기가 파일을 쓰다 멈춘 profile 을 다시 붙이고 뗄 수 있는지 본다."""

    def setUp(self):
        super().setUp()
        self.connector, _ = self.bind_fixture()
        self.profile = self.root / "alice"

    @contextlib.contextmanager
    def stopped_before(self, name):
        """profile 의 그 파일을 쓰기 직전에 프로세스가 멈춘다. 백업 사본은 세지 않는다."""
        write = self.plugin._atomic_private_write

        def stop(target, value):
            if target == self.profile / name:
                raise Stopped()
            return write(target, value)

        with patch_plugin(self.plugin, "_atomic_private_write", side_effect=stop), self.assertRaises(Stopped):
            yield

    def server(self):
        return self.alice_config()["mcp_servers"].get("demo")

    def record(self):
        return json.loads((self.profile / self.plugin.CONNECTOR_STATE).read_text(encoding="utf-8"))

    def assert_bound(self):
        self.assertEqual(self.record()[DEMO]["server"], self.server())
        self.assertIs({item["plugin"]: item for item in self.status_of()["connectors"]}[DEMO]["configured"], True)
        self.assertIs(self.policy_hook(), True)

    def test_bind_resumes_after_stopping_before_the_owner_record(self):
        """설정에만 이번에 쓸 정의가 남았으면 다시 붙이기가 이어서 쓰고, 그 뒤 뗄 수 있다."""
        with self.stopped_before(self.plugin.CONNECTOR_STATE):
            self.bind()
        self.assertIsNotNone(self.server())
        self.assertFalse((self.profile / self.plugin.CONNECTOR_STATE).exists())

        response = self.bind()

        self.assertEqual(response.status_code, 200, response.body)
        self.assert_bound()
        self.assertEqual(self.bind(enabled=False).status_code, 200)
        self.assertIsNone(self.server())

    def test_bind_resumes_when_the_disk_fills_and_restore_fails_too(self):
        """소유 기록 쓰기와 설정 되돌리기가 함께 실패해도 자리가 생기면 다시 붙인다."""
        write = self.plugin._atomic_private_write
        full = False

        def fail(target, value):
            nonlocal full
            full = full or target == self.profile / self.plugin.CONNECTOR_STATE
            if full:
                raise OSError("injected: no space")
            return write(target, value)

        with patch_plugin(self.plugin, "_atomic_private_write", side_effect=fail):
            self.assertEqual(self.bind().status_code, 503)
        self.assertIsNotNone(self.server())

        response = self.bind()

        self.assertEqual(response.status_code, 200, response.body)
        self.assert_bound()

    def test_bind_resumes_when_the_stopped_install_was_turned_off(self):
        """꺼진 채 설치하다 멈춘 정의도 끄기 기록이 있으면 이어서 쓴다."""
        with self.stopped_before(self.plugin.CONNECTOR_STATE):
            self.bind(cycle="off")
        self.assertIs(self.server()["enabled"], False)

        response = self.bind(cycle="off")

        self.assertEqual(response.status_code, 200, response.body)
        self.assertEqual(self.record()[DEMO]["server"], {**self.server(), "enabled": True})

    def test_rebind_resumes_after_the_definition_changed(self):
        """실행 인자가 바뀐 재설치가 소유 기록 앞에서 멈춰도 다시 붙인다. 떠 있는 서버는 옛 정의라 재시작을 기다린다."""
        self.assertEqual(self.bind().status_code, 200)
        path = self.connector / ".mcp.json"
        declared = json.loads(path.read_text(encoding="utf-8"))
        declared["mcpServers"]["demo"]["args"].append("--changed")
        path.write_text(json.dumps(declared), encoding="utf-8")
        with self.stopped_before(self.plugin.CONNECTOR_STATE):
            self.bind()
        self.assertNotEqual(self.record()[DEMO]["server"], self.server())

        response = self.bind()

        self.assertEqual(response.status_code, 200, response.body)
        self.assertIs(response.body["restart_required"], True)
        self.assert_bound()

    def test_detach_removes_a_server_left_without_an_owner_record(self):
        """소유 기록 없이 남은 이 플러그인의 정의는 떼기로도 지운다. 운영자의 `.env` 줄은 그대로다."""
        with self.stopped_before(self.plugin.CONNECTOR_STATE):
            self.bind()
        (self.profile / ".env").write_text("DEMO_TOKEN=operator\n", encoding="utf-8")

        response = self.bind(enabled=False)

        self.assertEqual(response.status_code, 200, response.body)
        self.assertIs(response.body["changed"], True)
        config = self.alice_config()
        self.assertNotIn("demo", config["mcp_servers"])
        self.assertNotIn("demo", config["platform_toolsets"]["api_server"])
        self.assertEqual(self.env_text(), "DEMO_TOKEN=operator\n")
        self.assertIs(self.policy_hook(), True)

    def test_detach_keeps_an_operator_server_with_the_same_name(self):
        """이 설치가 쓴 모양이 아닌 서버는 소유 기록이 없으면 떼기가 건드리지 않는다."""
        config = self.alice_config()
        config["mcp_servers"]["demo"] = {"command": "operator-command", "args": []}
        self.write_config("alice", config)
        before = self.tree("alice")

        response = self.bind(enabled=False)

        self.assertEqual(response.status_code, 200)
        self.assertIs(response.body["changed"], False)
        self.assertEqual(self.tree("alice"), before)

    def test_policy_hook_is_false_when_another_binding_already_has_a_tool_map(self):
        """이름 대응 파일이 있어도 거기 없는 플러그인 서버가 설정에 남으면 hook 이 묻지 않으므로 거짓이다."""
        self.assertEqual(self.bind(OTHER, "c2").status_code, 200)
        self.assertIs(self.policy_hook(), True)
        with self.stopped_before(self.plugin.CONNECTOR_STATE):
            self.bind()
        self.assertNotIn("demo", self.tool_map()["servers"])

        self.assertIs(self.policy_hook(), False)

        self.assertEqual(self.bind().status_code, 200)
        self.assertIs(self.policy_hook(), True)

    def test_turning_on_or_detaching_an_off_server_can_stop_before_the_config(self):
        """켜기와 떼기가 설정 앞에서 멈춰도 끄기 기록이 남아, 꺼진 서버를 운영자의 변경으로 보지 않는다."""
        for enabled in (True, False):
            with self.subTest(enabled=enabled):
                self.assertEqual(self.bind(cycle="off").status_code, 200)
                binding = sys.modules[self.plugin.__name__ + ".connector.binding.config"]
                with patch.object(binding, "_cycle_elapsed", return_value=True):
                    with self.stopped_before("config.yaml"):
                        self.bind(enabled=enabled)
                    self.assertIs(self.server()["enabled"], False)
                    response = self.bind(enabled=enabled)
                self.assertEqual(response.status_code, 200, response.body)
                self.assertFalse((self.profile / ".fos-connector-cycle.json").exists())

    def test_detach_finishes_after_stopping_midway(self):
        """떼기가 소유 기록을 맨 나중에 써서, 멈춘 뒤 다시 떼면 남은 `.env` 줄과 뗀 서버 기록까지 마친다."""
        self.assertEqual(self.bind().status_code, 200)
        env = self.profile / ".env"
        env.write_text("KEEP=1\nDEMO_TOKEN=old-copy\n", encoding="utf-8")
        with self.stopped_before(".env"):
            self.bind(enabled=False)

        response = self.bind(enabled=False)

        self.assertEqual(response.status_code, 200, response.body)
        self.assertEqual(self.env_text(), "KEEP=1\n")
        self.assertEqual(self.record(), {})
        self.assertEqual(self.tool_map()["servers"]["demo"]["tools"], {})
        self.assertIs(self.policy_hook(), True)
