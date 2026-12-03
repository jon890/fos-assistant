"""로컬(stdio) 플러그인 서버를 실행기로 띄우는 서버 정의를 만들고 알아본다.

정의의 모양과 까닭은 `hermes/plugins/dashboard-profile-api/README.md` 의 「실행기 정의(DECISION12)」 가 갖는다. 칸 값은 정의와 profile `.env` 에 두지 않고,
실행기(`connector_launcher.py`)가 띄울 때 보관 파일에서 풀어 자식 env 에만 넣는다.
경로 값은 모두 설치할 때 대시보드 프로세스에서 읽는다. 코드에 경로 상수나 기본값을 두지 않는다.
"""

from __future__ import annotations

import hashlib
import os
import pathlib
import re
import sys

from .common import _env_value

from .connector_vault_format import VAULT_ID_RE

from .connector_vault_key import VAULT_KEY_FILE_ENV


# 실행기 스크립트다. 이 plugin 디렉터리 안에 있다.
LAUNCHER_SCRIPT = pathlib.Path(__file__).resolve().parent / "connector_launcher.py"
# python 을 격리 모드로 연다. `PYTHON` env, 사용자 site, 스크립트 디렉터리를 import 경로에 넣지 않는다.
LAUNCHER_PYTHON_FLAG = "-I"
LAUNCHER_ARGS_SEPARATOR = "--"
# 정의의 env 에 두는 실행기 칸이다. 실행기는 자식에게 넘기기 전에 이 앞머리의 이름을 모두 지운다.
LAUNCHER_ENV_PREFIX = "FOS_ASSISTANT_CONNECTOR_VAULT_"
LAUNCHER_VAULT_DIR_ENV = LAUNCHER_ENV_PREFIX + "DIR"
# 보관 파일의 리비전이다. 토큰을 바꾸면 정의가 달라져 다시 설치가 재시작 대기를 답한다(REQ8).
LAUNCHER_REVISION_ENV = LAUNCHER_ENV_PREFIX + "REVISION"
LAUNCHER_ENV = frozenset({LAUNCHER_VAULT_DIR_ENV, VAULT_KEY_FILE_ENV, LAUNCHER_REVISION_ENV})
REVISION_RE = re.compile(r"^[0-9a-f]{64}\Z")
# 중계 정의의 값 받기 주소 env 다. 이 env 가 있는 정의는 실행기가 보관 파일 대신 표식으로 값을 받는다
# (docs/features/platform/user-secret-store/design.md 의 「실행기 정의」). 실행기는 `FOS_ASSISTANT_CONNECTOR_` 앞머리를 자식 env 에서 뺀다.
RELAY_VALUES_URL_ENV = "FOS_ASSISTANT_CONNECTOR_VALUES_URL"
RELAY_ENV_PREFIX = "FOS_ASSISTANT_CONNECTOR_"
VALUES_URL_MAX = 2048
# 단추 연결의 토큰 통로 주소를 받을 env 를 가리키는 머리 인자다. 칸 인자(`<key>=<env>`)와 따로 읽는다
# (docs/features/connectors/connector-oauth/design.md 의 「실행기와 직접 실행」).
LAUNCHER_OAUTH_ARG = "@oauth="


def _values_url_ok(value) -> bool:
    """값 받기 주소의 모양이다. http(s) 이고 공백과 제어 글자가 없다. 실행기의 같은 이름 함수와 같은 규칙이다."""
    return (isinstance(value, str) and value.startswith(("https://", "http://")) and len(value) <= VALUES_URL_MAX
            and not any(ord(ch) < 0x21 or ord(ch) == 0x7f for ch in value))


