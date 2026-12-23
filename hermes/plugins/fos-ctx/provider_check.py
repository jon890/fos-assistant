"""gateway 가 profile 의 provider 플러그인을 등록해 두었는지 대시보드 plugin 에게 답한다.

Hermes 는 한 플러그인을 처음 읽는 조회 둘이 겹치면 등록을 잃고, 파일이 바뀌거나 다시 뜰 때까지 다시 읽지 않는다.
등록 상태는 gateway 프로세스 안에서만 보이는데 대시보드는 다른 프로세스다. 그래서 대시보드가 profile 폴더에 요청 파일을
두면 이 모듈이 답 파일을 쓴다. 파일에는 번호와 provider 이름, 등록 여부만 담는다. 두 파일은 대시보드가 지운다.

profile 마다 데몬 스레드 하나가 1초에 한 번 요청 파일의 `stat` 만 본다. 답한 뒤 잠깐은 이어질 요청을 자주 본다. 대화 실행의 스레드와 이벤트 루프는 쓰지 않는다.
gateway 가 아닌 프로세스(CLI, 대시보드)도 이 plugin 을 읽으므로, 요청마다 이 프로세스가 gateway 인지 보고 아니면 답하지 않는다.
"""
from __future__ import annotations

import json
import logging
import os
import re
import tempfile
import threading
import time
from pathlib import Path

logger = logging.getLogger(__name__)

REQUEST_FILE = ".fos-provider-check.request.json"
ANSWER_FILE = ".fos-provider-check.answer.json"
POLL_SECONDS = 1.0
# 대시보드는 잃은 등록을 고치면 곧바로 다시 묻는다. 답한 뒤 이 시간 동안만 자주 본다.
BUSY_SECONDS = 3.0
BUSY_POLL_SECONDS = 0.1
# 다른 스레드가 읽는 도중이면 등록이 잠깐 빈다. 이만큼 떨어진 두 번이 모두 비었을 때만 잃은 것으로 답한다.
SETTLE_SECONDS = 0.5
# Hermes 는 폴더 시각이 2초 넘게 묵을 때까지 1초마다 다시 훑고, 그때 생긴 등록을 지울 수 있다. 갓 바꿨으면 이 시간이 지난 뒤에도
# 남아 있어야 등록된 것으로 답한다.
STABLE_SECONDS = 3.3
ID_RE = re.compile(r"[0-9a-f]{32}")
PROVIDER_RE = re.compile(r"[a-z0-9][a-z0-9_-]{0,127}")


def _is_gateway() -> bool:
    from gateway.status import get_running_pid
    from hermes_constants import get_default_hermes_root

    return get_running_pid(Path(get_default_hermes_root()) / "gateway.pid", cleanup_stale=False) == os.getpid()


def _registration(home: Path, provider: str, rescan: bool = False):
    """그 profile 의 플러그인 폴더에서 온 등록이다. 없으면 None 이고, 다시 등록되면 다른 객체다. `rescan` 이면 Hermes 의 재검사 주기를 기다리지 않고 폴더를 다시 읽힌다."""
    from hermes_constants import reset_hermes_home_override, set_hermes_home_override
    from providers import get_provider_profile, provider_source, refresh_bound_home

    token = set_hermes_home_override(str(home))
    try:
        if rescan:
            refresh_bound_home()
        return get_provider_profile(provider) if provider_source(provider) == "user" else None
    finally:
        reset_hermes_home_override(token)


def _request(path: Path):
    """요청의 (번호, provider, 갓 바꿨는지)다. 모양이 다르면 None 이다."""
    try:
        value = json.loads(path.read_text(encoding="utf-8"))
        found = value["id"], value["provider"], value["changed"]
    except (OSError, ValueError, KeyError, TypeError):
        return None
    if not (isinstance(found[0], str) and ID_RE.fullmatch(found[0]) and isinstance(found[1], str)
            and PROVIDER_RE.fullmatch(found[1]) and isinstance(found[2], bool)):
        return None
    return found


def _write_answer(home: Path, value: dict) -> None:
    descriptor, name = tempfile.mkstemp(prefix=ANSWER_FILE + ".", dir=home)  # 0600 으로 만든다
    try:
        with os.fdopen(descriptor, "w", encoding="utf-8") as output:
            json.dump(value, output)
        os.replace(name, home / ANSWER_FILE)
    except BaseException:
        Path(name).unlink(missing_ok=True)
        raise


class Watcher:
    """profile 하나의 요청 파일을 살피는 스레드다."""

    def __init__(self, home: Path):
        self.home = home
        self.path = str(home / REQUEST_FILE)
        self.stopped = threading.Event()
        self.seen = None
        self.busy_until = 0.0

    def start(self) -> None:
        threading.Thread(target=self._loop, name="fos-provider-check", daemon=True).start()

    def stop(self) -> None:
        self.stopped.set()

    def _loop(self) -> None:
        while not self.stopped.wait(BUSY_POLL_SECONDS if time.monotonic() < self.busy_until else POLL_SECONDS):
            try:
                self.poll()
            except Exception as error:
                logger.warning("fos-ctx: provider 등록 확인에 답하지 못했다: %s", type(error).__name__)

    def _settled(self, provider: str, changed: bool) -> bool:
        """등록이 자리를 잡았는가다. 보는 동안 등록이 바뀌었으면 앞서 본 것을 버리고 처음부터 다시 본다."""
        found = _registration(self.home, provider, rescan=changed)
        stable_at = time.monotonic() + (STABLE_SECONDS if changed else 0.0)
        while found is None or time.monotonic() < stable_at:
            # 대시보드가 기다리기를 그만뒀으면 답할 곳이 없다.
            if self.stopped.wait(SETTLE_SECONDS) or not os.path.exists(self.path):
                break
            before, found = found, _registration(self.home, provider)
            if before is None and found is None:
                return False
            if changed and found is not before:
                stable_at = time.monotonic() + STABLE_SECONDS
        return found is not None

    def poll(self) -> None:
        """새 요청이 있고 이 프로세스가 gateway 면 답한다."""
        try:
            stat = os.stat(self.path)
        except OSError:
            if not self.home.is_dir():  # profile 을 지웠다. Hermes 는 이때 on_unload 를 부르지 않는다
                self.stop()
            return
        stamp = (stat.st_ino, stat.st_mtime_ns)
        if stamp == self.seen:
            return
        self.seen = stamp
        request = _request(Path(self.path))
        if request is None or not _is_gateway():
            return
        number, provider, changed = request
        _write_answer(self.home, {"id": number, "registered": None})  # 받았다는 표시다
        registered = self._settled(provider, changed)
        # 대시보드가 기다리기를 그만두고 요청을 지웠으면 답을 남기지 않는다.
        if not self.stopped.is_set() and os.path.exists(self.path):
            _write_answer(self.home, {"id": number, "registered": registered})
        self.busy_until = time.monotonic() + BUSY_SECONDS


def watch(ctx) -> None:
    """이 profile 의 요청을 살피기 시작한다. 실패해도 이 plugin 의 도구 검사는 등록되어야 하므로 예외를 내지 않는다."""
    try:
        from hermes_constants import get_hermes_home

        watcher = Watcher(Path(get_hermes_home()))
        ctx.on_unload(watcher.stop)
        watcher.start()
    except Exception as error:
        logger.warning("fos-ctx: provider 등록 확인을 시작하지 못했다: %s", type(error).__name__)
