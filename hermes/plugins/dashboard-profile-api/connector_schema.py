"""플러그인 manifest 와 소유 기록이 함께 쓰는 형식 규칙이다."""

from __future__ import annotations

import re


# 요청은 이름만 받는다. 실행 정의는 플러그인 checkout 의 manifest 가 소유한다.
# 플러그인 이름과 plugin 디렉터리를 묶은 JSON 을 대시보드 프로세스의 환경 변수로 받는다. 묶음 루트의 플러그인보다 앞선다.
# 근거는 ADR-041 이 갖는다.
CONNECTOR_ROOTS_ENV = "FOS_ASSISTANT_CONNECTOR_ROOTS"


# 플러그인 MCP 서버를 실행할 파일의 절대 경로다. 운영 목록 항목에 `command` 가 없을 때 쓴다.
CONNECTOR_COMMAND_ENV = "FOS_ASSISTANT_CONNECTOR_COMMAND"


# 배포한 플러그인 묶음의 루트다. 바로 아래 디렉터리가 플러그인 하나이고, 환경 변수 목록에 없어도 운영 목록에 든다.
CONNECTOR_AGENT_ROOT_ENV = "FOS_ASSISTANT_CONNECTOR_AGENT_ROOT"


CONNECTOR_STATE = ".fos-connectors.json"


# 소유 기록 항목이 명시해야 하는 설치 방식이다.
BIND_MODE = "bind"

# `assistant.json` 의 `link_kind` 로 받는 값이다. `own` 은 직접 만든 서비스라 연결 화면 카드가 "서비스 열기" 로 보인다. 그 밖의 값은 `service` 로 읽는다. Control Plane 의 `ConnectorAppearance` 와 같은 목록이다.
LINK_KINDS = ("service", "project", "own")


CONNECTOR_SKILL_PARTS = ("references", "templates")


# 플러그인 스킬 하나의 상한이다. Control Plane 이 올린 스킬에 거는 제한과 같다.
# 그 값은 `SkillService` 의 `MAX_FILES` 와 `MAX_CHARS_PER_FILE` 이 갖는다. 바꾸면 함께 고친다.
CONNECTOR_SKILL_MAX_FILES = 20


CONNECTOR_SKILL_MAX_CHARS = 100_000


# `assistant.json` 의 형식 규칙이다. `connectors/README.md` 의 「assistant.json」 표와 같다.
CONNECTOR_ID_RE = re.compile(r"^[a-z0-9][a-z0-9-]{0,63}$")


# 연결 id 다. Control Plane 의 연결 번호 앞에 `c` 를 붙인다. 바인딩 소유 기록과 요청 본문의 `vault` 칸이 이 모양이다.
VAULT_ID_RE = re.compile(r"^c[1-9][0-9]{0,18}\Z")


FIELD_KEY_RE = re.compile(r"^[a-z][a-z0-9_]{0,31}$")


ENV_NAME_RE = re.compile(r"^[A-Za-z_][A-Za-z0-9_]{0,127}$")


# 원격 MCP 서버의 헤더 값 모양이다. 필수 칸 하나의 참조나 그 앞에 `Bearer ` 를 붙인 것만 받는다(ADR-20261026 remote-mcp-plugin).
# 리터럴 비밀값을 플러그인 파일에 두는 길을 막는다. 이름 글자는 `ENV_NAME_RE` 와 같다.
REMOTE_HEADER_VALUE_RE = re.compile(r"^(Bearer )?\$\{([A-Za-z_][A-Za-z0-9_]{0,127})\}$")


# 원격 MCP 서버의 헤더 이름이다. HTTP 토큰 글자만 받는다.
REMOTE_HEADER_NAME_RE = re.compile(r"^[!#$%&'*+.^_`|~0-9A-Za-z-]{1,128}$")


# 원격 MCP 서버에서 받지 않는 `assistant.json` 선언이다. 모두 자식 프로세스의 env 로 값을 건네는 선언이다.
REMOTE_FORBIDDEN_KEYS = ("operator_env", "owner_attachments_env", "owner_output_env", "owner_browser_env",
                         "snapshot", "execution_guard")


# 바인딩 주인의 첨부 디렉터리를 받을 env 이름이다(ADR-20261007 connector-owner-attachments).
OWNER_ATTACHMENTS_ENV_RE = re.compile(r"^[A-Z][A-Z0-9_]{0,63}$")


# 그 env 에 설치가 넣는 값의 끝 모양이다. `<attachment_agent_root>/users/<SHA-256 16진수>` 다.
OWNER_ATTACHMENTS_VALUE_RE = re.compile(r"^/[^$\0\r\n]*/users/[0-9a-f]{64}$")


# 플러그인 출력 디렉터리를 받을 env 에 설치가 넣는 값의 끝 모양이다.
# `<connector_output_root>/users/<SHA-256 16진수>/<profile>/<플러그인 id>` 다(ADR-20261008 connector-output-files).
OWNER_OUTPUT_VALUE_RE = re.compile(r"^/[^$\0\r\n]*/users/[0-9a-f]{64}/[^/$\0\r\n]+/[^/$\0\r\n]+$")