def _launcher_paths() -> dict:
    """지금 대시보드 프로세스의 실행기 경로 값이다. 정의를 만들 때와 견줄 때 함께 쓴다. python 경로를 모르면 `ValueError` 다."""
    from .connector_vault import _vault_dir

    if not sys.executable or not os.path.isabs(sys.executable):
        raise ValueError("실행기를 열 python 경로를 모른다")
    return {"command": sys.executable, "script": str(LAUNCHER_SCRIPT),
            LAUNCHER_VAULT_DIR_ENV: str(_vault_dir()),
            VAULT_KEY_FILE_ENV: os.environ.get(VAULT_KEY_FILE_ENV, "").strip()}


def _vault_revision(vault: str) -> str:
    """보관 파일의 리비전이다. 파일의 inode, 수정 시각(ns), 크기의 SHA-256 이다.

    파일 내용을 해시하지 않는다. v1 평문 파일에서도 값을 추측할 단서가 정의와 백업에 남지 않게 한다.
    같은 값으로 다시 쓰면 `_write_vault` 가 파일을 바꾸지 않으므로 리비전도 그대로다.
    """
    from .connector_vault import _vault_path

    stat = _vault_path(vault).stat()
    return hashlib.sha256(("%d:%d:%d" % (stat.st_ino, stat.st_mtime_ns, stat.st_size)).encode("ascii")).hexdigest()


def _without_revision(server):
    """리비전을 뺀 정의다. 리비전만 다른 두 정의를 같은 설치로 볼 때 쓴다. 실행기 정의가 아니면 그대로다."""
    if not _is_launcher(server):
        return server
    return {**server, "env": {name: value for name, value in server["env"].items() if name != LAUNCHER_REVISION_ENV}}


def _launcher_server(manifest: dict, server: dict, vault: str, revision: str) -> dict:
    """주인 값까지 채운 옛 모양의 정의(`server`)를 실행기 정의로 바꾼다. 칸 env 는 정의에서 뺀다."""
    if not VAULT_ID_RE.match(vault) or not REVISION_RE.match(revision):
        raise ValueError("실행기 정의의 보관 파일 이름이나 리비전이 올바르지 않다")
    paths = _launcher_paths()
    field_env = {field["env"] for field in manifest["fields"]}
    env = {name: value for name, value in server["env"].items() if name not in field_env}
    env.update({LAUNCHER_VAULT_DIR_ENV: paths[LAUNCHER_VAULT_DIR_ENV], VAULT_KEY_FILE_ENV: paths[VAULT_KEY_FILE_ENV],
                LAUNCHER_REVISION_ENV: revision})
    # 통로 주소는 실행기가 OAuth 파일에서 넣는다. 정의에는 빈 값을 둔다. `${이름}` 을 두면 profile `.env` 에 값이 없을 때
    # 그 글자가 그대로 프로세스에 간다. 선언이 틀려 `oauth` 가 None 인 플러그인도 서버 env 의 그 이름은 비운다.
    if manifest.get("oauth_env") is not None:
        env[manifest["oauth_env"]] = ""
    oauth = manifest.get("oauth")
    args = [LAUNCHER_PYTHON_FLAG, paths["script"], vault, manifest["id"],
            *("%s=%s" % (field["key"], field["env"]) for field in manifest["fields"]),
            *([LAUNCHER_OAUTH_ARG + oauth["token_env"]] if oauth else []),
            LAUNCHER_ARGS_SEPARATOR, server["command"], *server["args"]]
    launched = {"command": paths["command"], "args": args, "env": env, "enabled": True}
    if "tools" in server:
        launched["tools"] = {"exclude": list(server["tools"]["exclude"])}
    return launched


