"""값 받기 주소로 설치한 중계 정의를 검사한다(docs/features/platform/user-secret-store/design.md 의 「실행기 정의」).

Control Plane 은 로컬 플러그인의 바인딩 설치에 `bind.values_url` 을 보내고 값을 보내지 않는다. 보관 파일을 읽던 `bind.vault` 만의 설치는 받지 않는다.
"""

import contextlib
import json
import logging
import os
import pathlib
import sys
from unittest import mock

from dashboard_profile_api_support import (DEMO, DEMO_VALUE, OTHER, OTHER_VALUE, REMOTE, REMOTE_URL, REMOTE_VALUE,
                                           remote_connector, remote_oauth_connector)
import dashboard_profile_api_support as support
from plugin_loading import patch_plugin
from test_connector_launcher_relay import FAKE, Launched

VALUES_URL = "http://127.0.0.1:9/internal/connector-values"
VALUES_URL_ENV = "FOS_ASSISTANT_CONNECTOR_VALUES_URL"


class RelayFixture(support.ProfileApiRouteTest):
    """로컬 플러그인 둘과 원격 플러그인 하나를 둔 profile 이다. 원격 연결 `c3` 의 값은 Control Plane 이 갖는다."""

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
        self.state_path = self.root / "alice" / self.plugin.CONNECTOR_STATE

    def install(self, plugin=DEMO, vault="c1", **bind):
        return self.request("/api/connectors", "PUT", token="valid", full_response=True, body={
            "profile": "alice", "plugin": plugin, "enabled": True, "bind": {"vault": vault, **bind}})

    def files_text(self):
        """profile 디렉터리(설정 백업 포함)와 보관 파일 디렉터리 밖에서 값이 남을 수 있는 파일의 본문이다."""
        texts = []
        for path in sorted((self.root / "alice").rglob("*")):
            if path.is_file() and not path.is_symlink():
                texts.append(path.read_text(encoding="utf-8", errors="replace"))
        return "\n".join(texts)