# 사용자 브라우저 중계 주소를 받을 env 에 설치와 확인 호출이 넣는 값의 모양이다.
# 이전 서버 요청과 옛 설치 기록의 중계 주소 형식을 확인할 때만 쓴다.
OWNER_BROWSER_VALUE_RE = re.compile(r"^https?://[A-Za-z0-9.-]{1,253}(:[0-9]{1,5})?(/[A-Za-z0-9._~-]{1,128}){1,8}$")


# 로그인 안내에 쓸 주소의 상한이다.
OWNER_BROWSER_LOGIN_URL_MAX_CHARS = 512


TOOL_NAME_RE = re.compile(r"^[A-Za-z0-9_.-]{1,128}$")


SERVER_NAME_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$")


ERROR_WORDS = frozenset({"credential_rejected", "forbidden", "invalid_input", "unavailable", "outcome_unknown"})


# 쓰기를 보냈는데 됐는지 모른다는 어휘다. 실행 경로만 504 로 답하고 `call` 은 `unavailable` 로 읽는다.
OUTCOME_UNKNOWN = "outcome_unknown"


# `errors` 표의 오류 코드 형식이다. 승인한 호출의 실행 경로가 이 코드를 Control Plane 에 그대로 넘긴다(ADR-092).
ERROR_CODE_RE = re.compile(r"[A-Z][A-Z0-9_]{0,63}")


# `errors` 표의 객체 항목이 고를 수 있는 복구 어휘다. 플러그인은 글을 쓰지 않고 어휘만 고른다.
# Control Plane 의 `ConnectorRecovery` 와 같다. 한쪽을 바꾸면 다른 쪽도 바꾼다.
ERROR_RECOVERIES = frozenset({"recheck", "reconnect", "fix_input", "retry_later", "workaround"})


# 오류 하나가 넘길 수 있는 세부 칸의 수와 정수 값의 절댓값 상한이다. Control Plane 이 같은 상한으로 다시 본다.
ERROR_DETAILS_MAX = 4


# `outcome_unknown` 객체 항목의 `retry_key` 이름과 그 칸 값의 형식이다(ADR-20261013 unknown-retry-key).
# 값은 플러그인이 만든 UUID 같은 식별자만 받는다. 공백과 `@`, 따옴표가 든 글은 받지 않아 오류 원문이나 개인 정보가 이 길로 가지 못한다.
# Control Plane 의 `ConnectorUnknownDetail` 과 같다. 한쪽을 바꾸면 다른 쪽도 바꾼다.
RETRY_KEY_RE = re.compile(r"[A-Za-z][A-Za-z0-9_]{0,31}")


RETRY_VALUE_RE = re.compile(r"[A-Za-z0-9][A-Za-z0-9_-]{0,63}")


# `assistant.json` 의 `toolsets` 가 열 수 있는 내장 toolset 이다. 읽기 전용 이미지 도구만 둔다(ADR-044).
# 셸, 파일, 기억, 스킬, 위임 도구는 manifest 로 열리지 않는다.


# `assistant.json` 의 `schema: 2` 가 도구마다 선언하는 위험도와 승인 방식이다(ADR-049).
# 표는 `docs/features/connectors/connector-policy/flow.md` 의 「도구 정책」 과 같다.
# `PURCHASE` 는 결제 직전까지 가는 구매 도구다(ADR-20261113 / purchase-checkout). `FINANCIAL` 처럼 모델 목록에서 빼고 일반 실행을 받지 않는다.
TOOL_RISKS = ("READ", "SENSITIVE", "WRITE", "DESTRUCTIVE", "FINANCIAL", "PURCHASE")


# 느슨한 것에서 엄격한 것의 순서다. 하한 비교가 이 순서의 자리를 쓴다.
TOOL_APPROVALS = ("none", "required", "always")


# `assistant.json` 의 `default_tool_policy` 가 받는 값이다. `tools` 에 없는 도구를 거절(`deny`)하거나 호출마다 묻는다(`ask`).
# 선언하지 않은 도구를 승인 없이 열어 주는 값은 두지 않는다.
DEFAULT_TOOL_POLICIES = ("deny", "ask")


# 위험도마다 (`approval` 이 없을 때의 기본값, 선언이 내려갈 수 없는 하한) 이다.
TOOL_RISK_DEFAULTS = {"READ": ("none", "none"), "SENSITIVE": ("required", "required"),
                      "WRITE": ("required", "none"), "DESTRUCTIVE": ("always", "always"),
                      "FINANCIAL": ("always", "always"), "PURCHASE": ("always", "always")}


TOOL_TITLE_MAX_CHARS = 80

# `tools.<이름>.scheduled_write.ask` 의 상한이다. 카드 한 줄에 보일 문장이다. Control Plane 의 `ConnectorScheduledWrite` 와 같다.
SCHEDULED_WRITE_ASK_MAX_CHARS = 120

