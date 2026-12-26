"""`assistant.json` 의 `owned_sites` 를 검사해 카탈로그에 내는 규칙을 본다(`connectors/README.md` 의 assistant.json 절)."""

import sys

from test_connector_manifest import DEMO, ConnectorGateCase


class ConnectorOwnedSitesTest(ConnectorGateCase):

    def declare(self, sites):
        self.rewrite("connector.json", lambda value: value.update(owned_sites=sites))

    def owned(self):
        return sys.modules[self.plugin.__name__ + ".connector.declaration.owned_sites"]

    def test_valid_declaration_reaches_the_catalog(self):
        """바른 선언은 중복을 빼고 선언 순서대로 카탈로그에 나온다."""
        self.declare(["mail.google.com", "tossinvest.com", "mail.google.com"])
        self.assertEqual(self.catalog()[0]["owned_sites"], ["mail.google.com", "tossinvest.com"])

    def test_missing_declaration_leaves_no_field(self):
        """선언하지 않은 플러그인의 카탈로그 항목에는 칸이 없다. 옛 Control Plane 이 읽는 모양 그대로다."""
        self.assertNotIn("owned_sites", self.catalog()[0])
        self.declare([])
        self.assertNotIn("owned_sites", self.catalog()[0])

    def test_invalid_declaration_drops_only_the_field(self):
        """틀린 선언은 칸만 버리고 플러그인은 카탈로그에 남는다."""
        invalid = ["mail.google.com", ["Mail.Google.com"], ["https://mail.google.com"], ["mail.google.com/inbox"],
                   ["mail.google.com:443"], ["*.google.com"], ["localhost"], [""], [1], ["a." * 130 + "com"],
                   ["s%d.example.com" % index for index in range(21)]]
        for sites in invalid:
            with self.subTest(sites=repr(sites)[:60]):
                self.declare(sites)
                body = self.catalog()
                self.assertEqual([entry["id"] for entry in body], [DEMO])
                self.assertNotIn("owned_sites", body[0])

    def test_owner_browser_plugin_does_not_own_sites(self):
        """「내 브라우저」 를 쓰는 플러그인의 선언은 칸만 버린다."""
        self.rewrite("connector.json", lambda value: value.update(owner_browser_env="DEMO_BROWSER_URL"))
        self.rewrite(".mcp.json", lambda value: value["mcpServers"]["demo"]["env"].update(DEMO_BROWSER_URL="${DEMO_BROWSER_URL}"))
        self.declare(["blog.naver.com"])
        body = self.catalog()
        self.assertEqual([entry["id"] for entry in body], [DEMO])
        self.assertIs(body[0]["owner_browser"], True)
        self.assertNotIn("owned_sites", body[0])

    def test_sites_claimed_by_two_plugins_are_dropped_from_both(self):
        """두 플러그인이 같은 호스트를 적으면 그 호스트만 둘 다 뺀다."""
        manifests = [{"id": "first", "owned_sites": ("mail.google.com", "shared.example.com")},
                     {"id": "second", "owned_sites": ("shared.example.com",)},
                     {"id": "third"}]
        shaped = self.owned()._with_catalog_owned_sites(manifests)
        self.assertEqual({manifest["id"]: manifest["catalog_owned_sites"] for manifest in shaped},
                         {"first": ["mail.google.com"], "second": [], "third": []})
