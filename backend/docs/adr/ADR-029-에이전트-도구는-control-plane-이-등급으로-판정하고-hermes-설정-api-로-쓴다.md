# ADR-029: 에이전트 도구는 Control Plane 이 등급으로 판정하고 Hermes 설정 API 로 쓴다

**누가 어떤 도구를 켤 수 있는지는 Control Plane 이 정하고, 고른 목록은 Hermes profile 설정에만 둔다. 데이터베이스에 사본을 두지 않는다.**

## 왜

예전에는 운영 스크립트가 profile 설정을 고쳐 도구를 바꿨다. 사용자가 만든 에이전트의 도구를 화면에서 고르려면 설정을 쓰는 API 가 필요했다.

그런데 Hermes 의 `PUT /api/config` 는 어느 설정이든 바꿀 수 있고, 요청자가 그 profile 의 주인인지 보지 않는다.
예를 들어 도구 목록을 바꾸는 요청에 남의 profile 이름이나 모델 설정을 함께 넣을 수 있다. 그래서 앞뒤에 판정이 필요했다.

## 정한 것

- **정본**: 도구 목록은 profile 설정의 `platform_toolsets.api_server` 가 갖는다. Control Plane 은 보일 때와 쓸 때 Hermes 에서 읽는다.
- **등급**: Control Plane 이 도구마다 주인이 켤 수 있는지 관리자만 켤 수 있는지 판정한다. 등급 표는 [`AgentToolPolicy`](../../core/src/main/java/com/bifos/assistant/agent/domain/AgentToolPolicy.java), 나누는 기준은 [에이전트 도구 기본 열기](../../../docs/features/agent/open-agent-tools/README.md#정한-규칙)가 갖는다.
- **지난 대화 찾기**: `session_search` 는 관리자만 켠다. 이 도구는 다른 profile 의 대화까지 열 수 있어, 주인 등급이면 누구나 남의 대화를 읽는다.
- **기억**: Hermes 내장 `memory` 는 아무도 켜지 못한다. 기억의 권한은 Control Plane 이 정한다([ADR-003](ADR-003-memory-권한은-요청자가-볼-수-있는-항목만-주입해-강제한다.md)).
- **늘 켜는 것**: Control Plane 의 MCP 서버와 그 에이전트에 붙은 플러그인 서버는 목록에서 뺄 수 없다.
- **내장 위임**: Hermes 의 `delegation` 은 늘 뺀다. 맡기는 일은 Control Plane 이 세고 멈출 수 있는 `agent_delegate` 로 한다.
- **요청 검사**: 대시보드 plugin 이 profile 하나와 허용한 설정 칸만 담았는지 다시 검사한다. 모르는 도구 이름과 허용하지 않은 칸은 거절한다.
- **토큰**: Control Plane 은 공유 서비스 토큰 하나로 대시보드를 부른다.
- **공통 비활성화 목록**: 켜려는 도구가 `agent.disabled_toolsets` 에 있으면 plugin 이 그 이름을 뺀다. 이 목록은 다른 platform 에도 걸리므로 다른 platform 의 도구가 달라지지 않게 함께 고정한다.
- **허락하는 때**: 관리자 등급은 켤 때 한 번 확인한다. 도구를 쓸 때마다 이 등급을 다시 묻지는 않는다.

## 고르지 않은 방법

- **운영 스크립트로만 바꾼다**: 사용자가 자기 에이전트의 도구를 고르지 못한다.
- **profile 마다 대시보드 토큰을 둔다**: 발급과 교체만 늘고, 토큰을 모두 Control Plane 이 쥐므로 그곳이 뚫리면 결과가 같다.
- **도구 목록을 데이터베이스에도 둔다**: 정본이 둘이 되어 대시보드에서 바꾼 값과 어긋난다.
- **API server plugin 에 전용 쓰기 경로를 만든다**: gateway 를 다시 띄워야 하고 Hermes 의 설정 쓰기를 다시 만들게 된다.

## 감수하는 점

- **공유 토큰**: 이 토큰이 새면 다른 profile 의 도구 목록도 바뀔 수 있다. plugin 의 칸 검사가 바꿀 수 있는 범위를 줄인다.
- **두 곳의 검사**: 등급 판정과 plugin 검사가 함께 있어야 안전하다. 한쪽을 바꾸면 다른 쪽도 본다.
- **Hermes 가 더한 도구**: Hermes 가 새 도구를 스스로 켤 수 있다. 도구 조회와 운영의 버전 올리기 검사로 찾고, 실행마다 검사하지는 않는다.

---

- **status**: `accepted`
- Date: 2026-09-29 (원문에 적힌 가장 이른 날짜. 2026-12-03, 2026-12-16 에 고침)
- 정한 사람: 등급을 연 것과 내장 위임을 뺀 것은 사용자. 처음 결정은 적혀 있지 않다
- 코드: [`AgentToolService`](../../core/src/main/java/com/bifos/assistant/agent/application/AgentToolService.java), [`toolconfig.py`](../../../hermes/plugins/dashboard-profile-api/toolconfig.py)
- 지금 동작: [에이전트 도구](../../../docs/features/agent/agent-skill/flow.md#에이전트-도구)
- Hermes 계약: [설정 API와 profile 경계](../../../hermes/docs/contract/settings-api.md#설정-api와-profile-경계), [지난 대화 검색의 범위](../../../hermes/docs/contract/settings-api.md#지난-대화-검색의-범위)
