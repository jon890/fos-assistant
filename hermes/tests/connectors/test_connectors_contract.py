"""`connectors/` 아래의 모든 플러그인이 `connectors/README.md` 「공통 검사」 를 지키는지 본다(ADR-20261203 / general-purpose-plugins).

플러그인 목록을 코드에 적지 않는다. 디렉터리를 찾아 돌므로 플러그인을 더하면 검사 대상이 된다.
서버는 자식으로 띄우되 `initialize` 와 `tools/list` 만 부른다. 외부 서비스를 부르지 않는다.
"""

import ast
import asyncio
import json
import pathlib
import re
import shutil
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[3] / "hermes/plugins/dashboard-profile-api/tests"))
import test_connector_manifest as base

REPO = pathlib.Path(__file__).resolve().parents[3]
CONNECTORS = REPO / "connectors"
_RESERVED = json.loads((CONNECTORS / "core/reserved-dirs.json").read_text(encoding="utf-8"))
# connectors/ 바로 아래에서 플러그인이 아닌 폴더다. 묶음 빌더와 같은 목록을 읽는다.
NON_PLUGIN_DIRS = (*_RESERVED["shared_code"], *_RESERVED["repository_only"])
SECRET_WORDS = ("TOKEN", "SECRET", "PASSWORD", "KEY")
ALLOWED_IMPORTS = {"mcp", "mcp_types", "anyio"}
SERVER_TIMEOUT_SECONDS = 30
# `<img>` 로 그리는 SVG 는 이 이름공간 선언이 없으면 아무것도 그리지 않는다.
SVG_NAMESPACE = 'xmlns="http://www.w3.org/2000/svg"'
# 화면은 도구 이름 대신 `title` 과 `summary` 를 보인다. 요약은 한두 문장이다.
TOOL_SUMMARY_MAX_CHARS = 200
# 검사에서 운영 목록 대신 넣는 자리표시 주소다. 실제 서비스 주소가 아니다.
PLACEHOLDER_BASE_URL = "https://service.example"
# Hermes 도구 검색은 등록 이름과 설명을 `[A-Za-z0-9]+` 로 잘라 색인한다. 한국어는 걸리지 않는다.
# 그래서 이름은 영어 낱말 둘 이상의 snake_case 다.
TOOL_NAME_WORDS_RE = re.compile(r"[a-z][a-z0-9]*(_[a-z0-9]+)+")
# 설명은 영어 요지 한 문장으로 시작한다. 첫 `.` 까지가 ASCII 이고 세 글자 이상의 낱말이 셋 이상이다.
ENGLISH_LEAD_RE = re.compile(r"([A-Za-z0-9 ,'()/-]+)\.(\s|$)")
# 대표 설명은 할 수 있는 일과 승인 범위를 쓴다. 사이트 로그인 안내는 대화 안 로그인 카드가 맡으므로 로그인 절차나
# 로그인한 브라우저를 전제로 하는 낱말을 쓰지 않는다(docs/features/connectors/connector-tiers/design.md 의 DECISION6).
DESCRIPTION_BANNED_WORDS = ("로그인", "내 브라우저")
# 이미 있는 어긋남이다. 고치면 도구 설명과 화면 글이 바뀌므로 따로 고친다. 새 어긋남도, 고쳐서 사라진 줄도 실패로 알린다.
KNOWN_GAPS = {
    "career": [
        *("설명이 도구 이름의 낱말을 담은 영어 요지 문장으로 시작하지 않는다: %s" % tool
          for tool in ("check_connection", "get_github_profile", "update_github_profile")),
        *("화면에 보일 summary 가 없거나 %d자 안의 평문이 아니다: %s" % (TOOL_SUMMARY_MAX_CHARS, tool)
          for tool in ("check_connection", "get_github_profile", "update_github_profile")),
    ],
}

# 커리어의 GitHub 도구를 GitHub 플러그인으로 옮기는 동안만 겹치는 이름이다(이슈 3544). 두 도구는 같은 일을 하고
# Hermes 의 등록 이름에는 서버 이름이 붙어 실행이 섞이지 않는다. 커리어의 도구를 지우는 PR 이 이 목록도 지운다.
KNOWN_SHARED_TOOLS = [
    "두 플러그인이 같은 도구 이름을 쓴다: %s ['career', 'github']" % tool
    for tool in ("get_github_profile", "update_github_profile")
]


# 서버가 도구의 읽기와 쓰기를 알리는 표시다. Control Plane 의 `RelayTools` 와 같은 목록이다.
BEHAVIOR_MARKS = {"readOnlyHint", "destructiveHint", "idempotentHint"}


def connector_dirs(connectors: pathlib.Path = CONNECTORS) -> list[pathlib.Path]:
    """바로 아래 플러그인 디렉터리다.

    바뀐 점 조각 `changes/`, 여러 플러그인에 걸친 결정 문서 `docs/`, 함께 쓰는 코드 `core/` 는 뺀다.
    그 목록은 묶음 빌더와 같은 `core/reserved-dirs.json` 이 갖는다.
    """
    return sorted(p for p in connectors.iterdir()
                  if p.is_dir() and not p.name.startswith(".") and p.name not in NON_PLUGIN_DIRS)


def read_json(path: pathlib.Path):
    return json.loads(path.read_text(encoding="utf-8"))


def connector_id(root: pathlib.Path) -> str:
    """운영 목록에 올리는 이름이다. 디렉터리 이름이고, 선언의 `id` 가 앞에 `fos-` 를 붙인 이름이면 그 값이다."""
    prefixed = "fos-" + root.name
    try:
        return prefixed if read_json(root / "assistant.json").get("id") == prefixed else root.name
    except (OSError, ValueError):
        return root.name


def schema_argument_names(schema) -> set[str]:
    """입력 스키마가 받는 칸 이름을 배열과 객체 안까지 모은다. `$ref` 는 가리키는 정의가 실제로 쓰일 때만 따라간다."""
    names: set[str] = set()
    seen: set[str] = set()

    def resolve(ref: str):
        node = schema
        for part in ref.removeprefix("#").strip("/").split("/") if ref not in ("#", "#/") else []:
            node = node.get(part.replace("~1", "/").replace("~0", "~"), {}) if isinstance(node, dict) else {}
        return node

    def visit(node):
        if isinstance(node, list):
            for item in node:
                visit(item)
            return
        if not isinstance(node, dict):
            return
        ref = node.get("$ref")
        if isinstance(ref, str) and ref.startswith("#") and ref not in seen:
            seen.add(ref)
            visit(resolve(ref))
        properties = node.get("properties")
        if isinstance(properties, dict):
            names.update(properties)
            visit(list(properties.values()))
        for key in ("items", "prefixItems", "additionalProperties", "anyOf", "oneOf", "allOf"):
            visit(node.get(key))

    visit(schema)
    return names


async def _list_tools(command: str, args: list[str], env: dict[str, str]) -> dict[str, tuple[bool, set[str], set[str]]]:
    """서버를 띄워 `{도구 이름: (read_only_hint 가 참인가, 입력 스키마의 맨 위 인자 이름, 배열과 객체 안까지의 인자 이름)}` 을 돌려준다."""
    from mcp import ClientSession, StdioServerParameters
    from mcp.client.stdio import stdio_client

    params = StdioServerParameters(command=command, args=args, env=env)
    async with stdio_client(params) as (read, write):
        async with ClientSession(read, write) as session:
            await session.initialize()
            result = await session.list_tools()
    return {tool.name: (bool(tool.annotations and tool.annotations.read_only_hint is True),
                        set((tool.input_schema or {}).get("properties", {})),
                        schema_argument_names(tool.input_schema or {}))
            for tool in result.tools}


