"""안쪽 처리기의 응답을 내보내기 전에 모아, 뒤처리가 읽고 바꿀 수 있는 응답으로 돌려준다.

Hermes 의 `InlineHTTPMiddleware` 가 주는 `call_next` 는 응답을 이미 보낸 뒤 돌아오고 상태도 본문도 알려 주지 않는다.
응답을 보낸 뒤에는 되돌리기나 500 으로 바꾸기를 할 수 없다. 그래서 뒤처리가 있는 요청은 받은 `call_next` 를 부르지 않고,
같은 안쪽 앱을 보내기만 바꾼 `call_next` 로 부른다. 받은 `call_next` 가 불리지 않았으므로 Hermes 는 여기서 돌려준 응답을 보낸다.

본문 전체를 메모리에 모으므로 JSON 으로 짧게 답하는 경로에만 쓴다.
"""


async def _collected_response(request, call_next):
    """안쪽 앱을 끝까지 돌리고 모은 상태, 헤더, 본문을 Starlette `Response` 로 돌려준다. 밖으로는 아무것도 보내지 않는다."""
    from hermes_cli.inline_http_middleware import _InlineNext
    from starlette.responses import Response

    started = None
    chunks = []

    async def collect(message):
        nonlocal started
        if message["type"] == "http.response.start":
            started = message
        elif message["type"] == "http.response.body":
            chunks.append(message.get("body", b""))

    # 미들웨어가 먼저 읽거나 고친 본문은 `_InlineNext` 가 안쪽 앱에 다시 준다.
    await _InlineNext(call_next._app, call_next._scope, call_next._receive, collect)(request)
    if started is None:
        raise RuntimeError("안쪽 앱이 응답을 시작하지 않고 끝났다")
    response = Response(b"".join(chunks), status_code=started["status"])
    # 이름이 같은 헤더(set-cookie)가 여럿이어도 그대로 남게 dict 를 거치지 않는다.
    response.raw_headers = list(started.get("headers", []))
    return response
