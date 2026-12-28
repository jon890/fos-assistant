"""플러그인 OAuth 연결의 제공자 표와 `assistant.json` 의 `oauth` 선언 검사다.

제공자 주소와 오류 낱말은 플러그인 선언이 아니라 이 표가 갖는다(connectors/docs/adr/ADR-20261120-connector-oauth.md).
테스트가 주소를 가짜 서버로 바꿀 수 있게 표를 모듈 변수로 둔다. 표준 라이브러리만 쓴다.
"""

from __future__ import annotations

from .common import BASE_ENV_KEYS
from .connector_schema import ENV_NAME_RE

# 실행기가 자기 일에 쓰는 env 앞머리다. 플러그인 env 이름으로 받지 않는다(connector_launcher.py 의 LAUNCHER_ENV_PREFIX).
_LAUNCHER_PREFIX = "FOS_ASSISTANT_CONNECTOR_VAULT_"

_GOOGLE = {
    # 같은 이름을 적은 플러그인이 앱 하나를 함께 쓴다.
    "app_scope": "shared",
    "accepts_scopes": True,
    "install_url": None,
    "installations_url": None,
    "authorize_url": "https://accounts.google.com/o/oauth2/v2/auth",
    "token_url": "https://oauth2.googleapis.com/token",
    "revoke_url": "https://oauth2.googleapis.com/revoke",
    "refresh_rotates": False,
    "grant_errors": frozenset({"invalid_grant"}),
    "app_errors": frozenset({"invalid_client", "unauthorized_client", "redirect_uri_mismatch"}),
    # 직접 입력한 연결이 같은 앱을 쓰는지 볼 칸 key 다. 앱의 허락 전체를 거두기 전에 비교한다.
    "client_id_field": "client_id",
    "settings_url": "https://myaccount.google.com/permissions",
    "install_settings_url": None,
}

PROVIDERS: dict[str, dict] = {
    "github": {
        # 앱을 플러그인마다 하나씩 등록한다(스펙 DECISION9). 권한은 앱 등록이 정해 scope 를 받지 않는다.
        "app_scope": "plugin",
        "accepts_scopes": False,
        "install_url": "https://github.com/apps/{slug}/installations/new",
        # 교환한 사용자 토큰으로 이 App 의 설치가 있는지 본다. 사용자 토큰은 자기 App 의 설치만 본다.
        "installations_url": "https://api.github.com/user/installations",
        "authorize_url": "https://github.com/login/oauth/authorize",
        # 오류도 HTTP 200 본문의 `error` 로 오고, `Accept: application/json` 이 없으면 폼 글로 답한다.
        "token_url": "https://github.com/login/oauth/access_token",
        "revoke_token_url": "https://api.github.com/applications/{client_id}/token",
        "revoke_grant_url": "https://api.github.com/applications/{client_id}/grant",
        "refresh_rotates": True,
        "grant_errors": frozenset({"bad_refresh_token", "bad_verification_code"}),
        "app_errors": frozenset({"incorrect_client_credentials", "redirect_uri_mismatch"}),
        # 사용자가 토큰만 직접 입력해 앱을 알 수 있는 칸이 없다.
        "client_id_field": None,
        "settings_url": "https://github.com/settings/apps/authorizations",
        "install_settings_url": "https://github.com/settings/installations",
    },
    # Gmail 과 캘린더가 쓰는 앱이다.
    "google": _GOOGLE,
    # 구글의 공식 MCP 서버에 붙는 플러그인이 쓰는 앱이다. 주소는 같고 관리자가 등록하는 앱과 그 저장만 따로다.
    "google-agent": _GOOGLE,
}


# 원격 플러그인의 통로 주소를 요청의 env 사전에 넣어 두는 key 다. env 이름 규칙에 맞지 않는 소문자라 칸 env 와 겹치지 않는다.
# 원격 플러그인은 자식 프로세스가 없어 이 key 가 프로세스 env 로 나가지 않는다.
REMOTE_TOKEN_URL_KEY = "oauth_token_url"


