"""provider 선언 목록을 Control Plane 에 낸다(`GET /api/model-providers`).

선언은 이 저장소의 `hermes/model-providers/<id>/provider.json` 이고, `hermes/bundle.sh` 가 이 plugin 옆
`model-providers/` 로 복사한다. 사용자 플러그인 카탈로그(`assistant.json`)와 따로다.

`installable` 은 운영이 둔 provider 플러그인 원본(`FOS_ASSISTANT_PROVIDER_PLUGIN_ROOT`) 아래에 선언의
`plugin` 폴더가 있는지다. 그 값이 없으면 어느 선언도 설치할 수 없다.
"""

from __future__ import annotations

import json
import os
import pathlib
import re

from .common import PLUGIN_DIR, logger

DECLARATION_ROOT = PLUGIN_DIR / "model-providers"
PLUGIN_ROOT_ENV = "FOS_ASSISTANT_PROVIDER_PLUGIN_ROOT"

DECLARATION_ID_RE = re.compile(r"^[a-z][a-z0-9-]{0,63}$")
PLUGIN_NAME_RE = re.compile(r"^[a-z0-9][a-z0-9_-]*$")
ENV_NAME_RE = re.compile(r"^[A-Z][A-Z0-9_]*$")
# Control Plane 의 `ModelChoice.REASONING_EFFORTS` 와 같은 값이다.
EFFORTS = frozenset({"low", "medium", "high", "xhigh", "max"})
# Control Plane 의 `ModelProviderDeclaration.FailureKind` 와 같은 값이다.
FAILURE_KINDS = frozenset({"QUOTA", "AUTH", "BILLING", "OVERLOAD", "UNAVAILABLE", "CONNECT_FAILED"})


def _text(value) -> bool:
    return isinstance(value, str) and bool(value.strip())


def _valid_model(model) -> bool:
    if not isinstance(model, dict) or not _text(model.get("id")) or not _text(model.get("label")):
        return False
    efforts = model.get("efforts")
    return (isinstance(efforts, list) and bool(efforts)
            and all(isinstance(effort, str) and effort in EFFORTS for effort in efforts))


def python_pattern(pattern: str) -> str:
    """선언의 Java 정규식을 Python 정규식으로 옮긴다. 이름 붙은 group 의 표기만 다르다."""
    return pattern.replace("(?<", "(?P<").replace("(?P<=", "(?<=").replace("(?P<!", "(?<!")


def _valid_failure(failure) -> bool:
    """실패 패턴 하나다. 종류, 컴파일되는 패턴, 대화에 보일 안내 글을 갖는다."""
    if not isinstance(failure, dict) or failure.get("kind") not in FAILURE_KINDS:
        return False
    if not _text(failure.get("pattern")) or not _text(failure.get("notice")):
        return False
    try:
        re.compile(python_pattern(failure["pattern"]))
    except re.error:
        return False
    return True


def _valid_declaration(value) -> bool:
    """선언 하나가 Control Plane 이 읽을 모양인지 본다."""
    if not isinstance(value, dict):
        return False
    if not isinstance(value.get("id"), str) or not DECLARATION_ID_RE.fullmatch(value["id"]):
        return False
    if not all(_text(value.get(key)) for key in ("categoryName", "providerLabel", "hermesProvider", "plugin")):
        return False
    if not PLUGIN_NAME_RE.fullmatch(value["plugin"]):
        return False
    credential = value.get("credential")
    if not isinstance(credential, dict) or not isinstance(credential.get("env"), str) \
            or not ENV_NAME_RE.fullmatch(credential["env"]) or not isinstance(credential.get("pattern"), str):
        return False
    try:
        re.compile(credential["pattern"])
    except re.error:
        return False
    models = value.get("models")
    if not isinstance(models, list) or not models or not all(_valid_model(model) for model in models):
        return False
    readers = value.get("tokenReaders")
    if not isinstance(readers, list) or not all(_text(reader) for reader in readers):
        return False
    pricing = value.get("pricing")
    failures = value.get("failures")
    return (isinstance(value.get("pluginSettings"), dict) and isinstance(failures, list)
            and all(_valid_failure(failure) for failure in failures)
            and isinstance(pricing, dict) and _text(pricing.get("provider")))


def _load_declarations(root: pathlib.Path) -> list[dict]:
    """`root/<id>/provider.json` 을 이름 차례로 읽고 올바른 선언만 낸다. 잘못된 파일은 경고만 남기고 뺀다."""
    if not root.is_dir():
        return []
    result = []
    for path in sorted(root.glob("*/provider.json")):
        try:
            value = json.loads(path.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            logger.warning("dashboard-profile-api: provider 선언을 읽지 못해 뺀다: %s", path.parent.name)
            continue
        if not _valid_declaration(value) or value["id"] != path.parent.name:
            logger.warning("dashboard-profile-api: provider 선언의 모양이 올바르지 않아 뺀다: %s", path.parent.name)
            continue
        result.append(value)
    return result


def _installable(plugin: str) -> bool:
    raw = os.environ.get(PLUGIN_ROOT_ENV, "").strip()
    if not raw or not os.path.isabs(raw):
        return False
    return (pathlib.Path(raw) / plugin).is_dir()


def _model_providers_response():
    from starlette.responses import JSONResponse

    providers = [{**value, "installable": _installable(value["plugin"])}
                 for value in _load_declarations(DECLARATION_ROOT)]
    return JSONResponse({"providers": providers}, status_code=200)
