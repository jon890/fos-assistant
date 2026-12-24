"""옛 보관 파일 디렉터리의 남은 파일과 칸 없는 플러그인의 바인딩을 검사한다.

대시보드는 보관 파일과 OAuth 파일을 쓰지도 읽지도 않는다. 남은 파일은 기동 때 세어 경고만 하고, purge 만 이름으로 지운다
(docs/features/platform/user-secret-store/design.md 의 「PR3c 구현 개정」).
"""

import json
import os
import pathlib
import types
import shared_path  # noqa: F401
from plugin_loading import patch_plugin
from dashboard_profile_api_support import DEMO, DEMO_BASE
import dashboard_profile_api_support as support
from test_connector_call import collected_logs


class ProfileApiConnectorVaultTest(support.ProfileApiRouteTest):
    def test_vault_routes_are_gone(self):
        """보관 파일을 쓰고 지우던 `/api/connector-vault` 는 plugin 이 받지 않는다."""
        self.assertFalse(hasattr(self.plugin.connector_vault, "VAULT_ROUTES"))
        routes = (pathlib.Path(__file__).resolve().parents[3] / "plugins/dashboard-profile-api/routes.py").read_text(
            encoding="utf-8")
        self.assertNotIn("connector-vault", routes)

    def test_startup_counts_leftovers_without_deleting_or_logging_names(self):
        """기동 때 남은 보관 파일과 OAuth 파일, 임시 파일을 세어 경고 한 줄만 남기고 지우지 않는다. 이름과 경로는 남기지 않는다."""
        self.bind_fixture()
        directory = self.hermes_root / "connector-vault"
        directory.mkdir()
        names = ["c1.json", "c1.pending", "c1.oauth", "c2.oauth.pending", ".connector-tmp", "notes.txt"]
        for name in names:
            (directory / name).write_text("secret_value_0123", encoding="utf-8")
        with collected_logs() as lines:
            counts = self.plugin._count_vault_leftovers()
        self.assertEqual(counts, {"vault": 1, "vault_pending": 1, "oauth": 1, "oauth_pending": 1, "temp": 1, "other": 1})
        self.assertEqual(sorted(path.name for path in directory.iterdir()), sorted(names))
        text = "\n".join(lines)
        self.assertIn("지우지 않는다", text)
        for leaked in ("secret_value_0123", "c1", str(directory)):
            self.assertNotIn(leaked, text)
        for path in directory.iterdir():
            path.unlink()
        with collected_logs() as lines:
            self.assertFalse(any(self.plugin._count_vault_leftovers().values()))
        self.assertNotIn("지우지 않는다", "\n".join(lines))

    def test_remove_vault_files_deletes_only_that_connection_by_name(self):
        """purge 가 쓰는 지우기는 그 연결의 네 파일만 이름으로 지운다. 이름이 틀리거나 링크면 거절한다."""
        self.bind_fixture()
        directory = self.hermes_root / "connector-vault"
        directory.mkdir()
        for name in ("c1.json", "c1.pending", "c1.oauth", "c1.oauth.pending", "c12.json"):
            (directory / name).write_text("{", encoding="utf-8")
        self.assertEqual(self.plugin._remove_vault_files("c1"), 4)
        self.assertEqual([path.name for path in directory.iterdir()], ["c12.json"])
        self.assertEqual(self.plugin._remove_vault_files("c1"), 0)
        with self.assertRaises(ValueError):
            self.plugin._remove_vault_files("../c1")
        (directory / "c3.json").symlink_to(directory / "c12.json")
        with self.assertRaises(ValueError):
            self.plugin._remove_vault_files("c3")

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

        async def verify(manifest, tool, env, timeout):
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
