"""플러그인 MCP 서버 앞의 stdio MCP 중계 실행기다(docs/features/platform/user-secret-store/design.md 의 「실행기」).

Hermes 가 바인딩의 중계 정의대로 `python -I connector_launcher.py c<연결 번호> <플러그인 id> <칸 key>=<env>... [@oauth=<env>] -- <command> <args>...`
로 연다. 정의 env 의 값 받기 주소(`FOS_ASSISTANT_CONNECTOR_VALUES_URL`)로 도구 호출마다 Control Plane 에서 값을 받는다. 값 없이 자식을 띄우고
그 앞의 중계로 남는다(`connector_launcher_relay.py`). 보관 파일과 key 를 읽지 않는다.

보관 파일을 풀어 `execve` 하던 옛 정의의 동작은 지웠다. 옛 정의는 PR1b 옮기기가 아직 바꾸지 못한 바인딩에만 남는다. 그 바인딩의 서버는 뜨지 않으므로, 운영은 PR2 대시보드를 배포하기 전에 옮기기 남음 0 을 확인한다.
그 정의를 받으면 까닭 낱말 `vault_definition` 을 stderr 에 쓰고 `EXIT_CONFIG` 로 끝난다. 그 MCP 서버만 뜨지 않는다.

plugin 패키지의 `__init__.py` 를 실행하지 않는다. 이 디렉터리를 하위 모듈 검색 경로로 둔 빈 패키지를 만들어 표준 라이브러리만 쓰는
모듈만 읽는다. 실패하면 값과 경로 없이 이유 단어 하나를 stderr 에 쓰고 `EXIT_CONFIG` 로 끝난다.
"""

from __future__ import annotations

import importlib
import os
import pathlib
import re
import sys
import types

# 옛 보관 파일 정의가 쓰던 env 앞머리다. 칸 env 이름으로 받지 않는다.
LAUNCHER_ENV_PREFIX = "FOS_ASSISTANT_CONNECTOR_VAULT_"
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


def launch(argv: list, environ: dict) -> int:
    """중계 정의로 자식을 띄우고 그 앞의 중계로 돈다. 자식이 끝나거나 Hermes 입력이 닫힐 때까지 돌아오지 않는다.

    정의 env 에 값 받기 주소가 없으면 옛 보관 파일 정의다. 띄우지 않고 `vault_definition` 으로 끝난다.
    """
    if VALUES_URL_ENV not in environ:
        sys.stderr.write("connector-launcher: vault_definition\n")
        return EXIT_CONFIG
    return _relay(argv, environ)


if __name__ == "__main__":
    sys.exit(launch(sys.argv[1:], dict(os.environ)))
