# 코드 규칙: rule-63. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
"""로컬 실제 검증 스택이 Hermes 의 MCP 연결이 쉬는 상태로 남았는지 기록으로 읽으며 기대는 문구가 그대로인지 본다.

`infra/local/stack/mcp-ready.ts` 의 `fosMcpState` 는 up 끝에 profile 마다 agent.log 에서 Control Plane MCP 가
쉬는 상태(parked)로 남았는지 읽고, 그러면 Hermes 를 한 번 다시 시작한다. 그 판정은 아래 문구에 기댄다.

- 처음 연결 실패와 재연결 실패로 쉬게 두는 기록은 "parking" 을 쓴다
- 쉼에서 다시 붙은 기록은 "revived" 를 쓴다
- 붙은 기록은 서버 이름 뒤 괄호에 전송 방식을 두고 "registered N tool(s)" 를 쓰고, 연결 실패 기록은 "Failed to connect to MCP server" 를 쓴다

Hermes 소스 검사는 `HERMES_SOURCE` 를 줄 때만 돈다. `node scripts/checks/hermes/check-hermes-contract.ts` 가 이 값을 준다.
"""

import os
import pathlib
import unittest

import shared_path  # noqa: F401
import hermes_contract as contract


SOURCE_ENV = "HERMES_SOURCE"
REQUIRED_ENV = "HERMES_CONTRACT_REQUIRED"


class McpParkLogContractTest(unittest.TestCase):
    """`HERMES_SOURCE` 의 Hermes 소스에서 MCP 쉼과 다시 붙음의 기록 문구를 대조한다."""

    @classmethod
    def setUpClass(cls):
        if not os.environ.get(SOURCE_ENV):
            if os.environ.get(REQUIRED_ENV):
                raise AssertionError("%s 가 없다" % SOURCE_ENV)
            raise unittest.SkipTest("%s 가 없어 MCP 쉼 기록 문구를 확인하지 않는다" % SOURCE_ENV)
        cls.root = pathlib.Path(os.environ[SOURCE_ENV]).resolve()

    def test_park_logs_say_parking(self):
        """처음 연결 실패와 재연결 실패로 쉬게 두는 기록이 "parking" 을 쓴다. 바뀌면 backend 를 다시 만든 뒤 쉬는 MCP 를 놓친다."""
        path, phrases = contract.MCP_PARK_LOGS
        source = (self.root / path).read_text(encoding="utf-8")
        for phrase in phrases:
            self.assertIn(phrase, source)

    def test_revive_log_says_revived(self):
        """쉼에서 다시 붙은 기록이 "revived" 를 쓴다. 바뀌면 이미 다시 붙은 Hermes 를 또 다시 시작한다."""
        path, phrase = contract.MCP_REVIVE_LOG
        self.assertIn(phrase, (self.root / path).read_text(encoding="utf-8"))

    def test_connect_logs_keep_registered_and_failed_phrases(self):
        """붙은 기록과 연결 실패 기록의 문구가 그대로다. 바뀌면 up 이 붙은 profile 을 못 알아보고 기다리다 멈춘다."""
        path, phrases = contract.MCP_CONNECT_LOGS
        source = (self.root / path).read_text(encoding="utf-8")
        for phrase in phrases:
            self.assertIn(phrase, source)
        path, phrase = contract.MCP_LAZY_CONNECT_LOG
        self.assertIn(phrase, (self.root / path).read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
