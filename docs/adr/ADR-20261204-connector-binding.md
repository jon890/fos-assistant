## ADR-20261204 / connector-binding: 플러그인은 사용자가 한 번 연결하고 자기 에이전트에 여럿 붙여 그 에이전트가 도구를 직접 부른다

- **Date**: 2026-12-04
- **status**: `accepted`
- **decision-type**: `architecture`
- 이전 기록: [ADR-083](archive/ADR-083-커넥터는-사용자가-한-번-연결하고-자기-에이전트에-여럿-붙여-그-에이전트가-도구를-직접-부른다.md). 그 ADR 의 바인딩 계약 가운데 지금 코드에 남은 것만 옮겼다.
- 연결을 등록하고 확인하는 공통 흐름은 [ADR-20261204 / connector-generic-connection](../../backend/docs/adr/ADR-20261204-connector-generic-connection.md), 연결 값을 두는 곳과 실행에 내주는 길은 [ADR-20261202 / connector-secrets](ADR-20261202-connector-secrets.md), 붙인 설치가 gateway 에 반영되는 규칙은 [ADR-20261204 / connector-apply](ADR-20261204-connector-apply.md) 가 갖는다.
- 플러그인이 고르는 바인딩 예외(`single_binding`, `sandbox_required`)는 [ADR-20261008 / connector-binding-guards](ADR-20261008-connector-binding-guards.md), 정의 어긋남의 다시 설치는 [ADR-20261009 / connector-install-drift](ADR-20261009-connector-install-drift.md), 읽은 글이 가는 곳마다의 판정은 [ADR-20261008 / read-data-flow](ADR-20261008-read-data-flow.md) 가 갖는다.

### 결정

**플러그인은 에이전트에게 도구를 쥐어 주는 것이고 에이전트의 역할을 넓혀 주는 것이다.**
플러그인은 따로 도는 실행 주체가 아니라 에이전트가 쓰는 도구 묶음이다.

사용자는 플러그인마다 계정을 한 번 연결한다. 그 연결을 자기 에이전트에 붙이고 뗀다.
한 에이전트에 연결을 여럿 붙일 수 있고, 한 연결을 자기 에이전트 여럿에 붙일 수 있다.
붙인 에이전트가 그 플러그인의 MCP 도구를 같은 turn 에서 직접 부른다.
도구마다의 위험도와 승인([ADR-049](../../backend/docs/adr/ADR-049-커넥터-도구-호출은-profile-plugin-의-hook-이-control-plane-에-물어-판정한다.md), [ADR-050](../../backend/docs/adr/ADR-050-커넥터-쓰기는-control-plane-이-승인-줄을-저장하고-승인한-인자로-한-번만-실행한다.md), [ADR-065](ADR-065-외부로-보내는-도구는-선언으로-상시-허락을-막을-수-있다.md))는 연결(사용자와 플러그인)에 묶인다.