def _normalize_oauth(declared_oauth, fields: list[dict], taken_env: set, remote: bool, headers=()) -> dict:
    """`oauth` 선언을 검사해 `{provider, scopes, fields, token_env}` 로 맞춘다. 틀리면 까닭을 담은 ValueError 다.

    `taken_env` 는 칸 env, 운영자 env, 주인 env 의 합이다. 규칙은 docs/features/connectors/connector-oauth/design.md 의 「선언」 이 갖는다.
    원격 플러그인은 `provider` 와 `scopes` 만 받고, 토큰은 언제나 `Authorization: Bearer` 헤더로 간다. `headers` 는 그 서버가 선언한
    헤더 이름이다. 결과의 `fields` 는 빈 목록이고 `token_env` 는 None 이다.
    """
    allowed = {"provider", "scopes"} if remote else {"provider", "scopes", "fields", "token_env"}
    if not isinstance(declared_oauth, dict) or set(declared_oauth) - allowed:
        raise ValueError("%s oauth 는 %s 만 받는 객체다" % ("원격 MCP 플러그인의" if remote else "로컬 플러그인의",
                                                     ", ".join(sorted(allowed))))
    if remote and any(name.lower() == "authorization" for name in headers):
        raise ValueError("Authorization 헤더를 칸 값으로 채우는 원격 MCP 플러그인은 oauth 를 선언하지 못한다")
    provider = PROVIDERS.get(declared_oauth.get("provider")) if isinstance(declared_oauth.get("provider"), str) else None
    if provider is None:
        raise ValueError("oauth.provider 가 제공자 표에 없다")
    scopes = declared_oauth.get("scopes")
    if provider["accepts_scopes"]:
        if (not isinstance(scopes, list) or not scopes
                or any(not isinstance(scope, str) or not scope or " " in scope for scope in scopes)
                or len(set(scopes)) != len(scopes)):
            raise ValueError("oauth.scopes 는 비지 않은 scope 목록이다")
    elif scopes is not None:
        raise ValueError("이 제공자는 oauth.scopes 를 받지 않는다")
    if remote:
        # 자식 프로세스가 없어 통로 주소를 받을 env 가 없고, 단추가 대신 채울 칸도 없다.
        return {"provider": declared_oauth["provider"], "scopes": list(scopes) if scopes else [], "fields": [],
                "token_env": None}
    # 비밀 아닌 칸도 받는다. 공유 Google 앱의 client ID 처럼 단추가 대신하는 칸이 비밀이 아닐 수 있다.
    declared_keys = {field["key"] for field in fields}
    keys = declared_oauth.get("fields")
    if (not isinstance(keys, list) or not keys or any(not isinstance(key, str) for key in keys)
            or len(set(keys)) != len(keys) or set(keys) - declared_keys):
        raise ValueError("oauth.fields 는 선언한 칸 key 의 비지 않은 목록이다")
    token_env = declared_oauth.get("token_env")
    if (not isinstance(token_env, str) or not ENV_NAME_RE.match(token_env) or token_env in taken_env
            or token_env in BASE_ENV_KEYS or token_env.startswith(_LAUNCHER_PREFIX)):
        raise ValueError("oauth.token_env 는 다른 env 와 겹치지 않는 env 이름이다")
    return {"provider": declared_oauth["provider"], "scopes": list(scopes) if scopes else [],
            "fields": list(keys), "token_env": token_env}


def _catalog_oauth(oauth: dict, fields: list[dict]) -> dict:
    """카탈로그 응답에 내는 `oauth` 다. 제공자의 앱 단위와 설정 화면 주소를 더한다.

    플러그인이 제공자의 client ID 칸을 선언했으면 그 칸 key 를 `client_id_field` 로 낸다. Control Plane 이 해제할 때 직접 입력한
    연결이 같은 앱을 쓰는지 이 칸으로 본다.
    """
    provider = PROVIDERS[oauth["provider"]]
    client_id_field = provider["client_id_field"]
    return {**oauth, "app_scope": provider["app_scope"], "settings_url": provider["settings_url"],
            "install_settings_url": provider["install_settings_url"],
            **({"client_id_field": client_id_field} if any(field["key"] == client_id_field for field in fields) else {})}
