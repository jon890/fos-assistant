"""모델 오류 훅과 종료 훅에서 읽는 값만 진단에 남기는지 본다."""

import hashlib
import io
import logging
import sys
from enum import Enum
from types import SimpleNamespace
from unittest.mock import patch

import test_fos_ctx as base


class Failure(Enum):
    rate_limit = "rate_limit"


class ModelDiagnosticsTest(base.PluginFixture):
    def setUp(self):
        super().setUp()
        self.diagnostics = sys.modules[self.plugin.__name__ + ".model_diagnostics"]
        self.fork = SimpleNamespace(origin="")
        reason = patch.dict(sys.modules, {
            "agent.error_classifier": SimpleNamespace(FailoverReason=Failure),
            "agent.turn_facade": SimpleNamespace(detached_fork_origin=lambda: self.fork.origin),
        })
        reason.start()
        self.addCleanup(reason.stop)

    def error(self, turn="turn-secret", **overrides):
        data = dict(turn_id=turn, platform="api_server", status_code=429, reason="rate_limit",
                    retry_count=0, max_retries=3, retryable=True, session_id="session-secret",
                    error={"message": "body-secret"}, request={"authorization": "header-secret"},
                    base_url="url-secret", provider="provider-secret")
        self.plugin.api_request_error(**(data | overrides))

    def end(self, turn="turn-secret", **overrides):
        data = dict(turn_id=turn, platform="api_server", completed=False, failed=False, interrupted=False)
        self.diagnostics.turn_end(**(data | overrides))

    def test_recovered_attempts_are_one_completed_marker_not_failure(self):
        self.error()
        self.error(retry_count=1)
        with self.assertLogs(self.diagnostics.logger, "INFO") as logs:
            self.end(completed=True)
        self.assertEqual(1, len(logs.output))
        line = logs.output[0]
        self.assertIn("outcome=completed", line)
        self.assertIn("observed_api_errors=2", line)
        self.assertIn("last_status=429 last_reason=rate_limit last_retry_count=1 max_retries=3 last_retryable=True", line)
        self.assertIn("terminal_failure_class=None terminal_failure_attempts=None", line)
        self.assertIn(hashlib.sha256(b"turn-secret").hexdigest(), line)
        self.assertNotIn("-secret", line)
        self.assertFalse(self.diagnostics._attempts)

    def test_exhausted_and_interrupted_turns_remain_distinct(self):
        self.error("failed")
        self.error("interrupted")
        with self.assertLogs(self.diagnostics.logger, "INFO") as logs:
            self.end("failed", failed=True, failure_class="rate_limit", failure_attempts=2)
            self.end("interrupted", interrupted=True, failure_class="rate_limit", failure_attempts=4)
        self.assertEqual(2, len(logs.output))
        self.assertIn("outcome=failed", logs.output[0])
        self.assertIn("terminal_failure_class=rate_limit terminal_failure_attempts=2", logs.output[0])
        self.assertIn("outcome=interrupted", logs.output[1])
        self.assertIn("terminal_failure_class=None terminal_failure_attempts=None", logs.output[1])

    def test_normal_turn_and_non_api_turn_add_no_log_and_unknown_values_are_not_echoed(self):
        with self.assertNoLogs(self.diagnostics.logger, "INFO"):
            self.end("normal", completed=True)
            self.error("cli", platform="cli")
            self.end("cli", platform="cli", failed=True, failure_class="rate_limit")
        self.error(reason="body-secret", retryable="header-secret", status_code="url-secret", max_retries=True)
        with self.assertLogs(self.diagnostics.logger, "INFO") as logs:
            self.end(failed=True, failure_class="body-secret", failure_attempts="session-secret")
        self.assertEqual(1, len(logs.output))
        self.assertIn("outcome=failed", logs.output[0])
        self.assertIn("last_status=None last_reason=None", logs.output[0])
        self.assertIn("max_retries=None last_retryable=None", logs.output[0])
        self.assertNotIn("-secret", logs.output[0])

    def test_late_stdout_handler_receives_first_model_only_failure_once(self):
        policy = sys.modules[self.plugin.__name__ + ".stdout_log"]
        root = logging.getLogger()
        old_handlers, old_level = root.handlers[:], root.level
        root.handlers = []
        root.setLevel(logging.INFO)
        self.addCleanup(root.setLevel, old_level)
        self.addCleanup(setattr, root, "handlers", old_handlers)
        # 플러그인 적재 때에는 handler 가 없고, 뒤늦게 gateway 가 기본 WARNING handler 를 단다.
        self.assertEqual(0, policy.ensure_stdout_log_policy())
        output = io.StringIO()
        stream = logging.StreamHandler(output)
        stream.setLevel(logging.WARNING)
        root.addHandler(stream)

        self.end("normal", completed=True)
        self.assertEqual(logging.WARNING, stream.level)
        for turn in ("first", "second"):
            self.error(turn)
            self.end(turn, failed=True, failure_class="rate_limit", failure_attempts=1)
        logging.getLogger("agent.turn_context").info("fixture-private-content")

        self.assertEqual(logging.INFO, stream.level)
        self.assertEqual(1, len(stream.filters))
        self.assertIsInstance(stream.formatter, policy.ProfileFormatter)
        self.assertNotIsInstance(stream.formatter.inner, policy.ProfileFormatter)
        lines = output.getvalue().splitlines()
        self.assertEqual(2, len(lines))
        for line in lines:
            self.assertEqual(1, line.count("[profile="))
            self.assertIn("model_turn_diagnostic outcome=failed", line)
        self.assertNotIn("fixture-private-content", output.getvalue())

    def test_background_review_with_parent_api_platform_is_neither_counted_nor_logged(self):
        self.fork.origin = "background_review"
        self.error("review")
        self.assertFalse(self.diagnostics._attempts)
        with self.assertNoLogs(self.diagnostics.logger, "INFO"):
            self.end("review", failed=True, failure_class="rate_limit", failure_attempts=2)
        # 같은 API 플랫폼의 다음 사용자 턴과 다른 포크는 정상적으로 진단한다.
        for origin in ("", "side_question"):
            self.fork.origin = origin
            self.error("next")
            with self.assertLogs(self.diagnostics.logger, "INFO") as logs:
                self.end("next", completed=True)
            self.assertIn("outcome=completed", logs.output[0])
            self.assertIn("observed_api_errors=1", logs.output[0])

    def test_bounded_attempt_cache_and_terminal_without_error_hook(self):
        with patch.object(self.diagnostics, "MAX_TURNS", 2):
            self.error("first")
            self.error("second")
            self.error("third")
        self.assertEqual(2, len(self.diagnostics._attempts))
        with self.assertLogs(self.diagnostics.logger, "INFO") as logs:
            self.end("first", failed=True, failure_class="rate_limit", failure_attempts=2)
        self.assertIn("observed_api_errors=0", logs.output[0])
        self.assertIn("terminal_failure_class=rate_limit terminal_failure_attempts=2", logs.output[0])
