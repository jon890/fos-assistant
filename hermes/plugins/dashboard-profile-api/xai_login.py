"""xAI 의 기기 로그인, 갱신, 확인 요청을 한 번씩 보낸다(선언의 `credential.login: "xai-device"`).

회사의 답은 정한 낱말로 바꾼다. 회사의 오류 글에는 요청에 넣은 값이 되돌아올 수 있어 답과 로그에 옮기지 않는다.
주소와 client id, 주소 검사는 Hermes 의 것을 쓴다. 갱신까지 직접 보내는 까닭은 Hermes 의 갱신 함수에 전체 마감 시간과 답 크기의
상한이 없어서다. 이 파일은 상태를 갖지 않는다.
"""

from __future__ import annotations

import asyncio
import json
import time
import urllib.parse

from .common import _failure_kind, logger

# 경로 하나의 전체 마감이다. 주소 조회와 연결, 답을 끝까지 읽는 시간을 모두 합친다. Control Plane 이 Hermes 의 답을 기다리는
# 한도(기본 30초)보다 짧아야 갱신에 성공하고도 새 토큰을 받지 못하는 일이 없다.
TIMEOUT_SECONDS = 20
# 거절은 바로 오고 추론 모델의 첫 글자만 늦다. 늦으면 거절이 아니라 확인하지 못한 것으로 답한다.
VERIFY_SECONDS = 25
# 거절의 본문을 읽는 시간이다. 상태 코드로 거절은 이미 알아 오래 기다리지 않는다.
REFUSAL_SECONDS = 5
# 토큰과 짧은 답에는 넉넉하고, 끝없이 보내는 답은 여기서 끊는다.
ANSWER_BYTES_MAX = 1024 * 1024
# 회사가 더 길게 줘도 기다리는 로그인은 15분에 끝낸다.
LOGIN_SECONDS_MAX = 15 * 60
INTERVAL_SECONDS = 5
# 한도 소진과 구독 없음은 상태 코드 없이 스트림 안의 글로도 온다.
SUBSCRIPTION_REFUSED = ("out of available resources", "active grok subscription", "personal-team-blocked")
BAD_CREDENTIALS = "bad-credentials"
# 스트림 안의 오류는 상태 코드가 없어 글로 토큰 거절을 안다.
TOKEN_REFUSED = ("unauthorized", "unauthenticated")
STREAM_OUTCOMES = {"rate_limit_exceeded": "QUOTA", "model_not_found": "MODEL_REJECTED",
                   # 402 와 같은 결제 거절이다. 장애로 보면 쓸 수 없는 구독을 연결됨으로 저장한다.
                   "insufficient_quota": "UNSUPPORTED"}
POLL_OUTCOMES = {"authorization_pending": "PENDING", "slow_down": "SLOW_DOWN", "access_denied": "DENIED",
                 "authorization_denied": "DENIED", "expired_token": "EXPIRED"}


class _Unusable(Exception):
    """회사의 답을 쓸 수 없다. 크기나 압축, 주소가 받기로 한 것과 다르다."""


async def _within(seconds: float, talk) -> dict:
    """`talk(client)` 의 답이다. 마감을 넘기거나 닿지 않거나 답을 쓸 수 없으면 연결을 끊고 `UNAVAILABLE` 로 답한다."""
    import httpx2

    try:
        # 클라이언트의 제한은 읽기 한 번마다라 조금씩 보내는 서버를 끊지 못한다. 바깥의 마감이 전체를 끊는다.
        # 토큰을 실은 요청이 다른 주소로 따라가지 않게 한다. 돌려보내는 답은 그 상태 코드로 남는다.
        async with asyncio.timeout(seconds), httpx2.AsyncClient(
                timeout=seconds, follow_redirects=False, headers={"Accept-Encoding": "identity"}) as client:
            return await talk(client)
    except (TimeoutError, httpx2.HTTPError, httpx2.InvalidURL, _Unusable) as error:
        logger.warning("dashboard-profile-api: xAI 요청을 마치지 못했다: %s", _failure_kind(error))
        return {"outcome": "UNAVAILABLE"}


async def _chunks(response):
    """본문을 받은 대로 낸다. 압축을 풀면 상한을 넘을 수 있어 압축한 답은 읽지 않는다."""
    if response.headers.get("content-encoding", "identity").strip().lower() not in ("", "identity"):
        raise _Unusable
    size = 0
    async for chunk in response.aiter_raw():
        size += len(chunk)
        if size > ANSWER_BYTES_MAX:
            raise _Unusable
        yield chunk


async def _read(response) -> bytes:
    return b"".join([chunk async for chunk in _chunks(response)])


async def _refusal_text(response) -> str:
    """거절의 본문이다. 읽지 못하면 빈 글이다. 거절을 장애로 답하지 않고 상태 코드로 정하게 한다."""
    import httpx2

    try:
        async with asyncio.timeout(REFUSAL_SECONDS):
            return (await _read(response)).decode("utf-8", "replace")
    except (TimeoutError, httpx2.HTTPError, _Unusable):
        return ""


