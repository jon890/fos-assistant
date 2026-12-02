"""검증한 Hermes 소스에서 본문 없는 요청 진단 계약을 확인한다."""

import os
import unittest
from pathlib import Path


def bodyless_skip_reason() -> str | None:
    configured = os.environ.get("HERMES_SOURCE")
    if not configured:
        return "HERMES_SOURCE 가 없어 본문 없는 요청 진단 소스 검사를 건너뛴다"
    # v0.23.5 에서 도입한 저장소 경계. 관리 bootstrap 의 에이전트 수명 계약도 이 계열에서 바뀌었다.
    if (Path(configured) / "persistence_assembly.py").is_file():
        return "운영 미연결, Hermes v0.23.5 계열 미검증. 다시 쓰려면 관리 bootstrap 재설계와 소스 지문 재봉인이 필요하다"
    return None


def requires_bodyless_source(test_case):
    reason = bodyless_skip_reason()
    return unittest.skip(reason)(test_case) if reason else test_case
