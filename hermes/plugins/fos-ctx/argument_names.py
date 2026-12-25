# 코드 규칙: rule-63, rule-65. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
"""플러그인 도구를 틀린 인자로 부른 결과에 맞는 인자 이름을 덧붙인다.

플러그인 서버는 모르는 인자를 버리고 입력 오류 코드만 돌려준다. Hermes 는 내장 도구에만 맞는 이름을 알려 준다. 그래서 모델은 무엇을 고칠지
모른 채 그 도구를 포기한다. 도구가 등록한 입력 스키마의 이름과 부른 인자의 이름을 비교해 알린다. 인자의 값은 비밀일 수 있어 적지 않는다.
"""

from __future__ import annotations

import json
import re

from .next_step import alternative

# 플러그인은 입력 오류 코드를 이 글로 끝낸다(connectors/README.md 의 「MCP 서버」).
INPUT_ERROR_SUFFIX = "_INVALID_INPUT"
# 결과에 옮겨도 되는 인자 이름이다. 문장이나 긴 값이 이름 자리에 와도 옮기지 않는다.
_NAME = re.compile(r"[A-Za-z][A-Za-z0-9_.-]{0,39}")
# fos-ctx 가 넣는 인자(`_fos_ctx`, `_fos_payment`, `_fos_credential`)의 머리다. 모델이 쓴 이름이 아니다.
_OWN_PREFIX = "_fos_"
# 이 조건이 루트에 있으면 `properties` 가 받는 인자 전부가 아니다. Hermes 의 `arg_validation` 과 같은 목록이다.
_OPEN_ROOT = ("anyOf", "oneOf", "allOf", "$ref", "patternProperties")
_MAX_NAMES = 40


def _declared_names(tool_name: str) -> list[str] | None:
    """그 도구가 등록한 인자 이름이다. 등록을 찾지 못했거나 이름을 다 적지 않은 스키마면 None 이다."""
    from tools.registry import registry

    entry = registry.get_entry(tool_name)
    parameters = entry.schema.get("parameters") if entry is not None else None
    if not isinstance(parameters, dict) or parameters.get("additionalProperties") or any(key in parameters for key in _OPEN_ROOT):
        return None
    properties = parameters.get("properties", {})
    return [name for name in properties if not name.startswith(_OWN_PREFIX)] if isinstance(properties, dict) else None


def _input_refused(result: str) -> bool:
    """플러그인이 입력 오류 코드로 거절한 결과인가. Hermes 가 `{"error": "<글>"}` 로 바꾼 모양과 바꾸지 않은 모양을 읽는다."""
    payload = result
    for _ in range(3):
        if isinstance(payload, str):
            try:
                payload = json.loads(payload)
            except (ValueError, RecursionError):
                return False
        if not isinstance(payload, dict):
            return False
        code = payload.get("code")
        if isinstance(code, str):
            return code.endswith(INPUT_ERROR_SUFFIX)
        payload = payload.get("error")
    return False


def _listed(names: list[str]) -> str:
    shown = [name for name in names if _NAME.fullmatch(name)][:_MAX_NAMES]
    hidden = len(names) - len(shown)
    return ", ".join(shown + (["그 밖 %d개" % hidden] if hidden else []))


def argument_guidance(tool_name: str, args, result: str) -> str | None:
    """덧붙일 안내다. 인자 이름이 모두 맞고 입력 오류도 아니면 None 이다.

    다시 부르라는 말은 입력 오류로 거절된 호출에만 쓴다. 다른 결과는 이미 실행됐을 수 있어, 쓰기를 두 번 하게 만들지 않는다.
    """
    refused = _input_refused(result)
    given = [name for name in args if isinstance(name, str) and not name.startswith(_OWN_PREFIX)] if isinstance(args, dict) else []
    if not given and not refused:
        return None
    declared = _declared_names(tool_name)
    if declared is None:
        return None
    unknown = [name for name in given if name not in declared]
    if not unknown and not refused:
        return None
    lines = ["이 도구에 없는 인자: %s. 그 값은 쓰이지 않았을 수 있다." % _listed(unknown)] if unknown else []
    lines.append("이 도구의 인자: %s." % (_listed(declared) or "없음"))
    text = " ".join(lines)
    if not refused:
        return text
    return alternative("입력이 맞지 않아 실행하지 않았다. " + text, "위 이름으로 인자를 고쳐 한 번 다시 부른다. 값의 형식을 모르면 tool_describe 로 이 도구의 설명을 먼저 읽는다")
