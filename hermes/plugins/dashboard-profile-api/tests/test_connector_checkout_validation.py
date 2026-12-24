"""주문서 준비(CHECKOUT) 사례 표를 대시보드의 실제 준비 결과 검증에 넣는다. Control Plane 은 같은 표를 `ConnectorCheckoutSnapshotTest` 로 소비한다."""

import importlib
import json
import pathlib

from test_connector_manifest import ConnectorGateCase

REPO = pathlib.Path(__file__).resolve().parents[4]
MANIFEST = {"fields": [], "execution_guard": {
    "operations": {"fill_checkout": "CREATE"}, "kinds": {"fill_checkout": "CHECKOUT"}, "scope_fields": []}}


class ConnectorCheckoutValidationTest(ConnectorGateCase):
    @classmethod
    def setUpClass(cls):
        super().setUpClass()
        cls.validation = importlib.import_module(cls.plugin.__name__ + ".connector_guard_validation")
        cls.guard = importlib.import_module(cls.plugin.__name__ + ".connector.guard.core")
        cls.cases = json.loads((REPO / "test/resources/checkout-snapshot-v1.json").read_text())["cases"]

    def consume(self, case, manifest=MANIFEST):
        payload = {"v": 1, "executionArgs": case["executionArgs"], "summary": case["summary"]}
        return self.validation._prepare_result(payload, case["modelArgs"], manifest, "fill_checkout", {})

    def test_shared_cases(self):
        for case in self.cases:
            with self.subTest(case=case["name"]):
                if case["valid"]:
                    self.consume(case)
                else:
                    with self.assertRaises(ValueError):
                        self.consume(case)
        self.assertTrue(any(case["valid"] for case in self.cases) and not all(case["valid"] for case in self.cases))

    def test_checkout_summary_needs_checkout_kind_and_empty_scope(self):
        base = self.cases[0]
        order = {"fields": [], "execution_guard": dict(MANIFEST["execution_guard"], kinds={"fill_checkout": "ORDER"})}
        with self.assertRaises(ValueError):
            self.consume(base, order)
        scoped = {"fields": [{"key": "account", "env": "TEST_ACCOUNT"}], "execution_guard": dict(
            MANIFEST["execution_guard"], scope_fields=[{"arg": "account_seq", "field": "account"}])}
        with self.assertRaises(ValueError):
            self.consume(base, scoped)

    def test_navigation_declares_checkout_pages_and_avoided_labels_only_for_checkout(self):
        # 구매 탭 허락의 선언(purchase-flow 설계 「PR1 구매 탭 허락」). 대시보드는 모양만 보고 판정은 Control Plane 이 한다.
        good = {"checkout_pages": ["https://orders.pay.naver.com/"], "avoid_labels": ["장바구니"]}
        self.guard._guard_navigation(good, True)
        self.guard._guard_navigation(dict(good, avoid_labels=[]), True)
        for label, navigation, checkout in (
                ("not checkout", good, False),
                ("http", dict(good, checkout_pages=["http://orders.pay.naver.com/"]), True),
                ("no path", dict(good, checkout_pages=["https://orders.pay.naver.com"]), True),
                ("empty pages", dict(good, checkout_pages=[]), True),
                ("blank label", dict(good, avoid_labels=[" "]), True),
                ("extra", dict(good, x=1), True),
                ("type", ["https://orders.pay.naver.com/"], True)):
            with self.subTest(label=label), self.assertRaises(ValueError):
                self.guard._guard_navigation(navigation, checkout)

    def test_final_payment_tools_are_control_plane_only(self):
        from copy import deepcopy

        declared = {"schema": 2, "execution_guard": {
            "protocol": "approval-claim-v2", "prepare_tool": "prepare_checkout",
            "purchase_prepare_tool": "prepare_purchase", "scope_fields": [],
            "operations": {"fill_checkout": "CREATE", "execute_payment": "CREATE"},
            "kinds": {"fill_checkout": "CHECKOUT", "execute_payment": "PAYMENT"},
            "navigation": {"checkout_pages": ["https://example.test/order/"], "avoid_labels": []},
        }}
        policies = {
            "prepare_checkout": {"risk": "READ", "approval": "none"},
            "fill_checkout": {"risk": "PURCHASE", "approval": "always"},
            "prepare_purchase": {"risk": "READ", "approval": "none", "attended_only": True, "control_plane_only": True},
            "execute_payment": {"risk": "PURCHASE", "approval": "always", "control_plane_only": True},
        }
        manifest = {"fields": [], "server": {"env": {}}, "tools": policies}
        self.assertEqual(self.guard._guard_manifest(manifest, declared)["execution_guard"]["purchase_prepare_tool"],
                         "prepare_purchase")
        for name in ("prepare_purchase", "execute_payment"):
            with self.subTest(tool=name), self.assertRaises(ValueError):
                invalid = deepcopy(manifest)
                invalid["tools"][name]["control_plane_only"] = False
                self.guard._guard_manifest(invalid, declared)

    def test_final_purchase_read_rejects_execution_and_extra_side_effect_parameters(self):
        prepare = importlib.import_module(self.plugin.__name__ + ".connector_prepare")
        prepare._purchase_read_args({"v": 1, "stage": "CONFIRM", "tab": "TAB1", "document": "DOC1", "checkoutRef": "DRAFT1"})
        prepare._purchase_read_args({"v": 1, "stage": "READ", "productTab": "TAB1",
                                     "choice": {"url": "https://example.test/product", "options": [], "quantity": 1}})
        for args in (
                {"v": 1, "stage": "PAYMENT", "tab": "TAB1", "document": "DOC1"},
                {"v": 1, "stage": "START", "choice": {}, "ticket": "untrusted"},
                {"v": 1, "stage": "CONFIRM", "tab": "TAB1", "document": "has spaces"}):
            with self.subTest(args=args), self.assertRaises(ValueError):
                prepare._purchase_read_args(args)
