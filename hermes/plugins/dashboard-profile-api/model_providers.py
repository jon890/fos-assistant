"""provider 선언 목록을 Control Plane 에 낸다(`GET /api/model-providers`).

선언은 이 저장소의 `hermes/model-providers/<id>/provider.json` 이고, `hermes/bundle.sh` 가 이 plugin 옆
`model-providers/` 로 복사한다. 사용자 플러그인 카탈로그(`assistant.json`)와 따로다.

`installable` 은 provider 플러그인의 원본이 있는지다. 선언 폴더 안의 `plugin/` 을 먼저 보고, 없으면 운영이 둔
원본(`FOS_ASSISTANT_PROVIDER_PLUGIN_ROOT`) 아래에서 선언의 `plugin` 폴더를 찾는다.

`listed: false` 인 선언은 목록에 내지 않는다. 관리자 화면이 아직 연결할 수 없는 구독을 켜게 하지 않기 위해서다. 토큰 쓰기와 지우기,
로그인 경로는 그 선언으로도 돈다.

선언은 모델을 적지 않고 `modelSource` 로 어디서 읽는지만 적는다. 읽지 못해도 선언을 빼지 않고 `modelsRead: false` 로 낸다.
빼면 Control Plane 이 이미 정한 단계의 실행까지 막는다.
"""

from __future__ import annotations

import json
import os
import pathlib
import re

from . import xai_login
from .claude_code_models import READER, WAIT_SECONDS
from .common import PLUGIN_DIR, logger
from .hermes_models import XAI_READER

DECLARATION_ROOT = PLUGIN_DIR / "model-providers"
PLUGIN_ROOT_ENV = "FOS_ASSISTANT_PROVIDER_PLUGIN_ROOT"

DECLARATION_ID_RE = re.compile(r"^[a-z][a-z0-9-]{0,63}$")
PLUGIN_NAME_RE = re.compile(r"^[a-z0-9][a-z0-9_-]*$")
ENV_NAME_RE = re.compile(r"^[A-Z][A-Z0-9_]*$")
# 선언의 `modelSource` 마다 목록을 읽는 것이다.
MODEL_SOURCES = {"claude-code": READER, "hermes-xai": XAI_READER}
# 선언의 `credential.login` 마다 회사와 통신하는 모듈이다. 있으면 단추로 연결하고, 칸이 없으면 토큰을 붙여 넣는다.
LOGINS = {"xai-device": xai_login}
# 화면이 가진 표식의 색 이름이다. 색 값과 회사 로고는 받지 않는다.
MARK_COLORS = frozenset({"violet", "blue", "teal", "green", "amber", "orange", "rose", "slate"})
MARK_LETTERS_RE = re.compile(r"^[A-Za-z]{1,2}$")
# Control Plane 의 `ModelProviderDeclaration.FailureKind` 와 같은 값이다.
FAILURE_KINDS = frozenset({"QUOTA", "AUTH", "BILLING", "OVERLOAD", "UNAVAILABLE", "CONNECT_FAILED", "MODEL_REJECTED"})


def _text(value) -> bool:
    return isinstance(value, str) and bool(value.strip())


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


def _valid_card(declaration: dict) -> bool:
    """카드에 쓰는 선택 칸이다. 있으면 모양이 맞아야 한다."""
    if not isinstance(declaration.get("listed", True), bool):
        return False
    login = declaration["credential"].get("login")
    if login is not None and (not isinstance(login, str) or login not in LOGINS):
        return False
    mark = declaration.get("appearance")
    return mark is None or (isinstance(mark, dict) and set(mark) == {"color", "letters"}
                            and all(isinstance(value, str) for value in mark.values())
                            and mark["color"] in MARK_COLORS and MARK_LETTERS_RE.fullmatch(mark["letters"]) is not None)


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
    if not _valid_card(value):
        return False
    if value.get("modelSource") not in MODEL_SOURCES or not _text(value.get("modelIdPattern")) \
            or not _text(value.get("modelNamePrefix")):
        return False
    try:
        re.compile(credential["pattern"])
        re.compile(value["modelIdPattern"])
    except re.error:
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
    """올바른 provider 선언만 이름 차례로 낸다. 잘못된 파일은 경고만 남기고 뺀다."""
    return _read_declarations(root)[0]


def _read_declarations(root: pathlib.Path) -> tuple[list[dict], bool]:
    """`root/<id>/provider.json` 의 올바른 선언과, 빠짐없이 읽었는지다. 뺀 파일이 있거나 `root` 가 없으면 뒤의 값이 False 다."""
    if not root.is_dir():
        return [], False
    result, complete = [], True
    for path in sorted(root.glob("*/provider.json")):
        try:
            value = json.loads(path.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            logger.warning("dashboard-profile-api: provider 선언을 읽지 못해 뺀다: %s", path.parent.name)
            complete = False
            continue
        if not _valid_declaration(value) or value["id"] != path.parent.name:
            logger.warning("dashboard-profile-api: provider 선언의 모양이 올바르지 않아 뺀다: %s", path.parent.name)
            complete = False
            continue
        result.append(value)
    return result, complete


def _with_models(declaration: dict, wait: float = WAIT_SECONDS) -> dict:
    """선언에 지금 읽은 모델 목록을 더한 것이다. 목록을 읽는 동안 `wait` 초까지 기다린다."""
    catalog = MODEL_SOURCES[declaration["modelSource"]].catalog(declaration["modelIdPattern"], wait)
    return {**declaration, "models": catalog.models, "modelsRead": catalog.read, "omittedModels": catalog.omitted,
            "runtimeVersion": catalog.version}


def _plugin_source(declaration: dict):
    """설치할 provider 플러그인의 원본 폴더다. 없으면 None 이다. 우리가 만든 플러그인은 선언 폴더 안에 있다."""
    own = DECLARATION_ROOT / declaration["id"] / "plugin"
    if own.is_dir():
        return own
    raw = os.environ.get(PLUGIN_ROOT_ENV, "").strip()
    if not raw or not os.path.isabs(raw):
        return None
    source = pathlib.Path(raw) / declaration["plugin"]
    return source if source.is_dir() else None


def _model_providers_response():
    from starlette.responses import JSONResponse

    providers = [{**_with_models(value), "installable": _plugin_source(value) is not None}
                 for value in _load_declarations(DECLARATION_ROOT) if value.get("listed", True)]
    return JSONResponse({"providers": providers}, status_code=200)
