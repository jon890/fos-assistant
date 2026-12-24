"""실행 공간 밖의 Hermes 승인 관문 동작과 비밀값 경로, 호스트 화면 조작을 hook 에서 막는다.

Docker 실행 공간 profile 은 `approvals.mode: off` 로 Hermes 의 사람 승인 대기를 끈다. 셸 판정
(`check_all_command_guards`)과 승인 관문(`_run_approval_gate`)은 이 값을 승인 알림 경로보다 먼저 본다. Docker 실행 공간의 셸과 파일 쓰기는
허용하되 비밀값 경로와 호스트 화면 조작은 막는다. 실행 공간 밖에서는 기존 승인 판정을 따른다.

판정은 Hermes 의 함수를 그대로 부른다. 패턴을 복제하면 Hermes 를 올릴 때마다 어긋난다.
기대는 지점은 `hermes/tests/hermes_contract.py` 의 `APPROVAL_GUARD` 와 `APPROVAL_WRITE_POINTS` 가 선언한다.
판정 함수를 불러오지 못하거나 판정이 예외를 던지면 막는다.
"""

from __future__ import annotations

import importlib
import re

from .connector_policy import _block
from .context import logger
from .moved_modules import moved_module
from .next_step import alternative, ask_user


TERMINAL_TOOL = "terminal"
FILE_WRITE_TOOLS = frozenset({"write_file", "patch"})
COMPUTER_USE_TOOL = "computer_use"

DANGEROUS_COMMAND_MESSAGE = alternative("이 명령은 위험 명령으로 분류돼 실행하지 않는다. 다시 부르지 않는다.",
                                        "막히지 않은 다른 명령이나 도구로 같은 일을 한다")
APPROVAL_WRITE_MESSAGE = alternative("이 경로는 쓰려면 사람의 승인이 필요해 쓰지 않는다. "
                                     "다시 부르지 않고 셸이나 코드 실행으로 우회하지도 않는다.",
                                     "승인이 필요 없는 별도 파일에서 할 수 있는 작업만 한다")
SECRET_PATH_MESSAGE = ask_user("비밀값이 있는 경로다. 그 파일은 어떤 도구로도 읽거나 쓰지 않는다.")
COMPUTER_USE_MESSAGE = alternative("이 환경에서는 화면 조작 도구를 쓰지 않는다. 다시 부르지 않는다.",
                                   "막히지 않은 다른 명령이나 도구로 같은 일을 한다")

# Hermes 의 도구 처리기가 `task_id` 가 비면 쓰는 값이다(`tools/builtin/files/tool.py` 의 `_handle_write_file`).
DEFAULT_TASK_ID = "default"

# profile 비밀값과 플러그인 값 파일은 실행 공간에도 넣지 않는다. 명시적으로 가리키는 호출도 막는다.
_SECRET_REFERENCE = re.compile(
    r"(?:\.hermes/(?:profiles/[^/\s\"'`]+/)?|\$\{?HERMES_HOME\}?/)(?:\.op)?\.env(?![\w.-])"
    r"|(?<![\w.-])(?:\.fos-connectors\.json|connector-vault)(?![\w.-])"
)


def approval_guard(tool_name: str, args, task_id: str):
    """승인 관문으로 갈 호출이면 글이 든 `block` 을, 아니면 None 을 돌려준다. 예외는 던지지 않는다."""
    if tool_name == COMPUTER_USE_TOOL:
        return _block(COMPUTER_USE_MESSAGE)
    if tool_name == TERMINAL_TOOL:
        return _guard(_terminal_block_message, args, task_id, DANGEROUS_COMMAND_MESSAGE)
    if tool_name in FILE_WRITE_TOOLS:
        return _guard(lambda value, task: _write_block_message(tool_name, value, task), args, task_id,
                      APPROVAL_WRITE_MESSAGE)
    return None


def _guard(check, args, task_id, message):
    try:
        reason = check(args, task_id or DEFAULT_TASK_ID)
    except Exception as exc:  # noqa: BLE001 - 판정하지 못하면 닫힌 쪽으로 막는다
        # 예외 본문에 명령이나 경로가 섞일 수 있어 종류만 남긴다.
        logger.warning("fos-ctx: 승인 관문 대상인지 판정하지 못했다: %s", type(exc).__name__)
        return _block(message)
    return _block(reason) if reason else None


def _terminal_block_message(args, _task_id) -> str | None:
    """비밀값 경로를 가리키거나 실행 공간 밖에서 위험한 명령이면 차단 글을 돌려준다."""
    command = args.get("command") if isinstance(args, dict) else None
    if not isinstance(command, str):
        # 명령이 없는 호출은 Hermes 의 처리기가 거절한다.
        return None
    if _secret_referenced(command):
        return SECRET_PATH_MESSAGE
    if _in_sandbox():
        return None
    detection = moved_module("approval.detection.patterns", "tools.approval_detection")
    return DANGEROUS_COMMAND_MESSAGE if detection.detect_dangerous_command(command)[0] else None


def _write_block_message(tool_name: str, args, task_id: str) -> str | None:
    """대상 경로 하나라도 비밀값이거나 실행 공간 밖의 승인 경로이면 차단 글을 돌려준다."""
    if not isinstance(args, dict):
        return None
    paths = _write_paths(tool_name, args)
    if not paths:
        return None
    guards = moved_module("tools.builtin.files.guards", "tools.file_tools_write_guards")
    resolved = [guards._resolved_or_raw(path, task_id) for path in paths]
    if any(_secret_referenced(path) for path in paths + resolved):
        return SECRET_PATH_MESSAGE
    if _in_sandbox():
        return None
    file_safety = importlib.import_module("agent.file_safety")
    return APPROVAL_WRITE_MESSAGE if any(file_safety.write_approval_key(path) for path in resolved) else None


def _in_sandbox() -> bool:
    """Hermes 가 현재 실행에 묶은 정책만 본다. 없거나 읽지 못한 정책은 격리로 보지 않는다."""
    terminal_scope = moved_module("terminal_backends.terminal_scope", "tools.terminal_scope")
    policy = terminal_scope.get_terminal_scope()
    return isinstance(policy, dict) and policy.get("TERMINAL_ENV") == "docker"


def _secret_referenced(value: str) -> bool:
    if _SECRET_REFERENCE.search(value):
        return True
    from hermes_constants import get_hermes_home

    home = get_hermes_home()
    return any(re.search(re.escape(str(home / name)) + r"(?![\w.-])", value)
               for name in (".env", ".op.env"))


def _write_paths(tool_name: str, args: dict) -> list:
    """Hermes `write_file_tool`, `patch_tool` 이 승인 판정에 넘기는 경로 목록이다."""
    path = args.get("path")
    paths = [path] if isinstance(path, str) and path else []
    # Hermes 는 v0.23.6 부터 `mode` 없이도 본문이 있으면 V4A 패치로 적용한다. `mode` 를 보지 않고 머리줄 경로를 모두 검사한다
    if tool_name == "patch" and isinstance(args.get("patch"), str) and args["patch"]:
        file_tools = moved_module("tools.builtin.files.tool", "tools.file_tools")
        collected = file_tools._collect_v4a_header_paths(args["patch"])
        # 글이 오면 경로에 `..` 가 있어 Hermes 의 처리기가 쓰기 전에 거절한다.
        if not isinstance(collected, str):
            paths += collected[0]
    return paths