| 항목 | 정한 것 |
| --- | --- |
| 연결 | 사용자마다 플러그인 하나에 하나다. 상시 허락과 승인 줄은 연결에 묶인다 |
| 붙이기 | 에이전트와 연결의 다대다 바인딩이다. 에이전트 상세의 "연결" 절에서 그 에이전트가 쓸 연결을 켜고 끈다 |
| 붙이는 사람 | 그 에이전트의 주인이 자기 연결만 붙인다. 관리자도 남의 에이전트에 붙이거나 남의 연결을 붙이지 못한다 |
| 공개 범위와 주인 | 연결이 붙은 에이전트는 `PRIVATE` 만 된다. 그룹에 공개된 에이전트에는 붙이지 못하고, 붙은 에이전트는 공개로 바꾸지 못한다. 주인은 바꿀 수 없다([ADR-20261205 / no-agent-owner-change](ADR-20261205-no-agent-owner-change.md)). 남이 주인의 계정으로 외부 서비스를 쓰지 못하게 하기 위해서다 |
| 설치 | 대시보드 plugin 이 그 profile 의 `mcp_servers` 에 서버를 더하고 `platform_toolsets.api_server` 에 그 이름을 더한다. Control Plane MCP 와 내장 도구는 그대로 둔다. 떼면 그 서버의 이름과 정의만 뺀다 |
| 도구 목록의 주인 | 플러그인 서버 이름은 설치가, 나머지 이름은 Control Plane 의 도구 저장([ADR-029](../../backend/docs/adr/ADR-029-에이전트-도구는-control-plane-이-등급으로-판정하고-hermes-설정-api-로-쓴다.md))이 쓴다. 도구 저장과 스킬 게시는 붙은 플러그인 서버 이름을 함께 보내고, 대시보드 plugin 은 그 이름이 빠진 요청을 거절한다 |
| 플러그인의 지침 | 플러그인의 스킬을 그 profile 의 스킬로 설치한다. `SOUL.md` 는 사용자의 성격 본문이라 건드리지 않는다. 떼면 그 스킬을 지운다. 지침은 매 turn 들어가지 않고 모델이 스킬을 읽을 때 들어간다 |
| 판정 | 그 profile 의 `fos-ctx` hook 이 설치가 적은 이름 대응 파일의 서버 도구를 Control Plane 에 묻는다. 대응 파일에는 그 profile 에 설치한 모든 플러그인 서버를 넣고, 선언을 읽지 못한 서버와 뗀 서버도 도구 없이 넣는다. Control Plane 은 실행의 에이전트에 붙은 연결 가운데 그 도구의 서버를 가진 연결로 판정한다. 대응 파일의 서버에 속하지만 선언에 없는 도구는 막는다. 플러그인이 아닌 도구는 플러그인이 없는 profile 과 같게 둔다. 관리자가 켠 `execute_code` 는 그대로 두고, 그 안에서 부른 플러그인 도구는 session 이 없어 판정이 막는다 |
| 승인한 호출의 실행 | 대시보드가 그 승인 줄의 에이전트 profile 에서 MCP 서버를 한 번 띄워 실행한다. 값은 Control Plane 이 요청에 넣는다([ADR-20261202 / connector-secrets](ADR-20261202-connector-secrets.md)). 승인할 때 그 바인딩이 `READY` 여야 한다 |
| 결과의 신뢰 경계 | 직접 부른 플러그인 도구의 결과는 `fos-ctx` 의 `transform_tool_result` hook 이 Control Plane 과 같은 모양의 `<external-data>` 로 감싼다. Hermes 는 그 위에 MCP 결과를 `<untrusted_tool_result>` 로 한 번 더 감싼다. 승인한 호출의 결과를 전하는 자동 turn 은 Control Plane 이 감싼다. 실행 기록의 도구 내용은 플러그인 도구의 것만 가린다 |
| 바인딩 상태와 에이전트 | 바인딩은 `PENDING` 과 `READY` 를 갖는다. 바인딩 상태가 에이전트를 켜거나 끄지 않는다. `READY` 가 아닌 바인딩의 도구는 판정이 막고, 에이전트의 다른 도구는 그대로 돈다. `PENDING` 이 `READY` 가 되는 길은 [ADR-20261204 / connector-apply](ADR-20261204-connector-apply.md) 가 갖는다 |
| 떼기 | 도구 목록에서 이름을 빼므로 다음 실행부터 막힌다. 떼기 전에 시작한 실행이 그 서버를 쥐고 있어도 대응 파일에 남은 서버로 그 호출을 판정이 막는다 |
| 붙일 수 있는 profile | 대시보드 plugin 이 플러그인을 받는다고 표시한 profile 이고 `fos-ctx` 가 켜져 있으며 `platform_toolsets.api_server` 목록에 Control Plane MCP 가 있어야 한다. Control Plane 이 만든 profile 은 처음부터 받고, 사람이 만든 profile 은 운영자가 표식과 `fos-ctx` 와 Control Plane MCP 를 넣은 뒤에 받는다. 조건의 정확한 모양은 [플러그인 연결](../features/connectors/connector/README.md) 이 갖는다 |
| 먼저 살펴보기 | 살펴보기 turn 은 그 에이전트에 붙은 연결의 도구를 직접 부르고, 플러그인 도구 판정의 살펴보기 경계가 그 호출에 그대로 걸린다. 살펴보기 트리는 다른 에이전트에 맡기지 않는다. 다른 에이전트는 셸이나 브라우저를 가질 수 있어 읽기 경계 밖이기 때문이다. [ADR-080](ADR-080-먼저-살펴보기는-점검-대화의-turn-하나로-돌고-읽기-경계를-control-plane-이-강제한다.md) 과 [ADR-082](ADR-082-먼저-살펴보기의-쓰기-도구는-관리자가-에이전트마다-켜고-커넥터-쓰기는-승인-카드로-보낸다.md) 의 "맡길 수 있는 곳은 요청자의 커넥터 에이전트뿐" 을 대체한다 |
| 이름 겹침 | 한 에이전트에 붙인 플러그인끼리 서버 이름, env 이름, 스킬 이름이 겹치거나, 플러그인 스킬 이름이 그 에이전트의 다른 스킬과 겹치면 붙이지 못한다 |

