"""원고 전달이 도는 동안 MCP SDK 의 진단 로그에서 본문을 지운다.

로거 이름을 고정하지 않고 설치된 SDK 가 가진 로거를 모두 찾아 가린다. SDK 가 로거를 늘리거나 이름을 바꿔도 보호가 이어진다.
찾는 것은 이름이 `mcp`, `mcp_types` 패키지로 시작하는 로거와 그 패키지 모듈의 최상위 변수에 있는 로거뿐이다.
클래스 속성이나 함수 안에서 다른 이름으로 만든 로거는 찾지 못하므로 아래 표식 테스트가 반드시 있어야 한다.
고정 Hermes 가 쓰는 SDK 에서 본문이 남지 않는지는 `hermes/plugins/dashboard-profile-api/tests/test_connector_diagnostics_transport.py` 가 표식으로 확인한다.
"""

from __future__ import annotations

from contextlib import contextmanager
from contextvars import ContextVar
import importlib
import logging
import sys
import threading
from types import SimpleNamespace

POLICY = "fos-snapshot-diagnostics-v2"
MESSAGE = "mcp diagnostic body omitted"
_STATE_KEY = "_fos_snapshot_diagnostics_state"
_LOCK_KEY = "_fos_snapshot_diagnostics_lock"
# 원고 전달이 쓰는 SDK 모듈이다. 먼저 import 해야 그 모듈이 부르는 모듈의 로거까지 만들어진다.
_MODULES = ("mcp.client.stdio", "mcp.client.session")
_PACKAGES = ("mcp", "mcp_types")


class _BodylessFilter(logging.Filter):
    policy = POLICY

    def __init__(self, active):
        super().__init__()
        self.active = active

    def filter(self, record):
        if self.active.get():
            record.msg = MESSAGE
            record.args = ()
            record.exc_info = None
            record.exc_text = None
            record.stack_info = None
            record.__dict__.pop("message", None)
        return True


def _in_sdk(name):
    return name.partition(".")[0] in _PACKAGES


def _sdk_loggers():
    """SDK 의 로거를 모두 돌려준다. `client` 처럼 패키지 밖 이름을 쓰는 로거는 모듈이 가진 객체로 찾는다."""
    for name in _MODULES:
        # 보호할 로거를 모듈에서 찾지 못하면 어디에 남는지 알 수 없으므로 거절한다.
        if not isinstance(getattr(importlib.import_module(name), "logger", None), logging.Logger):
            raise RuntimeError
    found = {name: logger for name, logger in list(logging.root.manager.loggerDict.items())
             if _in_sdk(name) and isinstance(logger, logging.Logger)}
    for name, module in list(sys.modules.items()):
        if _in_sdk(name) and module is not None:
            found.update((value.name, value) for value in list(vars(module).values())
                         if isinstance(value, logging.Logger))
    return tuple(found.values())


def ensure_snapshot_diagnostics():
    """reload를 넘어 같은 상태를 쓰며, 보호가 빠졌으면 실행을 거절한다."""
    try:
        # Logger 객체는 plugin unload 뒤에도 남는다. setdefault는 최초 lock만 보관한다.
        anchor = logging.getLogger("mcp.client.stdio")
        lock = anchor.__dict__.setdefault(_LOCK_KEY, threading.Lock())
        with lock:
            loggers = _sdk_loggers()
            state = anchor.__dict__.get(_STATE_KEY)
            if state is None:
                active = ContextVar("fos_snapshot_diagnostics", default=False)
                state = SimpleNamespace(policy=POLICY, active=active, guard=_BodylessFilter(active), loggers=[])
            if (state.policy != POLICY or state.guard.policy != POLICY
                    or state.guard.active is not state.active):
                raise RuntimeError
            # 나중에 import 된 SDK 모듈의 로거는 다음 호출에서 더한다.
            added = [logger for logger in loggers if not any(logger is known for known in state.loggers)]
            # 맨 앞에 넣는다. 먼저 붙어 있던 filter(원격 호출의 것 등)는 본문을 지운 record 만 본다.
            for logger in added:
                logger.filters.insert(0, state.guard)
                state.loggers.append(logger)
            anchor.__dict__[_STATE_KEY] = state
            if any(not logger.filters or logger.filters[0] is not state.guard
                   or sum(item is state.guard for item in logger.filters) != 1
                   or any(item is not state.guard and hasattr(item, "policy")
                          for item in logger.filters) for logger in state.loggers):
                raise RuntimeError
            return state
    except Exception:
        raise RuntimeError("snapshot diagnostics unavailable") from None


@contextmanager
def snapshot_diagnostics_scope():
    """SDK context와 그 자식 task가 끝날 때까지 보호하고 호출자의 상태를 되돌린다."""
    state = ensure_snapshot_diagnostics()
    token = state.active.set(True)
    try:
        yield state
    finally:
        state.active.reset(token)