def server_tools(server: dict, root: pathlib.Path) -> dict[str, tuple[bool, set[str], set[str]]]:
    args = [str(a).replace("${CLAUDE_PLUGIN_ROOT}", str(root)) for a in server.get("args", [])]
    # 칸마다 뜻 없는 글을 준다. 실제 값이 아니므로 서비스는 거절하고, 도구 목록만 읽는다.
    env = {name: "placeholder" for name in server.get("env", {})}
    command = shutil.which(server.get("command", ""))
    if command is None:
        raise ValueError("플러그인 실행 파일을 찾지 못한다")
    return asyncio.run(asyncio.wait_for(_list_tools(command, args, env), SERVER_TIMEOUT_SECONDS))


def is_remote(root: pathlib.Path) -> bool:
    """남이 운영하는 원격 MCP 서버를 가리키는 플러그인인가. 우리가 띄울 코드와 묶음 파일이 없다."""
    try:
        server = next(iter(read_json(root / ".mcp.json")["mcpServers"].values()))
        return server.get("type") == "http"
    except (OSError, ValueError, KeyError, AttributeError, StopIteration):
        return False


def local_connector_dirs() -> list[pathlib.Path]:
    return [root for root in connector_dirs() if not is_remote(root)]


def loader_entry(root: pathlib.Path) -> dict:
    """로더에 넘길 운영 목록의 항목이다. 원격 플러그인은 실행 파일 대신 주소를 받는다."""
    if is_remote(root):
        return {"root": root, "url": PLACEHOLDER_BASE_URL + "/mcp", "command": None, "env": {}}
    return {"root": root, "command": sys.executable, "env": {}}


def recorded_tools(root: pathlib.Path) -> dict[str, tuple[bool, set[str], set[str]]]:
    """원격 서버의 도구 목록을 적어 둔 `tests/server-tools.json` 을 `server_tools` 와 같은 모양으로 읽는다. 실제 서버를 부르지 않는다."""
    return {tool["name"]: ((tool.get("annotations") or {}).get("readOnlyHint") is True,
                           set(tool["inputSchema"].get("properties", {})),
                           schema_argument_names(tool["inputSchema"]))
            for tool in read_json(root / "tests/server-tools.json")["tools"]}


def unmarked_read_problems(root: pathlib.Path, tools: dict) -> list[str]:
    """`unmarked_read` 는 읽기인지 쓰기인지 표시가 하나도 없는 서버 도구에만 적는다. 표시가 있으면 Control Plane 이 선언보다 표시를 따른다."""
    declared = {name for name, spec in tools.items() if spec.get("unmarked_read")}
    marked = [tool["name"] for tool in read_json(root / "tests/server-tools.json")["tools"]
              if tool["name"] in declared and BEHAVIOR_MARKS & set(tool.get("annotations") or {})]
    return ["서버가 읽기나 쓰기 표시를 주는 도구에 unmarked_read 를 적었다: %s" % sorted(marked)] if marked else []


def local_server_problems(server: dict, declared: dict, root: pathlib.Path) -> list[str]:
    """우리가 띄우는 서버의 실행 선언과 묶음 파일의 위반이다."""
    problems = []
    if server.get("command") != "bun":
        problems.append(".mcp.json 의 command 가 bun 이 아니다: %r" % server.get("command"))
    entry = "dist/%s-mcp.js" % root.name
    # 「내 브라우저」 를 쓰는 플러그인의 dotenv 차단은 필수다. 다른 옵션이나 인자 순서는 허용하지 않는다.
    expected_args = ["--no-env-file"] if declared.get("owner_browser_env") else []
    expected_args.append("${CLAUDE_PLUGIN_ROOT}/" + entry)
    if server.get("args") != expected_args:
        problems.append(".mcp.json 이 빌드한 묶음 파일 하나를 실행하지 않는다")
    if not (root / entry).is_file():
        problems.append("빌드한 묶음 파일이 없다: %s" % entry)
    if not (root / "src/server.ts").is_file():
        problems.append("TypeScript 서버 소스가 없다")
    return problems


def remote_server_problems(server: dict, root: pathlib.Path) -> list[str]:
    """원격 서버 선언의 위반이다. 토큰은 Control Plane 이 넣으므로 주소 말고는 적지 않는다."""
    problems = []
    if set(server) != {"type", "url"} or not str(server.get("url", "")).startswith("https://"):
        problems.append("원격 .mcp.json 은 type 과 https url 만 갖는다")
    if (root / "package.json").exists() or (root / "src").exists() or (root / "dist").exists():
        problems.append("원격 플러그인에 실행 코드가 있다")
    return problems


def imported_roots(source: str) -> set[str]:
    names = set()
    for node in ast.walk(ast.parse(source)):
        if isinstance(node, ast.Import):
            names.update(alias.name.split(".")[0] for alias in node.names)
        elif isinstance(node, ast.ImportFrom) and node.level == 0 and node.module:
            names.add(node.module.split(".")[0])
    return names


def user_copy_problems(tools: dict, loaded: dict | None, readme: str, arg_names: set[str]) -> list[str]:
    """화면용 `title` 과 `summary` 의 위반이다. 화면은 실제 도구 이름과 인자 이름을 보이지 않는다."""
    problems = []
    hidden = set(tools) | arg_names
    for tool, spec in tools.items():
        if not str(spec.get("title", "")).strip():
            problems.append("화면에 보일 title 이 없다: %s" % tool)
        summary = spec.get("summary")
        normalized = loaded.get("tool_summaries", {}).get(tool) if loaded is not None else None
        if not isinstance(summary, str) or summary != normalized or len(summary) > TOOL_SUMMARY_MAX_CHARS:
            problems.append("화면에 보일 summary 가 없거나 %d자 안의 평문이 아니다: %s" % (TOOL_SUMMARY_MAX_CHARS, tool))
            continue
        # 영문 낱말 단위로 견준다. 「Gmail」 같은 서비스 이름은 도구나 인자 이름이 아니라 통과한다.
        words = set(re.findall(r"[A-Za-z_][A-Za-z0-9_]*", "%s %s" % (spec.get("title", ""), summary)))
        if words & hidden:
            problems.append("title 이나 summary 에 도구나 인자 이름이 있다: %s %s" % (tool, sorted(words & hidden)))
        # 사용자 README 의 도구 표는 화면과 같은 말을 쓴다. 손으로 고친 표가 선언과 어긋나지 않게 한다.
        elif "| %s | %s |" % (spec.get("title"), summary) not in readme:
            problems.append("README 의 도구 표에 title 과 summary 줄이 없다: %s" % tool)
    # 표는 도구마다 한 줄이고, README 어디에도 실제 도구 이름을 쓰지 않는다.
    section = readme.split("## 도구 목록", 1)[1].split("\n## ", 1)[0] if "## 도구 목록" in readme else ""
    rows = [line for line in section.splitlines() if line.startswith("| ") and not line.startswith(("| 도구 |", "| ---"))]
    if len(rows) != len(tools):
        problems.append("README 의 도구 목록 줄 수(%d)가 도구 수(%d)와 다르다" % (len(rows), len(tools)))
    named = sorted(set(re.findall(r"[A-Za-z_][A-Za-z0-9_]*", readme)) & set(tools))
    if named:
        problems.append("README 에 실제 도구 이름이 있다: %s" % named)
    return problems


