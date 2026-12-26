"""로컬(stdio) 플러그인 서버를 실행기로 띄우는 서버 정의를 만들고 알아본다.

정의의 모양과 까닭은 docs/features/platform/user-secret-store/design.md 의 「실행기 정의」 가 갖는다. 칸 값은 정의와 profile `.env` 에 두지 않고,
실행기(`connector_launcher.py`)가 도구 호출의 값 표식으로 Control Plane 에서 받아 자식 env 에만 넣는다.
옛 보관 파일 정의(`FOS_ASSISTANT_CONNECTOR_VAULT_*` env 를 둔 실행기 정의)는 만들지 않고 지금 정의로 보지 않는다. 실행기도 띄우지 않는다.
경로 값은 모두 설치할 때 대시보드 프로세스에서 읽는다. 코드에 경로 상수나 기본값을 두지 않는다.
"""

from __future__ import annotations

import os
import pathlib
import re
import secrets
import sys

from ...connector_schema import VAULT_ID_RE


# 실행기 스크립트다. 이 plugin 디렉터리 안에 있다.
LAUNCHER_SCRIPT = pathlib.Path(__file__).resolve().parents[2] / "connector_launcher.py"
# python 을 격리 모드로 연다. `PYTHON` env, 사용자 site, 스크립트 디렉터리를 import 경로에 넣지 않는다.
LAUNCHER_PYTHON_FLAG = "-I"
LAUNCHER_ARGS_SEPARATOR = "--"
# 중계 정의의 값 받기 주소 env 다. 이 env 가 있는 정의는 실행기가 표식으로 값을 받는다
# (docs/features/platform/user-secret-store/design.md 의 「실행기 정의」). 실행기는 `FOS_ASSISTANT_CONNECTOR_` 앞머리를 자식 env 에서 뺀다.
# 옛 보관 파일 정의의 실행기 칸(`FOS_ASSISTANT_CONNECTOR_VAULT_*`)도 이 앞머리라 펼칠 때 함께 빠진다.
RELAY_VALUES_URL_ENV = "FOS_ASSISTANT_CONNECTOR_VALUES_URL"
RELAY_ENV_PREFIX = "FOS_ASSISTANT_CONNECTOR_"
# 붙일 때마다 새로 만드는 표시의 env 다. 뗀 직후 다시 붙여도 정의가 달라져 gateway 가 쉬게 둔 옛 연결을 버리고 새로 연결한다
# (docs/features/connectors/connector/flow.md 의 「바인딩의 반영 맞추기」). 실행기는 앞머리로 이 env 도 자식 env 에서 뺀다.
ATTACH_MARK_ENV = "FOS_ASSISTANT_CONNECTOR_ATTACH_MARK"
ATTACH_MARK_RE = re.compile(r"[0-9a-f]{16}")
VALUES_URL_MAX = 2048
# 단추 연결의 토큰 통로 주소를 받을 env 를 가리키는 머리 인자다. 칸 인자(`<key>=<env>`)와 따로 읽는다
# (docs/features/connectors/connector-oauth/design.md 의 「실행기와 직접 실행」).
LAUNCHER_OAUTH_ARG = "@oauth="


def _values_url_ok(value) -> bool:
    """값 받기 주소의 모양이다. http(s) 이고 공백과 제어 글자가 없다. 실행기의 같은 이름 함수와 같은 규칙이다."""
    return (isinstance(value, str) and value.startswith(("https://", "http://")) and len(value) <= VALUES_URL_MAX
            and not any(ord(ch) < 0x21 or ord(ch) == 0x7f for ch in value))


def _launcher_paths() -> dict:
    """지금 대시보드 프로세스의 실행기 경로 값이다. 정의를 만들 때와 비교할 때 함께 쓴다. python 경로를 모르면 `ValueError` 다."""
    if not sys.executable or not os.path.isabs(sys.executable):
        raise ValueError("실행기를 열 python 경로를 모른다")
    return {"command": sys.executable, "script": str(LAUNCHER_SCRIPT)}


def _new_attach_mark() -> str:
    """새로 붙이는 바인딩의 표시다. 뜻이 없는 무작위 값이다."""
    return secrets.token_hex(8)