async def _json(client, method: str, url: str, form=None, decided=()) -> tuple:
    """`(상태 코드, JSON 본문)` 이다. 본문이 JSON 객체가 아니면 `(상태 코드, None)` 이다.

    `decided` 는 상태 코드만으로 뜻이 정해진 답이다. 본문을 읽지 않아 본문이 깨졌어도 그 뜻이 남는다."""
    content = None if form is None else urllib.parse.urlencode(form).encode()
    headers = {"Accept": "application/json"}
    if form is not None:
        headers["Content-Type"] = "application/x-www-form-urlencoded"
    async with client.stream(method, url, content=content, headers=headers) as response:
        if response.status_code in decided:
            return response.status_code, None
        status, raw = response.status_code, await _read(response)
    try:
        body = json.loads(raw)
    except ValueError:
        body = None
    return status, body if isinstance(body, dict) else None


def _checked(endpoint: str) -> str:
    """토큰을 보내거나 사용자가 열 주소가 회사의 https 주소인지 본다. 아니면 Hermes 의 `AuthError` 다."""
    from hermes_cli.auth_xai import _xai_validate_oauth_endpoint

    return _xai_validate_oauth_endpoint(endpoint, field="token_endpoint")


def _host(address: str) -> str:
    """로그에 남길 호스트다. 주소의 나머지에는 로그인 코드가 있어 옮기지 않는다."""
    try:
        return (urllib.parse.urlsplit(address).hostname or "")[:100]
    except ValueError:
        return ""


async def _token_endpoint(client) -> str:
    from hermes_cli.auth_constants import AuthError, XAI_OAUTH_DISCOVERY_URL

    status, body = await _json(client, "GET", XAI_OAUTH_DISCOVERY_URL)
    if status != 200 or not _has(body, "token_endpoint"):
        raise _Unusable
    try:
        return _checked(body["token_endpoint"].strip())
    except AuthError:
        raise _Unusable from None


def _unavailable(status: int) -> bool:
    return status in (408, 429) or status >= 500


def _seconds(value, default: int) -> int:
    return int(value) if isinstance(value, (int, float)) and not isinstance(value, bool) and value > 0 else default


def _tokens(outcome: str, payload: dict) -> dict:
    """새 토큰을 담은 답이다. 회사가 수명을 주지 않으면 토큰의 `exp` 로 세고, 둘 다 없으면 null 이다."""
    from hermes_cli.auth_xai import _xai_jwt_exp

    expires = _seconds(payload.get("expires_in"), 0)
    if not expires:
        expires = max(0, int((_xai_jwt_exp(payload["access_token"]) or 0) - time.time()))
    return {"outcome": outcome, "accessToken": payload["access_token"], "refreshToken": payload["refresh_token"],
            "expiresInSeconds": expires or None}


def _has(payload, *keys) -> bool:
    return isinstance(payload, dict) and all(isinstance(payload.get(key), str) and payload[key].strip() for key in keys)


async def start() -> dict:
    """코드를 받는다. `login` 은 물을 때 그대로 돌려받는 내부 값이라 화면에 보이지 않고 암호화해 둬야 한다."""
    from hermes_cli.auth_constants import AuthError, XAI_OAUTH_CLIENT_ID, XAI_OAUTH_DEVICE_CODE_URL, XAI_OAUTH_SCOPE

    async def talk(client):
        endpoint = await _token_endpoint(client)
        status, body = await _json(client, "POST", XAI_OAUTH_DEVICE_CODE_URL,
                                   {"client_id": XAI_OAUTH_CLIENT_ID, "scope": XAI_OAUTH_SCOPE})
        if status != 200 or not _has(body, "device_code", "user_code", "verification_uri"):
            return {"outcome": "UNAVAILABLE" if status == 200 or _unavailable(status) else "FAILED"}
        address = body["verification_uri_complete" if _has(body, "verification_uri_complete") else "verification_uri"]
        try:
            _checked(address)
        except AuthError:
            logger.warning("dashboard-profile-api: xAI 승인 주소의 호스트가 회사의 것이 아니라 로그인을 시작하지 않는다: %r", _host(address))
            return {"outcome": "FAILED"}
        return {"outcome": "STARTED", "userCode": body["user_code"], "verificationUrl": address,
                "intervalSeconds": _seconds(body.get("interval"), INTERVAL_SECONDS),
                "expiresInSeconds": min(_seconds(body.get("expires_in"), LOGIN_SECONDS_MAX), LOGIN_SECONDS_MAX),
                "login": json.dumps({"deviceCode": body["device_code"], "tokenEndpoint": endpoint})}

    return await _within(TIMEOUT_SECONDS, talk)


