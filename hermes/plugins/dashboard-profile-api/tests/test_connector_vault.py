"""없앤 보관 파일 경로와 연결 값 옮기기 경로, 칸 없는 플러그인의 바인딩을 검사한다.

연결 값은 Control Plane 만 갖는다(docs/features/platform/user-secret-store/design.md 의 「값 보관」).
"""

import json
import os
import pathlib
import types
import shared_path  # noqa: F401
from plugin_loading import patch_plugin
from dashboard_profile_api_support import DEMO, DEMO_BASE
import dashboard_profile_api_support as support


class ProfileApiConnectorVaultTest(support.ProfileApiRouteTest):
    def test_vault_and_secret_transfer_routes_are_gone(self):
        """보관 파일을 쓰고 지우던 `/api/connector-vault` 와 값을 옮기던 `/api/connector-secrets` 는 plugin 이 받지 않는다."""
        self.assertFalse(hasattr(self.plugin.connector_vault, "VAULT_ROUTES"))
        routes = (pathlib.Path(__file__).resolve().parents[3] / "plugins/dashboard-profile-api/routes.py").read_text(
            encoding="utf-8")
        self.assertNotIn("connector-vault", routes)
        self.assertNotIn("connector-secrets", routes)
        for action in ("export", "purge"):
            self.assertEqual(self.request("/api/connector-secrets/" + action, "POST", token="valid", body={}), 401)

    def test_connector_without_fields_is_bound_with_an_empty_vault(self):
        """칸이 없는 플러그인은 카탈로그에 오르고, 빈 `values` 로 확인 도구를 부르고 바인딩 설치가 된다."""
        demo, _ = self.bind_fixture()
        declared = json.loads((demo / "connector.json").read_text(encoding="utf-8"))
        declared["fields"] = []
        (demo / "connector.json").write_text(json.dumps(declared), encoding="utf-8")
        mcp = json.loads((demo / ".mcp.json").read_text(encoding="utf-8"))
        mcp["mcpServers"]["demo"]["env"] = {"DEMO_BASE": "${DEMO_BASE}"}
        (demo / ".mcp.json").write_text(json.dumps(mcp), encoding="utf-8")
        entry = next(item for item in self.request("/api/connectors/catalog", "GET", token="valid",
                                                   full_response=True).body if item["id"] == DEMO)
        self.assertEqual((entry["fields"], entry["skills"]), ([], ["demo"]))

        self.store_values("c7", DEMO, {})
        seen = []

        async def verify(manifest, tool, env, timeout, _rejection=None):
            seen.append((tool, env))
            return types.SimpleNamespace(structured_content={"scopes": []}, is_error=False, content=[])

        with patch_plugin(self.plugin, "_mcp_sdk_problem", return_value=None), \
                patch_plugin(self.plugin, "_run_connector_tool", verify):
            called = self.request("/api/connectors/%s/call" % DEMO, "POST", token="valid", full_response=True,
                                  body={"tool": "list_scopes", "values": {}})
        self.assertEqual((called.status_code, called.body), (200, {"ok": True, "result": {"scopes": []}}))
        self.assertEqual(seen, [("list_scopes", {"DEMO_BASE": DEMO_BASE,
                                                 "PATH": os.path.dirname(self.connector_command)})])

        installed = self.bind(vault="c7")
        self.assertEqual(installed.status_code, 200, installed.body)
        self.assertEqual(self.alice_config()["mcp_servers"]["demo"]["env"], {"DEMO_BASE": DEMO_BASE, **self.launcher_env("c7")})
        self.assertFalse((self.root / "alice/.env").exists())
        self.assertEqual(self.status_of()["connectors"][0]["configured"], True)
