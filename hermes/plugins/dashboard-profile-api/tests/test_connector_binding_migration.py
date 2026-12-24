"""기동 때 이미 붙은 로컬 바인딩의 중계 정의를 맞추는 일을 검사한다(hermes/plugins/dashboard-profile-api/README.md 의 「기동 때 하는 일」)."""

import contextlib
import json
import logging
import os
from unittest import mock

import launcher_support
from dashboard_profile_api_support import (DEMO, DEMO_VALUE, OTHER, OTHER_VALUE, REMOTE, REMOTE_URL, REMOTE_VALUE,
                                           remote_connector)
import dashboard_profile_api_support as support


class ConnectorBindingMigrationTest(support.ProfileApiRouteTest):
    def setUp(self):
        super().setUp()
        self.bind_fixture()
        remote = remote_connector(self.root.parent / "remote-connector")
        roots = json.loads(os.environ["FOS_ASSISTANT_CONNECTOR_ROOTS"])
        roots[REMOTE] = {"root": str(remote), "url": REMOTE_URL}
        patch = mock.patch.dict(os.environ, {"FOS_ASSISTANT_CONNECTOR_ROOTS": json.dumps(roots)})
        patch.start()
        self.addCleanup(patch.stop)
        self.store_values("c3", REMOTE, {"token": REMOTE_VALUE})
        for plugin, vault in ((DEMO, "c1"), (OTHER, "c2"), (REMOTE, "c3")):
            self.assertEqual(self.bind(plugin, vault).status_code, 200)
        self.state_path = self.root / "alice" / self.plugin.CONNECTOR_STATE

    def make_legacy(self, plugin, lines):
        """그 바인딩을 PR1 까지의 옛 정의(`${이름}` 참조)로 되돌리고 `.env` 에 사본 줄을 둔다."""
        state = json.loads(self.state_path.read_text(encoding="utf-8"))
        launch = __import__(self.plugin.__name__ + ".connector.binding.launch", fromlist=["_launcher_inner"])
        legacy = launch._launcher_inner(state[plugin]["server"])
        state[plugin]["server"] = legacy
        self.state_path.write_text(json.dumps(state), encoding="utf-8")
        config = self.alice_config()
        config["mcp_servers"][state[plugin]["mcp_server"]] = legacy
        self.write_config("alice", config)
        env = self.root / "alice/.env"
        env.write_text(self.env_text() + "".join(line + "\n" for line in lines), encoding="utf-8")

    @contextlib.contextmanager
    def logs(self):
        records = []

        class Collect(logging.Handler):
            def emit(self, record):
                records.append(record.getMessage())

        handler = Collect()
        logging.disable(logging.NOTSET)
        logging.getLogger().addHandler(handler)
        previous = logging.getLogger().level
        logging.getLogger().setLevel(logging.DEBUG)
        try:
            yield records
        finally:
            logging.getLogger().removeHandler(handler)
            logging.getLogger().setLevel(previous)
            logging.disable(logging.CRITICAL)

    def test_legacy_binding_is_left_untouched(self):
        """옛 `${이름}` 바인딩은 옮기지 않고 사본과 함께 남겨 센다. 원격은 그대로이고, 다시 돌려도 바뀌는 것이 없다."""
        self.make_legacy(DEMO, ["DEMO_TOKEN=" + DEMO_VALUE, "OPERATOR_NOTE=keep"])
        self.make_legacy(OTHER, ["OTHER_TOKEN=" + OTHER_VALUE, "OTHER_SCOPE=a"])
        before = self.tree("alice")

        with self.logs() as logs:
            counts = self.plugin._migrate_bindings()

        self.assertEqual(counts, {"moved": 0, "kept": 0, "left": 2, "remote": 1, "unreadable": 0})
        self.assertEqual(self.tree("alice"), before)
        text = "\n".join(logs)
        self.assertIn("다시 쓴 중계 정의 0, 그대로 둔 중계 정의 0, 맞추지 못한 정의 2, 원격 1", text)
        self.assertNotIn("gateway 재시작이 필요하다", text)
        for secret in (DEMO_VALUE, OTHER_VALUE, REMOTE_VALUE, "alice", str(self.root)):
            self.assertNotIn(secret, text)
        self.assertEqual(self.plugin._migrate_bindings(), counts)
        self.assertEqual(self.tree("alice"), before)

    def test_stale_vault_definition_and_operator_definition_are_left(self):
        """남은 옛 보관 파일 정의는 다시 쓰지 않고(PR2), 운영자가 바꾼 정의도 손대지 않는다."""
        launcher_support.vault_definition_entry(self, self.root / "alice", DEMO)
        state = json.loads(self.state_path.read_text(encoding="utf-8"))
        stale = {**state[DEMO]["server"], "command": "/old/image/python"}
        state[DEMO]["server"] = stale
        self.state_path.write_text(json.dumps(state), encoding="utf-8")
        config = self.alice_config()
        config["mcp_servers"]["demo"] = stale
        config["mcp_servers"]["other"] = {**config["mcp_servers"]["other"], "cwd": "/operator"}
        self.write_config("alice", config)
        self.make_legacy(OTHER, ["OTHER_TOKEN=" + OTHER_VALUE])
        config = self.alice_config()
        config["mcp_servers"]["other"]["cwd"] = "/operator"
        self.write_config("alice", config)
        operator_definition = self.alice_config()["mcp_servers"]["other"]

        counts = self.plugin._migrate_bindings()

        self.assertEqual(counts, {"moved": 0, "kept": 0, "left": 2, "remote": 1, "unreadable": 0})
        self.assertEqual(self.alice_config()["mcp_servers"]["demo"], stale)
        self.assertEqual(json.loads(self.state_path.read_text(encoding="utf-8"))[DEMO]["server"], stale)
        self.assertEqual(self.alice_config()["mcp_servers"]["other"], operator_definition)
        self.assertIn("OTHER_TOKEN=" + OTHER_VALUE, self.env_text().splitlines())

    def test_leftover_copy_of_a_current_launcher_binding_is_removed_without_a_restart(self):
        """지금 값의 실행기 정의에 사본만 남았으면 사본만 지우고 그대로 둔 수에 센다. 재시작을 요구하지 않는다."""
        (self.root / "alice/.env").write_text(self.env_text() + "DEMO_TOKEN=leftover\n", encoding="utf-8")
        before = self.alice_config()["mcp_servers"]["demo"]
        with self.logs() as logs:
            counts = self.plugin._migrate_bindings()
        self.assertEqual(counts, {"moved": 0, "kept": 2, "left": 0, "remote": 1, "unreadable": 0})
        self.assertNotIn("DEMO_TOKEN", self.env_text())
        self.assertEqual(self.alice_config()["mcp_servers"]["demo"], before)
        self.assertNotIn("gateway 재시작이 필요하다", "\n".join(logs))

    def test_tool_map_left_behind_by_a_stop_is_restored(self):
        """정의와 소유 기록만 바뀌고 이름 대응을 쓰기 전에 멈췄으면 다음 기동이 이름 대응의 `credential` 을 다시 쓴다."""
        path = self.root / "alice" / self.plugin.CONNECTOR_TOOL_MAP
        current = path.read_bytes()
        stopped = json.loads(current)
        del stopped["servers"]["demo"]["credential"]
        path.write_text(json.dumps(stopped), encoding="utf-8")
        definition = self.alice_config()["mcp_servers"]["demo"]

        counts = self.plugin._migrate_bindings()

        self.assertEqual(counts, {"moved": 0, "kept": 2, "left": 0, "remote": 1, "unreadable": 0})
        self.assertIs(self.tool_map()["servers"]["demo"]["credential"], True)
        self.assertEqual(path.read_bytes(), current)
        self.assertEqual(self.alice_config()["mcp_servers"]["demo"], definition)

    def test_unreadable_record_is_counted_and_migration_never_raises(self):
        """소유 기록을 읽지 못한 profile 은 세고 넘어간다. 이관 전체가 실패해도 기동은 잇는다."""
        self.state_path.write_text("{", encoding="utf-8")
        self.assertEqual(self.plugin._migrate_bindings()["unreadable"], 1)
        with mock.patch.object(self.profiles, "list_profile_names", side_effect=OSError("boom")):
            self.plugin._migrate_connectors()