def closed_risk_problems(declared: dict) -> list[str]:
    """닫힌 위험도 선언의 위반이다. `DESTRUCTIVE` 는 늘 닫는다.

    `FINANCIAL` 과 `PURCHASE` 는 그 플러그인의 `execution_guard.operations` 에 든 도구만 연다(ADR-20261013 / financial-order-opening,
    ADR-20261113 / purchase-checkout). 보호 선언 밖의 금융·구매 도구는 승인과 claim 을 거치지 않으므로 위반이다.
    """
    guard = declared.get("execution_guard")
    operations = guard.get("operations") if isinstance(guard, dict) else None
    guarded = set(operations) if isinstance(operations, dict) else set()
    problems = []
    for tool, spec in declared.get("tools", {}).items():
        risk = spec.get("risk")
        if risk == "DESTRUCTIVE" or (risk in {"FINANCIAL", "PURCHASE"} and tool not in guarded):
            problems.append("닫힌 위험도 %s 선언: %s" % (risk, tool))
    return problems


def tool_search_problems(tools: dict) -> list[str]:
    """도구 검색이 영어 낱말로 도구를 찾게 하는 선언의 위반이다."""
    problems = []
    for tool, spec in tools.items():
        if not TOOL_NAME_WORDS_RE.fullmatch(tool):
            problems.append("도구 이름이 영어 낱말 둘 이상의 snake_case 가 아니다: %s" % tool)
        lead = ENGLISH_LEAD_RE.match(str(spec.get("description", "")))
        words = [w.lower() for w in re.findall(r"[A-Za-z]{3,}", lead.group(1))] if lead else []
        if len(words) < 3 or not set(words) & set(tool.split("_")):
            problems.append("설명이 도구 이름의 낱말을 담은 영어 요지 문장으로 시작하지 않는다: %s" % tool)
    return problems


def description_problems(declared: dict) -> list[str]:
    """대표 설명(`description`)이 로그인 문구를 담으면 위반이다."""
    description = str(declared.get("description", ""))
    return ["대표 설명에 %r 가 있다. 로그인 안내는 대화 안 로그인 카드가 맡는다" % word
            for word in DESCRIPTION_BANNED_WORDS if word in description]


def tier_problems(declared: dict) -> list[str]:
    """등급(`tier`)은 선언하면 `stable` 이나 `experimental` 이다. 대시보드는 그 밖의 값을 실험으로 읽지만 저장소 플러그인은 틀리지 않는다."""
    if "tier" not in declared or declared["tier"] in ("stable", "experimental"):
        return []
    return ["tier 는 stable 이나 experimental 이다"]


def repo_manifests(connectors: pathlib.Path = CONNECTORS) -> list[pathlib.Path]:
    """저장소 플러그인의 `assistant.json` 이다."""
    return sorted(connectors.glob("*/assistant.json"))


def cross_connector_problems(roots: list[pathlib.Path]) -> list[str]:
    """플러그인 사이의 위반이다. 도구 검색이 서버 이름 없이 걸리므로 같은 도구 이름이 두 플러그인에 있으면 안 된다."""
    owners: dict[str, list[str]] = {}
    for root in roots:
        for tool in read_json(root / "assistant.json").get("tools", {}):
            owners.setdefault(tool, []).append(root.name)
    return ["두 플러그인이 같은 도구 이름을 쓴다: %s %s" % (tool, sorted(names))
            for tool, names in sorted(owners.items()) if len(names) > 1]


