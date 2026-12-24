"""`assistant.json` 의 `use_cases`(사용 사례 카드)를 읽는다.

형식 규칙은 `connectors/README.md` 의 「사용 사례 선언」 이 갖는다. 틀린 사례는 그 사례만 빼고 경고 한 줄을 남긴다.
사례 하나의 오타로 플러그인 전체가 카탈로그에서 빠지지 않게 하려는 것이다(`docs/features/chat/single-chat-ui/design.md` 의 DECISION21).
"""

import re

from ...common import logger

USE_CASE_ID_RE = re.compile(r"^[a-z0-9][a-z0-9-]{0,63}$")
USE_CASE_MAX = 8
USE_CASE_KEYS = frozenset({"id", "title", "prompt", "description", "category", "icon", "steps"})
# 범주와 아이콘은 이름만 본다. 어느 이름을 알아보는지는 화면이 정하고, 모르는 이름은 화면이 「그 밖」 과 기본 아이콘으로 보인다.
USE_CASE_NAME_RE = re.compile(r"[a-z0-9][a-z0-9-]{0,39}")
# 칸마다 앞뒤 빈칸을 뺀 글자 수의 상한이다. 필수 칸은 비어 있으면 안 된다.
USE_CASE_LIMITS = {"title": 40, "prompt": 300, "description": 80}
# 「이렇게 할게요」 단계의 수와 하나의 글자 수 상한이다. 번호는 화면과 시작 글이 붙인다(docs/features/agent/task-catalog/design.md).
USE_CASE_STEPS_MIN, USE_CASE_STEPS_MAX, USE_CASE_STEP_LIMIT = 2, 4, 40


def _text(item: dict, key: str, required: bool):
    """칸 하나를 읽는다. 없으면 None, 틀리면 ValueError 다."""
    if key not in item:
        if required:
            raise ValueError("%s 칸이 없다" % key)
        return None
    value = item[key]
    if not isinstance(value, str):
        raise ValueError("%s 칸이 문자열이 아니다" % key)
    value = value.strip()
    if not value or len(value) > USE_CASE_LIMITS[key]:
        raise ValueError("%s 칸이 비었거나 %d자를 넘는다" % (key, USE_CASE_LIMITS[key]))
    return value


def _steps(value) -> list[str]:
    """`steps` 칸을 읽는다. 문자열 2개에서 4개이고 하나에 앞뒤 빈칸을 뺀 40자까지다. 틀리면 ValueError 다."""
    if not isinstance(value, list) or not USE_CASE_STEPS_MIN <= len(value) <= USE_CASE_STEPS_MAX:
        raise ValueError("steps 가 %d개에서 %d개의 배열이 아니다" % (USE_CASE_STEPS_MIN, USE_CASE_STEPS_MAX))
    steps = []
    for step in value:
        if not isinstance(step, str) or not step.strip() or len(step.strip()) > USE_CASE_STEP_LIMIT:
            raise ValueError("steps 의 단계가 비었거나 문자열이 아니거나 %d자를 넘는다" % USE_CASE_STEP_LIMIT)
        steps.append(step.strip())
    return steps


def _use_case(item) -> dict:
    """사례 하나를 검사해 카탈로그 항목으로 바꾼다. 틀리면 ValueError 다."""
    if not isinstance(item, dict):
        raise ValueError("사례가 객체가 아니다")
    if set(item) - USE_CASE_KEYS:
        raise ValueError("모르는 칸이 있다")
    if not isinstance(item.get("id"), str) or not USE_CASE_ID_RE.match(item["id"]):
        raise ValueError("id 가 올바르지 않다")
    result = {"id": item["id"], "title": _text(item, "title", True), "prompt": _text(item, "prompt", True)}
    description = _text(item, "description", False)
    if description is not None:
        result["description"] = description
    for key in ("category", "icon"):
        if key not in item:
            continue
        if not isinstance(item[key], str) or not USE_CASE_NAME_RE.fullmatch(item[key]):
            raise ValueError("%s 가 올바르지 않다" % key)
        result[key] = item[key]
    if "steps" in item:
        result["steps"] = _steps(item["steps"])
    return result


def _use_cases(connector_id: str, declared) -> list[dict]:
    """선언 순서대로 검사를 통과한 사례다. 선언하지 않았으면 빈 목록이다.

    로그에는 사례의 글을 넣지 않고 순서와 사유만 적는다.
    """
    if declared is None:
        return []
    if not isinstance(declared, list):
        logger.warning("dashboard-profile-api: 플러그인 %r 의 use_cases 가 배열이 아니라 쓰지 않는다", connector_id)
        return []
    accepted, seen = [], set()
    for index, item in enumerate(declared):
        try:
            case = _use_case(item)
            if case["id"] in seen:
                raise ValueError("id 가 겹친다")
        except ValueError as error:
            logger.warning("dashboard-profile-api: 플러그인 %r 의 %d번째 사례를 뺐다: %s", connector_id, index + 1, error)
            continue
        seen.add(case["id"])
        accepted.append(case)
    if len(accepted) > USE_CASE_MAX:
        logger.warning("dashboard-profile-api: 플러그인 %r 의 사례가 %d개를 넘어 앞 %d개만 쓴다",
                       connector_id, USE_CASE_MAX, USE_CASE_MAX)
        accepted = accepted[:USE_CASE_MAX]
    return accepted


def _start_use_case(connector_id: str, declared, use_cases: list[dict]) -> str | None:
    """`start_use_case` 가 고른 사례의 `id` 다. 선언하지 않았으면 None 이다.

    연결 완료 안내의 시작 단추가 그 사례의 제목과 글을 쓴다(`docs/features/connectors/career-evidence/design.md` 의 「시작 단추」).
    문자열이 아니거나 검사를 통과한 사례의 `id` 가 아니면 이 칸만 버리고 경고 한 줄을 남긴다.
    """
    if declared is None:
        return None
    if isinstance(declared, str) and any(case["id"] == declared for case in use_cases):
        return declared
    logger.warning("dashboard-profile-api: 플러그인 %r 의 start_use_case 가 사례의 id 가 아니라 쓰지 않는다", connector_id)
    return None


def _declared_use_cases(connector_id: str, declared: dict | None) -> tuple[list[dict], str | None]:
    """사례와 시작 사례다. 선언 파일이 없는 표준 플러그인(`declared` 가 None)은 둘 다 두지 못한다."""
    if declared is None:
        return [], None
    cases = _use_cases(connector_id, declared.get("use_cases"))
    return cases, _start_use_case(connector_id, declared.get("start_use_case"), cases)