def _relay_server(manifest: dict, server: dict, vault: str, values_url: str) -> dict:
    """주인 값까지 채운 옛 모양의 정의(`server`)를 중계 정의로 바꾼다. 칸 env 와 통로 env 는 빈 값이고 값 받기 주소를 둔다.

    보관 파일 디렉터리, key 파일, 리비전은 두지 않는다. 값을 바꿔도 정의가 그대로다(설계 DECISION13).
    """
    if not VAULT_ID_RE.match(vault) or not _values_url_ok(values_url):
        raise ValueError("중계 정의의 연결 id 나 값 받기 주소가 올바르지 않다")
    if any(field["env"].startswith(RELAY_ENV_PREFIX) for field in manifest["fields"]):
        raise ValueError("칸 env 이름이 실행기 앞머리와 겹친다")
    paths = _launcher_paths()
    env = {name: value for name, value in server["env"].items()}
    env.update({field["env"]: "" for field in manifest["fields"]})
    if manifest.get("oauth_env") is not None:
        env[manifest["oauth_env"]] = ""
    env[RELAY_VALUES_URL_ENV] = values_url
    oauth = manifest.get("oauth")
    args = [LAUNCHER_PYTHON_FLAG, paths["script"], vault, manifest["id"],
            *("%s=%s" % (field["key"], field["env"]) for field in manifest["fields"]),
            *([LAUNCHER_OAUTH_ARG + oauth["token_env"]] if oauth else []),
            LAUNCHER_ARGS_SEPARATOR, server["command"], *server["args"]]
    relayed = {"command": paths["command"], "args": args, "env": env, "enabled": True}
    if "tools" in server:
        relayed["tools"] = {"exclude": list(server["tools"]["exclude"])}
    return relayed


def _is_relay(server) -> bool:
    """중계 정의인가. 실행기 정의이고 정의 env 에 값 받기 주소가 있다."""
    parts = _launcher_parts(server)
    return parts is not None and parts["relay"]


def _relay_values_url(server) -> str | None:
    """중계 정의의 값 받기 주소다. 중계 정의가 아니면 None 이다."""
    return server["env"].get(RELAY_VALUES_URL_ENV) if _is_relay(server) else None


def _launcher_parts(server) -> dict | None:
    """실행기 정의의 인자를 나눈다. 실행기 정의가 아니거나 모양이 틀리면 None 이다."""
    args = server.get("args") if isinstance(server, dict) else None
    if (not isinstance(args, list) or any(not isinstance(arg, str) for arg in args)
            or len(args) < 2 or args[0] != LAUNCHER_PYTHON_FLAG
            or pathlib.PurePath(args[1]).name != LAUNCHER_SCRIPT.name):
        return None
    if LAUNCHER_ARGS_SEPARATOR not in args:
        return None
    cut = args.index(LAUNCHER_ARGS_SEPARATOR)
    head, real = args[2:cut], args[cut + 1:]
    if len(head) < 2 or not real or not isinstance(server.get("env"), dict):
        return None
    fields = {}
    oauth_env = None
    for pair in head[2:]:
        if pair.startswith("@"):
            if not pair.startswith(LAUNCHER_OAUTH_ARG) or oauth_env is not None:
                return None
            oauth_env = pair[len(LAUNCHER_OAUTH_ARG):]
            continue
        key, separator, env_name = pair.partition("=")
        if not separator or key in fields:
            return None
        fields[key] = env_name
    return {"script": args[1], "vault": head[0], "connector": head[1], "fields": fields, "oauth_env": oauth_env,
            "command": real[0], "args": real[1:], "relay": RELAY_VALUES_URL_ENV in server["env"]}


def _is_launcher(server) -> bool:
    """실행기 정의인가. 원격 정의와 옛 정의는 거짓이다."""
    return _launcher_parts(server) is not None


def _launcher_inner(server):
    """실행기 정의를 옛 모양으로 펼친다. 칸 env 는 자기 이름의 `${이름}` 참조다. 실행기 정의가 아니면 그대로 돌려준다.

    펼친 모양을 지금 비교 규칙(`_server_matches`)과 떼기의 env 계산에 그대로 넣으려는 것이다.
    """
    parts = _launcher_parts(server)
    if parts is None:
        return server
    env = {name: value for name, value in server["env"].items()
           if name not in LAUNCHER_ENV and name != RELAY_VALUES_URL_ENV}
    env.update({name: "${%s}" % name for name in parts["fields"].values()})
    inner = {"command": parts["command"], "args": parts["args"], "env": env, "enabled": server.get("enabled")}
    if "tools" in server:
        inner["tools"] = server["tools"]
    return inner


