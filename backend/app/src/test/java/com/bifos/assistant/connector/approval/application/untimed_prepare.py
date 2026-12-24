"""대시보드 plugin 의 준비 제한만 넉넉하게 늘려 hermes 의 금융 fixture 를 그대로 띄운다.

준비 제한 2초는 `connector_run.py` 안의 값이라 밖에서 받는 자리가 없다. 준비 호출을 감싸는 `asyncio.wait_for` 만 바꾸고
상품 고르기 카드와 승인 실행의 제한은 그대로 둔다. 제품 제한은 FinancialPrepareTimeLimitTest 가 원래 fixture 로 본다.
"""

import asyncio
import pathlib
import runpy

REPO = next(parent for parent in pathlib.Path(__file__).resolve().parents if (parent / "hermes/plugins").is_dir())
FIXTURES = REPO / "hermes/plugins/dashboard-profile-api/tests/fixtures"
PRODUCT_SECONDS = 2
UNTIMED_SECONDS = 30


async def _delayed(awaitable, seconds):
    await asyncio.sleep(seconds)
    return await awaitable


def run(script, delay=0):
    """`delay` 는 준비마다 더 걸리게 할 초다. 느린 컴퓨터를 흉내 낸다."""
    original = asyncio.wait_for

    def wait_for(awaitable, timeout):
        if getattr(awaitable, "__name__", "") == "_run_connector_prepare" and timeout == PRODUCT_SECONDS:
            awaitable, timeout = _delayed(awaitable, delay), UNTIMED_SECONDS
        return original(awaitable, timeout)

    asyncio.wait_for = wait_for
    runpy.run_path(str(FIXTURES / script))
