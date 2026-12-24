"""gateway 표준 출력 로그를 INFO 로 내리고 줄마다 profile 이름을 붙이고, 대화 본문을 찍는 로거의 INFO 는 빼고 내보낸다.

운영 로그 수집기는 컨테이너 표준 출력만 모은다. Hermes gateway 는 `-v` 없이 돌면 root 에 WARNING 의 StreamHandler 하나를 두고,
한 프로세스가 모든 profile 을 처리해 줄만 보고는 어느 profile 의 것인지 알 수 없다.

- root 에 붙은 정확히 `logging.StreamHandler` 타입인 handler 만 바꾼다. 파일 handler(FileHandler 하위 타입)와 대기열 handler 는
  건드리지 않으므로 profile 의 `logs/` 파일은 그대로다
- WARNING 인 handler 만 INFO 로 내린다. 운영이 `-v` 로 이미 INFO 이하로 둔 handler 는 수준을 바꾸지 않는다
- `QUIET_INFO_LOGGERS` 의 로거(대화 본문, 도구 결과, 검색어, 그림 설명을 INFO 로 찍는 로거)는 이 handler 에서 WARNING 미만을 뺀다
- 줄 앞에 `[profile=<이름>]` 을 붙인다. 이름은 Hermes 의 record factory 가 담는 `record.hermes_home` 에서 읽는다.
  `<root>/profiles/<이름>` 이면 그 이름, root home 이면 `default`, 칸이 없으면 `-` 다
- 수준을 내리는 일과 본문 로거를 빼는 일은 함께 한다. 하나만 붙은 handler 가 생기지 않게 handler 에 표시를 남긴다

plugin 이 gateway 의 로깅 설정보다 먼저 적재되면 바꿀 handler 가 아직 없다. 그래서 `register` 와 매 도구 호출 hook 에서
`ensure_stdout_log_policy()` 를 부르고, 바꾸기 전까지 표준 출력은 Hermes 기본(WARNING)으로 남는다.
Hermes 가 기대는 지점은 `hermes/tests/hermes_contract.py` 의 `STDOUT_LOG_*` 가 갖는다.
"""
from __future__ import annotations

import logging
from pathlib import Path

# 이 로거들은 INFO 로 대화 내용을 찍는다. 표준 출력에서는 WARNING 이상만 낸다.
# 이름이 같거나, 뒤에 `.` 이나 `__`(디렉터리 plugin 의 하위 이름)가 붙은 로거가 해당한다.
QUIET_INFO_LOGGERS = (
    "agent.turn_context",          # conversation turn ... msg=<사용자 글 앞 80자>
    "agent.tool_executor",         # tool <이름> failed: <결과 앞 200자>
    "cron.scheduler",              # Prompt: <예약 작업 지시 앞 100자>
    "cron.suggestions",            # 제안 제목
    "tools.image_generation_tool",  # 그림 설명
    "tools.vision_tools",          # 사용자 질문
    "tools.mcp_tool",              # MCP 서버가 사용자에게 입력을 요청하는 글(elicitation). v0.23.5 의 MCP 모듈이 함께 쓴다
    "tools.mcp.client",            # 위 로거의 v0.23.6 부터의 이름
    "tools.web_tools",             # 웹 검색어(내장 web_search 도구)
    "tools.web_tools_extract",     # 읽으려다 막힌 페이지 주소
    "tools.web_result_cache",      # 캐시에 있던 검색어와 페이지 주소
    "tools.website_policy",        # 정책으로 막은 페이지 주소
    "plugins.web",                 # 웹 검색어. 모듈 이름으로 import 한 길
    "hermes_plugins.web",          # 웹 검색어. 디렉터리 plugin 으로 적재한 길(hermes_plugins.web__<제공자>)
    "hermes_state",                # 대화 검색어(hermes_state_search.py 가 이 이름을 쓴다)
)
# handler 에 남기는 표시다. plugin 을 다시 적재해도 같은 handler 를 두 번 감싸지 않는다.
MARK = "_fos_stdout_log_policy"
_PACKAGE_PREFIX = "hermes_agent."


def _canonical(name: str) -> str:
    return name[len(_PACKAGE_PREFIX):] if name.startswith(_PACKAGE_PREFIX) else name


def is_quiet(name: str) -> bool:
    name = _canonical(name)
    return any(name == quiet or name.startswith((quiet + ".", quiet + "__")) for quiet in QUIET_INFO_LOGGERS)


def profile_of(record: logging.LogRecord) -> str:
    raw = getattr(record, "hermes_home", "")
    if not isinstance(raw, str) or not raw:
        return "-"
    home = Path(raw)
    return home.name if home.parent.name == "profiles" else "default"


class QuietInfoFilter(logging.Filter):
    """본문 로거의 WARNING 미만을 이 handler 에서만 뺀다. record 는 바꾸지 않는다."""

    def filter(self, record: logging.LogRecord) -> bool:
        return record.levelno >= logging.WARNING or not is_quiet(record.name)


class ProfileFormatter(logging.Formatter):
    """원래 formatter 가 만든 줄 앞에 profile 이름을 붙인다. 가리기(redact)는 원래 formatter 가 그대로 한다."""

    def __init__(self, inner: logging.Formatter):
        super().__init__()
        self.inner = inner

    def format(self, record: logging.LogRecord) -> str:
        return "[profile=%s] %s" % (profile_of(record), self.inner.format(record))


def ensure_stdout_log_policy(root: logging.Logger | None = None) -> int:
    """root 의 표준 출력 handler 에 정책을 붙이고, 이번에 새로 붙인 handler 수를 돌려준다. 예외를 내지 않는다."""
    try:
        root = root or logging.getLogger()
        changed = 0
        for handler in list(root.handlers):
            if type(handler) is not logging.StreamHandler or getattr(handler, MARK, False):
                continue
            handler.addFilter(QuietInfoFilter())
            handler.setFormatter(ProfileFormatter(handler.formatter or logging.Formatter()))
            if handler.level == logging.WARNING:
                handler.setLevel(logging.INFO)
            setattr(handler, MARK, True)
            changed += 1
        return changed
    except Exception:
        return 0
