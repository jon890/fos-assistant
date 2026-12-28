"""xAI 의 기기 로그인, 갱신, 확인 요청을 한 번씩 보낸다(선언의 `credential.login: "xai-device"`).

회사의 답은 정한 낱말로 바꾼다. 회사의 오류 글에는 요청에 넣은 값이 되돌아올 수 있어 답과 로그에 옮기지 않는다.
주소와 client id 는 Hermes 의 상수를 쓰고, 갱신은 파일에 쓰지 않는 Hermes 함수로 한다. 이 파일은 상태를 갖지 않는다.
"""

from __future__ import annotations

import http.client
import json
import time
import urllib.error
import urllib.parse
import urllib.request

from .common import _failure_kind, logger

TIMEOUT_SECONDS = 20
# 확인 요청이 첫 글자를 기다리는 시간이다. 추론 모델은 답을 시작하기까지 오래 걸린다.
VERIFY_SECONDS = 60
# 회사가 더 길게 줘도 기다리는 로그인은 15분에 끝낸다.
LOGIN_SECONDS_MAX = 15 * 60
INTERVAL_SECONDS = 5
# 연결 실패, 시간 초과, 답이 중간에 끊긴 것이다.
NOT_REACHED = (OSError, http.client.HTTPException)
# 한도 소진과 구독 없음은 상태 코드 없이 스트림 안의 글로도 온다.
SUBSCRIPTION_REFUSED = ("out of available resources", "active grok subscription", "personal-team-blocked")
BAD_CREDENTIALS = "bad-credentials"
POLL_OUTCOMES = {"authorization_pending": "PENDING", "slow_down": "SLOW_DOWN", "access_denied": "DENIED",
                 "authorization_denied": "DENIED", "expired_token": "EXPIRED"}


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    """토큰을 실은 요청이 다른 주소로 따라가지 않게 한다. 돌려보내는 답은 오류로 남는다."""

    def redirect_request(self, *args):
        return None


_OPENER = urllib.request.build_opener(_NoRedirect)


def _post(url: str, form: dict) -> tuple:
    """`(상태 코드, JSON 본문)` 이다. 닿지 않았으면 `(None, None)`, 본문이 JSON 이 아니면 `(상태 코드, None)` 이다."""
    request = urllib.request.Request(url, data=urllib.parse.urlencode(form).encode(), method="POST", headers={
        "Accept": "application/json", "Content-Type": "application/x-www-form-urlencoded"})
    try:
        with _OPENER.open(request, timeout=TIMEOUT_SECONDS) as response:
            status, raw = response.status, response.read()
    except urllib.error.HTTPError as error:
        with error:
            status, raw = error.code, error.read()
    except NOT_REACHED as error:
        logger.warning("dashboard-profile-api: xAI 로그인 요청이 닿지 않았다: %s", _failure_kind(error))
        return None, None
    try:
        body = json.loads(raw)
    except ValueError:
        body = None
    return status, body if isinstance(body, dict) else None


def _unavailable(status) -> bool:
    return status is None or status in (408, 429) or status >= 500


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


def start() -> dict:
    """코드를 받는다. `login` 은 물을 때 그대로 돌려받는 내부 값이라 화면에 보이지 않고 암호화해 둬야 한다."""
    from hermes_cli.auth_constants import AuthError, XAI_OAUTH_CLIENT_ID, XAI_OAUTH_DEVICE_CODE_URL, XAI_OAUTH_SCOPE
    from hermes_cli.auth_xai import _xai_resolve_token_endpoint

    try:
        endpoint = _xai_resolve_token_endpoint("", TIMEOUT_SECONDS)
    except AuthError as error:
        logger.warning("dashboard-profile-api: xAI 로그인 주소를 읽지 못했다: %s", error.code)
        return {"outcome": "UNAVAILABLE"}
    status, body = _post(XAI_OAUTH_DEVICE_CODE_URL, {"client_id": XAI_OAUTH_CLIENT_ID, "scope": XAI_OAUTH_SCOPE})
    if status != 200 or not _has(body, "device_code", "user_code", "verification_uri"):
        return {"outcome": "UNAVAILABLE" if status == 200 or _unavailable(status) else "FAILED"}
    address = body["verification_uri_complete"] if _has(body, "verification_uri_complete") else body["verification_uri"]
    if not address.startswith("https://"):
        return {"outcome": "FAILED"}
    return {"outcome": "STARTED", "userCode": body["user_code"], "verificationUrl": address,
            "intervalSeconds": _seconds(body.get("interval"), INTERVAL_SECONDS),
            "expiresInSeconds": min(_seconds(body.get("expires_in"), LOGIN_SECONDS_MAX), LOGIN_SECONDS_MAX),
            "login": json.dumps({"deviceCode": body["device_code"], "tokenEndpoint": endpoint})}


