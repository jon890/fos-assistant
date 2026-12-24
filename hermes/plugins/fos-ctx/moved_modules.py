"""Hermes 가 옮긴 모듈을 새 이름으로 부른다.

옛 이름은 Hermes 의 연결 장치가 새 모듈로 넘기며 v0.27.0 에서 없어진다. 새 이름이 없는 버전에서만 옛 이름을 쓴다.
부르는 쪽의 이름 짝은 `hermes/tests/hermes_contract.py` 의 `FOS_CTX_MOVED` 와 같아야 한다.
"""

from __future__ import annotations

import importlib


def moved_module(new: str, old: str):
    try:
        return importlib.import_module(new)
    except ModuleNotFoundError as error:
        # 새 모듈이나 그 상위 package 가 없을 때만 옛 버전이다. 새 모듈 안에서 난 누락은 그대로 올린다.
        if not error.name or not (new == error.name or new.startswith(error.name + ".")):
            raise
    return importlib.import_module(old)