한 에이전트에 연결을 붙일지 에이전트를 나눌지의 기준은 [에이전트 스킬](../features/agent/agent-skill/README.md) 의 "언제 에이전트를 나누는가" 가 갖는다.

아침 브리핑 트리는 기본 비서에 연결이 없어 전문 에이전트에게 맡겨 읽는다. 맡을 에이전트의 profile 에 `fos-ctx` 판정 plugin 이 있어야 하고, 그 트리의 위험한 도구는 판정이 막는다. 그 예외는 [ADR-20261130 / morning-briefing](ADR-20261130-morning-briefing.md) 가 갖는다.

### 맥락

"커넥터는 에이전트에게 도구를 쥐어 주는 것이고 에이전트의 역할을 넓혀 주는 것으로 이해해야 한다" 는 사용자의 정의다(2026-10-05).
사용자는 커리어 에이전트에 커리어와 Gmail 플러그인을, 기본 에이전트에 가계부와 Gmail 을 함께 붙여 쓰기를 원했다.
"커리어와 커리어 커넥터를 나누는 것은 의미가 없고, 격리를 너무 많이 해서 불필요한 토큰을 쓰지 않게 한다" 는 원칙이다.

그 전에는 플러그인마다 전용 profile 과 전용 에이전트를 만들고, 일반 에이전트가 `agent_delegate` 로 맡겼다([ADR-039](../../backend/docs/adr/archive/ADR-039-외부-서비스-연결은-사용자별-전용-에이전트로-실행한다.md), [ADR-045](../../backend/docs/adr/archive/ADR-045-커넥터-에이전트는-자기-mcp-서버만-받고-memory-와-control-plane-도구를-받지-않는다.md)).
위임받은 실행은 Memory 를 받지 않아 부르는 쪽이 맥락을 `task` 에 담아야 했고, 결과는 다음 turn 으로 늦게 왔다.
2026-10-15 에 운영 연결이 모두 새 경로로 옮겨진 것을 확인하고, 사용자 결정으로 옛 전용 에이전트와 그 호환 경로를 지웠다.

코드와 Hermes 에서 확인한 제약이 결정의 모양을 정했다.

