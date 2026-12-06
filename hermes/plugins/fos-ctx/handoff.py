"""플러그인 도구 결과의 화면 넘기기 칸을 Control Plane 에 알린다.

계약의 정본은 fos-assistant `docs/adr/ADR-20261111-connector-handoff.md` 의 「결정」 과
`hermes/plugins/fos-ctx/README.md` 의 「화면 넘기기를 알린다」 다. 서비스 이름을 모른다. 결과 글이 정해 둔 모양일 때만 보낸다.
"""

from __future__ import annotations

import hashlib
import hmac
import json
import re
import sqlite3
import urllib.parse

from .connector_policy import POLICY_TIMEOUT, _post_json
from .context import CTX_VERSION, _read_token, logger, root_session, signing_key
from .tool_guard import guard_url

HANDOFF_VERSION = "v1-connector-handoff"
HANDOFF_PATH = "connector-handoff"
# 이 PR 이 받는 어휘다. Control Plane 의 `HandoffNeed` 와 같아야 한다. 모르는 값은 보내지 않는다.
NEEDS = frozenset({"login", "captcha", "device_check", "bot_check", "unexpected_page", "human_browser", "connection"})
# 탭 없이 보낼 수 있는 단계다. 사람이 브라우저를 쥐어 탭을 만들기 전에 거절된 호출(ADR-20261116 / browser-lock)과,
# 플러그인 연결 칸이 비었거나 서비스가 거절해 대화의 연결 카드로 받는 호출이다(in-chat-login 설계 「PR5 연결 칸을 대화에서 받기」).
TABLESS_NEEDS = frozenset({"human_browser", "connection"})
CODE_RE = re.compile(r"^[A-Z0-9_]{1,64}$")
# 로그인 넘기기는 Control Plane 이 저장한 로그인으로 다시 로그인하는 동안 기다린다. Hermes 의 hook callback 상한(기본 30초)보다 짧아야 한다.
# 넘기면 같은 manager 의 hook 이 60초 동안 억제된다(hermes/docs/contract/tool-hooks.md 「제한 시간」).
RELOGIN_TIMEOUT = 25.0
# report_handoff 의 결과다. 알리지 않았으면 빈 글이다.
REPORTED = "reported"
RELOGGED = "relogged"
LOGIN_CARD = "login_card"
# 다시 로그인한 뒤 모델이 받는 결과 글이다. 공통 실행 지침이 `<external-data>` 밖의 이 머리표를 Control Plane 의 판정으로 읽게 한다.
RELOGGED_RESULT = "[다시 로그인] 저장한 로그인으로 다시 로그인했다. 같은 도구를 같은 인자로 한 번 더 부른다."
# Control Plane 이 대화에 로그인 카드를 띄운 뒤 모델이 받는 결과 글이다. 플러그인 글의 「내 브라우저」 안내 대신 그 카드를 가리킨다.
# 사이트 이름을 넣지 않는다. 카드가 사이트를 보이고, 모델은 부른 도구로 사이트를 안다.
LOGIN_CARD_RESULT = (
    "[로그인 카드] 로그인 화면에서 멈춰 이 대화에 그 사이트의 로그인 카드를 띄웠다. 요청한 일은 아직 끝나지 않았고 결과가 없다. "
    "사용자에게 대화의 로그인 카드에서 로그인해 달라고 짧게 알린다. 「내 브라우저」 에서 로그인한 뒤 알려 달라고 하지 않는다. "
    "로그인을 마치면 이어 가라는 메시지가 오므로 그 전에는 같은 도구를 다시 부르지 않는다."
)
# 화면 입력 `tab` 의 `id` 와 같은 모양이다.
TAB_RE = re.compile(r"^[A-Za-z0-9]{1,128}$")


def sign_handoff(key: str, hermes_tool: str, root_session_id: str, session_id: str, tool_call_id: str,
                 code: str, need: str, tab) -> str:
    """화면 넘기기 알림의 서명을 소문자 16진수로 돌려준다. key 는 `_fos_ctx` 와 같다. 탭이 없으면 그 자리에 빈 글을 넣는다."""
    message = "\n".join([HANDOFF_VERSION, hermes_tool, root_session_id, session_id, tool_call_id, code, need, tab or ""])
    return hmac.new(key.encode("utf-8"), message.encode("utf-8"), hashlib.sha256).hexdigest()


