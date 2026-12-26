## ADR-20261026 / plugin-standard-format: Claude Code 와 Codex 의 플러그인을 그대로 읽고, 우리만 쓰는 정보는 `assistant.json` 에 둔다

**대시보드 plugin 은 Claude Code, Codex, 이식형 묶음의 정의 파일을 그대로 읽는다. 제목, 입력 칸, 도구의 위험도처럼 assistant 만 쓰는 정보는 `assistant.json` 하나에 덧붙인다.**

## 왜

우리만의 형식을 쓰면 다른 저장소가 만든 플러그인을 받을 때마다 고쳐야 한다.
예를 들어 금융 워크벤치는 이미 Claude Code 와 Codex 용 플러그인을 갖고 있었다. 파일 하나만 더해 같은 플러그인을 assistant 에서도 쓰고 싶었다.

그런데 도구가 얼마나 위험한지, 연결할 때 무엇을 입력받는지는 그 형식에 칸이 없다. 그 정보만 옆에 따로 둔다.

## 정한 것

- **정의 파일**: `.claude-plugin/plugin.json`, `.codex-plugin/plugin.json`, root 의 `plugin.json` 가운데 하나 이상이 있어야 한다. 이름이 서로 다르면 받지 않는다.
- **앞세우는 쪽**: `.claude-plugin` 이 있으면 스킬과 MCP 정의의 경로는 그쪽을 따른다.
- **MCP 서버**: 플러그인 하나에 하나만 받는다. 카탈로그와 도구 정책이 서버 하나를 전제한다.
- **전송 방식**: 로컬 실행형과 HTTP 원격을 받는다. SSE 전용 서버는 받지 않는다.
- **읽지 않는 것**: hook, 명령, 하위 에이전트, 남의 화면을 그리는 자원은 설치하지 않는다. Hermes 와 우리 화면에 옮길 자리가 없다.
- **`assistant.json` 이 없을 때**: 안전한 기본값으로 받는다. 기본값은 [ADR-20261101 / plugin-without-assistant-json](ADR-20261101-plugin-without-assistant-json.md) 이 갖는다.

## 고르지 않은 방법

- **정의 파일에 우리 칸을 더한다**: Claude Code 와 Codex 의 검증에서 경고나 실패가 날 수 있고 같은 값을 두 번 적어야 한다.
- **우리 정보를 이 저장소에 따로 모은다**: 도구를 만든 저장소와 떨어져, 도구가 바뀔 때 위험도가 함께 고쳐지지 않는다.
- **`connector.json` 이름을 그대로 쓴다**: 다른 저장소의 작성자가 무슨 파일인지 이름으로 알 수 없다.
- **MCP 서버를 여럿 받는다**: 카탈로그와 정책의 키를 모두 바꿔야 하는데 필요한 플러그인이 없었다.

## 감수하는 점

- 위험도는 플러그인을 만든 저장소의 판단이다. 다른 저장소의 것은 운영자가 목록에 올리기 전에 읽어 본다.
- 옛 이름 `connector.json` 을 읽는 코드가 아직 남아 있다. 이 저장소의 플러그인은 모두 `assistant.json` 을 쓴다.

## 기록

- **날짜**: 2026-10-26
- **status**: `accepted`
- **정한 사람**: 사용자. 플러그인을 그대로 받자는 방향을 정했다
- **관련 코드**: [`connector_manifest_io.py`](../../../hermes/plugins/dashboard-profile-api/connector_manifest_io.py), [`connector_manifest.py`](../../../hermes/plugins/dashboard-profile-api/connector_manifest.py)
- **형식**: [플러그인 만들기](../../README.md) 의 「assistant.json」
