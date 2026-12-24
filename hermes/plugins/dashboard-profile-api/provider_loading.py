"""토큰을 쓴 profile 의 provider 플러그인을 gateway 가 실제로 등록했는지 확인하고, 잃었으면 다시 읽게 한다.

Hermes 는 한 플러그인을 처음 읽는 조회 둘이 겹치면 등록을 잃고, 파일이 바뀌거나 다시 뜰 때까지 다시 읽지 않는다
(hermes/docs/contract/extension-points.md). 모델 목록에는 드러나지 않아 gateway 안의 fos-ctx 에게 파일로 묻는다.
답이 없으면(gateway 가 꺼짐, 옛 fos-ctx) 모르는 것으로 보고 건드리지 않는다. 멀쩡한 플러그인을 바꾸면 오히려 등록을 잃을 수 있다.

확인은 몇 초가 걸리고 저장 요청은 에이전트를 모두 맞춘 뒤에 끝나므로, 저장은 바로 답하고 확인은 뒤에서 한다. 상태는 이 프로세스의
메모리에만 둔다. 대시보드나 gateway 가 다시 뜨면 `provider_restart.py` 가 토큰이 있는 profile 을 모두 다시 확인하게 한다.
"""

from __future__ import annotations

import asyncio
import json
import logging
import os
import pathlib
import shutil
import tempfile
import threading
import time
import uuid
from dataclasses import dataclass, field
from typing import Optional

from .common import _atomic_private_write, _failure_kind, logger
from .gateway_status import _gateway_pid

# fos-ctx 의 `provider_check.py` 와 같은 이름이다.
REQUEST_FILE = ".fos-provider-check.request.json"
ANSWER_FILE = ".fos-provider-check.answer.json"
# 받았다는 표시를 기다리는 시간과, 받은 뒤 판정을 기다리는 시간이다.
ACCEPT_SECONDS = 2.5
ANSWER_SECONDS = 10.0
POLL_SECONDS = 0.1
# 갓 바꿨는데 답이 없으면 이만큼 쉬고 다시 묻는다. gateway 가 뜨는 중이면 fos-ctx 가 아직 듣지 않는다.
ASK_AGAIN_SECONDS = 1.0
# 다시 읽히기를 되풀이하는 상한이다. 시간이 지나면 새로 바꾸지 않는다.
TOTAL_SECONDS = 60.0
MAX_RELOADS = 30
# 갓 바꾼 뒤 등록된 것을 봐도 이 간격으로 다시 본다. 컴퓨터가 바쁘면 먼저 시작한 조회가 몇 초 뒤에야 빈 결과를 반영해 등록을 지운다.
RECHECK_SECONDS = (5.0, 10.0, 20.0)
# gateway 가 새로 떴는데 답이 없으면 이 간격으로 이 시간까지 다시 묻는다. 뜨는 중에는 fos-ctx 가 아직 듣지 않는다.
# 바쁜 컴퓨터에서 profile 4개로 답하기까지 약 135초가 걸렸다.
RESTART_ASK_SECONDS = 3.0
RESTART_SECONDS = 600.0
# 새로 뜬 gateway 는 플러그인을 처음 읽는 몇 초 동안에도 등록이 비어 있다. 이만큼 뒤에 다시 물어도 비었을 때만 다시 읽힌다.
FIRST_LOAD_SECONDS = 5.0
# 동시에 확인하는 profile 수다. 나머지는 차례를 기다린다.
MAX_RUNNING = 4

# profile 디렉터리마다 지금 요청 파일을 가진 물음의 번호다. 요청 파일을 쓰고 두 파일을 지우는 일은 이 잠금 안에서만 한다.
_ASKING: dict = {}
_ASKING_LOCK = threading.Lock()

CHECKING, REGISTERED, UNKNOWN, FAILED = "CHECKING", "REGISTERED", "UNKNOWN", "FAILED"


def _unlink(path: pathlib.Path) -> None:
    try:
        path.unlink(missing_ok=True)
    except OSError:
        pass


def _ask(home: pathlib.Path, number: str, provider: str, changed: bool, stopped: threading.Event) -> bool:
    """요청 파일을 쓰고 이 번호를 주인으로 적는다. 이미 그만둔 물음이면 쓰지 않고 거짓을 답한다."""
    with _ASKING_LOCK:
        if stopped.is_set():
            return False
        _ASKING[home] = number
        _unlink(home / ANSWER_FILE)
        _atomic_private_write(home / REQUEST_FILE,
                              json.dumps({"id": number, "provider": provider, "changed": changed}).encode())
        return True


