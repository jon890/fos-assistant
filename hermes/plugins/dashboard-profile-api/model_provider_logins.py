"""단추로 연결하는 구독의 로그인 시작, 승인 확인, 토큰 갱신, 구독 확인을 한 번씩 한다.

| 요청 | 하는 일 |
| --- | --- |
| `POST /api/model-provider-logins/start` | 코드를 받는다 |
| `POST /api/model-provider-logins/poll` | 승인됐는지 한 번 묻는다 |
| `POST /api/model-provider-credentials/refresh` | 토큰을 한 번 갱신한다 |
| `POST /api/model-provider-credentials/verify` | 모델 요청을 한 번 보내 구독을 확인한다 |

상태를 두지 않는다. 되풀이해 묻기와 토큰 보관은 Control Plane 이 한다. 회사마다 다른 일은 선언의 `credential.login` 이 고른
모듈이 하고, 이 파일은 회사 이름을 모른다. 토큰은 본문과 답으로만 오가고 파일과 로그에 쓰지 않는다.
"""

from __future__ import annotations

import asyncio
import re

from .common import _failure_kind, _json_object, _rejected, logger
from .model_provider_credentials import CREDENTIAL_PATH, _valid_model_ids
from .model_providers import DECLARATION_ROOT, LOGINS, _load_declarations

LOGIN_PATH = "/api/model-provider-logins"
SECRET_MAX = 16384
# 경로마다 `provider` 말고 더 받는 본문의 칸이다.
LOGIN_ACTIONS = {
    LOGIN_PATH + "/start": ("start", ()),
    LOGIN_PATH + "/poll": ("poll", ("login",)),
    CREDENTIAL_PATH + "/refresh": ("refresh", ("refreshToken",)),
    CREDENTIAL_PATH + "/verify": ("verify", ("value", "model")),
}


def _login(provider):
    """그 선언과 로그인 모듈이다. 없는 선언이거나 단추로 연결하지 않으면 (None, None) 이다."""
    found = next((value for value in _load_declarations(DECLARATION_ROOT) if value["id"] == provider), None)
    login = LOGINS.get(found["credential"].get("login")) if found else None
    return (found, login) if login else (None, None)


def _valid(key: str, value, declaration: dict) -> bool:
    if key == "model":
        return _valid_model_ids([value])
    if not isinstance(value, str) or not value.strip() or len(value) > SECRET_MAX or not value.isprintable():
        return False
    return key != "value" or re.fullmatch(declaration["credential"]["pattern"], value) is not None


async def _model_provider_login_request(request, path: str):
    """토큰은 부르는 쪽이 이미 확인했다. profile 을 건드리지 않아 쓰기 잠금을 잡지 않는다."""
    from starlette.responses import JSONResponse

    action, fields = LOGIN_ACTIONS[path]
    body = await _json_object(request)
    if body is None or set(body) != {"provider", *fields}:
        return _rejected("%s 만 필요하다" % ", ".join(sorted({"provider", *fields})))
    declaration, login = await asyncio.to_thread(_login, body["provider"])
    if login is None:
        return _rejected("단추로 연결하는 provider 선언이 아니다", 404)
    for key in fields:
        if not _valid(key, body[key], declaration):
            return _rejected("%s 가 올바르지 않다" % key)
    try:
        answer = await asyncio.to_thread(getattr(login, action), *(body[key] for key in fields))
    except ValueError:
        return _rejected("%s 를 읽지 못했다" % ", ".join(fields))
    except Exception as error:
        logger.error("dashboard-profile-api: 구독 로그인의 %s 를 하지 못했다: %s", action, _failure_kind(error))
        return _rejected("구독 로그인을 처리하지 못했다", 500)
    logger.info("dashboard-profile-api: 구독 로그인 %s %s: %s", declaration["id"], action, answer["outcome"])
    # 토큰이 든 답이다. 중간에서 저장하지 않게 한다.
    return JSONResponse(answer, status_code=200, headers={"Cache-Control": "no-store"})
