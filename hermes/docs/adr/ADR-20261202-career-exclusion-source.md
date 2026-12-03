## ADR-20261202 / career-exclusion-source: 회사 근거와 개인 공고 제외 규칙은 커리어 저장소의 테이블이 원본이고, 제외 규칙은 통째로 바꾼다

- **status**: `accepted`
- **decision-type**: `architecture`
- **areas**: `data`
- Date: 2026-12-02
- **현재 규칙의 원본**: 테이블은 [`career-store/ddl.ts`](../../../connectors/career/scripts/lib/career-store/ddl.ts) 의 `company_evidence` 와 `position_exclusions`, 제외 규칙을 바꾸는 순서는 [`positions/service.ts`](../../../connectors/career/scripts/lib/career-store/positions/service.ts) 와 [`positions/repository.ts`](../../../connectors/career/scripts/lib/career-store/positions/repository.ts) 의 `lockExclusions`, 수집 전에 규칙을 읽는 곳은 [`collect_live_postings.ts`](../../../connectors/career/scripts/position-recommender/collect_live_postings.ts), 사람이 고치는 방법은 [`career-connector/SKILL.md`](../../../connectors/career/plugin/agent-skills/career-connector/SKILL.md) 의 "자리" 표가 갖는다
- **결정**:
  - 회사 근거는 `company_evidence`, 개인 공고 제외 규칙은 `position_exclusions` 테이블 하나가 원본이다. 파일로 따로 두지 않는다. 지금 두 테이블은 작업 폴더의 SQLite 저장소에 있다([ADR-146](ADR-146-행이-많은-커리어-데이터는-커리어-에이전트-작업-폴더의-sqlite-가-갖는다.md)).
  - 수집기는 외부 소스에 요청하기 전에 저장소에서 제외 규칙을 읽는다. 회사 근거는 회사 tier 실행 단위로 저장소에 저장한다.
  - 제외 규칙은 받은 목록으로 통째로 바꾼다. 그래서 잠글 단위는 실행 하나가 아니라 규칙 테이블 전체이고, 바꾸기 전에 그 단위를 먼저 잡는다([ADR-20261202 / career-query-unit-writes](ADR-20261202-career-query-unit-writes.md)).
- **옮겨 온 곳**: [ADR-123](archive/ADR-123-회사-근거와-개인-제외-정책은-backend가-소유한다.md) 의 결정 가운데 오래 남길 것만 옮겼다. 원본의 당시 맥락과 작업 기록은 원본에 남는다

### 맥락

공고와 분석, 추천 실행은 이미 커리어 저장소가 가졌고, 파일로 남은 것은 회사 조사와 개인 제외 규칙 둘뿐이었다.
그 둘 때문에 스킬이 작업본을 주고받는 단계와 그 실패 처리를 따로 밟았다.
근거를 깊게 모으기로 하면서 공시의 직원 현황, 기술 블로그, GitHub 수집 결과가 회사마다 쌓인다.
파일에 두면 회사 하나의 근거가 늘 때마다 작업본 전체를 다시 보내야 했다.

### 대안 기각

- **회사 조사는 파일에, 근거는 저장소에 나눠 둔다**: 같은 회사의 사실이 두 곳에 있어 어느 쪽이 최신인지 판정할 수 없다. 유효기간 계산도 두 벌이 된다.
- **개인 제외 규칙만 파일에 남긴다**: 규칙이 한 파일이라 옮기는 비용이 가장 작았고, 남기면 그 하나 때문에 작업본을 주고받는 단계가 계속 필요했다.

### 결과

- 얻는 것: 스킬에서 파일을 주고받는 단계와 그 실패 처리가 없다. 회사 근거가 늘어도 주고받는 양이 늘지 않는다. 유효기간 판정이 한 곳에서 일어난다. 여러 실행이 같은 근거를 함께 쓴다.
- 감당할 것: 사람이 파일을 편집기로 열어 고치던 길이 없다. 제외 규칙은 실행기 명령으로 고치고, 편집기로 여는 것만큼 편하지 않다. 저장소를 읽지 못하면 수집 자체가 시작되지 않는다. 공고 저장도 같은 저장소에 기대므로 새로 생기는 의존은 아니다.
