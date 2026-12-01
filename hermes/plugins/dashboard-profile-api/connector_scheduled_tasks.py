"""`assistant.json` 의 `scheduled_tasks`(정기 작업)를 읽는다.

형식 규칙은 `hermes/connectors/README.md` 의 「정기 작업 선언」 이 갖는다. 틀린 항목은 그 항목만 빼고 경고 한 줄을 남긴다.
cron 은 칸이 다섯인지만 본다. 뜻은 Control Plane 이 작업을 만들 때 검사한다(`docs/features/proactive/spending-review/design.md` 의 「정기 작업 선언」).
"""

import re

from .common import logger

TASK_ID_RE = re.compile(r"^[a-z0-9][a-z0-9-]{0,39}$")
TASK_MAX = 3
TASK_KEYS = frozenset({"id", "title", "instruction", "cron", "skill"})
# 칸마다 앞뒤 빈칸을 뺀 글자 수의 상한이다. 지시의 상한은 Control Plane 의 `Task.INSTRUCTION_MAX` 와 같다.
TASK_LIMITS = {"title": 40, "instruction": 8000, "cron": 100, "skill": 64}


def _text(item: dict, key: str) -> str:
    """필수 칸 하나를 읽는다. 틀리면 ValueError 다."""
    value = item.get(key)
    if not isinstance(value, str):
        raise ValueError("%s 칸이 없거나 문자열이 아니다" % key)
    value = value.strip()
    if not value or len(value) > TASK_LIMITS[key]:
        raise ValueError("%s 칸이 비었거나 %d자를 넘는다" % (key, TASK_LIMITS[key]))
    return value


def _scheduled_task(item, skills: set) -> dict:
    """항목 하나를 검사해 카탈로그 항목으로 바꾼다. 틀리면 ValueError 다."""
    if not isinstance(item, dict):
        raise ValueError("항목이 객체가 아니다")
    if set(item) - TASK_KEYS:
        raise ValueError("모르는 칸이 있다")
    if not isinstance(item.get("id"), str) or not TASK_ID_RE.match(item["id"]):
        raise ValueError("id 가 올바르지 않다")
    result = {"id": item["id"], **{key: _text(item, key) for key in ("title", "instruction", "cron", "skill")}}
    if len(result["cron"].split()) != 5:
        raise ValueError("cron 이 다섯 칸이 아니다")
    if result["skill"] not in skills:
        raise ValueError("skill 이 이 플러그인의 스킬이 아니다")
    return result


def _scheduled_tasks(connector_id: str, declared, skills: set) -> list[dict]:
    """선언 순서대로 검사를 통과한 정기 작업이다. 선언하지 않았으면 빈 목록이다.

    `skills` 는 그 플러그인이 설치하는 스킬 이름이다. 로그에는 지시 글을 넣지 않고 순서와 사유만 적는다.
    """
    if declared is None:
        return []
    if not isinstance(declared, list):
        logger.warning("dashboard-profile-api: 플러그인 %r 의 scheduled_tasks 가 배열이 아니라 쓰지 않는다", connector_id)
        return []
    accepted, seen = [], set()
    for index, item in enumerate(declared):
        try:
            task = _scheduled_task(item, skills)
            if task["id"] in seen:
                raise ValueError("id 가 겹친다")
        except ValueError as error:
            logger.warning("dashboard-profile-api: 플러그인 %r 의 %d번째 정기 작업을 뺐다: %s", connector_id, index + 1, error)
            continue
        seen.add(task["id"])
        accepted.append(task)
    if len(accepted) > TASK_MAX:
        logger.warning("dashboard-profile-api: 플러그인 %r 의 정기 작업이 %d개를 넘어 앞 %d개만 쓴다",
                       connector_id, TASK_MAX, TASK_MAX)
        accepted = accepted[:TASK_MAX]
    return accepted