def _attach_mark(owned: dict | None, left, plugin: str) -> str | None:
    """이번 설치의 정의에 넣을 붙이기 표시다. 새로 붙일 때만 새 값을 만든다.

    이미 붙은 바인딩은 소유 기록의 표시를 그대로 쓴다. 표시가 없던 옛 바인딩은 없는 채로 두어 다시 설치가 정의를 바꾸지 않는다.
    소유 기록을 쓰기 전에 멈춘 붙이기면 설정에 남은 정의(`left`)의 표시를 쓴다. 새 값을 만들면 운영자가 바꾼 서버로 보여 이어 갈 수 없다.
    """
    if owned is not None:
        return _recorded_attach_mark(owned["server"])
    parts = _launcher_parts(left)
    if parts is not None and parts["connector"] == plugin:
        return _recorded_attach_mark(left)
    return _new_attach_mark()


def _recorded_attach_mark(server) -> str | None:
    """정의에 든 붙이기 표시다. 실행기 정의가 아니거나 표시가 없으면 None 이다."""
    return server["env"].get(ATTACH_MARK_ENV) if _is_launcher(server) else None


def _relay_server(manifest: dict, server: dict, vault: str, values_url: str, mark: str | None = None) -> dict:
    """주인 값까지 채운 옛 모양의 정의(`server`)를 중계 정의로 바꾼다. 칸 env 와 통로 env 는 빈 값이고 값 받기 주소를 둔다.

    값을 바꿔도 정의가 그대로다(설계 DECISION13). `mark` 는 붙이기 표시(`_attach_mark`)이고 없으면 넣지 않는다.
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
    if mark is not None:
        env[ATTACH_MARK_ENV] = mark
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
    env = {name: value for name, value in server["env"].items() if not name.startswith(RELAY_ENV_PREFIX)}
    env.update({name: "${%s}" % name for name in parts["fields"].values()})
    inner = {"command": parts["command"], "args": parts["args"], "env": env, "enabled": server.get("enabled")}
    if "tools" in server:
        inner["tools"] = server["tools"]
    return inner


def _launcher_current(manifest: dict, server: dict) -> bool:
    """실행기 정의가 지금 대시보드의 경로와 manifest 의 칸 대응에 맞는 중계 정의인가.

    경로가 바뀐 정의는 재시작 뒤 서버가 뜨지 않으므로 맞지 않음으로 드러낸다. 옛 보관 파일 정의는 실행기가 띄우지 않아 늘 거짓이다.
    """
    parts = _launcher_parts(server)
    if parts is None or not parts["relay"]:
        return False
    paths = _launcher_paths()
    env = server["env"]
    oauth = manifest.get("oauth")
    # 중계 정의는 칸 env 와 통로 env 가 빈 값이고, 실행기 앞머리의 env 는 값 받기 주소와 붙이기 표시뿐이다. 옛 바인딩은 표시가 없다.
    blanks = [*parts["fields"].values(), *([parts["oauth_env"]] if parts["oauth_env"] else [])]
    return (server.get("command") == paths["command"] and parts["script"] == paths["script"]
            and parts["oauth_env"] == (oauth["token_env"] if oauth else None)
            and all(env.get(name) == "" for name in blanks)
            and not any(name.startswith(RELAY_ENV_PREFIX) and name not in (RELAY_VALUES_URL_ENV, ATTACH_MARK_ENV) for name in env)
            and (ATTACH_MARK_ENV not in env or isinstance(env[ATTACH_MARK_ENV], str)
                 and ATTACH_MARK_RE.fullmatch(env[ATTACH_MARK_ENV]) is not None)
            and bool(VAULT_ID_RE.match(parts["vault"])) and parts["connector"] == manifest["id"]
            and list(parts["fields"].items()) == [(field["key"], field["env"]) for field in manifest["fields"]]
            and _values_url_ok(env.get(RELAY_VALUES_URL_ENV)))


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


def _binding_env(manifest: dict, body: dict) -> dict:
    """바인딩의 칸 env 값이다. `{env 이름: 값}` 이고 비운 칸은 빈 문자열이다.

    Control Plane 이 요청 본문(`body`)에 넣은 `values` 만 쓴다(`_request_field_env`). Hermes 쪽에서 값을 읽지 않는다.
    본문에 `values` 가 없으면 정의의 종류와 관계없이 `ValueError` 다. 메시지에 값과 경로가 없다.
    """
    requested = _request_field_env(manifest, body)
    if requested is None:
        raise ValueError("바인딩의 값은 요청 본문으로만 받는다")
    return requested