class RelayBindingTest(RelayFixture):
    def test_values_url_install_writes_relay_definition_without_values(self):
        """`values_url` 설치는 칸 env 가 빈 중계 정의를 쓰고 이름 대응에 `credential` 을 둔다. 값은 어디에도 없다(REQ1)."""
        response = self.install(values_url=VALUES_URL)
        self.assertEqual(response.status_code, 200, response.body)
        definition = self.alice_config()["mcp_servers"]["demo"]
        self.assertEqual(definition["args"][0], "-I")
        self.assertEqual(definition["env"][VALUES_URL_ENV], VALUES_URL)
        self.assertEqual((definition["env"]["DEMO_TOKEN"], definition["env"]["DEMO_SCOPE"]), ("", ""))
        self.assertFalse([name for name in definition["env"] if name.startswith("FOS_ASSISTANT_CONNECTOR_VAULT_")])
        self.assertIs(self.tool_map()["servers"]["demo"]["credential"], True)
        self.assertIs({item["plugin"]: item for item in self.status_of()["connectors"]}[DEMO]["configured"], True)
        self.assertIs(self.policy_hook(), True)
        self.assertNotIn(DEMO_VALUE, self.files_text())
        self.assertNotIn("DEMO_TOKEN", self.env_text())

        again = self.install(values_url=VALUES_URL)
        self.assertEqual(again.status_code, 200)
        self.assertIs(again.body["changed"], False)

    def test_vault_only_install_is_refused(self):
        """보관 파일을 읽던 `bind.vault` 만의 설치는 로컬과 원격 모두 400 이고 아무것도 쓰지 않는다(설계 「구현하며 정한 것」)."""
        before = self.tree("alice")
        self.assertEqual(self.install().status_code, 400)
        self.assertEqual(self.install(REMOTE, "c3").status_code, 400)
        self.assertEqual(self.tree("alice"), before)

    def test_switching_from_vault_to_relay_requires_restart(self):
        """옛 보관 파일 정의를 중계 정의로 바꾸면 이미 있던 서버의 정의가 달라져 재시작 대기를 답한다."""
        import launcher_support

        self.assertEqual(self.install(values_url=VALUES_URL).status_code, 200)
        launcher_support.vault_definition_entry(self, self.root / "alice", DEMO)
        response = self.install(values_url=VALUES_URL)
        self.assertEqual(response.status_code, 200)
        self.assertIs(response.body["restart_required"], True)

    def test_bind_shape_follows_transport(self):
        """로컬은 `values` 로, 원격은 `values_url` 로 설치하지 않는다. 원격 `values` 는 `.env` 사본을 쓴다."""
        self.assertEqual(self.install(values={"token": DEMO_VALUE}).status_code, 400)
        self.assertEqual(self.install(REMOTE, "c3", values_url=VALUES_URL).status_code, 400)
        self.assertEqual(self.install(values_url="file:///etc/passwd").status_code, 400)
        self.assertEqual(self.install(values_url=VALUES_URL, values={}).status_code, 400)
        response = self.install(REMOTE, "c3", values={"token": "remote_9999"})
        self.assertEqual(response.status_code, 200, response.body)
        self.assertNotIn("remote_9999", json.dumps(response.body))
        self.assertIn("REMOTE_TOKEN=remote_9999", self.env_text().splitlines())

    def test_startup_migration_keeps_relay_definition(self):
        """기동 이관은 중계 정의를 보관 파일 정의로 되돌리지 않는다. 경로만 바뀐 중계 정의는 같은 주소로 다시 쓴다."""
        import launcher_support

        self.assertEqual(self.install(values_url=VALUES_URL).status_code, 200)
        self.assertEqual(self.install(OTHER, "c2", values_url=VALUES_URL).status_code, 200)
        # 남은 옛 보관 파일 정의는 실행기가 띄우지 않아 다시 쓰지 않고 남긴다.
        launcher_support.vault_definition_entry(self, self.root / "alice", OTHER, vault="c2")
        before = self.tree("alice")
        counts = self.plugin._migrate_bindings()
        self.assertEqual((counts["moved"], counts["left"]), (0, 1))
        self.assertEqual(self.tree("alice"), before)

        state = json.loads(self.state_path.read_text(encoding="utf-8"))
        stale = {**state[DEMO]["server"], "command": "/old/image/python"}
        state[DEMO]["server"] = stale
        self.state_path.write_text(json.dumps(state), encoding="utf-8")
        config = self.alice_config()
        config["mcp_servers"]["demo"] = stale
        self.write_config("alice", config)
        counts = self.plugin._migrate_bindings()
        self.assertEqual(counts["moved"], 1)
        definition = self.alice_config()["mcp_servers"]["demo"]
        self.assertEqual(definition["command"], sys.executable)
        self.assertEqual(definition["env"], stale["env"], "값 받기 주소와 붙이기 표시를 그대로 옮긴다")
        self.assertIs(self.tool_map()["servers"]["demo"]["credential"], True)

    def test_relay_definition_lists_tools_without_values(self):
        """설치한 중계 정의를 Hermes 처럼 띄우면 값 없이 도구 목록이 된다."""
        pathlib.Path(self.connector_command).write_text(
            "#!/bin/sh\nexec '%s' '%s'\n" % (sys.executable, FAKE), encoding="utf-8")
        self.assertEqual(self.install(values_url=VALUES_URL).status_code, 200)
        definition = self.alice_config()["mcp_servers"]["demo"]
        launched = Launched(definition["args"][2:], {"PATH": "/usr/bin:/bin", "HOME": str(self.root.parent),
                                                     **definition["env"]})
        self.addCleanup(launched.close)
        self.assertIn("result", launched.request("initialize", {"protocolVersion": "2025-06-18", "capabilities": {},
                                                                "clientInfo": {"name": "t", "version": "0"}}))
        self.assertEqual([tool["name"] for tool in launched.request("tools/list")["result"]["tools"]], ["read"])

    def test_detaching_relay_binding_removes_definition(self):
        """중계 정의 바인딩을 떼면 서버와 이름 대응의 도구가 빠진다."""
        self.assertEqual(self.install(values_url=VALUES_URL).status_code, 200)
        response = self.bind(DEMO, enabled=False)
        self.assertEqual(response.status_code, 200, response.body)
        self.assertNotIn("demo", self.alice_config()["mcp_servers"])
        self.assertEqual(self.tool_map()["servers"]["demo"]["tools"], {})
        self.assertNotIn(OTHER_VALUE, self.files_text())