def _finish_asking(home: pathlib.Path, number: str) -> None:
    """이 번호가 아직 주인일 때만 두 파일을 지운다. 그사이 새 물음이 시작했으면 그 파일이라 건드리지 않는다."""
    with _ASKING_LOCK:
        if _ASKING.get(home) == number:
            del _ASKING[home]
            _unlink(home / REQUEST_FILE)
            _unlink(home / ANSWER_FILE)


def registered(home: pathlib.Path, provider: str, changed: bool, stopped: threading.Event):
    """gateway 가 그 provider 를 등록해 두었는가다. 답을 얻지 못했거나 `stopped` 가 켜져 그만두면 None 이다."""
    try:
        if _gateway_pid() is None:
            return None
    except Exception as error:
        logger.warning("dashboard-profile-api: gateway 가 떠 있는지 읽지 못했다: %s", _failure_kind(error))
        return None
    number = uuid.uuid4().hex
    answer = home / ANSWER_FILE
    try:
        if not _ask(home, number, provider, changed, stopped):
            return None
        deadline, accepted = time.monotonic() + ACCEPT_SECONDS, False
        while time.monotonic() < deadline and not stopped.wait(POLL_SECONDS):
            try:
                value = json.loads(answer.read_text(encoding="utf-8"))
            except (OSError, ValueError):
                continue
            if not isinstance(value, dict) or value.get("id") != number:
                continue
            if isinstance(value.get("registered"), bool):
                return value["registered"]
            if not accepted:
                deadline, accepted = time.monotonic() + ANSWER_SECONDS, True
        return None
    finally:
        _finish_asking(home, number)


async def _registered(home: pathlib.Path, provider: str, changed: bool):
    """`registered` 를 스레드에서 돌린다. 확인을 취소해도 스레드는 저절로 멈추지 않으므로 그만두라고 알린다."""
    stopped = threading.Event()
    try:
        return await asyncio.to_thread(registered, home, provider, changed, stopped)
    finally:
        stopped.set()


def fresh_copy(target: pathlib.Path) -> None:
    """같은 내용을 새 시각의 사본으로 바꾼다. Hermes 는 폴더와 파일의 시각이 모두 바뀌어야 다시 읽는다."""
    staging = pathlib.Path(tempfile.mkdtemp(prefix=".provider-", dir=target.parent))
    try:
        copied = staging / "plugin"
        shutil.copytree(target, copied, copy_function=shutil.copyfile, ignore=shutil.ignore_patterns("__pycache__"))
        os.rename(target, staging / "old")
        os.replace(copied, target)
    finally:
        shutil.rmtree(staging, ignore_errors=True)


async def ensure(home: pathlib.Path, provider: str, changed: bool, reload, loading: bool = False):
    """등록을 확인하고 잃었으면 `reload` 로 다시 읽게 한다. (등록 여부 또는 None, 다시 읽힌 횟수)를 답한다.

    갓 바꿨는데(`changed`) 답이 없으면 상한까지 다시 묻기만 하고, 사본은 바꾸지 않는다.
    `loading` 이면 gateway 가 처음 읽는 중일 수 있어, 처음 잃었다는 답은 시간을 두고 한 번 더 확인한다.
    `reload` 는 사본을 바꿨으면 참, 그사이 토큰이 지워지거나 바뀌어 그만둘 때 거짓을 답한다.
    """
    deadline = time.monotonic() + TOTAL_SECONDS
    reloads = 0
    while True:
        if not home.is_dir():  # 확인하는 사이 profile 을 지웠다
            return None, reloads
        state = await _registered(home, provider, changed)
        if state is None and changed and time.monotonic() < deadline:
            await asyncio.sleep(ASK_AGAIN_SECONDS)
            continue
        if state is not False:
            return state, reloads
        if loading:
            loading = False
            await asyncio.sleep(FIRST_LOAD_SECONDS)
            continue
        if reloads >= MAX_RELOADS or time.monotonic() >= deadline:
            return False, reloads
        if not await reload():
            return None, reloads
        reloads += 1
        changed = True


@dataclass
class Check:
    """profile 하나의 확인이다. `failed` 는 마지막으로 끝난 확인이 실패였는가, `restarted` 는 gateway 가 새로 떠서 하는 확인인가다.

    `listening_by` 는 마지막으로 새로 뜬 gateway 가 답하기를 기다리는 시각이다.
    """

    status: str
    changed: bool
    reload: object
    failed: bool = False
    restarted: bool = False
    listening_by: float = 0.0
    again: bool = False
    wake: asyncio.Event = field(default_factory=asyncio.Event)
    task: Optional[asyncio.Task] = None