def _launcher_current(manifest: dict, server: dict) -> bool:
    """실행기 정의의 실행기 칸이 지금 대시보드의 경로와 manifest 의 칸 대응과 맞는가.

    경로가 바뀐 정의는 재시작 뒤 서버가 뜨지 않으므로 맞지 않음으로 드러낸다. 리비전은 모양만 본다.
    """
    parts = _launcher_parts(server)
    if parts is None:
        return False
    paths = _launcher_paths()
    env = server["env"]
    revision = env.get(LAUNCHER_REVISION_ENV)
    oauth = manifest.get("oauth")
    if parts["relay"]:
        # 중계 정의는 칸 env 와 통로 env 가 빈 값이고 보관 파일 env 셋이 없다.
        blanks = [*parts["fields"].values(), *([parts["oauth_env"]] if parts["oauth_env"] else [])]
        return (server.get("command") == paths["command"] and parts["script"] == paths["script"]
                and parts["oauth_env"] == (oauth["token_env"] if oauth else None)
                and all(env.get(name) == "" for name in blanks) and not set(env) & LAUNCHER_ENV
                and bool(VAULT_ID_RE.match(parts["vault"])) and parts["connector"] == manifest["id"]
                and list(parts["fields"].items()) == [(field["key"], field["env"]) for field in manifest["fields"]]
                and _values_url_ok(env.get(RELAY_VALUES_URL_ENV)))
    # 칸 env 는 실행기가 보관 파일에서 넣는다. 정의 env 에 같은 이름이 있으면 이 설치가 쓴 정의가 아니다.
    return (server.get("command") == paths["command"] and parts["script"] == paths["script"]
            and parts["oauth_env"] == (oauth["token_env"] if oauth else None)
            and not set(parts["fields"].values()) & set(env)
            and bool(VAULT_ID_RE.match(parts["vault"])) and parts["connector"] == manifest["id"]
            and list(parts["fields"].items()) == [(field["key"], field["env"]) for field in manifest["fields"]]
            and env.get(LAUNCHER_VAULT_DIR_ENV) == paths[LAUNCHER_VAULT_DIR_ENV]
            and env.get(VAULT_KEY_FILE_ENV) == paths[VAULT_KEY_FILE_ENV]
            and isinstance(revision, str) and bool(REVISION_RE.match(revision)))


REQUEST_VALUE_KEYS = frozenset({"values", "oauth_token_url"})
TOKEN_URL_MAX = 4096


def _token_url_ok(value) -> bool:
    """본문의 통로 주소다. 빈 글이거나 http(s) 이고 공백과 제어 글자가 없다."""
    return isinstance(value, str) and (value == "" or (
        value.startswith(("https://", "http://")) and len(value) <= TOKEN_URL_MAX
        and not any(ord(ch) < 0x21 or ord(ch) == 0x7f for ch in value)))


def _request_field_env(manifest: dict, body: dict) -> dict | None:
    """Control Plane 이 요청 본문에 넣은 그 연결의 칸 env 값이다. 본문에 `values` 가 없으면 None 이다.

    `values` 는 칸 key 의 문자열 사전이다. 지금 manifest 에 없는 key 는 버리고(칸을 뺀 플러그인의 옛 연결), 없는 칸은 빈 값이다.
    `oauth_token_url` 은 `values` 와 함께, `oauth` 를 선언한 플러그인에만 받는다. 모양이 틀리면 `ValueError` 다. 메시지에 값이 없다
    (docs/features/platform/user-secret-store/design.md 의 「Control Plane 이 부르는 경로」).
    """
    if "values" not in body:
        if "oauth_token_url" in body:
            raise ValueError("oauth_token_url 은 values 와 함께만 받는다")
        return None
    values = body["values"]
    if not isinstance(values, dict) or any(not isinstance(key, str) for key in values):
        raise ValueError("values 가 칸 key 의 사전이 아니다")
    env = {}
    for field in manifest["fields"]:
        value = values.get(field["key"], "")
        if not isinstance(value, str) or any(ch in value for ch in "\r\n\0"):
            raise ValueError("values 의 값이 올바르지 않다")
        env[field["env"]] = value
    if "oauth_token_url" in body:
        if manifest.get("oauth_env") is None or not _token_url_ok(body["oauth_token_url"]):
            raise ValueError("oauth_token_url 이 올바르지 않다")
        env[manifest["oauth_env"]] = body["oauth_token_url"]
    elif manifest.get("oauth_env") is not None:
        env[manifest["oauth_env"]] = ""
    return env


