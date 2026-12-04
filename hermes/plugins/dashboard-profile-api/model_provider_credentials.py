"""개인 구독 토큰을 profile 에 쓰고 지운다(`PUT`, `DELETE /api/model-provider-credentials`).

한 요청이 provider 플러그인 폴더 복사, 그 플러그인 설정, 선언 모델마다 사진 지원 표시, 토큰 env 줄, 쓴 값의 `revision`
표식을 함께 다룬다. 셋을 따로 쓰면 지우기 뒤에 플러그인만 남는 상태가 생긴다(Claude 구독 설계 DECISION3).
선언이 말한 env 이름과 설정 key 만 쓰고, `PUT /api/env` 의 허용 key 는 넓히지 않는다.

토큰 값은 로그와 답, 예외 메시지에 남기지 않는다.
"""

from __future__ import annotations

import copy
import json
import os
import pathlib
import re
import shutil
import tempfile

from .common import (
    MANAGED_MARKER,
    _atomic_private_write,
    _env_line,
    _env_line_key,
    _env_value,
    _failure_kind,
    _json_object,
    _profile_rejection,
    _rejected,
    _service_profile,
    logger,
)
from .model_providers import DECLARATION_ID_RE, DECLARATION_ROOT, PLUGIN_ROOT_ENV, _load_declarations

CREDENTIAL_PATH = "/api/model-provider-credentials"
IMAGE_CHECK_PATH = CREDENTIAL_PATH + "/image-check"
CREDENTIAL_ROUTES = frozenset({
    (CREDENTIAL_PATH, "PUT"), (CREDENTIAL_PATH, "DELETE"), (IMAGE_CHECK_PATH, "POST"),
})
# Control Plane 이 넣거나 바꿀 때마다 정하는 비밀이 아닌 번호다.
REVISION_RE = re.compile(r"^[A-Za-z0-9-]{1,64}$")
# 선언의 플러그인 설정 값 안에서 그 profile 디렉터리로 바꾸는 자리다. 로그인 폴더처럼 profile 마다 다른 값에 쓴다.
PROFILE_HOME = "{profileHome}"
PROVIDER_READS_TOKEN = "PROVIDER_READS_TOKEN"
IMAGE_NOT_NATIVE = "IMAGE_NOT_NATIVE"
# 플러그인 표식만 있는 profile 에 운영자가 둔 provider 자료(토큰 env 줄, 플러그인 폴더, 설정)가 이미 있어 쓰지 않는다.
OPERATOR_OWNED = "OPERATOR_OWNED"


def _revision_marker(home: pathlib.Path, provider: str) -> pathlib.Path:
    return home / (".fos-model-provider-%s.json" % provider)


def _marker_value(declaration: dict, revision: str) -> bytes:
    """표식 파일의 글이다. 번호와, 선언이 사라져도 지울 수 있게 쓴 자리를 정하는 선언 칸만 담는다. 비밀은 없다."""
    kept = {"id": declaration["id"], "hermesProvider": declaration["hermesProvider"], "plugin": declaration["plugin"],
            "credential": {"env": declaration["credential"]["env"]}, "pluginSettings": declaration["pluginSettings"],
            "models": [{"id": model["id"]} for model in declaration["models"]]}
    return json.dumps({"revision": revision, "declaration": kept}, ensure_ascii=False, sort_keys=True).encode()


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


def _plugin_source(declaration: dict):
    raw = os.environ.get(PLUGIN_ROOT_ENV, "").strip()
    if not raw or not os.path.isabs(raw):
        return None
    source = pathlib.Path(raw) / declaration["plugin"]
    return source if source.is_dir() else None


def _settings(declaration: dict, home: pathlib.Path) -> dict:
    return {key: value.replace(PROFILE_HOME, str(home)) if isinstance(value, str) else value
            for key, value in declaration["pluginSettings"].items()}


def _profile_dirs(declaration: dict, home: pathlib.Path) -> list:
    """`{profileHome}` 로 시작하는 설정 값이 가리키는 그 profile 아래 디렉터리다. 지울 때 함께 지운다."""
    result = []
    for value in declaration["pluginSettings"].values():
        if isinstance(value, str) and value.startswith(PROFILE_HOME + "/"):
            path = pathlib.Path(value.replace(PROFILE_HOME, str(home), 1))
            if home in path.parents:
                result.append(path)
    return result


