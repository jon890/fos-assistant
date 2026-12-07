"""`assistant.json` 의 `use_cases` 를 검사해 카탈로그에 내는 규칙을 본다(`connectors/README.md` 「사용 사례 선언」)."""

import logging

from test_connector_manifest import ConnectorGateCase


def case(index, **changed):
    value = {"id": "case-%d" % index, "title": "사례 %d" % index, "prompt": "사례 %d 를 해 줘" % index}
    value.update(changed)
    return value


class ConnectorUseCasesTest(ConnectorGateCase):

    def declare(self, cases):
        self.rewrite("connector.json", lambda value: value.update(use_cases=cases))

    def test_valid_cases_reach_the_catalog_in_declared_order(self):
        """맞는 사례는 선언 순서대로 나오고, 앞뒤 빈칸은 지우며, 설명이 없는 사례에는 그 칸이 없다."""
        self.declare([case(1, description=" 한 줄 설명 "), case(2, title="  사례 둘  ")])
        self.assertEqual(self.catalog()[0]["use_cases"], [
            {"id": "case-1", "title": "사례 1", "prompt": "사례 1 를 해 줘", "description": "한 줄 설명"},
            {"id": "case-2", "title": "사례 둘", "prompt": "사례 2 를 해 줘"},
        ])

    def test_invalid_case_is_left_out_and_the_connector_stays(self):
        """틀린 사례만 빠지고 나머지 사례와 플러그인은 카탈로그에 남는다."""
        invalid = [
            "글", {"title": "제목", "prompt": "글"}, case(3, id="Upper"), case(3, id="-lead"),
            case(3, title=""), case(3, title="   "), case(3, title="가" * 41), case(3, prompt="가" * 301),
            case(3, prompt=1), case(3, description="가" * 81), case(3, description=None), case(3, extra="칸"),
        ]
        for item in invalid:
            with self.subTest(item=repr(item)[:60]):
                self.declare([case(1), item, case(2)])
                body = self.catalog()
                self.assertEqual(len(body), 1)
                self.assertEqual([found["id"] for found in body[0]["use_cases"]], ["case-1", "case-2"])

    def test_category_and_icon_names_reach_the_catalog(self):
        """범주와 아이콘 이름은 그대로 나온다. 화면이 모르는 이름도 형식만 맞으면 받는다."""
        self.declare([case(1, category="mail", icon="inbox"), case(2, category="future-kind", icon="x" * 40)])
        found = self.catalog()[0]["use_cases"]
        self.assertEqual([(item["category"], item["icon"]) for item in found], [("mail", "inbox"), ("future-kind", "x" * 40)])

    def test_wrong_category_or_icon_leaves_the_case_out(self):
        """범주나 아이콘이 문자열이 아니거나 이름 형식이 아니면 그 사례만 빠진다."""
        for changed in ({"category": "Mail"}, {"category": ""}, {"category": None}, {"icon": 3},
                        {"icon": "cloud sun"}, {"icon": "x" * 41}, {"category": "mail\n"}):
            with self.subTest(changed=changed):
                self.declare([case(1), case(3, **changed), case(2)])
                self.assertEqual([found["id"] for found in self.catalog()[0]["use_cases"]], ["case-1", "case-2"])

    def test_boundary_lengths_are_accepted(self):
        """제목 40자, 글 300자, 설명 80자는 받는다."""
        self.declare([case(1, title="가" * 40, prompt="가" * 300, description="가" * 80)])
        self.assertEqual(len(self.catalog()[0]["use_cases"]), 1)

    def test_steps_reach_the_catalog_trimmed(self):
        """단계 2개와 4개, 40자 단계는 앞뒤 빈칸만 지워 순서대로 나오고, 선언하지 않은 사례에는 칸이 없다(맡길 일 설계 「템플릿 선언의 단계」)."""
        self.declare([
            case(1, steps=[" 물건과 예산 정하기 ", "찾고 비교하기"]),
            case(2, steps=["가" * 40, "둘", "셋", "넷"]),
            case(3),
        ])
        found = self.catalog()[0]["use_cases"]
        self.assertEqual(found[0]["steps"], ["물건과 예산 정하기", "찾고 비교하기"])
        self.assertEqual(found[1]["steps"], ["가" * 40, "둘", "셋", "넷"])
        self.assertNotIn("steps", found[2])

    def test_wrong_steps_leave_the_case_out(self):
        """단계가 1개나 5개, 빈 배열, 빈 글, 41자, 문자열 아님, 배열 아님이면 그 사례만 빠지고 플러그인은 남는다."""
        for steps in (["하나"], ["가", "나", "다", "라", "마"], [], ["하나", "  "], ["하나", "가" * 41],
                      ["하나", 2], ["하나", None], "하나, 둘", None):
            with self.subTest(steps=steps):
                self.declare([case(1), case(3, steps=steps), case(2)])
                body = self.catalog()
                self.assertEqual(len(body), 1)
                self.assertEqual([found["id"] for found in body[0]["use_cases"]], ["case-1", "case-2"])

    def test_repeated_id_keeps_the_first_case(self):
        """같은 id 가 다시 나오면 뒤의 것만 뺀다."""
        self.declare([case(1), case(1, title="뒤의 것")])
        self.assertEqual(self.catalog()[0]["use_cases"], [case(1)])

    def test_only_the_first_eight_cases_are_kept(self):
        """9개를 선언하면 앞 8개만 낸다."""
        self.declare([case(index) for index in range(1, 10)])
        self.assertEqual([found["id"] for found in self.catalog()[0]["use_cases"]],
                         ["case-%d" % index for index in range(1, 9)])

    def test_non_array_declaration_drops_only_the_field(self):
        """배열이 아닌 선언은 칸 없이 플러그인이 남는다."""
        self.declare({"id": "case-1"})
        body = self.catalog()
        self.assertEqual(len(body), 1)
        self.assertNotIn("use_cases", body[0])

    def test_connector_without_cases_has_no_field(self):
        """선언하지 않은 플러그인의 카탈로그에는 `use_cases` 칸이 없다. 옛 칸 모양을 그대로 둔다."""
        body = self.catalog()
        self.assertNotIn("use_cases", body[0])
        self.assertEqual(self.plugin._connector_manifest("demo-notes")["use_cases"], [])


