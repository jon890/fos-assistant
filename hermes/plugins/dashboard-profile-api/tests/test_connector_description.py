"""도구 설명의 표시 계약과 실제 카탈로그 합성을 검사한다."""

import importlib
import json
import pathlib

from test_connector_manifest import ConnectorGateCase, DEMO

FIXTURE = pathlib.Path(__file__).resolve().parents[4] / "test/fixtures/connector-tool-descriptions.json"


class ConnectorDescriptionTest(ConnectorGateCase):
    def test_shared_boundary_vectors_and_catalog_preserve_policy(self):
        original = (self.connector_root / "connector.json").read_text()
        baseline = self.plugin._connector_manifest(DEMO)
        for case in json.loads(FIXTURE.read_text()):
            with self.subTest(case=case["name"]):
                declared = json.loads(original)
                declared["schema"] = 2
                declared["tools"] = {"list_scopes": {"risk": "READ", "description": case["value"]}}
                (self.connector_root / "connector.json").write_text(json.dumps(declared))
                manifest = self.plugin._connector_manifest(DEMO)
                self.assertIsNotNone(manifest)
                self.assertEqual(manifest["tool_descriptions"]["list_scopes"], case["expected"])
                self.assertNotIn("description", manifest["tools"]["list_scopes"])
                status, response = self.request("/api/connectors/catalog", "GET")
                self.assertEqual(status, 200)
                self.assertEqual(response[0]["tools"]["list_scopes"].get("description"), case["expected"])
                self.assertEqual(manifest["tools"]["list_scopes"]["risk"], "READ")
                self.assertEqual(manifest["tools"]["list_scopes"]["approval"], "none")
        (self.connector_root / "connector.json").write_text(original)
        self.assertEqual(self.plugin._connector_manifest(DEMO)["tools"], baseline["tools"])

    def test_summary_follows_description_rules_and_stays_out_of_policy(self):
        original = (self.connector_root / "connector.json").read_text()
        for case in json.loads(FIXTURE.read_text()):
            with self.subTest(case=case["name"]):
                declared = json.loads(original)
                declared["schema"] = 2
                declared["tools"] = {"list_scopes": {
                    "risk": "READ", "title": "범위 보기", "summary": case["value"], "description": "모델용 설명"}}
                (self.connector_root / "connector.json").write_text(json.dumps(declared))
                manifest = self.plugin._connector_manifest(DEMO)
                self.assertIsNotNone(manifest)
                self.assertEqual(manifest["tool_summaries"]["list_scopes"], case["expected"])
                self.assertNotIn("summary", manifest["tools"]["list_scopes"])
                status, response = self.request("/api/connectors/catalog", "GET")
                self.assertEqual(status, 200)
                self.assertEqual(response[0]["tools"]["list_scopes"].get("summary"), case["expected"])
                self.assertEqual(response[0]["tools"]["list_scopes"]["description"], "모델용 설명")
        (self.connector_root / "connector.json").write_text(original)

    def test_legacy_missing_and_empty_catalog(self):
        module = importlib.import_module(self.plugin.__name__ + ".connector.declaration.description")
        self.assertEqual(module._tool_descriptions({"schema": 1}), {})
        self.assertEqual(module._tool_descriptions({"schema": 2, "tools": {"a": {"risk": "READ"}}}), {"a": None})
        self.assertEqual(module._tool_summaries({"schema": 1}), {})
        self.assertEqual(module._tool_summaries({"schema": 2, "tools": {"a": {"risk": "READ"}}}), {"a": None})
