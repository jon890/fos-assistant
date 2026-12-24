"""개인 구독 토큰을 profile 에 쓰고 지운다(`PUT`, `DELETE /api/model-provider-credentials`).

한 요청이 provider 플러그인 폴더 복사, 그 플러그인 설정, 모델마다 사진 지원 표시, 토큰 env 줄, 쓴 값의 `revision`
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
    logger,
)
from . import provider_loading
from .model_providers import (
    DECLARATION_ID_RE,
    DECLARATION_ROOT,
    PLUGIN_ROOT_ENV,
    _load_declarations,
    _with_models,
)

CREDENTIAL_PATH = "/api/model-provider-credentials"
IMAGE_CHECK_PATH = CREDENTIAL_PATH + "/image-check"
CREDENTIAL_ROUTES = frozenset({
    (CREDENTIAL_PATH, "PUT"), (CREDENTIAL_PATH, "DELETE"), (IMAGE_CHECK_PATH, "POST"),
})
# Control Plane 이 넣거나 바꿀 때마다 정하는 비밀이 아닌 번호다.
REVISION_RE = re.compile(r"^[A-Za-z0-9-]{1,64}$")
# Control Plane 이 단계에 정한 모델의 수와 이름 길이의 상한이다.
MODELS_MAX = 64
MODEL_ID_MAX = 200
# 선언의 플러그인 설정 값 안에서 그 profile 디렉터리로 바꾸는 자리다. 로그인 폴더처럼 profile 마다 다른 값에 쓴다.
PROFILE_HOME = "{profileHome}"
PROVIDER_READS_TOKEN = "PROVIDER_READS_TOKEN"
IMAGE_NOT_NATIVE = "IMAGE_NOT_NATIVE"
# 앞선 확인에서 다시 읽게 해도 gateway 가 provider 를 등록하지 못했다. 503 답의 `detail` 이다.
PROVIDER_NOT_REGISTERED = "PROVIDER_NOT_REGISTERED"


def _revision_marker(home: pathlib.Path, provider: str) -> pathlib.Path:
    return home / (".fos-model-provider-%s.json" % provider)


def _marker_value(declaration: dict, revision: str) -> bytes:
    """표식 파일의 글이다. 번호와, 선언이 사라져도 지울 수 있게 쓴 자리를 정하는 선언 칸만 담는다. 비밀은 없다.

    모델은 id 로 정렬한다. 목록이나 요청의 순서만 달라졌을 때 다시 쓴 것으로 답하지 않기 위해서다.
    """
    kept = {"id": declaration["id"], "hermesProvider": declaration["hermesProvider"], "plugin": declaration["plugin"],
            "credential": {"env": declaration["credential"]["env"]}, "pluginSettings": declaration["pluginSettings"],
            "models": [{"id": name} for name in sorted(model["id"] for model in declaration["models"])]}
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


def _marked_models(marked) -> list:
    """표식에 남긴 선언의 모델 id 다. 표식이 없거나 모양이 다르면 빈 목록이다."""
    models = marked.get("models") if marked else None
    if not isinstance(models, list):
        return []
    return [model["id"] for model in models if isinstance(model, dict) and isinstance(model.get("id"), str)]


def _without_models(config: dict, provider: str, ids) -> dict:
    """그 모델들에 `_configured` 가 더한 사진 지원 표시를 지운 설정이다. 모델 아래 다른 key 는 남긴다."""
    result = copy.deepcopy(config)
    models = ((result.get("providers") or {}).get(provider) or {}).get("models")
    if not isinstance(models, dict):
        return result
    for model_id in ids:
        if isinstance(models.get(model_id), dict):
            models[model_id].pop("supports_vision", None)
            _prune(models, model_id)
    _prune(result, "providers", provider, "models")
    return result


def _unconfigured(config: dict, declaration: dict) -> dict:
    """`_configured` 가 더한 key 만 지운 설정이다."""
    result = copy.deepcopy(config)
    provider = declaration["hermesProvider"]
    settings = (((result.get("plugins") or {}).get("entries") or {}).get(provider) or {}).get("settings")
    if isinstance(settings, dict):
        for key in declaration["pluginSettings"]:
            settings.pop(key, None)
        _prune(result, "plugins", "entries", provider, "settings")
    return _without_models(result, provider, [model["id"] for model in declaration["models"]])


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
    if not (home / MANAGED_MARKER).is_file():
        return None, _rejected("관리 표식이 없는 profile 이다", 401)
    return home, None


def _answer(changed: bool, reason=None):
    from starlette.responses import JSONResponse

    return JSONResponse({"changed": changed, "refused": reason is not None, "reason": reason}, status_code=200)


def _apply(profile: str, declaration: dict, value: str, revision: str):
    """토큰과 플러그인을 쓴다. (바꿨는지, 쓰지 않았을 때의 답)이다. 썼거나 이미 같으면 뒤 칸은 None 이다."""
    home, rejected = _home(profile)
    if rejected is not None:
        return False, rejected
    if home is None:
        return False, _rejected("없는 profile 이다", 404)
    source = _plugin_source(declaration)
    if source is None:
        return False, _rejected("provider 플러그인 원본이 없다", 409)
    config_path = home / "config.yaml"
    config = _read_yaml(config_path)
    model = config.get("model")
    if isinstance(model, dict) and model.get("provider") in declaration["tokenReaders"]:
        return False, _answer(False, PROVIDER_READS_TOKEN)
    # 목록에서 빠진 모델의 표시는 앞서 쓴 표식으로 찾아 지운다. 표식을 덮어쓰기 전에 읽는다.
    declared = {entry["id"] for entry in declaration["models"]}
    dropped = [name for name in _marked_models(_marked_declaration(home, declaration["id"])) if name not in declared]
    if not declaration["modelsRead"]:
        # 목록을 읽지 못했으면 빠진 모델인지 알 수 없다. 표시를 지우지 않고, 나중에 지울 수 있게 표식에도 남긴다.
        declaration = _and_models(declaration, dropped)
        dropped = []
    desired = _configured(_without_models(config, declaration["hermesProvider"], dropped), declaration, home)
    if not _image_native(declaration, desired):
        return False, _answer(False, IMAGE_NOT_NATIVE)

    changed = _copy_plugin(source, _plugin_target(home, declaration))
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
    marker = _revision_marker(home, declaration["id"])
    expected = _marker_value(declaration, revision)
    if not marker.is_file() or marker.read_bytes() != expected:
        # 표식은 마지막에 쓴다. 표식이 맞으면 앞의 셋도 그 번호의 값이다.
        _atomic_private_write(marker, expected)
        changed = True
    return changed, None


def _put(profile: str, declaration: dict, value: str, revision: str):
    changed, refused = _apply(profile, declaration, value, revision)
    return _answer(changed) if refused is None else refused


def _reload_plugin(home: pathlib.Path, declaration: dict, revision: str) -> bool:
    """그 번호의 토큰이 아직 이 profile 의 것이면 플러그인을 새 사본으로 바꾼다. 그사이 지우거나 바꿨으면 그만둔다."""
    marker, target = _revision_marker(home, declaration["id"]), _plugin_target(home, declaration)
    # 모델 목록은 그사이 바뀔 수 있어 번호만 비교한다.
    try:
        written = json.loads(marker.read_text(encoding="utf-8")).get("revision")
    except (OSError, ValueError, AttributeError):
        return False
    if written != revision or not target.is_dir():
        return False
    provider_loading.fresh_copy(target)
    return True


async def _put_and_check(profile: str, declaration: dict, value: str, revision: str, lock):
    """토큰을 쓰고 바로 답한다. gateway 가 그 provider 를 등록했는지는 뒤에서 확인하고, 실패로 끝났으면 다음 맞추기에 알린다."""
    import asyncio

    from hermes_cli.profiles import get_profile_dir

    async with lock:
        changed, refused = await asyncio.to_thread(_apply, profile, declaration, value, revision)
    if refused is not None:
        return refused
    home = get_profile_dir(profile)

    async def reload():
        async with lock:
            return await asyncio.to_thread(_reload_plugin, home, declaration, revision)

    if not provider_loading.start(profile, home, declaration["hermesProvider"], changed, reload):
        return _rejected(PROVIDER_NOT_REGISTERED, 503)
    return _answer(changed)


def _delete(profile: str, provider: str, declaration):
    home, _ = _home(profile)
    if home is None:
        # 없는 profile 과 관리 표식이 없는 profile 에는 쓰기가 쓴 적이 없다. 지울 것이 없으므로 성공으로 답한다.
        return _answer(False)
    # 선언이 묶음에서 사라졌으면 쓸 때 표식에 남긴 선언으로 지운다. 표식도 없으면 이 profile 에 쓴 적이 없다.
    marked = _marked_declaration(home, provider)
    declaration = declaration or marked
    if declaration is None:
        return _answer(False)
    changed = False
    # 토큰을 가장 먼저 지워, 뒤에서 멈춰도 토큰은 남지 않게 한다.
    env_name = declaration["credential"]["env"]
    env_path = home / ".env"
    text = env_path.read_text(encoding="utf-8") if env_path.is_file() else ""
    if any(_env_line_key(line) == env_name for line in text.splitlines()):
        _atomic_private_write(env_path, _env_without(text, env_name).encode())
        changed = True
    config_path = home / "config.yaml"
    config = _read_yaml(config_path)
    cleaned = _without_models(_unconfigured(config, declaration), declaration["hermesProvider"], _marked_models(marked))
    if cleaned != config:
        _write_yaml(config_path, cleaned)
        changed = True
    target = _plugin_target(home, declaration)
    for directory in [target, *_profile_dirs(declaration, home)]:
        if directory.exists():
            shutil.rmtree(directory)
            changed = True
    marker = _revision_marker(home, provider)
    if marker.is_file():
        # 표식은 마지막에 지운다. 먼저 지우고 멈추면, 선언이 사라졌을 때 다음 지우기가 지울 자리를 몰라 토큰을 남긴 채 성공으로 답한다.
        marker.unlink()
        changed = True
    return _answer(changed)


async def _delete_and_stop(profile: str, provider: str, declaration, lock):
    """토큰을 지우고, 뒤에서 돌던 등록 확인을 끝낸다. 잠금 안에서 끝내 플러그인을 바꾸는 중에 끊지 않는다."""
    import asyncio

    async with lock:
        answer = await asyncio.to_thread(_delete, profile, provider, declaration)
        if declaration is not None:
            provider_loading.stop(profile, declaration["hermesProvider"])
    return answer


def _declaration(provider: str, **wait) -> dict | None:
    """지금 모델 목록을 더한 선언이다. 목록을 읽느라 기다릴 수 있어 이벤트 루프에서 바로 부르지 않는다."""
    found = next((value for value in _load_declarations(DECLARATION_ROOT) if value["id"] == provider), None)
    return None if found is None else _with_models(found, **wait)


def _and_models(declaration: dict, ids) -> dict:
    """선언의 목록에 없는 모델을 더한 선언이다."""
    listed = {model["id"] for model in declaration["models"]}
    added = [{"id": name} for name in dict.fromkeys(ids) if name not in listed]
    return {**declaration, "models": declaration["models"] + added}


def _valid_model_ids(value) -> bool:
    return (isinstance(value, list) and len(value) <= MODELS_MAX
            and all(isinstance(name, str) and name.strip() and name.isprintable() and len(name) <= MODEL_ID_MAX
                    for name in value))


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
    # 단계에 정한 모델이다. 이 칸을 모르는 이전 Control Plane 은 보내지 않는다(rule-66).
    optional = {"models"} if method == "PUT" else set()
    if body is None or set(body) - optional != keys:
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
    # 지우기는 쓸 때 남긴 표식에도 모델이 있어 목록을 기다리지 않는다.
    declaration = await asyncio.to_thread(_declaration, body["provider"], **({} if method == "PUT" else {"wait": 0}))
    if declaration is None and method == "PUT":
        return _rejected("없는 provider 선언이다", 404)
    if method == "PUT":
        value, revision = body["value"], body["revision"]
        if (not isinstance(value, str) or any(ch in value for ch in "\r\n\0")
                or not re.fullmatch(declaration["credential"]["pattern"], value)):
            return _rejected("value 가 선언의 형식과 맞지 않는다")
        if not isinstance(revision, str) or not REVISION_RE.fullmatch(revision):
            return _rejected("revision 이 올바르지 않다")
        if not _valid_model_ids(body.get("models", [])):
            return _rejected("models 가 올바르지 않다")
        # 관리자가 이름으로 추가한 모델은 목록에 없다. 단계가 쓰면 그 모델에도 사진 지원을 표시한다.
        declaration = _and_models(declaration, body.get("models", []))
    try:
        if method == "PUT":
            return await _put_and_check(body["profile"], declaration, body["value"], body["revision"], lock)
        return await _delete_and_stop(body["profile"], body["provider"], declaration, lock)
    except Exception as error:
        logger.error("dashboard-profile-api: 개인 구독 토큰을 %s 못했다: %s",
                     "쓰지" if method == "PUT" else "지우지", _failure_kind(error))
        return _rejected("profile 에 반영하지 못했다", 500)