def handoff_of(result: str):
    """결과 글에서 `(code, need, tab)` 을 꺼낸다. 정해 둔 모양이 아니면 None 이다. `TABLESS_NEEDS` 는 탭이 없을 수 있고 그때 tab 은 None 이다.

    받는 모양은 둘이다. 새 모양은 오류가 아닌 결과 `{"handoff": {"code", "need", "tab"}}` 이고, 옛 모양은 오류
    `{"error": {"code", "handoff": {"need", "tab"}}}` 다. 옛 모양은 Hermes 의 연속 실패 집계에 들어가므로 플러그인은
    새 모양을 낸다. 먼저 배포된 플러그인이 옛 모양을 내는 동안 받으려고 남긴다.
    Hermes 는 MCP 결과를 `{"result": "<플러그인 글>"}`, `isError` 결과를 `{"error": "<플러그인 글>"}` 로 바꾸므로
    바깥 칸이 글이면 한 번 더 읽는다.
    """
    try:
        parsed = json.loads(result)
        if isinstance(parsed, dict):
            for key in ("result", "error"):
                if isinstance(parsed.get(key), str):
                    parsed = json.loads(parsed[key])
                    break
    except ValueError:
        return None
    if not isinstance(parsed, dict):
        return None
    if isinstance(parsed.get("handoff"), dict):
        found = parsed["handoff"]
        code = found.get("code")
    elif isinstance(parsed.get("error"), dict) and isinstance(parsed["error"].get("handoff"), dict):
        found = parsed["error"]["handoff"]
        code = parsed["error"].get("code")
    else:
        return None
    need, tab = found.get("need"), found.get("tab")
    tab_ok = (isinstance(tab, str) and TAB_RE.fullmatch(tab)) or (tab is None and need in TABLESS_NEEDS)
    if not (isinstance(code, str) and CODE_RE.fullmatch(code) and need in NEEDS and tab_ok):
        return None
    return code, need, tab


def handoff_url() -> str:
    """알릴 주소다. 플러그인 정책 주소의 마지막 조각을 바꾼 것이고, 없거나 http(s) 가 아니면 빈 글이다."""
    guard = guard_url()
    return urllib.parse.urljoin(guard, HANDOFF_PATH) if guard else ""


def report_handoff(tool_name: str, result, session_id, tool_call_id) -> str:
    """결과에 넘기기 칸이 있으면 한 번 알린다. 알렸으면 `REPORTED`, Control Plane 이 다시 로그인했으면 `RELOGGED`,
    대화에 로그인 카드를 띄웠으면 `LOGIN_CARD`, 아니면 빈 글이다.

    실패는 로그만 남기고 결과를 바꾸지 않는다. 카드가 뜨지 않아도 모델은 결과의 안내 글을 받아 사람에게 「내 브라우저」 에서 풀어 달라고 안내한다.
    로그인 넘기기는 `relogin: true` 를 더하고 `RELOGIN_TIMEOUT` 까지 응답을 기다린다. 이 칸은 서명하지 않는다. 옛 Control Plane 은 모르는 칸을
    무시하고 `{}` 로 답해 지금 동작이다(rule-66). `login_card` 답도 같다. 옛 Control Plane 은 그 칸을 보내지 않아 결과는 그대로다.
    """
    try:
        found = handoff_of(result) if isinstance(result, str) else None
        if found is None or not session_id or not tool_call_id:
            return ""
        url, token = handoff_url(), _read_token()
        if not url or not token:
            logger.warning("fos-ctx: 화면 넘기기를 알릴 주소나 토큰이 없다")
            return ""
        try:
            root = root_session(session_id)
        except sqlite3.Error as exc:
            logger.warning("fos-ctx: state.db 에서 루트 session 을 찾지 못했다: %s", type(exc).__name__)
            root = session_id
        code, need, tab = found
        body = {
            "v": CTX_VERSION, "root_session_id": root, "session_id": session_id, "tool_call_id": tool_call_id,
            "hermes_tool": tool_name, "code": code, "need": need,
            "sig": sign_handoff(signing_key(token), tool_name, root, session_id, tool_call_id, code, need, tab),
        }
        # 탭 없는 넘기기는 칸을 뺀다. 옛 Control Plane 은 이 알림을 거절하고 카드만 뜨지 않는다(전환 배포, rule-66).
        if tab is not None:
            body["tab"] = tab
        login = need == "login"
        if login:
            body["relogin"] = True
        status, answer = _post_json(url, body, token, RELOGIN_TIMEOUT if login else POLICY_TIMEOUT)
        if status != 200:
            logger.warning("fos-ctx: 화면 넘기기 알림이 받아지지 않았다: HTTP %d", status)
            return ""
        if login and isinstance(answer, dict):
            if answer.get("relogged") is True:
                return RELOGGED
            if answer.get("login_card") is True:
                return LOGIN_CARD
        return REPORTED
    except Exception as exc:  # noqa: BLE001 - 알리지 못해도 결과는 그대로 간다
        # 예외 본문에 비밀값이 섞일 수 있어 종류만 남긴다.
        logger.warning("fos-ctx: 화면 넘기기를 알리지 못했다: %s", type(exc).__name__)
        return ""
