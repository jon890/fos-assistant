"""개인 구독 토큰 쓰기가 profile 에 남기는 자리와, 플러그인 표식만 있는 profile 에서 운영자 자료를 가리는 판정이다.

`model_provider_credentials` 가 쓰고 지울 때 함께 부른다.
"""

from __future__ import annotations

import json
import pathlib

from .common import MANAGED_MARKER, _env_line_key

# 선언의 플러그인 설정 값 안에서 그 profile 디렉터리로 바꾸는 자리다. 로그인 폴더처럼 profile 마다 다른 값에 쓴다.
PROFILE_HOME = "{profileHome}"


def _revision_marker(home: pathlib.Path, provider: str) -> pathlib.Path:
    return home / (".fos-model-provider-%s.json" % provider)


def _marked_declaration(home: pathlib.Path, provider: str):
    """표식 파일에 남긴 선언이다. 없거나 읽지 못하면 None 이다."""
    try:
        value = json.loads(_revision_marker(home, provider).read_text(encoding="utf-8"))
        declaration = value["declaration"]
        return declaration if isinstance(declaration, dict) and declaration.get("id") == provider else None
    except (OSError, ValueError, KeyError, TypeError):
        return None


def _plugin_target(home: pathlib.Path, declaration: dict) -> pathlib.Path:
    """Hermes 가 profile 마다 훑는 provider 플러그인 자리다(`providers/__init__.py` 의 `_user_plugins_dir`)."""
    return home / "plugins" / "model-providers" / declaration["plugin"]


def _profile_dirs(declaration: dict, home: pathlib.Path) -> list:
    """`{profileHome}` 로 시작하는 설정 값이 가리키는 그 profile 아래 디렉터리다. 지울 때 함께 지운다."""
    result = []
    for value in declaration["pluginSettings"].values():
        if isinstance(value, str) and value.startswith(PROFILE_HOME + "/"):
            path = pathlib.Path(value.replace(PROFILE_HOME, str(home), 1))
            if home in path.parents:
                result.append(path)
    return result


def _legacy(home: pathlib.Path) -> bool:
    """관리 표식 없이 플러그인 표식만 있는 profile 인가. 사람이 만든 profile 이라 운영자 자료가 있을 수 있다."""
    return not (home / MANAGED_MARKER).is_file()


def _operator_owned(home: pathlib.Path, declaration: dict, config: dict) -> bool:
    """이 서비스가 쓴 표식 없이 provider 자료가 이미 있는가. 있으면 운영자가 둔 것이므로 덮어쓰지 않는다."""
    if _revision_marker(home, declaration["id"]).is_file():
        return False
    env_path = home / ".env"
    text = env_path.read_text(encoding="utf-8") if env_path.is_file() else ""
    if any(_env_line_key(line) == declaration["credential"]["env"] for line in text.splitlines()):
        return True
    if any(path.exists() for path in [_plugin_target(home, declaration), *_profile_dirs(declaration, home)]):
        return True
    provider = declaration["hermesProvider"]
    return bool(((config.get("plugins") or {}).get("entries") or {}).get(provider)
                or ((config.get("providers") or {}).get(provider) or {}).get("models"))