- 에이전트와 profile 은 1:1 이다. 에이전트에 붙인다는 것은 그 profile 에 설치한다는 뜻이다
- Hermes 는 MCP 결과를 `<untrusted_tool_result>` 로 감싸 넣는다([`hermes/docs/contract/tool-hooks.md`](../../hermes/docs/contract/tool-hooks.md#도구-결과를-바꾸는-hook) 의 "도구 결과를 바꾸는 hook")
- `transform_tool_result` hook 은 도구가 끝난 뒤, 결과가 문맥에 들어가기 전에 돌고 처음 돌려준 글이 결과를 바꾼다. hook 이 실패하면 원래 결과가 그대로 간다. 근거는 [`hermes/docs/contract/tool-hooks.md`](../../hermes/docs/contract/tool-hooks.md) 가 갖는다

### 대안 기각

- **플러그인 에이전트와 위임을 그대로 둔다**: 외부 글이 따로 도는 실행에 갇힌다. 그러나 플러그인을 쓸 때마다 위임 한 단계와 자식 실행이 들고, 맥락을 아는 한 에이전트가 바로 도구를 부르는 쓰임을 막는다.
- **연결 한 줄을 (에이전트, 플러그인) 으로 두고 붙일 때마다 값을 넣는다**: 단순하다. 그러나 플러그인이 특정 에이전트에 묶이고, 같은 계정을 붙일 때마다 다시 넣어야 한다. 사용자가 계정을 한 번 연결하는 쪽을 골랐다.
- **Control Plane MCP 가 플러그인 도구를 중계한다**: 서버마다 다른 도구 모양을 범용 도구 하나에 담아야 해 모델이 도구 설명을 잃는다(ADR-049 의 같은 기각). 호출마다 MCP 프로세스를 새로 띄워 대시보드의 동시 실행 한도를 함께 쓴다.
- **플러그인 지침을 `SOUL.md` 에 덧붙인다**: 성격 저장([ADR-019](../../backend/docs/adr/ADR-019-페르소나는-hermes-가-갖고-control-plane-은-화면만-준다.md))이 본문 전체를 쓰므로 덧붙인 지침이 지워지거나 사용자가 화면에서 지침을 고치게 된다.
- **격리 에이전트를 앞으로도 고를 수 있게 둔다**: 플러그인 에이전트를 기본으로 남기지 않는다는 원칙과 맞지 않고 코드 두 갈래를 계속 유지한다.
- **셸과 파일 계열 도구가 켜진 에이전트에는 붙이지 못하게 한다**: 사용자가 붙이려는 커리어 에이전트가 터미널과 파일 쓰기를 쓰고, 사용자가 한 에이전트로 쓰기를 골랐다. 셸은 실행 공간에서만 돌고([ADR-20261120 / no-local-shell](ADR-20261120-no-local-shell.md)), 연결 값은 profile 에 없다([ADR-20261202 / connector-secrets](ADR-20261202-connector-secrets.md)).

### 결과

- 얻는 것:
  - 한 에이전트가 Memory 와 대화 맥락을 가진 채 플러그인 도구를 바로 부른다. 계정은 한 번 연결하고 여러 에이전트가 쓴다.
  - **플러그인을 한 번 쓸 때 위임 자식 실행 하나와 부모의 자동 turn 하나가 없어진다.** [ADR-016](../../backend/docs/adr/archive/ADR-016-다중-에이전트-조율은-control-plane이-맡는다.md) 의 실측에서 도구 없이 짧게 답한 위임 자식 하나가 6,544 토큰, 자식이 없는 부모 실행이 8,033 토큰이었다. 그래서 줄어드는 입력은 최소 약 14,000 토큰으로 추정한다.
  - 쓰기의 승인, 밖으로 나가는 도구의 호출마다 승인, 가려진 인자 차단이 그대로다.
- 감당할 것:
  - **붙인 플러그인의 도구 정의가 그 에이전트의 모든 turn 에 들어간다.** 플러그인을 쓰지 않는 turn 에도 든다. 많이 붙일수록 커지므로 화면은 도구 수를 보이고 쓰지 않는 연결을 떼도록 안내한다.
  - **외부 글이 Memory 와 셸과 같은 실행에 들어온다.** 받은 메일의 숨은 지시가 모델을 속이면 읽은 것을 내보내려 할 수 있다. 플러그인의 쓰기는 승인 카드가, 밖으로 나가는 도구는 호출마다의 승인과 가려진 인자 차단이 막는다. 셸 명령, `web` 도구의 주소, 결과물 쓰기를 거친 흐름은 [ADR-20261008 / read-data-flow](ADR-20261008-read-data-flow.md) 의 판정 표가 통제 없음으로 적는다. 붙이는 화면이 이 위험을 한 줄로 알린다.
  - `<external-data>` 감싸기는 hook 이 실패하면 빠진다. 그때도 Hermes 의 `<untrusted_tool_result>` 는 남는다. 감싼 글을 모델이 지시로 읽지 않는다는 보장은 없다.
  - 플러그인의 지침은 스킬이라 모델이 읽을 때만 들어가고, `skills` 도구가 꺼진 에이전트는 받지 못한다.
  - 도구 목록을 두 곳(설치와 도구 저장)이 나눠 쓴다. 도구 저장이 플러그인 서버 이름을 빠뜨리면 대시보드 plugin 이 거절해 저장이 실패한다. 조용히 지워지는 쪽보다 낫다.

- **적용 범위**: `connector` 와 `agent` 패키지, `ConnectorPolicyService`, `McpCallerResolver`, 먼저 살펴보기의 시작 전 점검, 대시보드 plugin 의 플러그인 설치, `fos-ctx` 의 판정, "연결" 화면과 에이전트 상세의 "연결" 절. 흐름과 계약은 [플러그인 연결](../features/connectors/connector/README.md) 이 갖는다.
