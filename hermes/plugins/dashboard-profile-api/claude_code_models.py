"""설치된 Claude Code 가 아는 모델과 강도의 목록을 읽는다(선언의 `modelSource: "claude-code"`).

`claude` 를 띄워 `initialize` 제어 요청 하나만 보내고 입력을 닫는다. 사용자 메시지를 보내지 않으므로 모델 요청이 없다.
빈 임시 설정 폴더와 필요한 환경 변수만 줘서 누구의 로그인도 쓰지 않는다. 목록이 특정 사용자의 요금제에 따라 달라지지 않는다.

결과는 실행 파일의 실제 경로와 수정 시각을 열쇠로 메모리에 둔다. 읽지 못하면 마지막 결과를 계속 내고 1분 뒤 요청부터 다시 읽는다.
Claude Code 의 답과 오류 글은 로그에 남기지 않는다.
"""

from __future__ import annotations

import json
import os
import re
import shutil
import subprocess
import tempfile
import threading
import time
from typing import NamedTuple, Optional, Sequence

from .common import _failure_kind, logger

# Control Plane 의 `ModelChoice.REASONING_EFFORTS` 와 같은 값이다.
EFFORTS = frozenset({"low", "medium", "high", "xhigh", "max"})
READ_TIMEOUT_SECONDS = 10
RETRY_SECONDS = 60
# 목록이 아직 없는 요청이 읽기를 기다리는 시간이다. 읽기는 대개 1초 안에 끝난다. 넘으면 지금 가진 목록으로 답한다.
WAIT_SECONDS = 2.0
# 모델의 긴 맥락 표시다. provider 플러그인이 아는 모델에 스스로 다시 붙인다.
LONG_CONTEXT = "[1m]"
REQUEST_ID = "models"
ARGUMENTS = ("-p", "--input-format", "stream-json", "--output-format", "stream-json", "--verbose", "--tools", "",
             "--setting-sources", "", "--strict-mcp-config", "--disable-slash-commands", "--no-session-persistence")


class Catalog(NamedTuple):
    """`read` 는 지금 설치된 실행 파일에서 읽은 목록인가다. 거짓이면 `models` 는 마지막으로 읽은 목록이거나 비었다.

    `omitted` 는 목록에서 뺀 모델과 까닭이다. 빼지 않는 목록이면 비었다.
    """

    models: list
    version: Optional[str]
    read: bool
    omitted: Sequence = ()


class UnexpectedAnswer(Exception):
    """Claude Code 의 답이 아는 모양이 아니다. 답의 글은 담지 않는다."""


def parse(output: str, id_pattern: str) -> tuple:
    """`initialize` 의 답에서 (모델 목록, 버전)을 꺼낸다. 목록이 비거나 모양이 다르면 `UnexpectedAnswer` 다."""
    answer = None
    for line in output.splitlines():
        if not line.startswith("{"):
            continue
        frame = json.loads(line)
        response = frame.get("response") if frame.get("type") == "control_response" else None
        if isinstance(response, dict) and response.get("request_id") == REQUEST_ID:
            answer = response.get("response")
            break
    rows = answer.get("models") if isinstance(answer, dict) else None
    if not isinstance(rows, list):
        raise UnexpectedAnswer
    models = {}
    for row in rows:
        if not isinstance(row, dict):
            raise UnexpectedAnswer
        if row.get("value") == "default":
            continue
        name, efforts = row.get("resolvedModel"), row.get("supportedEffortLevels", [])
        if not isinstance(name, str) or not isinstance(efforts, list):
            raise UnexpectedAnswer
        name = name.removesuffix(LONG_CONTEXT)
        if not re.fullmatch(id_pattern, name):
            raise UnexpectedAnswer
        # 보일 이름은 Control Plane 이 id 로 만든다. 로그인하지 않은 답의 이름에는 버전이 없다.
        models.setdefault(name, {"id": name, "label": name,
                                 "efforts": [effort for effort in efforts if isinstance(effort, str) and effort in EFFORTS]})
    if not models:
        raise UnexpectedAnswer
    version = answer.get("claude_code_version")
    return list(models.values()), version if isinstance(version, str) and version.strip() else None


def read(executable: str, id_pattern: str) -> tuple:
    """`claude` 를 한 번 띄워 (모델 목록, 버전)을 읽는다."""
    with tempfile.TemporaryDirectory(prefix="claude-models-") as home:
        # 대시보드의 환경에는 토큰과 API 주소가 있을 수 있다. 물려주지 않고 필요한 것만 준다.
        env = {"PATH": os.environ.get("PATH") or os.defpath, "HOME": home, "TMPDIR": home, "CLAUDE_CONFIG_DIR": home,
               "DISABLE_AUTOUPDATER": "1", "CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC": "1"}
        request = {"type": "control_request", "request_id": REQUEST_ID, "request": {"subtype": "initialize"}}
        done = subprocess.run([executable, *ARGUMENTS], input=json.dumps(request) + "\n", env=env, cwd=home,
                              stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, encoding="utf-8",
                              errors="replace", timeout=READ_TIMEOUT_SECONDS, check=True)
    return parse(done.stdout, id_pattern)


def _executable():
    """실행 파일의 (실제 경로, 수정 시각)이다. 없으면 None 이다."""
    found = shutil.which("claude")
    if found is None:
        return None
    try:
        real = os.path.realpath(found)
        return real, os.stat(real).st_mtime_ns
    except OSError:
        return None


class Reader:
    """목록을 한 번에 하나씩 읽고 결과를 둔다. 읽기는 따로 도는 스레드가 한다."""

    def __init__(self):
        self._lock = threading.Lock()
        self._models, self._version, self._key = [], None, None
        self._failed_key, self._retry_at = None, 0.0
        self._running = None

    def catalog(self, id_pattern: str, wait: float = WAIT_SECONDS) -> Catalog:
        """지금 낼 목록이다. 읽어야 하면 읽기를 시작하고 `wait` 초까지만 기다린다. 이벤트 루프에서 기다리게 부르지 않는다."""
        key = _executable()
        with self._lock:
            if key is not None and key == self._key:
                return self._catalog(key)
            waiting = self._failed_key == (key,) and time.monotonic() < self._retry_at
            if self._running is None and not waiting:
                self._running = threading.Event()
                threading.Thread(target=self._read, args=(key, id_pattern, self._running), daemon=True).start()
            running = self._running
        if running is not None and wait > 0:
            running.wait(wait)
        with self._lock:
            return self._catalog(key)

    def _catalog(self, key) -> Catalog:
        return Catalog([dict(model) for model in self._models], self._version, key is not None and key == self._key)

    def _read(self, key, id_pattern, done) -> None:
        try:
            if key is None:
                raise FileNotFoundError
            models, version = read(key[0], id_pattern)
        except Exception as error:
            logger.warning("dashboard-profile-api: Claude Code 의 모델 목록을 읽지 못했다: %s", _failure_kind(error))
            with self._lock:
                self._failed_key, self._retry_at = (key,), time.monotonic() + RETRY_SECONDS
                self._running = None
        else:
            with self._lock:
                self._models, self._version, self._key = models, version, key
                self._failed_key, self._running = None, None
        done.set()


READER = Reader()
