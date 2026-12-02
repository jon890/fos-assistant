"""플러그인 MCP 서버를 띄우는 실행기다(hermes/plugins/dashboard-profile-api/README.md 의 「실행기(`connector_launcher.py`)」).

Hermes 가 바인딩의 서버 정의대로 `python -I connector_launcher.py <보관 파일 id> <플러그인 id> <칸 key>=<env>... [@oauth=<env>] -- <command> <args>...`
로 연다. 보관 파일을 풀어 칸 값을 자식 env 에만 넣고 `execve` 로 실제 서버가 된다. 칸 값은 profile `.env` 와 서버 정의에 없다.
`@oauth=<env>` 가 있으면 OAuth 파일(`<보관 파일 id>.oauth`)의 토큰 통로 주소를 그 env 에 넣는다. 파일이 없거나 풀지 못하면 빈 값이고
서버는 그대로 뜬다(docs/features/connectors/connector-oauth/design.md 의 「실행기와 직접 실행」). 풀지 못했으면 `connector-launcher: oauth_unreadable_<예외 종류>` 를 stderr 에 쓴다.

plugin 패키지의 `__init__.py` 를 실행하지 않는다. 이 디렉터리를 하위 모듈 검색 경로로 둔 빈 패키지를 만들어
`connector_vault_format.py` 와 `connector_vault_key.py` 만 읽는다. 표준 라이브러리와 `cryptography` 만 쓴다.
실패하면 값과 경로 없이 이유 단어 하나를 stderr 에 쓰고 `EXIT_CONFIG` 로 끝난다. 그 MCP 서버만 뜨지 않는다.

정의 env 에 값 받기 주소(`FOS_ASSISTANT_CONNECTOR_VALUES_URL`)가 있으면 위 동작 대신 중계 동작이다(`connector_launcher_relay.py`,
docs/features/platform/user-secret-store/design.md 의 「실행기」). 보관 파일과 key 를 읽지 않고, 값 없이 자식을 띄워 그 앞의 stdio MCP 중계로 남는다.
보관 파일 정의의 동작은 옮기기가 정의를 모두 바꾼 뒤 지운다.
"""

from __future__ import annotations

import importlib
import os
import pathlib
import re
import sys
import types

# 실행기가 받는 env 의 앞머리다. 자식에게 넘기기 전에 이 앞머리의 이름을 모두 지운다. 플러그인이 key 위치를 받지 않게 한다.
LAUNCHER_ENV_PREFIX = "FOS_ASSISTANT_CONNECTOR_VAULT_"
VAULT_DIR_ENV = LAUNCHER_ENV_PREFIX + "DIR"
# `connector_vault_key.VAULT_KEY_FILE_ENV` 와 같은 이름이다. 실행기는 그 모듈을 읽기 전에 이 이름이 필요하지 않다.
KEY_FILE_ENV = LAUNCHER_ENV_PREFIX + "KEY_FILE"
ARGS_SEPARATOR = "--"
OAUTH_ARG = "@oauth="
# sysexits 의 설정 오류 코드다.
EXIT_CONFIG = 78
# 중계 동작을 고르는 정의 env 다. 중계 동작은 이 앞머리(`RELAY_ENV_PREFIX`)의 이름을 자식 env 에서 모두 뺀다.
VALUES_URL_ENV = "FOS_ASSISTANT_CONNECTOR_VALUES_URL"
RELAY_ENV_PREFIX = "FOS_ASSISTANT_CONNECTOR_"
VALUES_URL_MAX = 2048
# 실행기가 쓰는 빈 패키지 이름이다. Hermes 가 읽는 plugin 패키지 이름과 겹치지 않는다.
PACKAGE = "_fos_connector_launcher"


class LaunchError(Exception):
    """실행기가 서버를 띄우지 않는 까닭이다. 메시지는 값과 경로가 없는 이유 단어 하나다."""


def _package():
    """이 디렉터리를 하위 모듈 검색 경로로 둔 빈 패키지를 만든다. plugin 의 `__init__.py` 를 실행하지 않는다."""
    for name in [name for name in sys.modules if name == PACKAGE or name.startswith(PACKAGE + ".")]:
        del sys.modules[name]
    package = types.ModuleType(PACKAGE)
    package.__path__ = [str(pathlib.Path(__file__).resolve().parent)]
    sys.modules[PACKAGE] = package


