"""환경 변수 목록 없이 묶음 루트에서 읽은 플러그인의 붙이기와, 배포가 디렉터리를 지운 뒤의 동작을 검사한다."""

import json
import os
import shutil
from unittest import mock

import shared_path  # noqa: F401
from dashboard_profile_api_support import DEMO, OTHER
import dashboard_profile_api_support as support


class ConnectorBundledTest(support.ProfileApiRouteTest):
    def setUp(self):
        super().setUp()
        self.bundle = self.root.parent.resolve() / "connector-bundle"
        self.bundle.mkdir()
        for source, name in zip(self.bind_fixture(), (DEMO, OTHER)):
            # 묶음에서 저절로 드는 플러그인은 운영자 env 를 받지 못한다. 시험 플러그인의 선언에서 뺀다.
            declared = json.loads((source / "connector.json").read_text(encoding="utf-8"))
            operator_env = declared.pop("operator_env")
            (source / "connector.json").write_text(json.dumps(declared), encoding="utf-8")
            mcp = json.loads((source / ".mcp.json").read_text(encoding="utf-8"))
            for server in mcp["mcpServers"].values():
                for env in operator_env:
                    server["env"].pop(env)
            (source / ".mcp.json").write_text(json.dumps(mcp), encoding="utf-8")
            source.rename(self.bundle / name)
        patch = mock.patch.dict(os.environ, {"FOS_ASSISTANT_CONNECTOR_AGENT_ROOT": str(self.bundle)})
        patch.start()
        self.addCleanup(patch.stop)
        os.environ.pop("FOS_ASSISTANT_CONNECTOR_ROOTS")

    def catalog(self):
        response = self.request("/api/connectors/catalog", "GET", token="valid", full_response=True)
        self.assertEqual(response.status_code, 200, response.body)
        return sorted(entry["id"] for entry in response.body)

    def test_bundled_connector_that_needs_operator_env_is_left_out_of_the_catalog(self):
        """묶음의 플러그인이 운영자 값(`operator_env`)을 요구하면 그 플러그인만 카탈로그에서 빠지고 나머지는 그대로 나온다."""
        declaration = self.bundle / OTHER / "connector.json"
        declared = json.loads(declaration.read_text(encoding="utf-8"))
        definition = self.bundle / OTHER / ".mcp.json"
        mcp = json.loads(definition.read_text(encoding="utf-8"))
        self.assertEqual(self.catalog(), sorted([DEMO, OTHER]))

        declaration.write_text(json.dumps({**declared, "operator_env": ["OTHER_BASE"]}), encoding="utf-8")
        for server in mcp["mcpServers"].values():
            server["env"]["OTHER_BASE"] = "${OTHER_BASE}"
        definition.write_text(json.dumps(mcp), encoding="utf-8")

        self.assertEqual(self.catalog(), [DEMO])

    def test_bundled_connectors_bind_and_survive_a_removed_directory(self):
        self.assertEqual(self.catalog(), sorted([DEMO, OTHER]))
        self.assertEqual(self.bind(DEMO, "c1").status_code, 200)
        self.assertEqual(self.bind(OTHER, "c2").status_code, 200)
        self.assertEqual(self.launched()[1]["command"], self.connector_command)

        shutil.rmtree(self.bundle / OTHER)

        # 목록과 상태 조회는 남은 플러그인을 그대로 싣고, 빠진 것은 붙은 채 쓸 수 없다고 답한다.
        self.assertEqual(self.catalog(), [DEMO])
        status = self.status_of()
        self.assertEqual([(entry["plugin"], entry["enabled"], entry["configured"]) for entry in status["connectors"]],
                         [(DEMO, True, True), (OTHER, True, False)])
        # 남은 플러그인은 확인되고, 떼었다 다시 붙는다. 빠진 플러그인의 서버는 도구 없이 대응에 남는다.
        self.assertEqual(self.connector_probe(), 204)
        self.assertEqual(self.bind(DEMO, enabled=False).status_code, 200)
        self.assertEqual(self.bind(DEMO, "c1").status_code, 200)
        self.assertIn("mcp__demo__list_scopes", self.tool_map()["servers"]["demo"]["tools"])
        self.assertEqual(self.tool_map()["servers"]["other"]["tools"], {})
        self.assertIs(self.policy_hook(), True)
        self.assertEqual(self.connector_probe(), 204)

        # 빠진 플러그인은 새로 붙이지 못하고 떼기만 된다.
        self.assertEqual(self.request("/api/connectors", "PUT", token="valid", body={
            "profile": "alice", "plugin": OTHER, "enabled": True,
            "bind": {"vault": "c2", "values_url": support.VALUES_URL}}), 400)
        self.assertEqual(self.bind(OTHER, enabled=False).status_code, 200)
        self.assertNotIn("other", self.alice_config()["mcp_servers"])
        self.assertFalse((self.root / "alice/skills/other").exists())
        self.assertEqual([entry["plugin"] for entry in self.status_of()["connectors"]], [DEMO])
        self.assertEqual(self.connector_probe(), 204)