def _dict(parent: dict, key: str) -> dict:
    value = parent.get(key)
    if not isinstance(value, dict):
        value = {}
        parent[key] = value
    return value


def _configured(config: dict, declaration: dict, home: pathlib.Path) -> dict:
    """선언의 플러그인 설정과 모델마다 사진 지원 표시를 더한 설정이다. 다른 key 는 그대로 둔다."""
    result = copy.deepcopy(config)
    provider = declaration["hermesProvider"]
    entry = _dict(_dict(_dict(result, "plugins"), "entries"), provider)
    _dict(entry, "settings").update(_settings(declaration, home))
    models = _dict(_dict(_dict(result, "providers"), provider), "models")
    for model in declaration["models"]:
        _dict(models, model["id"])["supports_vision"] = True
    return result


def _prune(parent: dict, *keys: str) -> None:
    """`parent[keys[0]][keys[1]]...` 를 따라가며 비게 된 dict 를 지운다."""
    if not keys or not isinstance(parent.get(keys[0]), dict):
        return
    _prune(parent[keys[0]], *keys[1:])
    if not parent[keys[0]]:
        del parent[keys[0]]


def _unconfigured(config: dict, declaration: dict) -> dict:
    """`_configured` 가 더한 key 만 지운 설정이다."""
    result = copy.deepcopy(config)
    provider = declaration["hermesProvider"]
    settings = (((result.get("plugins") or {}).get("entries") or {}).get(provider) or {}).get("settings")
    if isinstance(settings, dict):
        for key in declaration["pluginSettings"]:
            settings.pop(key, None)
        _prune(result, "plugins", "entries", provider, "settings")
    models = ((result.get("providers") or {}).get(provider) or {}).get("models")
    if isinstance(models, dict):
        for model in declaration["models"]:
            if isinstance(models.get(model["id"]), dict):
                models[model["id"]].pop("supports_vision", None)
                _prune(models, model["id"])
        _prune(result, "providers", provider, "models")
    return result


def _image_decisions(provider: str, model: str, config: dict) -> dict:
    from agent.image_routing import _lookup_supports_vision, decide_image_input_mode

    mode = decide_image_input_mode(provider, model, config)
    supports_vision = _lookup_supports_vision(provider, model, config)
    return {
        "mode": mode,
        "supportsVision": supports_vision if isinstance(supports_vision, bool) else None,
    }


def _image_native(declaration: dict, config: dict) -> bool:
    """선언 모델마다 Hermes 의 두 사진 판정이 모두 원본 전달인가. 판정 함수를 부르지 못하면 거짓이다(설계 DECISION22)."""
    try:
        return all(
            _image_decisions(declaration["hermesProvider"], model["id"], config)
            == {"mode": "native", "supportsVision": True}
            for model in declaration["models"]
        )
    except Exception as error:
        logger.error("dashboard-profile-api: 사진 판정 함수를 읽지 못했다: %s", _failure_kind(error))
        return False


def _tree(root: pathlib.Path) -> dict:
    """디렉터리 안 파일의 상대 경로와 내용이다. 바이트 코드 캐시는 뺀다."""
    if not root.is_dir():
        return {}
    return {path.relative_to(root).as_posix(): path.read_bytes()
            for path in sorted(root.rglob("*"))
            if path.is_file() and "__pycache__" not in path.parts}


def _copy_plugin(source: pathlib.Path, target: pathlib.Path) -> bool:
    """원본과 다르면 옆 임시 자리에 복사한 뒤 바꿔 끼운다. 바꿨는지 답한다."""
    if _tree(source) == _tree(target):
        return False
    target.parent.mkdir(parents=True, exist_ok=True)
    staging = pathlib.Path(tempfile.mkdtemp(prefix=".provider-", dir=target.parent))
    try:
        copied = staging / "plugin"
        shutil.copytree(source, copied, ignore=shutil.ignore_patterns("__pycache__"))
        if target.exists():
            shutil.rmtree(target)
        os.replace(copied, target)
    finally:
        shutil.rmtree(staging, ignore_errors=True)
    return True


def _write_yaml(path: pathlib.Path, config: dict) -> None:
    import yaml

    _atomic_private_write(path, yaml.safe_dump(config, sort_keys=False, allow_unicode=True).encode())