def _modules():
    """이 디렉터리의 두 모듈을 plugin 패키지 없이 읽는다."""
    _package()
    vault_format = importlib.import_module(PACKAGE + ".connector_vault_format")
    vault_key = importlib.import_module(PACKAGE + ".connector_vault_key")
    return vault_format, vault_key


def _parse_args(argv: list, schema) -> tuple:
    """`(보관 파일 id, 플러그인 id, {칸 key: env 이름}, [command, args...], 통로 주소 env 나 None)` 다. 틀리면 `LaunchError` 다."""
    if ARGS_SEPARATOR not in argv:
        raise LaunchError("arguments")
    cut = argv.index(ARGS_SEPARATOR)
    head, command = argv[:cut], argv[cut + 1:]
    if len(head) < 2 or not command or not command[0]:
        raise LaunchError("arguments")
    vault, connector, pairs = head[0], head[1], head[2:]
    fields = {}
    oauth_env = None
    for pair in pairs:
        if pair.startswith(OAUTH_ARG):
            name = pair[len(OAUTH_ARG):]
            if (oauth_env is not None or not schema.ENV_NAME_RE.match(name) or name in fields.values()
                    or name.startswith(LAUNCHER_ENV_PREFIX)):
                raise LaunchError("arguments")
            oauth_env = name
            continue
        key, separator, env_name = pair.partition("=")
        if (not separator or not schema.FIELD_KEY_RE.match(key) or not schema.ENV_NAME_RE.match(env_name)
                or key in fields or env_name in fields.values() or env_name.startswith(LAUNCHER_ENV_PREFIX)
                or env_name == oauth_env):
            raise LaunchError("arguments")
        fields[key] = env_name
    return vault, connector, fields, command, oauth_env


def _read_values(vault: str, connector: str, environ: dict, vault_format, vault_key) -> dict:
    """보관 파일을 읽어 칸 값을 돌려준다. 없거나 풀지 못하거나 다른 플러그인의 파일이면 `LaunchError` 다."""
    if not vault_format.VAULT_ID_RE.match(vault):
        raise LaunchError("arguments")
    directory = environ.get(VAULT_DIR_ENV, "")
    if not directory or not os.path.isabs(directory):
        raise LaunchError("vault_missing")
    path = pathlib.Path(directory) / ("%s.json" % vault)
    if pathlib.Path(directory).is_symlink() or path.is_symlink():
        raise LaunchError("vault_unreadable")
    try:
        raw = path.read_bytes()
    except FileNotFoundError:
        raise LaunchError("vault_missing") from None
    except OSError:
        raise LaunchError("vault_unreadable") from None
    try:
        stored = vault_format._parse_vault(raw)
        if stored["connector"] != connector:
            raise LaunchError("connector_mismatch")
        if stored["v"] == 1:
            return stored["values"]
        return vault_format._unseal_vault(vault, stored, _read_keys(environ, vault_key))["values"]
    except LaunchError:
        raise
    except Exception:
        # 예외 본문은 남기지 않는다. 풀기 실패와 모양 오류 모두 같은 단어다.
        raise LaunchError("vault_unreadable") from None


def _read_keys(environ: dict, vault_key):
    """읽기에 쓸 key 들이다. 읽기는 활성 key id 를 쓰지 않고 파일의 `key_id` 의 key 로 푼다."""
    keys = {}
    key_file = environ.get(KEY_FILE_ENV, "")
    if key_file:
        try:
            keys = vault_key._parse_key_file(pathlib.Path(key_file).read_text(encoding="utf-8"))
        except (OSError, UnicodeError, ValueError):
            keys = {}
    return vault_key.VaultKeys(vault_key.KEYS_INVALID, False, None, keys)


def _read_token_url(vault: str, connector: str, environ: dict, vault_format, vault_key) -> str:
    """OAuth 파일의 토큰 통로 주소다. 없거나 풀지 못하거나 다른 플러그인의 것이면 빈 값이다. 서버를 막지 않는다."""
    directory = environ.get(VAULT_DIR_ENV, "")
    path = pathlib.Path(directory) / ("%s.oauth" % vault)
    try:
        if pathlib.Path(directory).is_symlink() or path.is_symlink() or not path.is_file():
            return ""
        stored = vault_format._parse_oauth(path.read_bytes())
        if stored["connector"] != connector:
            return ""
        return vault_format._unseal_oauth(vault, stored, _read_keys(environ, vault_key))["oauth"]["token_url"]
    except Exception as error:
        # 서버는 그대로 띄우되 풀지 못한 까닭을 이유 낱말 한 줄로 남긴다. 값과 경로는 쓰지 않는다.
        sys.stderr.write("connector-launcher: oauth_unreadable_%s\n" % re.sub(r"[^A-Za-z_]", "", type(error).__name__))
        return ""