def check_connector(root: pathlib.Path, repo: pathlib.Path, load_connector) -> list[str]:
    """플러그인 하나의 위반 글 목록을 돌려준다. 비면 통과다. `load_connector` 는 plugin 의 `_load_connector` 다."""
    name = root.name
    problems: list[str] = []

    loaded = None
    served_args: set[str] = set()
    try:
        loaded = load_connector(connector_id(root), loader_entry(root))
    except Exception as error:
        problems.append("manifest 검증 실패: %s" % error)

    try:
        declared = read_json(root / "assistant.json")
        plugin = read_json(root / ".claude-plugin/plugin.json")
        mcp_config = read_json(root / ".mcp.json")
    except (OSError, ValueError) as error:
        return problems + ["manifest 파일을 읽지 못한다: %s" % error]

    # 묶음 빌더(connectors/core/bundle/package.ts)와 같은 규칙이다. id 는 디렉터리 이름이거나 앞에 fos- 를 붙인 이름이다.
    if not (connector_id(root) == declared.get("id") == plugin.get("name")):
        problems.append("이름 불일치: 디렉터리 %r, id %r, plugin name %r" % (name, declared.get("id"), plugin.get("name")))
    if declared.get("schema") != 2:
        problems.append("schema 가 2 가 아니다: %r" % declared.get("schema"))
    problems.extend(description_problems(declared))
    problems.extend(tier_problems(declared))

    # 이 저장소의 플러그인은 카드의 아이콘과 링크를 갖춘다(ADR-20261008 connector-card).
    # manifest 검증은 틀린 칸을 예외 없이 None 으로 버리므로, 선언했는데 None 이면 여기서 위반으로 센다.
    for key in ("icon", "link"):
        if not declared.get(key):
            problems.append("%s 칸을 선언하지 않았다: %s" % (key, name))
        elif loaded is not None and loaded.get(key) is None:
            problems.append("%s 칸이 검증을 통과하지 못했다: %s" % (key, name))
    icon = declared.get("icon")
    if isinstance(icon, str) and icon.endswith(".svg"):
        try:
            icon_text = (root / icon).read_text(encoding="utf-8")
        except (OSError, ValueError):
            icon_text = ""
        if SVG_NAMESPACE not in icon_text:
            problems.append("아이콘 SVG 가 %s 를 선언하지 않았다: %s" % (SVG_NAMESPACE, name))

    # 틀린 브리핑 선언은 대시보드가 경고만 남기고 빼므로, 선언했는데 카탈로그에 그대로 남지 않으면 위반으로 센다
    # (docs/features/proactive/briefing-lines/design.md 의 「브리핑 선언」).
    briefing = declared.get("briefing")
    if briefing is not None and loaded is not None:
        expected = {key: value.strip() if key == "instruction" and isinstance(value, str) else value
                    for key, value in briefing.items()} if isinstance(briefing, dict) else briefing
        if loaded.get("briefing") != expected:
            problems.append("briefing 선언이 검증을 통과하지 못했다: %s" % name)
        elif "tool" in expected and expected["tool"] not in loaded["call_tools"]:
            problems.append("briefing 도구를 호출 허용 목록에 넣지 않았다: %s" % name)

    # 이 저장소의 플러그인은 사용 사례를 갖추고, 선언한 사례는 모두 검사를 통과한다(single-chat-ui 설계 「사용 사례(PR1, PR2)」).
    declared_cases = declared.get("use_cases")
    if not declared_cases:
        problems.append("use_cases 를 선언하지 않았다: %s" % name)
    elif loaded is not None and len(loaded["use_cases"]) != len(declared_cases):
        problems.append("use_cases 가운데 검사를 통과하지 못한 사례가 있다: %s" % name)
    # 시작 단추의 사례를 골랐으면 그 선택도 검사를 통과한다(career-evidence 설계 「시작 단추」).
    if declared.get("start_use_case") is not None and loaded is not None \
            and loaded["start_use_case"] != declared["start_use_case"]:
        problems.append("start_use_case 가 검사를 통과하지 못했다: %s" % name)
    # 함께 쓸 플러그인을 적었으면 그 선언도 검사를 통과한다.
    if declared.get("companions") is not None and loaded is not None and loaded["companions"] != declared["companions"]:
        problems.append("companions 가 검사를 통과하지 못했다: %s" % name)
    elif loaded is not None:
        # 대시보드는 없는 id 를 거르지 않고 Control Plane 이 말없이 빼므로, 저장소에 있는 플러그인인지 여기서 본다.
        known = {connector_id(path) for path in connector_dirs(repo / "connectors")}
        unknown = sorted({item["id"] for item in loaded["companions"]} - known)
        if unknown:
            problems.append("companions 에 없는 플러그인이 있다: %s %s" % (name, unknown))

    tools = declared.get("tools", {})
    problems.extend(closed_risk_problems(declared))
    problems.extend(tool_search_problems(tools))
    for tool, spec in tools.items():
        if spec.get("risk") != "READ" and not str(spec.get("title", "")).strip():
            problems.append("READ 가 아닌 도구에 title 이 없다: %s" % tool)
        if spec.get("risk") != "READ":
            if type(spec.get("outbound")) is not bool:
                problems.append("READ 가 아닌 도구가 outbound 를 boolean 으로 선언하지 않았다: %s" % tool)
            elif spec["outbound"] and spec.get("grant") is not False:
                problems.append("outbound 가 참인 도구의 grant 가 false 가 아니다: %s" % tool)

    for field in declared.get("fields", []):
        env_name = str(field.get("env", "")).upper()
        if any(word in env_name for word in SECRET_WORDS) and field.get("secret") is not True:
            problems.append("비밀 칸의 secret 이 참이 아니다: %s" % field.get("env"))

    if declared.get("operator_secrets"):
        problems.append("operator_secrets 가 비어 있지 않다")
    # 이 저장소의 플러그인은 운영 값 없이 돈다. 운영 값이 필요한 플러그인은 그 서비스의 저장소에 두고 원격 MCP 로 받는다
    # (ADR-20261203 / general-purpose-plugins, ADR-20261025 를 대체한 ADR-20261026 remote-mcp-plugin).
    if declared.get("operator_env"):
        problems.append("operator_env 가 비어 있지 않다: %r" % declared["operator_env"])

    servers = mcp_config.get("mcpServers", {})
    server = next(iter(servers.values()), None) if servers else None
    if server is None:
        problems.append(".mcp.json 에 서버가 없다")
    else:
        remote = is_remote(root)
        problems.extend(remote_server_problems(server, root) if remote else local_server_problems(server, declared, root))
        if (root / "server.py").exists():
            problems.append("Python MCP 서버는 허용하지 않는다")
        try:
            served = recorded_tools(root) if remote else server_tools(server, root)
            if remote and loaded is not None and loaded["default_tool_policy"] == "deny":
                # 남의 서버는 도구를 줄이거나 늘린다. 열지 않은 도구는 판정이 거절하므로 선언한 것만 견준다.
                served = {name: tool for name, tool in served.items() if name in tools}
            served_args = set().union(*(args for _, args, _ in served.values()))
        except Exception as error:
            problems.append("서버를 띄워 도구를 읽지 못한다: %r" % error)
        else:
            declared_names = set(tools)
            if set(served) != declared_names:
                problems.append("서버 도구와 선언이 다르다: 선언에 없는 도구 %s, 서버에 없는 선언 %s" % (
                    sorted(set(served) - declared_names), sorted(declared_names - set(served))))
            if remote:
                problems.extend(unmarked_read_problems(root, tools))
            # 표시가 없는 서버의 도구는 선언이 읽기라고 책임지므로 서버의 읽기 표시와 견주지 않는다.
            read_declared = {t for t, spec in tools.items() if spec.get("risk") == "READ" and not (remote and spec.get("unmarked_read"))}
            read_served = {t for t, (read_only, _, _) in served.items() if read_only}
            if read_served != read_declared:
                problems.append("읽기 전용 표시와 READ 선언이 다르다: 서버만 읽기 전용 %s, 선언만 READ %s" % (
                    sorted(read_served - read_declared), sorted(read_declared - read_served)))
            # 식별자로 선언한 인자는 서버가 받는 인자여야 한다. 없는 이름의 선언은 아무것도 남기지 않는 죽은 글이다.
            secret_names = {arg for spec in tools.values() for arg in spec.get("secret_arguments", [])}
            for tool, spec in tools.items():
                _, top_args, all_args = served.get(tool, (False, set(), set()))
                missing = sorted(set(spec.get("identifiers", [])) - top_args)
                if missing:
                    problems.append("identifiers 에 서버의 입력 스키마에 없는 인자가 있다: %s %s" % (tool, missing))
                # 이름이 틀리면 가려지지 않은 값이 기록에 남는다. 배열과 객체 안의 칸도 선언할 수 있다.
                unknown = sorted(set(spec.get("secret_arguments", [])) - all_args)
                if unknown:
                    problems.append("secret_arguments 에 서버의 입력 스키마에 없는 인자가 있다: %s %s" % (tool, unknown))
                # 이름이 틀리면 Control Plane 이 배열을 찾지 못해 그 도구의 호출이 모두 거절된다.
                if "formula_free" in spec and spec["formula_free"] not in top_args:
                    problems.append("formula_free 에 서버의 입력 스키마에 없는 인자가 있다: %s %s" % (tool, spec["formula_free"]))
                # 한 도구에서 비밀인 값은 같은 이름으로 받는 다른 도구에서도 비밀이다. 한쪽만 선언하면 다른 쪽의 기록에 남는다.
                undeclared = sorted((secret_names & all_args) - set(spec.get("secret_arguments", [])))
                if undeclared:
                    problems.append("다른 도구가 비밀로 선언한 인자를 secret_arguments 에 적지 않았다: %s %s" % (tool, undeclared))
                # 이름이 틀리면 한 일 목록에 대상이 보이지 않고, 되돌린 대상을 다시 쓰는 것을 막지 못한다. target 이 틀리면 예약 쓰기가 모두 거절된다.
                scheduled = spec.get("scheduled_write")
                if isinstance(scheduled, dict):
                    undone_args = served.get(scheduled.get("undone_by"), (False, set(), set()))[1]
                    absent = sorted({scheduled[key] for key in ("items", "ids", "target") if key in scheduled} - top_args)
                    if absent:
                        problems.append("scheduled_write 에 서버의 입력 스키마에 없는 인자가 있다: %s %s" % (tool, absent))
                    if "ids" in scheduled and scheduled["ids"] not in undone_args:
                        problems.append("scheduled_write 의 되돌리는 도구가 ids 인자를 받지 않는다: %s %s" % (tool, scheduled["ids"]))
                if "arg_labels" in spec:
                    labels = spec["arg_labels"]
                    normalized = loaded.get("tool_arg_labels", {}).get(tool) if loaded is not None else None
                    if not isinstance(labels, dict) or labels != normalized:
                        problems.append("arg_labels 가 표시 이름 검증을 통과하지 못했다: %s" % tool)
                    elif set(labels) != top_args:
                        problems.append("arg_labels 와 서버 입력 스키마의 인자 이름이 다르다: %s" % tool)

    allowed = set(sys.stdlib_module_names) | ALLOWED_IMPORTS
    for source in sorted(root.rglob("*.py")):
        # 플러그인의 tests/ 는 실행되는 코드가 아니고 저장소의 테스트 도우미를 부른다.
        if source.relative_to(root).parts[0] == "tests":
            continue
        extra = sorted(imported_roots(source.read_text(encoding="utf-8")) - allowed)
        if extra:
            problems.append("표준 라이브러리 밖을 import 한다: %s %s" % (source.relative_to(root), extra))

    # 스킬은 플러그인 스킬(plugin.json 의 skills)이나 에이전트 스킬(assistant.json 의 agent_skills) 가운데 하나에 있다.
    agent_skills = declared.get("agent_skills")
    skills_dir = root / str(agent_skills["path"] if agent_skills else plugin.get("skills", "./skills"))
    if not any(skills_dir.glob("*/SKILL.md")):
        problems.append("스킬이 없다: %s" % skills_dir)

    for needed in ("connectors/%s/tests/%s.test.ts" % (name, name), "connectors/%s/README.md" % name):
        if not (repo / needed).is_file():
            problems.append("파일이 없다: %s" % needed)
    owners = repo / ".github/CODEOWNERS"
    prefix = "/connectors/%s/" % name
    lines = owners.read_text(encoding="utf-8").splitlines() if owners.is_file() else []
    if not any(len(parts) >= 2 and parts[0].startswith(prefix) for parts in (line.split() for line in lines)):
        problems.append("CODEOWNERS 에 %s 소유자 줄이 없다" % prefix)
    readme = (root / "README.md").read_text(encoding="utf-8") if (root / "README.md").is_file() else ""
    problems.extend(user_copy_problems(tools, loaded, readme, served_args))

    return problems


