## ADR-20261202 / career-context-basis: 공부 추천의 기준 버전은 관심사 문서에서 계산하고, 후보 조회가 문서 본문과 기준 버전을 함께 준다

- **status**: `accepted`
- **decision-type**: `architecture`
- **areas**: `data`
- Date: 2026-12-02
- **현재 규칙의 원본**: 문서 키와 기준 버전 계산은 [`career-store/context.ts`](../../../connectors/career/scripts/lib/career-store/context.ts), 후보 응답과 추천 저장의 대조는 [`study/service.ts`](../../../connectors/career/scripts/lib/career-store/study/service.ts), 문서의 원본 자리와 고치는 방법은 [`career-connector/SKILL.md`](../../../connectors/career/plugin/agent-skills/career-connector/SKILL.md) 의 "자리" 표가 갖는다
- **결정**:
  - 공부 추천의 후보자 기준 버전은 사람이 따로 올리는 값이 아니라 학습 관심사 문서(`learning-interests`)에서 계산한다. 지금은 정규화한 본문의 SHA-256 으로 낸다([ADR-146](ADR-146-커리어-표-데이터는-에이전트-작업-폴더의-sqlite-가-갖는다.md)).
  - 후보자 맥락 문서의 키는 `learning-interests`, `position-preferences`, `application-state`, `career-status` 넷으로 고정한다. 연락처와 신원이 든 지원서 공통 프로필은 문서 키에 넣지 않는다([ADR-20261202 / application-profile-source](ADR-20261202-application-profile-source.md)).
  - 문서는 칸을 나눈 전용 테이블이 아니라 모델이 읽는 Markdown 본문 하나다.
  - 후보 조회 응답이 그 문서의 본문과 기준 버전을 함께 돌려준다. 추천을 저장할 때 받은 기준 버전이 지금 값과 다르면 거부한다.
  - 문서의 원본 자리는 그 사용자의 기억이다. 실행기는 에이전트가 실행 직전에 작업 폴더로 옮겨 쓴 사본을 읽는다. 원본 ADR 의 커리어 Backend 문서 자리는 career-os ADR-147(옮기지 않음)과 ADR-146 의 단계 2 가 바꿨다.
- **옮겨 온 곳**: [ADR-131](archive/ADR-131-후보자-맥락은-backend-문서로-두고-공부-추천-기준-버전을-문서-버전에서-계산한다.md) 의 결정 가운데 오래 남길 것만 옮겼다. 원본의 당시 맥락과 작업 기록은 원본에 남는다

### 맥락

학습 관심사가 개인 지식 기반, 스킬 본문, 제품 문서에 서로 다르게 적혀 있었고 모델은 스킬 본문을 먼저 따랐다.
관심사를 고치는 일과 기준 버전을 올리는 일이 서로 다른 곳에서 일어났다.
버전을 올리지 않으면 예전 관심사로 제외한 자료가 유효기간 동안 다시 나오지 않았다.
공부 추천의 소스, 자료, 추천 이력, 제외 판정은 이미 커리어 저장소에 있었고 판단 기준만 밖에 있었다.
같은 사실이 두 곳에 있으면 어느 쪽이 최신인지 판정할 수 없다는 이유는 [ADR-20261202 / career-exclusion-source](ADR-20261202-career-exclusion-source.md) 와 같다.

### 대안 기각

- **문서 키마다 칸을 나눈 전용 테이블**: 이 값을 읽는 쪽은 스크립트가 아니라 모델이다. 경험의 경계처럼 문장으로 적는 내용은 칸에 맞지 않고, 항목이 바뀔 때마다 마이그레이션이 필요하다. 스크립트가 계산하는 재지원 간격은 이미 `position_exclusions.expires_at` 에 있다.
- **문서를 저장할 때 공부 추천 제어 행도 같은 transaction 에서 갱신한다**: 후보자 맥락 쪽이 공부 추천 테이블에 직접 쓰게 되고, 수동 명령도 남아 두 경로가 같은 값을 바꾼다.
- **스킬이 문서를 따로 조회한다**: 후보 조회와 문서 조회 사이에 관심사가 바뀌면 추천 저장이 거부된다. 후보 응답에 넣으면 본문과 기준 버전이 한 응답에서 나온다.
- **지원서 공통 프로필도 맥락 문서로 둔다**: 지원서를 쓸 때만 필요하고 거의 바뀌지 않는다. 연락처와 신원이 커리어 저장소와 그 백업에 복제되는 위험이 이득보다 크다.

### 결과

- 얻는 것: 관심사를 고치면 다음 후보 조회부터 새 기준 버전이 적용되고 예전 판정이 조회에서 빠진다. 스킬 본문과 제품 문서는 관심 분야를 적지 않고 문서를 가리킨다.
- 감당할 것: `learning-interests` 문서가 없으면 후보 조회가 `CANDIDATE_CONTEXT_MISSING` 으로 멈춘다. 판정만 초기화하려 해도 본문을 고쳐야 한다. 본문을 예전 것으로 되돌리면 기준 버전도 예전 값으로 돌아간다([ADR-146](ADR-146-커리어-표-데이터는-에이전트-작업-폴더의-sqlite-가-갖는다.md)).