async def poll(login: str) -> dict:
    """승인됐는지 한 번 묻는다. 모양이 틀린 내부 값은 `ValueError` 다."""
    from hermes_cli.auth_constants import AuthError, DEVICE_CODE_GRANT_TYPE, XAI_OAUTH_CLIENT_ID

    value = json.loads(login)
    if not _has(value, "deviceCode", "tokenEndpoint"):
        raise ValueError
    try:
        # 저장해 둔 주소가 회사의 것인지 다시 본다.
        endpoint = _checked(value["tokenEndpoint"])
    except AuthError:
        raise ValueError from None

    async def talk(client):
        status, body = await _json(client, "POST", endpoint, {
            "grant_type": DEVICE_CODE_GRANT_TYPE, "client_id": XAI_OAUTH_CLIENT_ID, "device_code": value["deviceCode"]})
        if status == 200:
            return _tokens("APPROVED", body) if _has(body, "access_token", "refresh_token") else {"outcome": "FAILED"}
        known = POLL_OUTCOMES.get(str((body or {}).get("error")))
        return {"outcome": known or ("UNAVAILABLE" if _unavailable(status) else "FAILED")}

    return await _within(TIMEOUT_SECONDS, talk)


async def refresh(refresh_token: str) -> dict:
    """한 번 갱신한다. 회사는 갱신할 때마다 갱신 토큰을 바꾸므로 부르는 쪽이 답을 저장할 때까지 다시 부르지 않는다."""
    from hermes_cli.auth_constants import XAI_OAUTH_CLIENT_ID

    async def talk(client):
        # 토큰 주소의 403 은 요금제로 막힌 계정이라 다시 로그인해도 풀리지 않는다.
        refused = {400: "RELOGIN", 401: "RELOGIN", 403: "UNSUPPORTED"}
        status, body = await _json(client, "POST", await _token_endpoint(client), {
            "grant_type": "refresh_token", "client_id": XAI_OAUTH_CLIENT_ID, "refresh_token": refresh_token}, refused)
        if status == 200 and _has(body, "access_token"):
            # 회사가 갱신 토큰을 바꾸지 않고 접근 토큰만 줄 때는 보낸 것을 계속 쓴다.
            return _tokens("REFRESHED", body if _has(body, "refresh_token") else {**body, "refresh_token": refresh_token})
        return {"outcome": refused.get(status, "UNAVAILABLE")}

    return await _within(TIMEOUT_SECONDS, talk)


def _refusal(status, text: str) -> str:
    text = text.lower()
    if BAD_CREDENTIALS in text or status == 401 or status is None and any(part in text for part in TOKEN_REFUSED):
        return "AUTH"
    if status in (402, 403) or any(part in text for part in SUBSCRIPTION_REFUSED):
        return "UNSUPPORTED"
    if status is None:
        return next((outcome for code, outcome in STREAM_OUTCOMES.items() if code in text), "UNAVAILABLE")
    if status == 429:
        return "QUOTA"
    return "MODEL_REJECTED" if status in (400, 404) else "UNAVAILABLE"


def _event_outcome(line: bytes):
    """스트림의 한 줄이 알리는 결과다. 아직 정해지지 않았으면 None 이다."""
    if not line.startswith(b"data:"):
        return None
    try:
        event = json.loads(line[5:])
    except ValueError:
        return None
    kind = event.get("type") if isinstance(event, dict) else None
    if kind in ("response.output_text.delta", "response.completed", "response.incomplete"):
        return "SUCCESS"
    return _refusal(None, json.dumps(event)) if kind in ("error", "response.failed") else None


async def _answered(response) -> str:
    """스트림에서 첫 글자나 끝을 볼 때까지 읽는다. 상태 코드가 200 이어도 안에 오류가 올 수 있다."""
    rest = b""
    async for chunk in _chunks(response):
        rest += chunk
        if b"\n" not in chunk:
            continue
        *lines, rest = rest.split(b"\n")
        outcome = next(filter(None, map(_event_outcome, lines)), None)
        if outcome:
            return outcome
    return _event_outcome(rest) or "UNAVAILABLE"


async def verify(access_token: str, model: str) -> dict:
    """짧은 모델 요청을 한 번 보내 이 구독으로 답이 오는지 본다."""
    from hermes_cli.auth_constants import DEFAULT_XAI_OAUTH_BASE_URL
    from hermes_cli.auth_xai import xai_grok_proxy_headers_for

    body = {"model": model, "instructions": "Reply with OK.", "store": False, "stream": True,
            "input": [{"role": "user", "content": "OK"}]}
    headers = {"Accept": "text/event-stream", "Authorization": "Bearer " + access_token,
               **xai_grok_proxy_headers_for(DEFAULT_XAI_OAUTH_BASE_URL)}

    async def talk(client):
        async with client.stream("POST", DEFAULT_XAI_OAUTH_BASE_URL + "/responses", json=body, headers=headers) as response:
            if response.status_code == 200:
                return {"outcome": await _answered(response)}
            return {"outcome": _refusal(response.status_code, await _refusal_text(response))}

    return await _within(VERIFY_SECONDS, talk)