class ConnectorsContractTest(base.ConnectorGateCase):
    def test_at_least_one_connector_is_found(self):
        """경로가 바뀌어 아무것도 보지 않는 검사가 통과하지 않는다."""
        self.assertTrue(connector_dirs(), "%s 아래에 플러그인이 없다" % CONNECTORS)

    def test_every_connector_keeps_the_contract(self):
        for root in connector_dirs():
            with self.subTest(connector=root.name):
                self.assertEqual(check_connector(root, REPO, self.plugin._load_connector), KNOWN_GAPS.get(root.name, []))

    def test_smallest_example_keeps_the_contract(self):
        """새 플러그인의 본보기인 `core/connector/example/` 을 플러그인 자리에 놓고 빌드하면 공통 검사를 그대로 통과한다."""
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        repo = pathlib.Path(tmp.name).resolve()
        root = repo / "connectors/example"
        shutil.copytree(CONNECTORS / "core/connector/example", root)
        (repo / "connectors/core").symlink_to(CONNECTORS / "core")
        # 예는 의존성을 따로 설치하지 않는다. 같은 패키지를 쓰는 GitHub 플러그인의 것을 빌린다.
        (root / "node_modules").symlink_to(CONNECTORS / "github/node_modules")
        (repo / ".github").mkdir()
        (repo / ".github/CODEOWNERS").write_text("/connectors/example/ @owner\n", encoding="utf-8")
        subprocess.run(["bun", "run", "build"], cwd=root, check=True, capture_output=True, timeout=SERVER_TIMEOUT_SECONDS)
        self.assertEqual(check_connector(root, repo, self.plugin._load_connector), [])

    def test_descriptions_do_not_assume_login(self):
        """저장소 플러그인은 대표 설명에 로그인 문구를 쓰지 않는다."""
        manifests = repo_manifests()
        self.assertIn(CONNECTORS / "career/assistant.json", manifests)
        for path in manifests:
            with self.subTest(manifest=str(path.relative_to(REPO))):
                self.assertEqual(description_problems(read_json(path)), [])
                self.assertEqual(tier_problems(read_json(path)), [])

    def test_tool_names_do_not_repeat_across_connectors(self):
        self.assertEqual(cross_connector_problems(connector_dirs()), KNOWN_SHARED_TOOLS)

    def test_bundled_readme_links_survive_manifest_loading(self):
        for name in ("gmail", "github"):
            root = CONNECTORS / name
            with self.subTest(connector=name):
                loaded = self.plugin._load_connector(name, {"root": root, "command": sys.executable, "env": {}})
                self.assertEqual(loaded["readme_url"], "https://github.com/jon890/fos-assistant/blob/main/connectors/%s/README.md" % name)
                self.assertTrue((root / "README.md").is_file())
                self.assertEqual(loaded["link_kind"], "service")
                self.assertEqual(loaded["link"], read_json(root / "assistant.json")["link"])

    def test_connector_skills_do_not_request_secrets(self):
        """플러그인 스킬은 앞머리로 비밀값을 요청하지 않는다(ADR-086).

        Hermes 는 이 칸들에 적힌 값과 파일을 셸 실행 공간에 넘긴다. 플러그인 값은 MCP 서버만 받는다.
        """
        skills = sorted(CONNECTORS.rglob("SKILL.md"))
        self.assertTrue(skills, "%s 아래에 SKILL.md 가 없다" % CONNECTORS)
        for path in skills:
            with self.subTest(skill=str(path.relative_to(REPO))):
                self.assertEqual(secret_requests(path), [])

    def test_secret_check_rejects_non_mapping_front_matter(self):
        """앞머리가 mapping 이 아니면 칸을 검사할 수 없으므로 위반으로 본다."""
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        path = pathlib.Path(tmp.name) / "SKILL.md"
        path.write_text("---\n- required_environment_variables\n---\n본문\n", encoding="utf-8")
        self.assertEqual(secret_requests(path), ["앞머리가 mapping 이 아니다"])


class SchemaArgumentNamesTest(unittest.TestCase):
    """비밀 인자 선언과 견줄 입력 스키마의 칸 이름을 배열과 객체 안까지 모으는지 본다."""

    def test_names_inside_arrays_objects_and_references_are_collected(self):
        schema = {
            "type": "object",
            "properties": {
                "transactions": {"type": "array", "items": {"$ref": "#/$defs/transaction"}},
                "option": {"anyOf": [{"type": "null"}, {"type": "object", "properties": {"picked": {}}}]},
                "by_day": {"type": "object", "additionalProperties": {"properties": {"memo": {}}}},
            },
            "$defs": {
                "transaction": {"properties": {"approvalNumber": {"type": "string"},
                                               "children": {"items": {"$ref": "#/$defs/transaction"}}}},
                "unused": {"properties": {"notServed": {}}},
            },
        }
        self.assertEqual(schema_argument_names(schema), {
            "transactions", "option", "by_day", "approvalNumber", "children", "picked", "memo"})

    def test_schema_without_arguments_is_empty(self):
        self.assertEqual(schema_argument_names({"type": "object"}), set())


