"""아침 브리핑에 쓰는 플러그인 선언을 읽는다."""


def _briefing(declared: dict, tools: dict) -> dict:
    """카탈로그와 호출 허용 목록에 넣을 브리핑 선언을 검사한다."""
    briefing = declared["briefing"]
    if declared["schema"] != 2 or not isinstance(briefing, dict) or not briefing or briefing.keys() - {"tool", "instruction"}:
        raise ValueError("브리핑 선언 형식이 올바르지 않다")
    result = {}
    if "tool" in briefing:
        tool = briefing["tool"]
        policy = tools.get(tool) if isinstance(tool, str) else None
        if policy is None or policy["risk"] != "READ" or policy["approval"] != "none":
            raise ValueError("브리핑 도구에는 승인 없는 읽기 정책이 필요하다")
        result["tool"] = tool
    if "instruction" in briefing:
        instruction = briefing["instruction"]
        if not isinstance(instruction, str) or not 1 <= len(instruction.strip()) <= 500:
            raise ValueError("브리핑 안내는 1자 이상 500자 이하의 글이어야 한다")
        result["instruction"] = instruction.strip()
    return result
