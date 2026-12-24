"""fos-ctx 가 gateway 표준 출력 handler 를 INFO 로 내리고 profile 이름을 붙이고, 대화 내용을 찍는 로거의 INFO 를 빼는지 본다.

계약은 `hermes/plugins/fos-ctx/README.md` 의 「표준 출력 로그」 다.
"""

import io
import logging
import sys
import unittest

import test_fos_ctx as base


class StdoutLogPolicyTest(unittest.TestCase):
    def setUp(self):
        plugin = base.load_ctx(self.addCleanup)
        self.policy = sys.modules[plugin.__name__ + ".stdout_log"]
        self.root = logging.Logger("fos-test-root", logging.INFO)
        self.out = io.StringIO()
        # gateway 가 `-v` 없이 두는 handler 와 같은 모양이다
        self.stream = logging.StreamHandler(self.out)
        self.stream.setLevel(logging.WARNING)
        self.stream.setFormatter(logging.Formatter("%(levelname)s %(name)s: %(message)s"))
        self.file_out = io.StringIO()
        self.file = _FileLike(self.file_out)
        self.root.addHandler(self.stream)
        self.root.addHandler(self.file)

    def emit(self, name, level, message, home=""):
        record = logging.LogRecord(name, level, __file__, 1, message, (), None)
        if home is not None:
            record.hermes_home = home
        self.root.handle(record)

    def lines(self):
        return self.out.getvalue().splitlines()

    def test_lowers_warning_handler_to_info_with_profile_prefix(self):
        """WARNING 인 표준 출력 handler 를 INFO 로 내리고 줄 앞에 profile 이름을 붙인다."""
        self.assertEqual(1, self.policy.ensure_stdout_log_policy(self.root))

        self.emit("gateway.run", logging.INFO, "started", "/data/hermes/profiles/alice")
        self.emit("gateway.run", logging.WARNING, "slow", "/data/hermes")
        self.emit("gateway.run", logging.INFO, "no home", None)

        self.assertEqual(["[profile=alice] INFO gateway.run: started",
                          "[profile=default] WARNING gateway.run: slow",
                          "[profile=-] INFO gateway.run: no home"], self.lines())

    def test_quiet_loggers_keep_warning_only_on_stdout(self):
        """대화 내용을 찍는 로거는 표준 출력에 WARNING 이상만 내고, 파일 handler 와 record 는 그대로 둔다."""
        self.policy.ensure_stdout_log_policy(self.root)

        self.emit("agent.turn_context", logging.INFO, "conversation turn: msg='비밀 이야기'", "/h/profiles/bob")
        self.emit("hermes_agent.agent.tool_executor", logging.INFO, "tool x failed: 결과", "/h/profiles/bob")
        self.emit("hermes_plugins.web__exa.provider", logging.INFO, "Exa search: '검색어'", "/h/profiles/bob")
        self.emit("tools.web_tools", logging.INFO, "Web search via exa: '검색어'", "/h/profiles/bob")
        self.emit("tools.web_result_cache", logging.INFO, "web_extract cache hit: 주소", "/h/profiles/bob")
        self.emit("agent.turn_context", logging.WARNING, "turn warning", "/h/profiles/bob")
        self.emit("agent.turn_contextual", logging.INFO, "other logger", "/h/profiles/bob")

        self.assertEqual(["[profile=bob] WARNING agent.turn_context: turn warning",
                          "[profile=bob] INFO agent.turn_contextual: other logger"], self.lines())
        self.assertIn("비밀 이야기", self.file_out.getvalue())

    def test_mcp_elicitation_request_stays_off_stdout(self):
        """MCP 서버가 사용자에게 입력을 요청하는 글은 표준 출력에 남지 않고, MCP 경고는 남는다."""
        self.policy.ensure_stdout_log_policy(self.root)
        request = "MCP server 'mail' elicitation request: 받는 사람 hong@example.com 에게 보낼까요?"

        # v0.23.5 의 이름과 v0.23.6 부터의 이름이다
        for name in ("tools.mcp_tool", "tools.mcp.client"):
            self.emit(name, logging.INFO, request, "/h/profiles/bob")
            self.emit(name, logging.WARNING, "parking", "/h/profiles/bob")

        self.assertEqual(["[profile=bob] WARNING tools.mcp_tool: parking",
                          "[profile=bob] WARNING tools.mcp.client: parking"], self.lines())
        self.assertIn("hong@example.com", self.file_out.getvalue())

    def test_installs_once_and_keeps_more_verbose_level(self):
        """두 번 불러도 한 번만 감싸고, 운영이 이미 INFO 이하로 둔 수준은 바꾸지 않는다."""
        self.stream.setLevel(logging.DEBUG)
        self.assertEqual(1, self.policy.ensure_stdout_log_policy(self.root))
        self.assertEqual(0, self.policy.ensure_stdout_log_policy(self.root))

        self.emit("gateway.run", logging.DEBUG, "debug", "/h/profiles/c")

        self.assertEqual(logging.DEBUG, self.stream.level)
        self.assertEqual(["[profile=c] DEBUG gateway.run: debug"], self.lines())

    def test_leaves_file_and_subclass_handlers_alone(self):
        """파일 handler 처럼 StreamHandler 를 상속한 handler 는 바꾸지 않는다."""
        self.policy.ensure_stdout_log_policy(self.root)

        self.assertEqual(logging.INFO, self.file.level)
        self.assertEqual([], self.file.filters)
        self.assertNotIsInstance(self.file.formatter, self.policy.ProfileFormatter)


class _FileLike(logging.StreamHandler):
    """FileHandler 처럼 StreamHandler 를 상속한 handler 다."""

    def __init__(self, stream):
        super().__init__(stream)
        self.setLevel(logging.INFO)


if __name__ == "__main__":
    unittest.main()