def _child_env(environ: dict, fields: dict, values: dict, command: str) -> dict:
    """자식 env 다. 실행기 env 를 지우고 칸 값을 넣는다. 보관 파일에 없는 칸은 빈 값이다."""
    env = {name: value for name, value in environ.items() if not name.startswith(LAUNCHER_ENV_PREFIX)}
    for key, env_name in fields.items():
        value = values.get(key, "")
        env[env_name] = value if isinstance(value, str) else ""
    # Hermes 가 정의의 command 에 하는 것처럼 실제 command 의 디렉터리를 PATH 앞에 둔다.
    command_dir = os.path.dirname(command)
    if command_dir:
        rest = [item for item in env.get("PATH", "").split(os.pathsep) if item and item != command_dir]
        env["PATH"] = os.pathsep.join([command_dir, *rest])
    return env


def _values_url_ok(value) -> bool:
    """값 받기 주소의 모양이다. http(s) 이고 공백과 제어 글자가 없다."""
    return (isinstance(value, str) and value.startswith(("https://", "http://")) and len(value) <= VALUES_URL_MAX
            and not any(ord(ch) < 0x21 or ord(ch) == 0x7f for ch in value))


def _relay(argv: list, environ: dict) -> int:
    """중계 동작이다. 표준 라이브러리 모듈만 읽는다."""
    try:
        _package()
        schema = importlib.import_module(PACKAGE + ".connector_schema")
        relay = importlib.import_module(PACKAGE + ".connector_launcher_relay")
        connection, connector, fields, command, oauth_env = _parse_args(argv, schema)
        if (not schema.CONNECTOR_ID_RE.match(connector) or not re.fullmatch(r"c[0-9]{1,19}", connection)
                or any(name.startswith(RELAY_ENV_PREFIX) for name in [*fields.values(), oauth_env or ""])
                or not _values_url_ok(environ.get(VALUES_URL_ENV))):
            raise LaunchError("arguments")
    except LaunchError as error:
        sys.stderr.write("connector-launcher: %s\n" % error)
        return EXIT_CONFIG
    except Exception as error:
        sys.stderr.write("connector-launcher: %s\n" % re.sub(r"[^A-Za-z_]", "", type(error).__name__))
        return EXIT_CONFIG
    try:
        return relay.relay(connection, connector, fields, oauth_env, command, environ)
    except OSError:
        sys.stderr.write("connector-launcher: exec_failed\n")
        return EXIT_CONFIG


def launch(argv: list, environ: dict, execve=os.execve) -> int:
    """인자와 env 로 실제 서버를 띄운다. `execve` 가 돌아오지 않으면 그 서버가 이 프로세스가 된다.

    정의 env 에 값 받기 주소가 있으면 중계 동작으로 간다. 그때는 자식이 끝나거나 Hermes 입력이 닫힐 때까지 돌아오지 않는다.
    """
    if VALUES_URL_ENV in environ:
        return _relay(argv, environ)
    try:
        vault_format, vault_key = _modules()
        schema = sys.modules[PACKAGE + ".connector_schema"]
        vault, connector, fields, command, oauth_env = _parse_args(argv, schema)
        if not schema.CONNECTOR_ID_RE.match(connector):
            raise LaunchError("arguments")
        values = _read_values(vault, connector, environ, vault_format, vault_key)
        env = _child_env(environ, fields, values, command[0])
        if oauth_env is not None:
            env[oauth_env] = _read_token_url(vault, connector, environ, vault_format, vault_key)
    except LaunchError as error:
        sys.stderr.write("connector-launcher: %s\n" % error)
        return EXIT_CONFIG
    except Exception as error:
        sys.stderr.write("connector-launcher: %s\n" % re.sub(r"[^A-Za-z_]", "", type(error).__name__))
        return EXIT_CONFIG
    try:
        execve(command[0], command, env)
    except (OSError, ValueError):
        sys.stderr.write("connector-launcher: exec_failed\n")
        return EXIT_CONFIG
    return 0


if __name__ == "__main__":
    sys.exit(launch(sys.argv[1:], dict(os.environ)))