# 승인 인자 표시 이름의 공통 상한이다. 정책과 실행 인자에는 쓰지 않는다.
TOOL_ARG_LABELS_MAX = 64
TOOL_ARG_LABEL_MAX_CHARS = 80
TOOL_ARG_LABELS_MAX_BYTES = 16384


# `tools.<이름>.identifiers` 가 가리키는 인자 이름이다(ADR-089). 도구 인자 객체의 맨 위 칸만 가리킨다.
# 31자까지다. 32자 이상인 이름은 Control Plane 이 키 이름 자체를 긴 덩어리로 보고 가린다.
TOOL_IDENTIFIER_RE = re.compile(r"[A-Za-z_][A-Za-z0-9_]{0,30}")


# 비밀 키로 읽히는 인자 이름이다. Control Plane 의 `SecretKeyNames` 의 `SECRET_KEYS` 와 `isSecretKey` 와 같다.
# 한쪽을 바꾸면 다른 쪽도 바꾼다. 어긋나도 Control Plane 이 그 칸을 다시 가리므로 비밀이 보이지는 않는다.
SECRET_ARGUMENT_NAMES = frozenset({"token", "secret", "password", "passwd", "apikey", "authorization", "cookie",
                                   "credential", "credentials", "privatekey", "accesskey", "clientsecret"})


SECRET_ARGUMENT_SUFFIXES = ("token", "secret", "password", "privatekey")


# Hermes 가 MCP 도구의 등록 이름에 허용하는 길이다. 넘으면 앞부분에 해시를 붙여 줄인다.
HERMES_TOOL_NAME_MAX_CHARS = 64


# 서버 이름으로 계산한 등록 이름의 앞부분(`mcp__<서버>__`)이 넘지 못하는 길이다.
# 앞부분이 길면 등록 이름이 잘릴 때 앞부분까지 잘려, Control Plane 이 그 서버의 도구임을 알아보지 못한다.
HERMES_TOOL_PREFIX_MAX_CHARS = 40


# 설치가 연결용 profile 의 `SOUL.md` 에 쓰는 스킬 본문의 상한이다. Control Plane 의 성격 본문 상한과 같다.


# `.mcp.json` 의 인자가 plugin 디렉터리를 가리키는 자리다. 그 밖의 치환은 받지 않는다.
PLUGIN_ROOT_REF = "${CLAUDE_PLUGIN_ROOT}"


# 플러그인 카드의 `icon` 과 `link` 규칙이다. `connectors/README.md` 의 「아이콘과 링크」 와 같다(ADR-20261008 connector-card).
ICON_PATH_RE = re.compile(r"^[A-Za-z0-9_][A-Za-z0-9_./-]{0,127}$")


ICON_MAX_BYTES = 32 * 1024


ICON_MEDIA_TYPES = {".svg": "image/svg+xml", ".png": "image/png"}


PNG_SIGNATURE = b"\x89PNG\r\n\x1a\n"


LINK_MAX_CHARS = 500


# 링크 모양이다. Control Plane 이 같은 식을 `matches()` 로 쓰므로 여기서는 `fullmatch` 로 쓴다.
# URL 해석기는 언어마다 받는 범위가 달라 쓰지 않는다. 식을 바꾸면 Control Plane 의 식도 함께 바꾼다.
LINK_RE = re.compile(
    r"^https://[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*"
    r"(?::[0-9]{1,5})?(?:[/?#](?:[A-Za-z0-9\-._~!$&'()*+,;=:@/?#]|%[0-9A-Fa-f]{2})*)?$"
)


# 이 금지 목록은 `<img>` 앞의 두 번째 선이다(ADR-20261008 connector-card). Control Plane 의 같은 식과 같아야 한다.
# `re.ASCII` 로 공백과 대소문자 무시를 ASCII 기준으로 둔다. Java 정규식의 기본 동작과 같게 하기 위해서다.
SVG_FORBIDDEN_RE = re.compile(
    r"<!doctype|<!entity|<script|<foreignobject|<iframe|<embed|<object|<set|<animate|@import|javascript:|&#|\\"
    r"|\son[a-z]+\s*=|href\s*=(?![\s\"']*#)|url\((?![\s\"']*#)",
    re.IGNORECASE | re.ASCII,
)


def _connector_binding_flags(declared: dict) -> dict:
    """`assistant.json` 의 바인딩 제한 선언 둘이다. 없으면 거짓이다(ADR-20261008 connector-binding-guards).

    `single_binding` 은 Control Plane 이 에이전트 하나에만 붙게 판정할 때 쓴다. 카탈로그에 싣는다.
    `sandbox_required` 는 바인딩 설치가 실행 공간 정책에 등록된 profile 에만 붙일 때 쓴다. 카탈로그에 싣지 않는다.
    """
    single_binding = declared.get("single_binding", False)
    sandbox_required = declared.get("sandbox_required", False)
    if not isinstance(single_binding, bool) or not isinstance(sandbox_required, bool):
        raise ValueError("single_binding 과 sandbox_required 는 boolean 이다")
    return {"single_binding": single_binding, "sandbox_required": sandbox_required}
