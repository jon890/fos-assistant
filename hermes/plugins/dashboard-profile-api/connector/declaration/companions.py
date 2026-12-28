"""`assistant.json` 의 `companions`(함께 연결하면 좋은 플러그인)를 읽는다.

형식 규칙은 `connectors/README.md` 의 「assistant.json」 표가 갖는다. 하나라도 틀리면 `start_use_case` 처럼 이 칸만 버리고 경고 한 줄을 남긴다.
적은 `id` 의 플러그인이 카탈로그에 있는지는 보지 않는다. Control Plane 이 응답할 때 없는 것을 뺀다.
"""

from ...common import logger
from ...connector_schema import CONNECTOR_ID_RE

COMPANION_MAX = 5
# 앞뒤 빈칸을 뺀 글자 수의 상한이다.
COMPANION_REASON_LIMIT = 80


def _checked(connector_id: str, declared) -> list[dict]:
    """선언 전체를 검사해 카탈로그 목록으로 바꾼다. 틀리면 ValueError 다."""
    if not isinstance(declared, list) or len(declared) > COMPANION_MAX:
        raise ValueError("%d개 이하의 배열이 아니다" % COMPANION_MAX)
    result, seen = [], {connector_id}
    for item in declared:
        if not isinstance(item, dict) or set(item) != {"id", "reason"}:
            raise ValueError("항목은 id 와 reason 을 가진 객체다")
        companion, reason = item["id"], item["reason"]
        if not isinstance(companion, str) or not CONNECTOR_ID_RE.fullmatch(companion):
            raise ValueError("id 가 올바르지 않다")
        if companion in seen:
            raise ValueError("id 가 겹치거나 자기 자신이다")
        if not isinstance(reason, str) or not reason.strip() or len(reason.strip()) > COMPANION_REASON_LIMIT:
            raise ValueError("reason 이 비었거나 문자열이 아니거나 %d자를 넘는다" % COMPANION_REASON_LIMIT)
        seen.add(companion)
        result.append({"id": companion, "reason": reason.strip()})
    return result


def _companions(connector_id: str, declared) -> list[dict]:
    """선언 순서의 목록이다. 선언하지 않았거나 틀리면 빈 목록이다. 로그에는 선언한 글을 넣지 않고 사유만 적는다."""
    if declared is None:
        return []
    try:
        return _checked(connector_id, declared)
    except ValueError as error:
        logger.warning("dashboard-profile-api: 플러그인 %r 의 companions 를 쓰지 않는다: %s", connector_id, error)
        return []