def _read_yaml(path: pathlib.Path) -> dict:
    import yaml

    if not path.is_file():
        return {}
    value = yaml.safe_load(path.read_text(encoding="utf-8"))
    return value if isinstance(value, dict) else {}


def _env_without(text: str, key: str) -> str:
    lines = [line for line in text.splitlines(keepends=True) if _env_line_key(line) != key]
    if lines and not lines[-1].endswith("\n"):
        lines[-1] += "\n"
    return "".join(lines)


def _home(profile: str):
    """그 profile 디렉터리와 거절 응답이다. 없는 profile 이면 (None, None) 이다."""
    from hermes_cli.profiles import get_profile_dir, profile_exists

    if not profile_exists(profile):
        return None, None
    home = get_profile_dir(profile)
    # 관리 표식 전에 만든 profile 은 플러그인 표식만 있다. 그 profile 에도 쓰되 운영자 자료는 `_operator_owned` 로 지킨다.
    if not _service_profile(home):
        return None, _rejected("관리 표식이 없는 profile 이다", 401)
    return home, None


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


def _answer(changed: bool, reason=None):
    from starlette.responses import JSONResponse

    return JSONResponse({"changed": changed, "refused": reason is not None, "reason": reason}, status_code=200)


def _put(profile: str, declaration: dict, value: str, revision: str):
    home, rejected = _home(profile)
    if rejected is not None:
        return rejected
    if home is None:
        return _rejected("없는 profile 이다", 404)
    source = _plugin_source(declaration)
    if source is None:
        return _rejected("provider 플러그인 원본이 없다", 409)
    config_path = home / "config.yaml"
    config = _read_yaml(config_path)
    model = config.get("model")
    if isinstance(model, dict) and model.get("provider") in declaration["tokenReaders"]:
        return _answer(False, PROVIDER_READS_TOKEN)
    legacy = _legacy(home)
    if legacy and _operator_owned(home, declaration, config):
        return _answer(False, OPERATOR_OWNED)
    desired = _configured(config, declaration, home)
    if not _image_native(declaration, desired):
        return _answer(False, IMAGE_NOT_NATIVE)

    marker = _revision_marker(home, declaration["id"])
    expected = _marker_value(declaration, revision)
    changed = False
    if legacy and not marker.is_file():
        # 플러그인 표식만 있는 profile 은 표식을 먼저 써 이 서비스가 쓰는 자리라고 남긴다. 중간에 멈춰도 다음 쓰기가
        # 남은 자료를 운영자 것으로 보지 않고 이어 쓰고, 지우기도 이 표식을 보고 정리한다. 앞의 셋은 아래에서 따로 맞춘다.
        _atomic_private_write(marker, expected)
        changed = True
    changed = _copy_plugin(source, _plugin_target(home, declaration)) or changed
    for directory in _profile_dirs(declaration, home):
        directory.mkdir(mode=0o700, parents=True, exist_ok=True)
    if desired != config:
        _write_yaml(config_path, desired)
        changed = True
    env_name = declaration["credential"]["env"]
    env_path = home / ".env"
    text = env_path.read_text(encoding="utf-8") if env_path.is_file() else ""
    if not any(_env_line_key(line) == env_name for line in text.splitlines()) or _env_value(text, env_name) != value:
        _atomic_private_write(env_path, (_env_without(text, env_name) + _env_line(env_name, value)).encode())
        changed = True
    # 토큰 원문이 든 파일이다. 이전 권한이 넓었어도 주인만 읽게 좁힌다.
    os.chmod(env_path, 0o600)
    if not marker.is_file() or marker.read_bytes() != expected:
        # 표식은 마지막에 쓴다. 표식이 맞으면 앞의 셋도 그 번호의 값이다.
        _atomic_private_write(marker, expected)
        changed = True
    return _answer(changed)


