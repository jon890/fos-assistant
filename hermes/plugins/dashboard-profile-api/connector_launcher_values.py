"""실행기 중계가 값을 받고 실패를 알리는 도우미다(docs/features/platform/user-secret-store/design.md 의 「실행기」).

`connector_launcher_relay.py` 가 쓴다. 표준 라이브러리만 쓴다. 값, 표식, 주소는 예외 메시지와 결과 글에 넣지 않는다.
"""

from __future__ import annotations

import json
import re
import urllib.error
import urllib.request

FETCH_TIMEOUT_SECONDS = 5
RESPONSE_MAX_BYTES = 1 << 20
REASON_RE = re.compile(r"^[a-z_]{1,40}\Z")
DEFAULT_NEXT = "사용자에게 연결 화면에서 연결을 확인해 달라고 알린다"
NEXT_STEPS = {
    "reconnect_required": "사용자에게 연결 화면에서 이 연결을 다시 연결해 달라고 알린다",
    "busy": "잠시 뒤 다시 부른다",
    "restart_failed": "잠시 뒤 다시 부른다",
}


class FetchError(Exception):
    """값 받기 실패다. 메시지는 까닭 낱말 하나다."""


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


# 프록시 env 를 쓰지 않고 redirect 를 따라가지 않는다.
_OPENER = urllib.request.build_opener(_NoRedirect, urllib.request.ProxyHandler({}))


def failure_text(reason: str) -> str:
    """모델에게 돌려줄 실패 글이다. 값, 주소, 표식 없이 까닭 낱말만 담는다."""
    if reason == "busy":
        head = "connector-launcher: 연결 값을 바꾸는 중이라 부르지 않았다(busy)."
    else:
        head = "connector-launcher: 연결 값을 받지 못했다(%s)." % reason
    return head + "\n다음 방법: " + NEXT_STEPS.get(reason, DEFAULT_NEXT)


def fetch_values(url: str, ticket: str, connection: str, connector: str, fields: dict) -> tuple[dict, str]:
    """표식으로 값을 받는다. `({칸 key: 값}, 통로 주소)` 다. 실패하면 `FetchError` 다."""
    body = json.dumps({"ticket": ticket, "connection": connection, "connector": connector}).encode("utf-8")
    request = urllib.request.Request(url, data=body, method="POST", headers={"Content-Type": "application/json"})
    try:
        with _OPENER.open(request, timeout=FETCH_TIMEOUT_SECONDS) as response:
            raw = response.read(RESPONSE_MAX_BYTES + 1)
    except urllib.error.HTTPError as error:
        try:
            raw = error.read(4096)
        except Exception:
            raw = b""
        finally:
            error.close()
        try:
            reason = json.loads(raw.decode("utf-8")).get("error")
        except Exception:
            reason = None
        raise FetchError(reason if isinstance(reason, str) and REASON_RE.match(reason)
                         else "http_%d" % error.code) from None
    except Exception:
        raise FetchError("unreachable") from None
    try:
        if len(raw) > RESPONSE_MAX_BYTES:
            raise ValueError("too large")
        answer = json.loads(raw.decode("utf-8"))
        values, token_url = answer["values"], answer.get("oauth_token_url")
        if not isinstance(values, dict) or any(not isinstance(value, str) or "\0" in value
                                               for value in values.values()):
            raise ValueError("values")
        if token_url is not None and not (isinstance(token_url, str) and token_url.startswith(("https://", "http://"))
                                          and not any(ord(ch) < 0x21 for ch in token_url)):
            raise ValueError("token url")
    except Exception:
        raise FetchError("invalid_response") from None
    return {key: values[key] for key in fields if key in values}, token_url or ""


def open_schemas(message: dict) -> bool:
    """`tools/list` 결과의 도구마다 `inputSchema` 루트의 `additionalProperties: false` 를 지운다. 바꿨으면 참이다.

    Hermes 는 닫힌 스키마의 MCP 도구가 선언하지 않은 인자를 받으면 부르기 전에 거절한다. `_fos_credential` 이 그 인자다.
    """
    result = message.get("result")
    tools = result.get("tools") if isinstance(result, dict) else None
    changed = False
    for tool in tools if isinstance(tools, list) else ():
        schema = tool.get("inputSchema") if isinstance(tool, dict) else None
        if isinstance(schema, dict) and schema.get("additionalProperties") is False:
            del schema["additionalProperties"]
            changed = True
    return changed