class ConnectorStartUseCaseTest(ConnectorGateCase):
    """`start_use_case` 는 사례의 id 하나를 고르고, 틀리면 그 칸만 버린다(career-evidence 설계 「시작 단추」)."""

    def declare(self, **changed):
        self.rewrite("connector.json", lambda value: value.update(use_cases=[case(1), case(2)], **changed))

    def test_declared_case_id_reaches_the_catalog(self):
        """사례가 있는 id 는 카탈로그에 그 id 로 나온다."""
        self.declare(start_use_case="case-2")
        self.assertEqual(self.catalog()[0]["start_use_case"], "case-2")

    def test_wrong_value_drops_only_the_field(self):
        """없는 id, 빠진 사례의 id, 문자열이 아닌 값은 칸만 빠지고 경고가 남으며 플러그인과 사례는 남는다."""
        # 준비가 로그를 꺼 둔다. 경고를 읽는 동안만 켠다.
        logging.disable(logging.NOTSET)
        self.addCleanup(logging.disable, logging.CRITICAL)
        for value in ("case-9", "Upper", 2, ["case-1"], {"id": "case-1"}):
            with self.subTest(value=value):
                self.declare(start_use_case=value)
                with self.assertLogs(self.plugin.logger, level="WARNING") as logs:
                    body = self.catalog()
                self.assertEqual(len(body), 1)
                self.assertNotIn("start_use_case", body[0])
                self.assertEqual(len(body[0]["use_cases"]), 2)
                self.assertTrue(any("start_use_case" in line for line in logs.output))

    def test_without_declaration_there_is_no_field(self):
        """선언하지 않으면 칸이 없다. 옛 칸 모양을 그대로 둔다."""
        self.declare()
        self.assertNotIn("start_use_case", self.catalog()[0])
        self.assertIsNone(self.plugin._connector_manifest("demo-notes")["start_use_case"])