# (profile, provider) 마다 하나다.
_CHECKS: dict = {}
_RUNNING = asyncio.Semaphore(MAX_RUNNING)


def start(profile: str, home: pathlib.Path, provider: str, changed: bool, reload, restarted: bool = False) -> bool:
    """뒤에서 등록을 확인하기 시작한다. 앞선 확인이 실패로 끝났고 그 뒤 바뀐 것이 없으면 거짓이다.

    이미 확인 중이면 새로 만들지 않는다. 그사이 토큰이나 플러그인이 바뀌었거나 gateway 가 새로 떴으면 그 확인이 끝난 뒤 한 번 더 돌게 한다.
    """
    key = (profile, provider)
    found = _CHECKS.get(key)
    failed = found is not None and found.failed and not changed
    listening_by = time.monotonic() + RESTART_SECONDS
    if found is not None and found.status == CHECKING and not found.task.done():
        if changed or restarted:
            found.again, found.reload = True, reload
            found.changed, found.restarted = found.changed or changed, found.restarted or restarted
            found.failed = found.failed and not changed
            if restarted:
                found.listening_by = listening_by
            found.wake.set()
        return not failed
    check = _CHECKS[key] = Check(CHECKING, changed, reload, failed=failed, restarted=restarted, listening_by=listening_by)
    check.task = asyncio.get_running_loop().create_task(_run(check, profile, home, provider))
    return not failed


def stop(profile: str, provider: str) -> None:
    """토큰을 지운 profile 의 확인을 바로 끝낸다. 지운 뒤에도 Hermes 는 메모리의 등록을 들고 있어 물어서는 알 수 없다.

    플러그인을 바꾸는 중에 끊지 않도록, 부르는 쪽이 profile 쓰기 잠금을 쥔 채 지운 다음에 부른다.
    """
    check = _CHECKS.pop((profile, provider), None)
    if check is not None:
        check.task.cancel()


async def _confirm(check: Check, home: pathlib.Path, provider: str):
    """등록을 확인하고, 갓 바꿨거나 gateway 가 새로 떴으면 간격을 두고 다시 봐 그사이 잃은 등록도 고친다. (등록 여부, 다시 읽힌 횟수)를 답한다.

    gateway 가 새로 떴을 뿐이면 플러그인은 그대로이므로 갓 바꾼 것으로 묻지 않는다. 답이 없으면 듣기 시작할 때까지 다시 묻는다.
    기다리는 동안에는 다른 profile 이 확인하게 차례를 내준다. 겹친 저장이 무언가를 바꾸거나 profile 이 지워지면 끝낸다.
    """
    while True:
        async with _RUNNING:
            # 차례를 기다리는 동안이나 앞 회차가 도는 동안 겹친 저장이 바꾼 것을 이번 회차가 확인한다.
            check.again = False
            check.wake.clear()
            state, reloads = await ensure(home, provider, check.changed, check.reload, check.restarted)
        if state is not None or reloads or not check.restarted or time.monotonic() >= check.listening_by or not home.is_dir():
            break
        await asyncio.sleep(RESTART_ASK_SECONDS)
    waits = list(RECHECK_SECONDS) if state and (check.changed or check.restarted or reloads) else []
    while waits and state is not False and home.is_dir():
        try:
            await asyncio.wait_for(check.wake.wait(), waits.pop(0))
            break
        except asyncio.TimeoutError:
            pass
        async with _RUNNING:
            state, more = await ensure(home, provider, False, check.reload)
        reloads += more
        if more and reloads < MAX_RELOADS:
            waits = list(RECHECK_SECONDS)
    return state, reloads


async def _run(check: Check, profile: str, home: pathlib.Path, provider: str) -> None:
    while True:
        try:
            state, reloads = await _confirm(check, home, provider)
        except Exception as error:
            logger.error("dashboard-profile-api: provider 등록을 확인하지 못했다: profile=%s %s",
                         profile, _failure_kind(error))
            state, reloads = False, 0
        if not check.again:
            break
    check.failed = state is False
    check.status = {True: REGISTERED, None: UNKNOWN, False: FAILED}[state]
    level = logging.ERROR if check.failed else logging.WARNING if reloads else logging.INFO
    if level != logging.INFO or check.changed or check.restarted:
        logger.log(level, "dashboard-profile-api: provider 플러그인 등록 확인: profile=%s 상태=%s 다시 읽힌 횟수=%d",
                   profile, check.status, reloads)
