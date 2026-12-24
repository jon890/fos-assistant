"""gateway 가 새로 뜨면 토큰이 있는 profile 마다 provider 등록을 확인하게 한다.

gateway 가 뜰 때는 여러 조회가 플러그인을 처음 읽으며 겹쳐, 아무것도 바꾸지 않아도 등록을 잃는다(hermes/docs/contract/extension-points.md).
Control Plane 의 맞추기는 자기가 뜰 때와 10분마다 돌아 Hermes 만 다시 뜬 것을 모른다. 그래서 gateway 의 pid 와 기동 시각을 살피다
달라지면 `provider_loading.py` 의 확인을 시작한다. 묻고 다시 읽히는 일은 그 모듈이 그대로 맡는다.
"""

from __future__ import annotations

import asyncio
import json
import os
from typing import Optional

from . import provider_loading
from .common import _failure_kind, logger
from .gateway_status import _gateway_pid, _gateway_started_at
from .model_provider_credentials import _marked_declaration, _plugin_target, _reload_plugin
from .profiles import _profile_names

WATCH_SECONDS = 2.0
MARKER_PREFIX, MARKER_SUFFIX = ".fos-model-provider-", ".json"

_WATCH: Optional[asyncio.Task] = None


def _gateway_instance():
    """지금 떠 있는 gateway 를 가리키는 (pid, 기동 시각)이다. 꺼져 있으면 None 이다."""
    pid = _gateway_pid()
    return None if pid is None else (pid, _gateway_started_at())


def _marked_profiles() -> list:
    """토큰을 쓴 표식과 플러그인 폴더가 있는 (profile, 폴더, 선언, 번호)다. 읽지 못한 표식은 건너뛰고 Control Plane 의 맞추기에 맡긴다."""
    from hermes_cli.profiles import get_profile_dir

    names = _profile_names()
    if names is None:  # 빈 목록으로 보면 이번에 뜬 gateway 를 확인하지 않고 넘어간다
        raise OSError("profile 목록을 읽지 못했다")
    found = []
    for name in sorted(names):
        home = get_profile_dir(name)
        for marker in sorted(home.glob(MARKER_PREFIX + "*" + MARKER_SUFFIX)):
            declaration = _marked_declaration(home, marker.name[len(MARKER_PREFIX):-len(MARKER_SUFFIX)])
            try:
                revision = json.loads(marker.read_text(encoding="utf-8"))["revision"]
            except (OSError, ValueError, KeyError, TypeError):
                continue
            if declaration is not None and _plugin_target(home, declaration).is_dir():
                found.append((name, home, declaration, revision))
    return found


def _check(profile, home, declaration, revision, lock) -> None:
    async def reload():
        async with lock:
            return await asyncio.to_thread(_reload_plugin, home, declaration, revision)

    provider_loading.start(profile, home, declaration["hermesProvider"], False, reload, restarted=True)


async def _watch(lock) -> None:
    """gateway 프로세스도 이 plugin 을 읽고 요청을 받는다. 거기서도 돌면 둘이 같은 요청 파일을 덮어쓰고 플러그인을 함께 바꾸므로, 그때는 끝낸다."""
    seen, told = None, None
    while True:
        try:
            instance = await asyncio.to_thread(_gateway_instance)
            if instance is not None and instance[0] == os.getpid():
                return
            if instance is not None and instance != seen:
                for marked in await asyncio.to_thread(_marked_profiles):
                    _check(*marked, lock)
                seen = instance
            told = None
        except Exception as error:
            if told != _failure_kind(error):  # 같은 실패를 되풀이해 적지 않는다
                told = _failure_kind(error)
                logger.warning("dashboard-profile-api: gateway 가 다시 떴는지 보지 못했다: %s", told)
        await asyncio.sleep(WATCH_SECONDS)


def ensure_watching(lock) -> None:
    """이 이벤트 루프에서 살피기를 한 번만 시작한다. plugin 을 읽을 때는 이벤트 루프가 없어 첫 요청이 부른다. 컨테이너의 생존 확인도 요청이다."""
    global _WATCH
    loop = asyncio.get_running_loop()
    if _WATCH is None or _WATCH.get_loop() is not loop:
        _WATCH = loop.create_task(_watch(lock))
