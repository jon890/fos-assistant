"""상품 고르기 카드 원문의 사례 표를 대시보드의 검사에 넣는다. Control Plane 은 같은 표를 `OfferSnapshotTest` 로 소비한다."""

import importlib
import json
import pathlib
from unittest import mock

from test_connector_manifest import ConnectorGateCase

REPO = pathlib.Path(__file__).resolve().parents[4]
CHECKOUT_GUARD = {"protocol": "approval-claim-v2", "prepare_tool": "prepare_checkout", "offer_tool": "prepare_offer",
                  "scope_fields": [], "operations": {"fill_checkout": "CREATE"}, "kinds": {"fill_checkout": "CHECKOUT"}}
POLICIES = {"prepare_offer": {"risk": "READ", "approval": "none", "attended_only": True},
            "prepare_checkout": {"risk": "READ", "approval": "none"},
            "fill_checkout": {"risk": "PURCHASE", "approval": "always"}}


class ConnectorOfferValidationTest(ConnectorGateCase):
    @classmethod
    def setUpClass(cls):
        super().setUpClass()
        cls.offer = importlib.import_module(cls.plugin.__name__ + ".connector.guard.offer_validation")
        cls.guard = importlib.import_module(cls.plugin.__name__ + ".connector.guard.core")
        cls.prepare = importlib.import_module(cls.plugin.__name__ + ".connector_prepare")
        cls.cases = json.loads((REPO / "test/resources/offer-snapshot-v1.json").read_text())["cases"]

    def test_shared_cases(self):
        for case in self.cases:
            with self.subTest(case=case["name"]):
                if case["valid"]:
                    self.assertEqual(self.offer._offer_result(case["payload"]), case["payload"])
                else:
                    with self.assertRaises(ValueError):
                        self.offer._offer_result(case["payload"])
        self.assertTrue(any(case["valid"] for case in self.cases) and not all(case["valid"] for case in self.cases))

    def test_offer_tool_is_attended_read_tool_of_checkout_declaration_only(self):
        self.guard._guard_offer_tool(CHECKOUT_GUARD, POLICIES)
        for label, guard, policies in (
                ("준비 도구와 같은 이름", dict(CHECKOUT_GUARD, offer_tool="prepare_checkout"), POLICIES),
                ("실행 도구", dict(CHECKOUT_GUARD, offer_tool="fill_checkout"), POLICIES),
                ("선언하지 않은 도구", dict(CHECKOUT_GUARD, offer_tool="missing"), POLICIES),
                ("사람 없는 실행에서도 도는 도구", CHECKOUT_GUARD,
                 dict(POLICIES, prepare_offer={"risk": "READ", "approval": "none"})),
                ("쓰기 도구", CHECKOUT_GUARD,
                 dict(POLICIES, prepare_offer={"risk": "WRITE", "approval": "none", "attended_only": True})),
                ("금융 선언", dict(CHECKOUT_GUARD, kinds={"fill_checkout": "ORDER"}), POLICIES)):
            with self.subTest(label), self.assertRaises(ValueError):
                self.guard._guard_offer_tool(guard, policies)

    def test_prepare_path_tells_offer_tool_apart(self):
        manifest = {"execution_guard": CHECKOUT_GUARD}
        self.assertTrue(self.prepare._guard_offer(manifest, "prepare_offer"))
        self.assertFalse(self.prepare._guard_offer(manifest, "fill_checkout"))
        self.assertFalse(self.prepare._guard_offer({"execution_guard": None}, "prepare_offer"))

    def test_tool_map_marks_offer_tool_so_fos_ctx_waits_longer(self):
        """상품 고르기와 결제 맥락을 쓰는 도구의 등록 이름을 분리해 전달한다."""
        state = importlib.import_module(self.plugin.__name__ + ".connector_state")
        manifest = {"mcp_server": "shop", "tools": {"prepare_offer": {}, "prepare_checkout": {"payment_context": True}}, "errors": {},
                    "execution_guard": CHECKOUT_GUARD}
        entry = {"mcp_server": "shop", "server": {}}
        with mock.patch.object(state, "_connector_roots", return_value={"shop-plugin": None}), \
                mock.patch.object(state, "_connector_manifest", return_value=manifest), \
                mock.patch.object(state, "_server_matches", return_value=True), \
                mock.patch.object(state, "_is_relay", return_value=False):
            server = state._connector_tool_map({"shop-plugin": entry})["servers"]["shop"]
            self.assertEqual(server["payment_tools"], ["mcp__shop__prepare_checkout"])
            self.assertEqual(server["offer_tools"], ["mcp__shop__prepare_offer"])
            self.assertEqual(server["prepare_tools"], ["mcp__shop__prepare_checkout"])
            manifest["execution_guard"] = None
            server = state._connector_tool_map({"shop-plugin": entry})["servers"]["shop"]
            self.assertNotIn("offer_tools", server)
            self.assertNotIn("prepare_tools", server)
