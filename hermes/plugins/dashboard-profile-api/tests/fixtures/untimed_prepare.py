"""대시보드 plugin 의 금융 준비를 늦추거나 그 제한만 늘려 이 폴더의 금융 fixture 를 그대로 띄운다.

준비 제한은 `connector_run.py` 안의 값이라 밖에서 받는 자리가 없다. 준비 호출을 감싸는 `asyncio.wait_for` 만 바꾸고
상품 고르기 카드와 승인 실행의 제한은 그대로 둔다. 제품 제한은 FinancialPrepareTimeLimitTest 가 본다.
"""

import asyncio
import pathlib
import runpy

FIXTURES = pathlib.Path(__file__).resolve().parent
# `CONNECTOR_PREPARE_TIMEOUT_SECONDS` 다. 앞의 보호 확인에 쓴 시간을 뺀 값이 오므로 이보다 길지 않으면 금융 준비로 본다.
PRODUCT_SECONDS = 15
UNTIMED_SECONDS = 30


async def _delayed(awaitable, seconds):
    await asyncio.sleep(seconds)
    return await awaitable


def run(script, delay=0, untimed=True):
    """`delay` 는 준비마다 더 걸리게 할 초다. `untimed` 가 거짓이면 제품의 준비 제한을 그대로 둔다."""
    original = asyncio.wait_for

    def wait_for(awaitable, timeout):
        if getattr(awaitable, "__name__", "") == "_run_connector_prepare" and timeout <= PRODUCT_SECONDS:
            awaitable = _delayed(awaitable, delay)
            timeout = UNTIMED_SECONDS if untimed else timeout
        return original(awaitable, timeout)

    asyncio.wait_for = wait_for
    runpy.run_path(str(FIXTURES / script))