def _binding_env(profile_dir: pathlib.Path, manifest: dict, entry: dict, body: dict | None = None) -> dict:
    """바인딩의 칸 env 값이다. `{env 이름: 값}` 이고 비운 칸은 빈 문자열이다.

    요청 본문(`body`)에 `values` 가 있으면 그 값이다(`_request_field_env`). 새 Control Plane 이 실행 밖 호출에 넣는다.
    없으면 실행기 정의면 소유 기록의 보관 파일에서, 옛 정의와 원격 정의면 그 profile 의 `.env` 에서 읽는다.
    값의 자리가 정의의 종류를 따라가므로, 이관하지 못해 남긴 옛 바인딩도 지금처럼 돈다.
    보관 파일이 없거나 풀지 못하거나 다른 플러그인의 것이면 `ValueError` 다. 메시지에 값과 경로가 없다.
    """
    fields = manifest["fields"]
    requested = _request_field_env(manifest, body) if body is not None else None
    if requested is not None:
        return requested
    from .connector_remote import _is_remote_relay

    if _is_relay(entry.get("server")) or _is_remote_relay(entry.get("server")):
        # 중계 정의의 값은 Hermes 쪽에 없다. Control Plane 이 요청 본문에 넣어야 한다. 원격 중계 정의도 같다.
        raise ValueError("중계 정의 바인딩의 값은 요청 본문으로만 받는다")
    if _is_launcher(entry.get("server")):
        from .connector_vault import _read_vault

        try:
            stored = _read_vault(entry["vault"])
        except Exception:
            raise ValueError("바인딩의 보관 파일을 읽지 못했다") from None
        if stored is None or stored["connector"] != manifest["id"]:
            raise ValueError("바인딩의 보관 파일이 없다")
        env = {field["env"]: stored["values"].get(field["key"], "") for field in fields}
        if manifest.get("oauth") is not None:
            # 실행기와 같게 OAuth 파일의 통로 주소를 넣는다. 없거나 풀지 못하면 빈 값이다(붙여 넣기 연결).
            env[manifest["oauth"]["token_env"]] = _oauth_token_url(entry["vault"], manifest["id"])
        return env
    env_path = profile_dir / ".env"
    text = env_path.read_text(encoding="utf-8") if env_path.is_file() else ""
    return {field["env"]: _env_value(text, field["env"]) for field in fields}


def _oauth_token_url(vault: str, connector: str) -> str:
    """OAuth 파일의 토큰 통로 주소다. 파일이 없거나 풀지 못하거나 다른 플러그인의 것이면 빈 값이다."""
    from .connector_oauth_store import _read_oauth

    try:
        stored = _read_oauth(vault)
    except Exception as error:
        # 붙여 넣기 연결처럼 빈 값으로 이어 가되, 파일을 풀지 못한 까닭은 남긴다. 없는 파일은 `None` 이라 여기 오지 않는다.
        from .common import _failure_kind, logger

        logger.warning("dashboard-profile-api: %s 의 OAuth 파일을 읽지 못했다: oauth_unreadable %s", connector,
                       _failure_kind(error))
        return ""
    if stored is None or stored["connector"] != connector:
        return ""
    return stored["token_url"]