def _delete(profile: str, provider: str, declaration):
    home, _ = _home(profile)
    if home is None:
        # 없는 profile 과 두 표식이 모두 없는 profile 에는 쓰기가 쓴 적이 없다. 지울 것이 없으므로 성공으로 답한다.
        return _answer(False)
    # 선언이 묶음에서 사라졌으면 쓸 때 표식에 남긴 선언으로 지운다. 표식도 없으면 이 profile 에 쓴 적이 없다.
    declaration = declaration or _marked_declaration(home, provider)
    if declaration is None:
        return _answer(False)
    changed = False
    marker = _revision_marker(home, provider)
    legacy = _legacy(home)
    if legacy and not marker.is_file():
        # 플러그인 표식만 있는 profile 에서 이 서비스가 쓴 표식이 없으면 있는 자료는 운영자 것이다. 지우지 않는다.
        return _answer(False)
    if marker.is_file() and not legacy:
        # 표식을 먼저 지운다. 중간에 멈추면 다음 쓰기가 같은 번호여도 다시 쓴다.
        marker.unlink()
        changed = True
    env_name = declaration["credential"]["env"]
    env_path = home / ".env"
    text = env_path.read_text(encoding="utf-8") if env_path.is_file() else ""
    if any(_env_line_key(line) == env_name for line in text.splitlines()):
        _atomic_private_write(env_path, _env_without(text, env_name).encode())
        changed = True
    config_path = home / "config.yaml"
    config = _read_yaml(config_path)
    cleaned = _unconfigured(config, declaration)
    if cleaned != config:
        _write_yaml(config_path, cleaned)
        changed = True
    target = _plugin_target(home, declaration)
    for directory in [target, *_profile_dirs(declaration, home)]:
        if directory.exists():
            shutil.rmtree(directory)
            changed = True
    if legacy:
        # 플러그인 표식만 있는 profile 은 표식을 마지막에 지운다. 중간에 멈추면 다음 지우기가 이 표식을 보고 이어 정리한다.
        marker.unlink()
        changed = True
    return _answer(changed)


def _declaration(provider) -> dict | None:
    if not isinstance(provider, str):
        return None
    return next((value for value in _load_declarations(DECLARATION_ROOT) if value["id"] == provider), None)


def _check_image(profile: str, provider: str, model: str):
    from hermes_cli.profiles import get_profile_dir, profile_exists
    from starlette.responses import JSONResponse

    if not profile_exists(profile):
        return _rejected("없는 profile 이다", 404)
    config = _read_yaml(get_profile_dir(profile) / "config.yaml")
    return JSONResponse(_image_decisions(provider, model, config))


async def _model_provider_credential_request(request, lock):
    """토큰 쓰기와 지우기 요청이다. Control Plane 토큰은 부르는 쪽이 이미 확인했다."""
    import asyncio

    method = request.method.upper()
    body = await _json_object(request)
    keys = {"profile", "provider"}
    if method == "PUT":
        keys |= {"value", "revision"}
    if method == "POST":
        keys.add("model")
    if body is None or set(body) != keys:
        return _rejected("%s 만 필요하다" % ", ".join(sorted(keys)))
    rejected = _profile_rejection(body["profile"], request)
    if rejected is not None:
        return rejected
    if method == "POST":
        provider, model = body["provider"], body["model"]
        if not all(isinstance(value, str) and value.strip() for value in (provider, model)):
            return _rejected("provider 와 model 이 필요하다")
        try:
            async with lock:
                return await asyncio.to_thread(_check_image, body["profile"], provider, model)
        except Exception as error:
            logger.error("dashboard-profile-api: 사진 판정을 읽지 못했다: %s", _failure_kind(error))
            return _rejected("사진 판정을 읽지 못했다", 500)
    if not isinstance(body["provider"], str) or not DECLARATION_ID_RE.fullmatch(body["provider"]):
        return _rejected("provider 가 올바르지 않다")
    declaration = _declaration(body["provider"])
    if declaration is None and method == "PUT":
        return _rejected("없는 provider 선언이다", 404)
    if method == "PUT":
        value, revision = body["value"], body["revision"]
        if (not isinstance(value, str) or any(ch in value for ch in "\r\n\0")
                or not re.fullmatch(declaration["credential"]["pattern"], value)):
            return _rejected("value 가 선언의 형식과 맞지 않는다")
        if not isinstance(revision, str) or not REVISION_RE.fullmatch(revision):
            return _rejected("revision 이 올바르지 않다")
    try:
        async with lock:
            if method == "PUT":
                return await asyncio.to_thread(_put, body["profile"], declaration, body["value"], body["revision"])
            return await asyncio.to_thread(_delete, body["profile"], body["provider"], declaration)
    except Exception as error:
        logger.error("dashboard-profile-api: 개인 구독 토큰을 %s 못했다: %s",
                     "쓰지" if method == "PUT" else "지우지", _failure_kind(error))
        return _rejected("profile 에 반영하지 못했다", 500)