RELAY_URL = "http://127.0.0.1:9/internal/connector-relay/r7.c2lnbmF0dXJlX3NpZ25hdHVyZQ"
RELAY_TOKEN = "r7.c2lnbmF0dXJlX3NpZ25hdHVyZQ"


class RemoteRelayBindingTest(RelayFixture):
    """원격 바인딩을 Control Plane 중계 주소로 설치한다(docs/features/platform/user-secret-store/design.md 의 「PR3 원격 중계」)."""

    def remote_definition(self):
        return self.alice_config()["mcp_servers"]["remote"]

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

    def test_relay_url_install_writes_headerless_definition_without_values(self):
        """`relay_url` 설치는 헤더 없는 중계 정의를 쓰고 이름 대응에 `credential` 을 둔다. 값은 어디에도 없다(REQ7, REQ8)."""
        with self.logs() as records:
            response = self.install(REMOTE, "c3", relay_url=RELAY_URL)
        self.assertEqual(response.status_code, 200, response.body)
        self.assertEqual(self.remote_definition(), {"url": RELAY_URL, "headers": {}, "strict_redirect_headers": True,
                                                    "enabled": True, "tools": {"exclude": ["purge"]}})
        self.assertIs(self.tool_map()["servers"]["remote"]["credential"], True)
        self.assertIs({item["plugin"]: item for item in self.status_of()["connectors"]}[REMOTE]["configured"], True)
        self.assertEqual(self.connector_probe("remote"), 204)
        self.assertNotIn(REMOTE_VALUE, self.files_text())
        self.assertNotIn("REMOTE_TOKEN", self.env_text())
        for text in (json.dumps(response.body), "\n".join(records), self.env_text(), json.dumps(self.tool_map())):
            self.assertNotIn(RELAY_TOKEN, text)
            self.assertNotIn(REMOTE_VALUE, text)

        again = self.install(REMOTE, "c3", relay_url=RELAY_URL)
        self.assertEqual(again.status_code, 200)
        self.assertIs(again.body["changed"], False)

    def test_switching_from_copy_to_relay_removes_the_copy_and_requires_restart(self):
        """옛 Control Plane 의 사본 정의를 중계 정의로 바꾸면 `.env` 사본 줄이 지워지고 재시작 대기를 답한다."""
        self.assertEqual(self.install(REMOTE, "c3", values={"token": REMOTE_VALUE}).status_code, 200)
        self.assertIn("REMOTE_TOKEN=" + REMOTE_VALUE, self.env_text().splitlines())
        self.assertNotIn("credential", self.tool_map()["servers"]["remote"])
        response = self.install(REMOTE, "c3", relay_url=RELAY_URL)
        self.assertEqual(response.status_code, 200, response.body)
        self.assertIs(response.body["restart_required"], True)
        self.assertNotIn("REMOTE_TOKEN", self.env_text())

    def test_reinstall_removes_a_copy_left_next_to_a_relay_definition(self):
        """purge 가 `.env` 를 쓰기 전에 멈춰 사본 줄이 남은 중계 정의 바인딩도 다시 설치하면 그 줄을 지운다."""
        self.assertEqual(self.install(REMOTE, "c3", relay_url=RELAY_URL).status_code, 200)
        env = self.root / "alice" / ".env"
        env.write_text(self.env_text() + "REMOTE_TOKEN=" + REMOTE_VALUE + "\n", encoding="utf-8")
        response = self.install(REMOTE, "c3", relay_url=RELAY_URL)
        self.assertEqual(response.status_code, 200, response.body)
        self.assertNotIn("REMOTE_TOKEN", self.env_text())

    def test_relay_url_accepts_a_base_path(self):
        """Control Plane 의 기준 주소에 앞 경로가 있어도 끝 조각이 중계 모양이면 받는다."""
        url = "https://gateway.test/base/internal/connector-relay/r12.abc_DEF-123"
        response = self.install(REMOTE, "c3", relay_url=url)
        self.assertEqual(response.status_code, 200, response.body)
        self.assertEqual(self.remote_definition()["url"], url)

    def test_relay_url_shape_and_transport_are_checked(self):
        """로컬 플러그인, 모양이 틀린 주소는 400 이다. 정의와 `.env` 는 그대로다."""
        before = self.tree("alice")
        for plugin, vault, url in (
                (DEMO, "c1", RELAY_URL),
                (REMOTE, "c3", RELAY_URL + "?x=1"),
                (REMOTE, "c3", "http://127.0.0.1:9/internal/connector-values"),
                (REMOTE, "c3", "http://127.0.0.1:9/internal/connector-relay/r7.${TOKEN}"),
                (REMOTE, "c3", "http://127.0.0.1:9/internal/connector-relay/x7.abc"),
                (REMOTE, "c3", "file:///internal/connector-relay/r7.abc"),
                (REMOTE, "c3", "http://user@127.0.0.1/internal/connector-relay/r7.abc")):
            self.assertEqual(self.install(plugin, vault, relay_url=url).status_code, 400, url)
        self.assertEqual(self.install(REMOTE, "c3", relay_url=RELAY_URL, values={}).status_code, 400)
        self.assertEqual(self.tree("alice"), before)

    def test_fieldless_remote_plugin_is_relayed_only_with_declared_tools(self):
        """칸이 없는 원격 플러그인은 도구를 선언했으면 중계로만 설치하고, 선언하지 않았으면 중계로 설치하지 않는다."""
        root = pathlib.Path(json.loads(os.environ["FOS_ASSISTANT_CONNECTOR_ROOTS"])[REMOTE]["root"])
        declared = json.loads((root / "assistant.json").read_text(encoding="utf-8"))
        declared["fields"] = []
        (root / "assistant.json").write_text(json.dumps(declared), encoding="utf-8")
        mcp = json.loads((root / ".mcp.json").read_text(encoding="utf-8"))
        mcp["mcpServers"]["remote"].pop("headers")
        (root / ".mcp.json").write_text(json.dumps(mcp), encoding="utf-8")
        self.assertEqual(self.plugin._connector_manifest(REMOTE)["fields"], [])
        before = self.tree("alice")
        self.assertEqual(self.install(REMOTE, "c3", values={}).status_code, 400)
        self.assertEqual(self.tree("alice"), before)
        response = self.install(REMOTE, "c3", relay_url=RELAY_URL)
        self.assertEqual(response.status_code, 200, response.body)
        definition = self.remote_definition()
        self.assertEqual((definition["url"], definition["headers"]), (RELAY_URL, {}))
        self.assertIs(self.tool_map()["servers"]["remote"]["credential"], True)

        declared.update(schema=1)
        declared.pop("tools")
        (root / "assistant.json").write_text(json.dumps(declared), encoding="utf-8")
        self.assertEqual(self.install(REMOTE, "c3", relay_url=RELAY_URL).status_code, 400)

    def test_button_only_remote_plugin_is_installed_by_relay_only(self):
        """칸 없이 단추만 있는 원격 플러그인은 중계로 설치하고 값 표식을 받는다. 값으로는 설치하지 않는다."""
        root = remote_oauth_connector(self.root.parent / "remote-oauth")
        roots = {**json.loads(os.environ["FOS_ASSISTANT_CONNECTOR_ROOTS"]), REMOTE: {"root": str(root), "url": REMOTE_URL}}
        with mock.patch.dict(os.environ, {"FOS_ASSISTANT_CONNECTOR_ROOTS": json.dumps(roots)}):
            before = self.tree("alice")
            self.assertEqual(self.install(REMOTE, "c3", values={}).status_code, 400)
            self.assertEqual(self.tree("alice"), before)
            response = self.install(REMOTE, "c3", relay_url=RELAY_URL)
            self.assertEqual(response.status_code, 200, response.body)
            definition = self.alice_config()["mcp_servers"]["remote"]
            self.assertEqual((definition["url"], definition["headers"]), (RELAY_URL, {}))
            self.assertIs(self.tool_map()["servers"]["remote"]["credential"], True)

    def test_another_remote_plugin_with_the_same_server_name_never_takes_the_server(self):
        """같은 서버 이름을 선언한 다른 원격 플러그인은 붙은 서버를 떼지도 가져가지도 못한다."""
        roots = json.loads(os.environ["FOS_ASSISTANT_CONNECTOR_ROOTS"])
        twin = remote_connector(self.root.parent / "remote-twin")
        for name, key in ((".claude-plugin/plugin.json", "name"), ("assistant.json", "id")):
            declared = json.loads((twin / name).read_text(encoding="utf-8"))
            declared[key] = "remote-twin"
            (twin / name).write_text(json.dumps(declared), encoding="utf-8")
        for root in (pathlib.Path(roots[REMOTE]["root"]), twin):
            # 칸이 없으면 env 겹침 검사가 막지 않고 두 정의가 똑같다. 도구를 선언하면 중계로만 붙으므로 선언하지 않는다.
            declared = json.loads((root / "assistant.json").read_text(encoding="utf-8"))
            declared.update(fields=[], schema=1)
            declared.pop("tools")
            (root / "assistant.json").write_text(json.dumps(declared), encoding="utf-8")
            mcp = json.loads((root / ".mcp.json").read_text(encoding="utf-8"))
            mcp["mcpServers"]["remote"].pop("headers")
            (root / ".mcp.json").write_text(json.dumps(mcp), encoding="utf-8")
        roots["remote-twin"] = {"root": str(twin), "url": REMOTE_URL}
        with mock.patch.dict(os.environ, {"FOS_ASSISTANT_CONNECTOR_ROOTS": json.dumps(roots)}):
            self.assertEqual(self.install(REMOTE, "c3", values={}).status_code, 200)
            before = self.tree("alice")

            detached = self.bind("remote-twin", "c4", enabled=False)
            self.assertEqual(detached.status_code, 200, detached.body)
            self.assertIs(detached.body["changed"], False)
            self.assertEqual(self.tree("alice"), before)

            self.assertEqual(self.install("remote-twin", "c4", values={}).status_code, 409)
            self.assertEqual(self.tree("alice"), before)

    def test_startup_migration_keeps_remote_definitions(self):
        """기동 이관은 원격 중계 정의를 손대지 않는다."""
        self.assertEqual(self.install(REMOTE, "c3", relay_url=RELAY_URL).status_code, 200)
        before = self.tree("alice")
        counts = self.plugin._migrate_bindings()
        self.assertEqual((counts["moved"], counts["remote"]), (0, 1))
        self.assertEqual(self.tree("alice"), before)

    def test_relay_definition_values_are_never_read_from_env(self):
        """원격 중계 정의 바인딩의 값을 `.env` 에서 읽지 않는다. 본문에 값이 없는 실행은 도구를 부르지 않고 멈춘다."""
        self.assertEqual(self.install(REMOTE, "c3", relay_url=RELAY_URL).status_code, 200)
        (self.root / "alice/.env").write_text("REMOTE_TOKEN=%s\n" % REMOTE_VALUE, encoding="utf-8")
        with patch_plugin(self.plugin, "_mcp_sdk_problem", return_value=None), \
                patch_plugin(self.plugin, "_run_connector_execute") as runner:
            response = self.request("/api/connectors/%s/execute" % REMOTE, "POST", token="valid", full_response=True,
                                    body={"profile": "alice", "hermes_tool": "mcp__remote__list_items", "args": {}})
            runner.assert_not_called()
        self.assertEqual((response.status_code, response.body["ok"], response.body["error"]), (200, False, "unavailable"))

    def test_detaching_remote_relay_binding_removes_definition(self):
        """원격 중계 정의 바인딩을 떼면 서버와 이름 대응의 도구가 빠진다."""
        self.assertEqual(self.install(REMOTE, "c3", relay_url=RELAY_URL).status_code, 200)
        response = self.bind(REMOTE, "c3", enabled=False)
        self.assertEqual(response.status_code, 200, response.body)
        self.assertNotIn("remote", self.alice_config()["mcp_servers"])
        self.assertEqual(self.tool_map()["servers"]["remote"]["tools"], {})
