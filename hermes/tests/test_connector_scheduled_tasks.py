"""`assistant.json` 의 `scheduled_tasks` 를 검사해 카탈로그에 내는 규칙을 본다(`hermes/connectors/README.md` 「정기 작업 선언」)."""

from test_connector_manifest import ConnectorGateCase


def task(index, **changed):
    value = {"id": "task-%d" % index, "title": "작업 %d" % index, "instruction": "작업 %d 를 해 줘" % index,
             "cron": "0 20 L * *", "skill": "demo"}
    value.update(changed)
    return value


class ConnectorScheduledTasksTest(ConnectorGateCase):

    def declare(self, tasks):
        self.rewrite("connector.json", lambda value: value.update(scheduled_tasks=tasks))

    def test_valid_tasks_reach_the_catalog_in_declared_order(self):
        """맞는 선언은 선언 순서대로 나오고 글의 앞뒤 빈칸은 지운다."""
        self.declare([task(1, title=" 말일 리뷰 "), task(2)])
        self.assertEqual(self.catalog()[0]["scheduled_tasks"], [
            {"id": "task-1", "title": "말일 리뷰", "instruction": "작업 1 를 해 줘", "cron": "0 20 L * *", "skill": "demo"},
            task(2),
        ])

    def test_invalid_task_is_left_out_and_the_connector_stays(self):
        """틀린 항목만 빠지고 나머지 항목과 플러그인은 카탈로그에 남는다."""
        invalid = [
            "글", {"title": "제목"}, task(3, id="Upper"), task(3, id="a" * 41), task(3, title="가" * 41),
            task(3, title=" "), task(3, instruction="가" * 8001), task(3, cron="0 20 L *"), task(3, cron="0 20 L * * *"),
            task(3, skill="missing"), task(3, skill=None), task(3, extra="칸"),
        ]
        for item in invalid:
            with self.subTest(item=repr(item)[:60]):
                self.declare([task(1), item, task(2)])
                body = self.catalog()
                self.assertEqual(len(body), 1)
                self.assertEqual([found["id"] for found in body[0]["scheduled_tasks"]], ["task-1", "task-2"])

    def test_repeated_id_keeps_the_first_task(self):
        """같은 id 가 다시 나오면 뒤의 것만 뺀다."""
        self.declare([task(1), task(1, title="뒤의 것")])
        self.assertEqual(self.catalog()[0]["scheduled_tasks"], [task(1)])

    def test_only_the_first_three_tasks_are_kept(self):
        """넷을 선언하면 앞 셋만 낸다."""
        self.declare([task(index) for index in range(1, 5)])
        self.assertEqual([found["id"] for found in self.catalog()[0]["scheduled_tasks"]], ["task-1", "task-2", "task-3"])

    def test_connector_without_tasks_has_no_field(self):
        """선언하지 않았거나 배열이 아니면 카탈로그에 칸이 없다."""
        self.assertNotIn("scheduled_tasks", self.catalog()[0])
        self.declare({"id": "task-1"})
        body = self.catalog()
        self.assertEqual(len(body), 1)
        self.assertNotIn("scheduled_tasks", body[0])