class ClosedRiskTest(unittest.TestCase):
    """금융 도구는 보호 선언의 operations 에 든 것만 열리고 DESTRUCTIVE 는 늘 닫힌다."""

    @staticmethod
    def declared(operations=None, **tools):
        value = {"tools": {name: {"risk": risk} for name, risk in tools.items()}}
        if operations is not None:
            value["execution_guard"] = {"operations": operations}
        return value

    def test_financial_tool_in_guard_operations_is_allowed(self):
        declared = self.declared({"place": "CREATE"}, prepare="READ", place="FINANCIAL")
        self.assertEqual(closed_risk_problems(declared), [])

    def test_financial_tool_outside_guard_operations_is_reported(self):
        declared = self.declared({"place": "CREATE"}, place="FINANCIAL", amend="FINANCIAL")
        self.assertEqual(closed_risk_problems(declared), ["닫힌 위험도 FINANCIAL 선언: amend"])
        self.assertEqual(closed_risk_problems(self.declared(None, place="FINANCIAL")),
                         ["닫힌 위험도 FINANCIAL 선언: place"])
        self.assertEqual(closed_risk_problems(self.declared(None, checkout="PURCHASE")),
                         ["닫힌 위험도 PURCHASE 선언: checkout"])

    def test_destructive_tool_is_reported_even_in_guard_operations(self):
        declared = self.declared({"wipe": "CANCEL"}, wipe="DESTRUCTIVE")
        self.assertEqual(closed_risk_problems(declared), ["닫힌 위험도 DESTRUCTIVE 선언: wipe"])


def secret_requests(path: pathlib.Path) -> list[str]:
    """SKILL.md 앞머리에서 비밀값을 요청하는 칸의 이름 목록이다."""
    import yaml

    text = path.read_text(encoding="utf-8")
    if not text.startswith("---\n"):
        return []
    head = yaml.safe_load(text[4:text.index("\n---", 4)]) or {}
    if not isinstance(head, dict):
        # 목록이나 글자 앞머리는 칸 이름으로 검사할 수 없다. 통과로 두지 않고 위반으로 돌린다.
        return ["앞머리가 mapping 이 아니다"]
    found = [key for key in ("required_environment_variables", "required_credential_files") if key in head]
    setup = head.get("setup")
    if isinstance(setup, dict) and "collect_secrets" in setup:
        found.append("setup.collect_secrets")
    prerequisites = head.get("prerequisites")
    if isinstance(prerequisites, dict) and "env_vars" in prerequisites:
        found.append("prerequisites.env_vars")
    return found


