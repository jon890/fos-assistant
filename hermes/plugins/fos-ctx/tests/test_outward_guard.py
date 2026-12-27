"""fos-ctx 가 바깥에 닿는 안전 목록 도구를 session 마다 처음 한 번 Control Plane 에 묻는지 본다.

계약의 정본은 `hermes/plugins/fos-ctx/README.md` 의 「도구 판정」 이다. Control Plane 은 하루 기억 정리 실행에서만 막는다.
"""

import itertools
import json
import os
import unittest

from test_fos_ctx import FAKE_MCP_CREDENTIAL, VECTOR_ROOT, VECTOR_SESSION, GuardServerFixture


REMOTE_IMAGE = {"image_url": "https://images.example/a.png"}


class OutwardGuardTest(GuardServerFixture):

    def test_asks_once_per_session_and_remembers_allow(self):
        """같은 session 의 web_search 두 번에 질의는 한 번이고, 다른 session 은 다시 묻는다."""
        self.assertIsNone(self.call("web_search"))
        self.assertIsNone(self.call("web_search"))
        self.assertIsNone(self.call("web_extract"))
        self.assertEqual(len(self.requests), 1)
        body = self.requests[0]["body"]
        self.assertEqual(self.requests[0]["path"], "/internal/hermes/tool-guard")
        self.assertEqual(self.requests[0]["headers"]["Authorization"], "Bearer " + FAKE_MCP_CREDENTIAL)
        self.assertEqual((body["v"], body["hermes_tool"], body["session_id"], body["root_session_id"]),
                         (1, "web_search", VECTOR_SESSION, VECTOR_ROOT))
        self.assertTrue(body["tool_call_id"].startswith(self.plugin.OUTWARD_CALL_PREFIX))

        self.assertIsNone(self.call("vision_analyze", session="다른-세션", args=REMOTE_IMAGE))
        self.assertEqual(len(self.requests), 2)

    def test_block_answer_blocks_and_is_not_remembered(self):
        """막는 답이면 그 글로 막고, 다음 호출도 다시 묻는다."""
        self.answer = (200, json.dumps({"decision": "block", "message": "기억 정리에서는 못 쓴다"}).encode("utf-8"))
        for _ in range(2):
            self.assertEqual(self.call("web_search"), {"action": "block", "message": "기억 정리에서는 못 쓴다"})
        self.assertEqual(len(self.requests), 2)

    def test_not_found_blocks_and_asks_again(self):
        """404 도 다른 실패처럼 막고, 허용을 기억하지 않아 다음 호출에 다시 묻는다."""
        self.answer = (404, b"{}")
        for _ in range(2):
            self.assertEqual(self.call("web_search")["action"], "block")
        self.assertEqual(len(self.requests), 2)

    def test_errors_and_missing_token_block(self):
        """5xx 나 연결 오류, 판정 주소 없음이면 막는다. 하루 정리 중 장애로 바깥에 나가는 길을 열지 않는다."""
        self.answer = (500, b"{}")
        self.assertEqual(self.call("web_search"), {"action": "block", "message": self.plugin.GUARD_BLOCK_MESSAGE})
        os.environ.pop("FOS_CTX_POLICY_URL", None)
        self.assertEqual(self.call("web_extract", session="세션-없음"),
                         {"action": "block", "message": self.plugin.GUARD_BLOCK_MESSAGE})

    def test_local_vision_is_asked_without_outward_prefix(self):
        """로컬 이미지를 읽는 vision_analyze 는 바깥 도구가 아니라 보통 판정으로 묻고, 허용을 session 에 기억하지 않는다."""
        local = {"image_url": "/tmp/a.png"}
        self.assertIsNone(self.call("vision_analyze", args=local))
        self.assertIsNone(self.call("vision_analyze", args=local))
        self.assertEqual(len(self.requests), 2)
        self.assertFalse(self.requests[0]["body"]["tool_call_id"].startswith(self.plugin.OUTWARD_CALL_PREFIX))


    def test_inner_safe_tools_do_not_ask(self):
        """바깥에 닿지 않는 안전 목록 도구는 묻지 않는다."""
        for tool in ("skills_list", "skill_view", "todo_list", "tool_search", "tool_describe"):
            with self.subTest(tool=tool):
                self.assertIsNone(self.call(tool))
        self.assertEqual(self.requests, [])

    def test_judge_session_without_tools_blocks_safe_tools(self):
        """도구 없이 답하는 판단 session 은 안전 목록 도구까지 묻지 않고 막는다."""
        judges = [prefix + "1" for prefix in self.plugin.NO_TOOLS_SESSION_PREFIXES]
        for judge, tool in itertools.product(judges, sorted(self.plugin.SAFE_TOOLS)):
            with self.subTest(judge=judge, tool=tool):
                self.assertEqual(self.call(tool, session=judge, args=REMOTE_IMAGE),
                                 {"action": "block", "message": self.plugin.NO_TOOLS_MESSAGE})
        self.assertEqual(self.requests, [])


if __name__ == "__main__":
    unittest.main()