def poll(login: str) -> dict:
    """승인됐는지 한 번 묻는다. 모양이 틀린 내부 값은 `ValueError` 다."""
    from hermes_cli.auth_constants import AuthError, DEVICE_CODE_GRANT_TYPE, XAI_OAUTH_CLIENT_ID
    from hermes_cli.auth_xai import _xai_resolve_token_endpoint

    value = json.loads(login)
    if not _has(value, "deviceCode", "tokenEndpoint"):
        raise ValueError
    try:
        # 저장해 둔 주소가 회사의 것인지 다시 본다.
        endpoint = _xai_resolve_token_endpoint(value["tokenEndpoint"], TIMEOUT_SECONDS)
    except AuthError:
        raise ValueError from None
    status, body = _post(endpoint, {"grant_type": DEVICE_CODE_GRANT_TYPE, "client_id": XAI_OAUTH_CLIENT_ID,
                                    "device_code": value["deviceCode"]})
    if status == 200:
        return _tokens("APPROVED", body) if _has(body, "access_token", "refresh_token") else {"outcome": "FAILED"}
    known = POLL_OUTCOMES.get(str((body or {}).get("error")))
    return {"outcome": known or ("UNAVAILABLE" if _unavailable(status) else "FAILED")}


def refresh(refresh_token: str) -> dict:
    """한 번 갱신한다. 회사는 갱신할 때마다 갱신 토큰을 바꾸므로 부르는 쪽이 답을 저장할 때까지 다시 부르지 않는다."""
    from hermes_cli.auth_constants import AuthError
    from hermes_cli.auth_xai import refresh_xai_oauth_pure

    try:
        return _tokens("REFRESHED", refresh_xai_oauth_pure("", refresh_token, timeout_seconds=TIMEOUT_SECONDS))
    except AuthError as error:
        if error.code == "xai_oauth_tier_denied":
            return {"outcome": "UNSUPPORTED"}
        logger.warning("dashboard-profile-api: xAI 토큰을 갱신하지 못했다: %s", error.code)
        return {"outcome": "RELOGIN" if error.relogin_required else "UNAVAILABLE"}
    except Exception as error:
        # 연결 실패는 Hermes 가 쓰는 HTTP 클라이언트의 예외로 온다. 글은 남기지 않는다.
        logger.warning("dashboard-profile-api: xAI 토큰 갱신 요청이 실패했다: %s", _failure_kind(error))
        return {"outcome": "UNAVAILABLE"}


def _refusal(status, text: str) -> str:
    text = text.lower()
    if BAD_CREDENTIALS in text or status == 401:
        return "AUTH"
    if status in (402, 403) or any(part in text for part in SUBSCRIPTION_REFUSED):
        return "UNSUPPORTED"
    if status == 429:
        return "QUOTA"
    return "MODEL_REJECTED" if status in (400, 404) else "UNAVAILABLE"


def _answered(response) -> str:
    """스트림에서 첫 글자나 끝을 볼 때까지 읽는다. 상태 코드가 200 이어도 안에 오류가 올 수 있다."""
    until = time.monotonic() + VERIFY_SECONDS
    for line in response:
        if time.monotonic() > until:
            break
        if not line.startswith(b"data:"):
            continue
        try:
            event = json.loads(line[5:])
        except ValueError:
            continue
        kind = event.get("type") if isinstance(event, dict) else None
        if kind in ("response.output_text.delta", "response.completed", "response.incomplete"):
            return "SUCCESS"
        if kind in ("error", "response.failed"):
            return _refusal(None, json.dumps(event))
    return "UNAVAILABLE"


def verify(access_token: str, model: str) -> dict:
    """짧은 모델 요청을 한 번 보내 이 구독으로 답이 오는지 본다."""
    from hermes_cli.auth_constants import DEFAULT_XAI_OAUTH_BASE_URL
    from hermes_cli.auth_xai import xai_grok_proxy_headers_for

    body = {"model": model, "instructions": "Reply with OK.", "store": False, "stream": True,
            "input": [{"role": "user", "content": "OK"}]}
    request = urllib.request.Request(DEFAULT_XAI_OAUTH_BASE_URL + "/responses", data=json.dumps(body).encode(), method="POST",
                                     headers={"Accept": "text/event-stream", "Content-Type": "application/json",
                                              "Authorization": "Bearer " + access_token,
                                              **xai_grok_proxy_headers_for(DEFAULT_XAI_OAUTH_BASE_URL)})
    try:
        with _OPENER.open(request, timeout=VERIFY_SECONDS) as response:
            return {"outcome": _answered(response)}
    except urllib.error.HTTPError as error:
        with error:
            return {"outcome": _refusal(error.code, error.read().decode("utf-8", "replace"))}
    except NOT_REACHED as error:
        logger.warning("dashboard-profile-api: 구독 확인 요청이 닿지 않았다: %s", _failure_kind(error))
        return {"outcome": "UNAVAILABLE"}