class ContractCatchesViolationsTest(base.ConnectorGateCase):
    """실제 플러그인을 복사해 하나씩 망가뜨리면 같은 검사가 위반을 내는지 본다."""

    def broken_copy(self, change, source: pathlib.Path = CONNECTORS / "gmail", operator_env=None) -> list[str]:
        """`operator_env` 를 주면 운영 목록이 그 값을 준 것처럼 로더에 넘긴다. 로더를 통과한 뒤의 검사를 보려는 것이다."""
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        root = pathlib.Path(tmp.name).resolve() / source.name
        shutil.copytree(source, root, ignore=shutil.ignore_patterns("__pycache__", "node_modules"))
        change(root)
        load = self.plugin._load_connector
        if operator_env is not None:
            def load(name, entry, real=self.plugin._load_connector):
                return real(name, {**entry, "env": {**entry["env"], **operator_env}})
        return check_connector(root, REPO, load)

    def edit_declaration(self, mutate):
        def change(root):
            path = root / "assistant.json"
            value = read_json(path)
            mutate(value)
            path.write_text(json.dumps(value), encoding="utf-8")
        return change

    def assert_reported(self, problems, word):
        self.assertTrue(any(word in p for p in problems), "%r 를 알리는 위반이 없다: %s" % (word, problems))

    def test_untouched_copy_passes(self):
        self.assertEqual(self.broken_copy(lambda root: None), [])

    def test_built_copies_keep_source_commands_args_and_entry_bytes(self):
        for source in local_connector_dirs():
            with self.subTest(connector=source.name):
                def check_copy(root):
                    original = read_json(source / ".mcp.json")
                    self.assertEqual(read_json(root / ".mcp.json"), original)
                    server = original["mcpServers"][source.name]
                    command = shutil.which(server["command"])
                    loaded = self.plugin._load_connector(connector_id(source), {"root": root, "command": command,
                                                                             "env": {}})
                    self.assertEqual(loaded["server"]["command"], command)
                    self.assertEqual(loaded["server"]["args"], [
                        arg.replace("${CLAUDE_PLUGIN_ROOT}", str(root)) for arg in server["args"]])
                    entry = "dist/%s-mcp.js" % source.name
                    self.assertEqual((root / entry).read_bytes(), (source / entry).read_bytes())
                self.assertEqual(self.broken_copy(check_copy, source), KNOWN_GAPS.get(source.name, []))

    def test_operator_env_and_secrets_are_reported(self):
        """이 저장소의 플러그인이 운영 값이나 운영 비밀을 두면 위반이다(ADR-20261203 / general-purpose-plugins)."""
        def add_operator_env(names):
            def change(root):
                self.edit_declaration(lambda v: v.update(operator_env=names))(root)
                self.edit_server(lambda server: server["env"].update({n: "${%s}" % n for n in names}))(root)
            return change
        # 운영 목록이 값을 주어 로더는 통과한다. 막는 것은 공통 검사다.
        gmail = self.broken_copy(add_operator_env(["GMAIL_API_BASE_URL"]),
                                 operator_env={"GMAIL_API_BASE_URL": PLACEHOLDER_BASE_URL})
        self.assertEqual([p for p in gmail if "manifest 검증 실패" in p], [])
        self.assert_reported(gmail, "operator_env 가 비어 있지 않다")
        self.assert_reported(self.broken_copy(self.edit_declaration(
            lambda v: v.update(operator_secrets=["GMAIL_API_SECRET"]))), "operator_secrets")

    def test_description_with_login_words_is_reported(self):
        for description in ("「내 브라우저」 에 로그인해 둔 계정으로 메일을 읽습니다.", "로그인한 계정의 메일을 읽습니다."):
            with self.subTest(description=description):
                problems = self.broken_copy(self.edit_declaration(lambda v: v.update(description=description)))
                self.assert_reported(problems, "대표 설명에")

    def test_unknown_tier_is_reported(self):
        for tier in ("beta", "Stable", None, 1):
            with self.subTest(tier=tier):
                problems = self.broken_copy(self.edit_declaration(lambda v: v.update(tier=tier)))
                self.assert_reported(problems, "tier 는")

    def test_tool_without_english_lead_is_reported(self):
        """설명이 영어 요지로 시작하지 않거나 도구 이름의 낱말이 없으면 위반이다."""
        github = CONNECTORS / "github"
        for description in ("이슈를 읽습니다.", "Read records quickly online. 이슈를 읽습니다.", "Get. 읽습니다."):
            with self.subTest(description=description):
                problems = self.broken_copy(self.edit_declaration(
                    lambda v: v["tools"]["get_github_issue"].update(description=description)), github)
                self.assert_reported(problems, "영어 요지")

    def test_single_word_tool_name_is_reported(self):
        def rename(value):
            value["tools"]["read"] = value["tools"].pop("get_message")
        self.assert_reported(self.broken_copy(self.edit_declaration(rename)), "snake_case")

    def test_same_tool_name_in_two_connectors_is_reported(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        roots = []
        for name in ("gmail", "github"):
            root = pathlib.Path(tmp.name) / name
            root.mkdir()
            shutil.copy(CONNECTORS / name / "assistant.json", root / "assistant.json")
            roots.append(root)
        value = read_json(roots[1] / "assistant.json")
        value["tools"]["get_profile"] = value["tools"].pop("list_github_repositories")
        (roots[1] / "assistant.json").write_text(json.dumps(value), encoding="utf-8")
        self.assert_reported(cross_connector_problems(roots), "get_profile")

    def edit_server(self, mutate):
        def change(root):
            path = root / ".mcp.json"
            value = read_json(path)
            mutate(next(iter(value["mcpServers"].values())))
            path.write_text(json.dumps(value), encoding="utf-8")
        return change

    def test_changed_launch_declarations_are_reported(self):
        for source in local_connector_dirs():
            server = read_json(source / ".mcp.json")["mcpServers"][source.name]
            args = server["args"]
            bad_values = [[], ["--env-file", *args], [*args, "--arbitrary-flag"],
                          ["--no-env-files", *args[1:]], [*args, args[-1]],
                          [arg.replace("-mcp.js", "-other.js") for arg in args]]
            if len(args) > 1:
                bad_values.append(list(reversed(args)))
            for bad_args in bad_values:
                with self.subTest(connector=source.name, args=bad_args):
                    self.assert_reported(self.broken_copy(self.edit_server(
                        lambda server: server.update(args=bad_args)), source), "묶음 파일 하나")
            with self.subTest(connector=source.name, command="python3"):
                self.assert_reported(self.broken_copy(self.edit_server(
                    lambda server: server.update(command="python3")), source), "command 가 bun")

    def test_missing_built_entry_is_reported(self):
        for source in local_connector_dirs():
            with self.subTest(connector=source.name):
                self.assert_reported(self.broken_copy(
                    lambda root: (root / ("dist/%s-mcp.js" % root.name)).unlink(), source), "묶음 파일이 없다")

    def test_declaration_missing_a_server_tool_is_reported(self):
        problems = self.broken_copy(self.edit_declaration(lambda v: v["tools"].pop("get_thread")))
        self.assert_reported(problems, "get_thread")

    def test_write_tool_without_title_is_reported(self):
        problems = self.broken_copy(self.edit_declaration(lambda v: v["tools"]["create_draft"].pop("title")))
        self.assert_reported(problems, "title")

    def test_tool_without_user_copy_is_reported(self):
        problems = self.broken_copy(self.edit_declaration(lambda v: v["tools"]["get_profile"].pop("title")))
        self.assert_reported(problems, "title 이 없다")
        problems = self.broken_copy(self.edit_declaration(lambda v: v["tools"]["get_profile"].pop("summary")))
        self.assert_reported(problems, "summary")
        problems = self.broken_copy(self.edit_declaration(
            lambda v: v["tools"]["get_profile"].update(summary="get_profile 로 계정을 읽어요.")))
        self.assert_reported(problems, "도구나 인자 이름")
        problems = self.broken_copy(self.edit_declaration(
            lambda v: v["tools"]["get_profile"].update(summary="search_messages 와 함께 써요.")))
        self.assert_reported(problems, "search_messages")
        problems = self.broken_copy(self.edit_declaration(
            lambda v: v["tools"]["get_profile"].update(summary="query 로 찾아요.")))
        self.assert_reported(problems, "query")

    def test_readme_tool_table_must_match_the_declared_tools(self):
        def add_row(root):
            path = root / "README.md"
            path.write_text(path.read_text().replace("| 메일 찾기 |", "| 남은 줄 | 지운 도구예요. |\n| 메일 찾기 |"))
        self.assert_reported(self.broken_copy(add_row), "줄 수")
        def name_tool(root):
            path = root / "README.md"
            path.write_text(path.read_text() + "\n`send_message` 로 보내요.\n")
        self.assert_reported(self.broken_copy(name_tool), "send_message")
        problems = self.broken_copy(self.edit_declaration(
            lambda v: v["tools"]["get_profile"].update(summary="README 에 없는 요약이에요.")))
        self.assert_reported(problems, "README")

    def test_connector_without_icon_is_reported(self):
        problems = self.broken_copy(self.edit_declaration(lambda v: v.pop("icon")))
        self.assert_reported(problems, "icon 칸을 선언하지 않았다: gmail")

    def test_invalid_link_is_reported(self):
        def change(root):
            path = root / "assistant.json"
            declared = json.loads(path.read_text(encoding="utf-8"))
            declared["link"] = "http://example.com/a b"
            path.write_text(json.dumps(declared), encoding="utf-8")
        self.assert_reported(self.broken_copy(change), "link 칸이 검증을 통과하지 못했다: gmail")

    def test_unsafe_icon_is_reported(self):
        def change(root):
            path = root / "icon.svg"
            path.write_text(path.read_text(encoding="utf-8").replace("</svg>", "<script/></svg>"), encoding="utf-8")
        self.assert_reported(self.broken_copy(change), "icon 칸이 검증을 통과하지 못했다: gmail")

    def test_icon_svg_without_namespace_is_reported(self):
        def change(root):
            path = root / "icon.svg"
            path.write_text(path.read_text(encoding="utf-8").replace(" " + SVG_NAMESPACE, ""), encoding="utf-8")
        self.assert_reported(self.broken_copy(change), "아이콘 SVG 가 %s 를 선언하지 않았다: gmail" % SVG_NAMESPACE)

    def test_briefing_dropped_by_the_catalog_is_reported(self):
        """대시보드가 경고만 남기고 빼는 브리핑 선언도 위반으로 센다. 승인 없는 읽기가 아닌 도구는 줄 도구가 되지 못한다."""
        problems = self.broken_copy(self.edit_declaration(lambda v: v.update(briefing={"tool": "send_message"})))
        self.assert_reported(problems, "briefing 선언이 검증을 통과하지 못했다: gmail")

    def test_companions_dropped_by_the_catalog_are_reported(self):
        """대시보드가 경고만 남기고 빼는 `companions` 선언도 위반으로 센다. 자기 자신은 함께 쓸 플러그인이 아니다."""
        problems = self.broken_copy(self.edit_declaration(
            lambda v: v.update(companions=[{"id": "gmail", "reason": "이유"}])))
        self.assert_reported(problems, "companions 가 검사를 통과하지 못했다: gmail")

    def test_unknown_companion_is_reported(self):
        """폴더 이름이 아니라 플러그인 id 로 견준다. 있는 플러그인만 적으면 통과한다."""
        def declare(*ids):
            return self.broken_copy(self.edit_declaration(
                lambda v: v.update(companions=[{"id": i, "reason": "함께 연결해요."} for i in ids])))
        self.assertEqual(declare("github", connector_id(CONNECTORS / "career")), [])
        self.assertEqual(declare("github", "no-such-plugin"),
                         ["companions 에 없는 플러그인이 있다: gmail ['no-such-plugin']"])

    def test_write_tool_without_outbound_is_reported(self):
        problems = self.broken_copy(self.edit_declaration(lambda v: v["tools"]["create_draft"].pop("outbound")))
        self.assert_reported(problems, "outbound 를 boolean 으로 선언하지 않았다: create_draft")

    def test_outbound_tool_with_open_grant_is_reported(self):
        problems = self.broken_copy(self.edit_declaration(lambda v: v["tools"]["send_message"].pop("grant")))
        self.assert_reported(problems, "grant 가 false 가 아니다: send_message")
        # plugin 의 검증도 같은 선언을 거절한다. 그 까닭이 위반 글에 든다.
        self.assert_reported(problems, "manifest 검증 실패: outbound 가 참인 도구")

    def test_identifier_missing_from_the_server_schema_is_reported(self):
        problems = self.broken_copy(self.edit_declaration(
            lambda v: v["tools"]["delete_filter"].update(identifiers=["filter_id", "rule_id"])))
        self.assert_reported(problems, "입력 스키마에 없는 인자가 있다: delete_filter ['rule_id']")

    def test_secret_argument_missing_from_the_server_schema_is_reported(self):
        problems = self.broken_copy(self.edit_declaration(
            lambda v: v["tools"]["search_messages"].update(secret_arguments=["query", "approvalNumber"])))
        self.assert_reported(problems, "secret_arguments 에 서버의 입력 스키마에 없는 인자가 있다: search_messages ['approvalNumber']")

    def test_secret_argument_in_the_server_schema_passes(self):
        def mutate(value):
            for tool in ("search_messages", "create_filter", "apply_labels_to_query", "trash_messages_by_query"):
                value["tools"][tool]["secret_arguments"] = ["query"]
        self.assertEqual(self.broken_copy(self.edit_declaration(mutate)), [])

    def test_scheduled_write_arguments_must_be_in_the_server_schema(self):
        """예약 작업에 여는 선언의 인자 이름은 그 도구와 되돌리는 도구의 입력 스키마에 있어야 한다."""
        def declare(**changed):
            return self.broken_copy(self.edit_declaration(lambda v: v["tools"]["trash_messages"].update(scheduled_write={
                "items": "subjects", "ids": "message_ids",
                "undone_by": "restore_messages", **changed})))
        self.assertEqual(declare(), [])
        self.assert_reported(declare(items="titles"), "scheduled_write 에 서버의 입력 스키마에 없는 인자가 있다: trash_messages ['titles']")
        self.assert_reported(declare(target="mailbox_id"), "scheduled_write 에 서버의 입력 스키마에 없는 인자가 있다: trash_messages ['mailbox_id']")
        self.assert_reported(declare(undone_by="delete_filter"),
                             "scheduled_write 의 되돌리는 도구가 ids 인자를 받지 않는다: trash_messages message_ids")

    def test_secret_argument_left_out_of_another_tool_is_reported(self):
        """한 도구가 비밀로 선언한 이름을 다른 도구도 받으면 그 도구의 기록에 같은 값이 남는다."""
        problems = self.broken_copy(self.edit_declaration(
            lambda v: v["tools"]["search_messages"].update(secret_arguments=["query"])))
        self.assert_reported(
            problems, "다른 도구가 비밀로 선언한 인자를 secret_arguments 에 적지 않았다: apply_labels_to_query ['query']")

    def test_secret_field_not_marked_secret_is_reported(self):
        def mutate(value):
            for field in value["fields"]:
                if field["env"] == "GMAIL_OAUTH_CLIENT_SECRET":
                    field["secret"] = False
        self.assert_reported(self.broken_copy(self.edit_declaration(mutate)), "secret")

    def test_third_party_import_in_local_helper_is_reported(self):
        def change(root):
            server = root / "scripts/third_party_probe.py"
            server.write_text("import requests\n", encoding="utf-8")
        self.assert_reported(self.broken_copy(change), "requests")

    def test_remote_connector_violations_are_reported(self):
        """원격 플러그인도 선언, 적어 둔 서버 도구 목록, 실행 코드가 없다는 약속을 함께 본다."""
        remotes = [root for root in connector_dirs() if is_remote(root)]
        self.assertTrue(remotes, "원격 플러그인을 찾지 못했다")
        formula_checked = False
        for source in remotes:
            tools = read_json(source / "assistant.json")["tools"]
            copied = next(iter(tools))
            writes = [name for name, spec in tools.items() if "formula_free" in spec]
            with self.subTest(connector=source.name):
                self.assertEqual(self.broken_copy(lambda root: None, source), [])
                self.assert_reported(self.broken_copy(self.edit_server(
                    lambda server: server.update(headers={"X-Test": "a"})), source), "type 과 https url 만")
                self.assert_reported(self.broken_copy(lambda root: (root / "dist").mkdir(), source), "실행 코드가 있다")
                self.assert_reported(self.broken_copy(self.edit_declaration(
                    lambda v: v["tools"].update(get_missing_rows=v["tools"][copied])), source), "get_missing_rows")
                # 읽기만 여는 원격 플러그인에는 수식을 막을 도구가 없다.
                if writes:
                    formula_checked = True
                    self.assert_reported(self.broken_copy(self.edit_declaration(
                        lambda v: v["tools"][writes[0]].update(formula_free="rows")), source), "formula_free 에")
        self.assertTrue(formula_checked, "formula_free 를 선언한 원격 플러그인을 찾지 못했다")

    def test_unmarked_read_follows_the_recorded_marks(self):
        """표시 없는 서버의 읽기 도구는 `unmarked_read` 가 있어야 하고, 서버가 표시를 준 도구에는 적을 수 없다."""
        source = REPO / "connectors/law-search"
        name = next(iter(read_json(source / "assistant.json")["tools"]))

        def mark(annotations):
            def change(root):
                path = root / "tests/server-tools.json"
                value = read_json(path)
                next(tool for tool in value["tools"] if tool["name"] == name)["annotations"] = annotations
                path.write_text(json.dumps(value), encoding="utf-8")
            return change
        self.assert_reported(self.broken_copy(self.edit_declaration(
            lambda v: v["tools"][name].pop("unmarked_read")), source), "읽기 전용 표시와 READ 선언이 다르다")
        for annotations in ({"readOnlyHint": False}, {"destructiveHint": True}, {"readOnlyHint": True}):
            with self.subTest(annotations):
                self.assert_reported(self.broken_copy(mark(annotations), source), "unmarked_read 를 적었다")

    def test_python_server_is_reported(self):
        def change(root):
            (root / "server.py").write_text("print('unused')\n", encoding="utf-8")
        self.assert_reported(self.broken_copy(change), "Python MCP 서버")

    def test_wrong_runtime_is_reported(self):
        def change(root):
            path = root / ".mcp.json"
            value = read_json(path)
            next(iter(value["mcpServers"].values()))["command"] = "python3"
            path.write_text(json.dumps(value), encoding="utf-8")
        self.assert_reported(self.broken_copy(change), "command 가 bun")

    def test_unbundled_entrypoint_is_reported(self):
        def change(root):
            path = root / ".mcp.json"
            value = read_json(path)
            next(iter(value["mcpServers"].values()))["args"] = ["${CLAUDE_PLUGIN_ROOT}/src/server.ts"]
            path.write_text(json.dumps(value), encoding="utf-8")
        self.assert_reported(self.broken_copy(change), "묶음 파일 하나")


if __name__ == "__main__":
    unittest.main()
