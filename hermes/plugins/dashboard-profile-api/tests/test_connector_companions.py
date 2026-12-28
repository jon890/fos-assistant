"""`assistant.json` 의 `companions` 를 검사해 카탈로그에 내는 규칙을 본다(`connectors/README.md` 의 「assistant.json」)."""

import logging

from test_connector_manifest import ConnectorGateCase


def companion(index=1, **changed):
    value = {"id": "other-%d" % index, "reason": "함께 연결하면 일 %d 도 해요" % index}
    value.update(changed)
    return value


class ConnectorCompanionsTest(ConnectorGateCase):

    def declare(self, companions):
        self.rewrite("connector.json", lambda value: value.update(companions=companions))

    def test_declared_companions_reach_the_catalog_in_order(self):
        """선언 순서대로 나오고 `reason` 의 앞뒤 빈칸은 지운다. 카탈로그에 없는 id 도 그대로 낸다."""
        self.declare([companion(1, reason=" 함께 연결해요 "), companion(2)])
        self.assertEqual(self.catalog()[0]["companions"], [{"id": "other-1", "reason": "함께 연결해요"}, companion(2)])

    def test_boundaries_are_accepted(self):
        """5개와 80자 `reason` 은 받는다."""
        declared = [companion(index, reason="가" * 80) for index in range(1, 6)]
        self.declare(declared)
        self.assertEqual(self.catalog()[0]["companions"], declared)

    def test_wrong_declaration_drops_only_the_field(self):
        """규칙을 하나라도 어기면 칸만 빠지고 경고가 남으며 플러그인은 남는다."""
        # 준비가 로그를 꺼 둔다. 경고를 읽는 동안만 켠다.
        logging.disable(logging.NOTSET)
        self.addCleanup(logging.disable, logging.CRITICAL)
        wrong = (
            "other-1", {"id": "other-1"}, ["other-1"], [{"id": "other-1"}], [{"reason": "이유"}],
            [companion(extra="칸")], [companion(id="Upper")], [companion(id=1)], [companion(id="other\n")],
            [companion(reason="")], [companion(reason="   ")], [companion(reason="가" * 81)], [companion(reason=1)],
            [companion(1), companion(1)], [companion(id="demo-notes")], [companion(index) for index in range(1, 7)],
            [companion(1), companion(2, reason="")],
        )
        for value in wrong:
            with self.subTest(value=repr(value)[:80]):
                self.declare(value)
                with self.assertLogs(self.plugin.logger, level="WARNING") as logs:
                    body = self.catalog()
                self.assertEqual(len(body), 1)
                self.assertNotIn("companions", body[0])
                self.assertTrue(any("companions" in line for line in logs.output))

    def test_without_declaration_there_is_no_field(self):
        """선언하지 않았거나 빈 목록이면 칸이 없다."""
        self.assertNotIn("companions", self.catalog()[0])
        self.assertEqual(self.plugin._connector_manifest("demo-notes")["companions"], [])
        self.declare([])
        self.assertNotIn("companions", self.catalog()[0])
