"""SDK 로거 탐색과 프로세스 수명, filter의 본문 제거 계약이다."""

import asyncio
import concurrent.futures
import contextlib
import importlib
import importlib.metadata
import logging
import re
import sys
import types
import unittest
from unittest import mock

import shared_path  # noqa: F401
import hermes_contract as contract
import test_connector_manifest as base


@contextlib.contextmanager
def fresh_install(helper):
    """설치 실패 시험만 전역 logger 상태를 격리하고 끝에 원래 상태를 복구한다."""
    loggers = helper._sdk_loggers()
    anchor = logging.getLogger("mcp.client.stdio")
    previous = anchor.__dict__.pop(helper._STATE_KEY, None)
    filters = [list(logger.filters) for logger in loggers]
    for logger in loggers:
        logger.filters[:] = []
    try:
        yield loggers
    finally:
        anchor.__dict__.pop(helper._STATE_KEY, None)
        if previous is not None:
            anchor.__dict__[helper._STATE_KEY] = previous
        for logger, items in zip(loggers, filters):
            logger.filters[:] = items


class DiagnosticsTest(base.ConnectorGateCase):
    def setUp(self):
        super().setUp()
        self.helper = sys.modules[self.plugin.__name__ + ".connector.transport.diagnostics"]

    def test_filter_does_not_format_sensitive_fields(self):
        class Unprintable:
            def __str__(self):
                raise AssertionError("str 금지")

            def __repr__(self):
                raise AssertionError("repr 금지")
        state = self.helper.ensure_snapshot_diagnostics()
        record = logging.LogRecord("client", logging.ERROR, __file__, 1,
                                   Unprintable(), (Unprintable(),), (ValueError, Unprintable(), None))
        record.exc_text = record.stack_info = record.message = "synthetic-body"
        before = record.__dict__.copy()
        self.assertTrue(state.guard.filter(record))
        self.assertEqual(record.__dict__, before)
        with self.helper.snapshot_diagnostics_scope():
            self.assertTrue(state.guard.filter(record))
        self.assertEqual((record.msg, record.args), (self.helper.MESSAGE, ()))
        self.assertIsNone(record.exc_info)
        self.assertIsNone(record.exc_text)
        self.assertIsNone(record.stack_info)
        self.assertNotIn("message", record.__dict__)
        for key in ("name", "levelno", "levelname", "created", "pathname", "lineno"):
            self.assertEqual(record.__dict__[key], before[key])

    def test_reload_and_concurrent_first_install_share_scope(self):
        with fresh_install(self.helper):
            with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
                states = list(pool.map(lambda _: self.helper.ensure_snapshot_diagnostics(), range(24)))
            self.assertTrue(all(state is states[0] for state in states))
            state = states[0]
            with self.helper.snapshot_diagnostics_scope():
                reloaded = importlib.reload(self.helper)
                self.assertIs(reloaded.ensure_snapshot_diagnostics(), state)
                self.assertTrue(state.active.get())
                with reloaded.snapshot_diagnostics_scope():
                    self.assertTrue(state.active.get())
                self.assertTrue(state.active.get())
            self.assertFalse(state.active.get())
            for logger in state.loggers:
                self.assertEqual(logger.filters, [state.guard])

    def test_nested_scope_exception_task_inheritance_and_reset(self):
        state = self.helper.ensure_snapshot_diagnostics()

        async def child():
            await asyncio.sleep(0)
            return state.active.get()

        async def run():
            outside = asyncio.create_task(child())
            with self.helper.snapshot_diagnostics_scope():
                inside = asyncio.create_task(child())
                with self.assertRaises(ValueError):
                    with self.helper.snapshot_diagnostics_scope():
                        raise ValueError
                self.assertTrue(state.active.get())
            self.assertFalse(state.active.get())
            self.assertEqual(await asyncio.gather(outside, inside), [False, True])
        asyncio.run(run())

    def test_parent_filter_does_not_protect_descendant_record(self):
        state = self.helper.ensure_snapshot_diagnostics()
        records = []

        class Capture(logging.Handler):
            def emit(self, record):
                records.append(record.msg)
        parent = logging.getLogger("synthetic")
        handler = Capture()
        parent.addHandler(handler)
        parent.addFilter(state.guard)
        try:
            with self.helper.snapshot_diagnostics_scope():
                logging.getLogger("synthetic.unlisted").handle(
                    logging.LogRecord("synthetic.unlisted", logging.ERROR, __file__, 1,
                                      "synthetic-body", (), None))
            self.assertEqual(records, ["synthetic-body"])
        finally:
            parent.removeHandler(handler)
            parent.removeFilter(state.guard)

    def test_filter_attachment_policy_and_logger_identity_fail_closed(self):
        state = self.helper.ensure_snapshot_diagnostics()
        logger = state.loggers[0]
        for change in ("removed", "ahead", "policy", "state-policy", "context", "module-logger"):
            with contextlib.ExitStack() as stack:
                original = list(logger.filters)
                stack.callback(lambda: logger.filters.__setitem__(slice(None), original))
                if change == "removed":
                    logger.removeFilter(state.guard)
                elif change == "ahead":
                    logger.filters.insert(0, logging.Filter())
                elif change == "policy":
                    stack.enter_context(mock.patch.object(state.guard, "policy", "other-policy"))
                elif change == "state-policy":
                    stack.enter_context(mock.patch.object(state, "policy", "other-policy"))
                elif change == "context":
                    stack.enter_context(mock.patch.object(state.guard, "active", object()))
                else:
                    module = importlib.import_module("mcp.client.stdio")
                    stack.enter_context(mock.patch.object(module, "logger", None))
                with self.assertRaisesRegex(RuntimeError, "^snapshot diagnostics unavailable$"):
                    self.helper.ensure_snapshot_diagnostics()

    def test_guard_goes_before_a_filter_that_was_already_there(self):
        """다른 필터가 먼저 붙어 있어도 거절하지 않고 맨 앞에 붙어, 먼저 있던 필터는 본문이 지워진 기록만 본다."""
        seen = []

        class Earlier(logging.Filter):
            def filter(self, record):
                seen.append((record.msg, record.args))
                return True
        earlier = Earlier()
        with fresh_install(self.helper) as loggers:
            loggers[0].addFilter(earlier)
            state = self.helper.ensure_snapshot_diagnostics()
            self.assertEqual(loggers[0].filters, [state.guard, earlier])
            with self.helper.snapshot_diagnostics_scope():
                loggers[0].filter(logging.LogRecord(loggers[0].name, logging.ERROR, __file__, 1,
                                                    "synthetic-body %s", ("synthetic-arg",), None))
            self.assertIs(self.helper.ensure_snapshot_diagnostics(), state)
        self.assertEqual(seen, [(self.helper.MESSAGE, ())])

    def test_every_sdk_logger_is_guarded_including_ones_added_later(self):
        """SDK 의 로거를 이름 목록 없이 모두 가리고, SDK 가 로거를 늘리거나 이름을 바꿔도 다음 호출에서 가린다."""
        with fresh_install(self.helper):
            state = self.helper.ensure_snapshot_diagnostics()
            names = {logger.name for logger in state.loggers}
            self.assertLessEqual({"mcp.client.stdio", "client", "mcp.shared.jsonrpc_dispatcher"}, names)
            module = types.ModuleType("mcp.synthetic_added")
            module.logger = logging.getLogger("synthetic-renamed")
            nested = logging.getLogger("mcp.synthetic_function_local")
            self.addCleanup(nested.filters.clear)
            self.addCleanup(module.logger.filters.clear)
            with mock.patch.dict(sys.modules, {module.__name__: module}):
                self.assertIs(self.helper.ensure_snapshot_diagnostics(), state)
            for logger in (module.logger, nested):
                self.assertEqual(logger.filters, [state.guard])

    def test_test_sdk_is_the_one_hermes_pins(self):
        """이 검사가 도는 SDK 와 CI 가 설치하는 SDK 가 고정 Hermes 의 것이다. 다르면 표식 검사가 운영과 다른 SDK 를 본다."""
        self.assertEqual(importlib.metadata.version("mcp"), contract.MCP_SDK_VERSION)
        for relative in contract.MCP_SDK_INSTALLERS:
            with self.subTest(file=relative):
                pins = re.findall(r"mcp==([0-9.]+)", (base.ROOT.parent / relative).read_text(encoding="utf-8"))
                self.assertTrue(pins)
                self.assertEqual(set(pins), {contract.MCP_SDK_VERSION})


if __name__ == "__main__":
    unittest.main()
