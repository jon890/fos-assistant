from __future__ import annotations


from .common import (
    BASE_ENV_KEYS,
    _failure_kind,
    _json_object,
    _missing_profile,
    _profile_rejection,
    _rejected,
    logger,
)


async def _check_env_update(request):
    """`.env` 쓰기를 허용한 key 와 Control Plane 이 쓰는 profile 로 제한한다.

    플러그인 칸 env 와 운영자 env 는 받지 않는다. 칸 값은 Control Plane 이 갖고, 로컬 플러그인은 실행기가 값 받기로, 원격 플러그인은 중계나 바인딩 설치가 넘긴다.
    이 경로로 쓴 사본은 지울 곳이 없어 평문으로 남는다(hermes/plugins/dashboard-profile-api/README.md 의 「`PUT /api/env`」).
    """
    body = await _json_object(request)
    if body is None or set(body) != {"profile", "key", "value"}:
        return _rejected("profile, key, value 만 필요하다")
    rejected = _profile_rejection(body["profile"], request)
    if rejected is not None:
        return rejected
    if not isinstance(body["key"], str) or body["key"] not in BASE_ENV_KEYS:
        return _rejected("쓸 수 없는 key 다")
    value = body["value"]
    if not isinstance(value, str) or any(ch in value for ch in "\r\n\0"):
        return _rejected("value 는 한 줄 문자열이다")
    try:
        return _missing_profile(body["profile"])
    except Exception as error:
        logger.error("dashboard-profile-api: profile 을 확인하지 못했다: %s", _failure_kind(error))
        return _rejected("profile 을 확인하지 못했다", 500)
