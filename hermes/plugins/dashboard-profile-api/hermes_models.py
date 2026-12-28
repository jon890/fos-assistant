"""Hermes 가 가진 회사별 모델 목록을 읽는다(선언의 `modelSource: "hermes-xai"`). 로그인은 필요 없다.

사진을 받고 글로 답하는 모델만 목록에 둔다. 토큰을 쓸 때 목록의 모든 모델에 사진 지원을 표시하기 때문이다. 뺀 모델은 까닭과 함께
`omitted` 에 둬 Control Plane 이 "사진을 받지 않는다" 와 "정보가 없다" 를 가린다.

모델 정보를 읽지 못하면 어느 모델이 사진을 받는지 모른다. 이때는 목록을 비우지 않고 마지막 결과를 `read: False` 로 낸다.
"""

from __future__ import annotations

import re
import threading

from .claude_code_models import WAIT_SECONDS, Catalog
from .common import _failure_kind, logger

# 뺀 까닭이다. 앞의 둘은 쓸 수 없는 모델이고, `UNKNOWN` 은 새 모델처럼 정보가 아직 없는 것이다.
NO_IMAGE_INPUT, NO_TEXT_OUTPUT, UNKNOWN = "NO_IMAGE_INPUT", "NO_TEXT_OUTPUT", "UNKNOWN"


def xai_ids() -> list:
    from hermes_cli.models_catalog_static import _xai_curated_models

    return _xai_curated_models()


def xai_efforts(model: str) -> list:
    from agent.model_metadata import grok_supports_reasoning_effort, is_grok_46_family
    from agent.reasoning_effort import XAI_GROK46_EFFORTS, XAI_LEGACY_EFFORTS

    if not grok_supports_reasoning_effort(model):
        return []
    return list(XAI_GROK46_EFFORTS if is_grok_46_family(model) else XAI_LEGACY_EFFORTS)


class ModelInfoMissing(Exception):
    """Hermes 가 그 회사의 모델 정보를 갖고 있지 않고 받지도 못했다."""


class Reader:
    """회사 하나의 목록이다. `info` 는 Hermes 의 모델 정보에서 그 회사를 찾는 이름이다."""

    def __init__(self, info: str, ids, efforts):
        self._info, self._ids, self._efforts = info, ids, efforts
        self._lock = threading.Lock()
        self._last = Catalog([], None, False)
        self._running = None

    def catalog(self, id_pattern: str, wait: float = WAIT_SECONDS) -> Catalog:
        """지금 낼 목록이다. 읽기를 시작하고 `wait` 초까지만 기다린다. Hermes 가 정보를 메모리에 두므로 두 번째부터는 바로 끝난다."""
        with self._lock:
            if self._running is None:
                self._running = threading.Event()
                threading.Thread(target=self._read, args=(id_pattern, self._running), daemon=True).start()
            running = self._running
        finished = running.wait(wait) if wait > 0 else False
        with self._lock:
            return self._last if finished else self._last._replace(read=False)

    def _read(self, id_pattern: str, done) -> None:
        try:
            models, omitted = self._listed(id_pattern)
            last = Catalog(models, None, True, omitted)
        except Exception as error:
            logger.warning("dashboard-profile-api: Hermes 의 %s 모델 정보를 읽지 못했다: %s", self._info, _failure_kind(error))
            last = None
        with self._lock:
            self._last = last or self._last._replace(read=False)
            self._running = None
        done.set()

    def _listed(self, id_pattern: str) -> tuple:
        from agent.models_dev import fetch_models_dev, get_model_capabilities

        # 회사의 목록 함수는 받아 둔 정보만 읽는다. 여기서 먼저 받아 둔다. 받지 못하면 빈 dict 다.
        company = fetch_models_dev().get(self._info)
        known = company.get("models") if isinstance(company, dict) else None
        if not isinstance(known, dict) or not known:
            raise ModelInfoMissing
        models, omitted = [], []
        for name in self._ids():
            if not re.fullmatch(id_pattern, name):
                continue
            row = known.get(name)
            outputs = (row.get("modalities") or {}).get("output") if isinstance(row, dict) else None
            capabilities = get_model_capabilities(self._info, name)
            sees = capabilities.supports_vision if capabilities is not None else None
            if isinstance(outputs, list) and "text" not in outputs:
                omitted.append({"id": name, "reason": NO_TEXT_OUTPUT})
            elif sees:
                models.append({"id": name, "label": name, "efforts": self._efforts(name)})
            else:
                omitted.append({"id": name, "reason": UNKNOWN if sees is None else NO_IMAGE_INPUT})
        return models, omitted


XAI_READER = Reader("xai", xai_ids, xai_efforts)
