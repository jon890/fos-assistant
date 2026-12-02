"""값 받기 주소로 설치한 중계 정의를 검사한다(docs/features/platform/user-secret-store/design.md 의 「실행기 정의」).

새 Control Plane 은 로컬 플러그인의 바인딩 설치에 `bind.values_url` 을 보내고 값을 보내지 않는다. 옛 Control Plane 은 `bind.vault` 만 보낸다.
"""

import json
import os
import pathlib
import sys
from unittest import mock

from dashboard_profile_api_support import (DEMO, DEMO_VALUE, OTHER, OTHER_VALUE, REMOTE, REMOTE_URL, REMOTE_VALUE,
                                           remote_connector)
import dashboard_profile_api_support as support
from test_connector_launcher_relay import FAKE, Launched

VALUES_URL = "http://127.0.0.1:9/internal/connector-values"
VALUES_URL_ENV = "FOS_ASSISTANT_CONNECTOR_VALUES_URL"


class RelayBindingTest(support.ProfileApiRouteTest):
    def setUp(self):
        super().setUp()
        self.bind_fixture()
        remote = remote_connector(self.root.parent / "remote-connector")
        roots = json.loads(os.environ["FOS_ASSISTANT_CONNECTOR_ROOTS"])
        roots[REMOTE] = {"root": str(remote), "url": REMOTE_URL}
        patch = mock.patch.dict(os.environ, {"FOS_ASSISTANT_CONNECTOR_ROOTS": json.dumps(roots)})
        patch.start()
        self.addCleanup(patch.stop)
        self.assertEqual(self.vault("PUT", vault="c3", connector=REMOTE, values={"token": REMOTE_VALUE}).status_code, 200)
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

    def test_legacy_vault_install_is_unchanged(self):
        """옛 Control Plane 의 `bind.vault` 설치는 보관 파일 정의이고 이름 대응에 `credential` 이 없다."""
        response = self.install()
        self.assertEqual(response.status_code, 200, response.body)
        definition = self.alice_config()["mcp_servers"]["demo"]
        self.assertNotIn(VALUES_URL_ENV, definition["env"])
        self.assertIn("FOS_ASSISTANT_CONNECTOR_VAULT_DIR", definition["env"])
        self.assertNotIn("credential", self.tool_map()["servers"]["demo"])

    def test_switching_from_vault_to_relay_requires_restart(self):
        """보관 파일 정의를 중계 정의로 바꾸면 이미 있던 서버의 정의가 달라져 재시작 대기를 답한다."""
        self.assertEqual(self.install().status_code, 200)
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
        self.assertEqual(self.install(values_url=VALUES_URL).status_code, 200)
        self.assertEqual(self.install(OTHER, "c2").status_code, 200)
        before = self.tree("alice")
        counts = self.plugin._migrate_bindings()
        self.assertEqual(counts["moved"], 0)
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
        self.assertEqual(definition["env"][VALUES_URL_ENV], VALUES_URL)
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
