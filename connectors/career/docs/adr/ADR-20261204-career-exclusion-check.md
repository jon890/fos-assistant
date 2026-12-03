## ADR-20261204 / career-exclusion-check: 대화에서 찾은 공고의 제외 판정은 수집기와 같은 코드가 하고, 판정하지 못한 공고는 보류한다

- **Date**: 2026-12-04
- **status**: `accepted`
- **decision-type**: `architecture`
- 이전 기록: [ADR-142](archive/ADR-142-먼저-살펴보기의-공고-제외-판정은-수집기와-같은-코드가-하고-식별-불가는-보류한다.md)

### 결정

에이전트가 대화나 웹 검색으로 찾은 공고가 개인 제외 규칙에 걸리는지는 모델이 아니라 실행기 명령 `position check-exclusions` 가 판정한다. 비교 순서와 URL 정규화는 수집기와 같은 함수(`feedback/exclusion-match.ts`)를 쓰고, 새 제외 규칙을 만들지 않는다.

입력은 공고마다 `url`, `company`, `title` 이고, `source` 와 `identityHash` 는 수집기나 공고 목록이 준 값만 받는다. `identityHash` 는 `source` 와 함께만 받고, 실행기도 모델도 주소나 제목에서 두 값을 만들지 않는다.

결과는 `excluded`, `clear`, `undeterminable` 셋이다. `clear` 는 그 공고에 적용되는 규칙을 모두 비교했다는 뜻이다. 규칙이 식별값을 요구하는데 호출자가 주지 못했거나, URL 을 정규화하지 못했거나, 규칙을 읽지 못하면 `undeterminable` 이고 그 공고는 추천하지 않는다.

### 이유와 결과

모델이 URL 을 비교하면 식별값만 저장된 제외, URL 이 바뀐 같은 공고, 추적 인자나 끝 슬래시만 다른 URL 이 새 제안으로 돌아왔다. 모델이 식별값을 만들거나 URL 을 정규화하면 같은 공고의 판정이 실행마다 달라진다. 수집기와 같은 코드가 판정하면 두 경로의 결과가 같다.

URL 에서 식별값을 유도하는 안은 수집기 어댑터마다 다른 식별 규칙을 복제해야 해서 기각했다. 식별값이 없으면 URL 만 비교하고 통과시키는 안은 식별값만 저장된 제외가 조용히 돌아와서 기각했다.

대가로 웹에서 찾은 공고는 대개 식별값이 없어, URL 없이 식별값만 저장된 제외가 하나라도 있으면 그 공고들이 보류된다. 회사 이름은 공백과 대소문자만 같게 보고, 법인명과 브랜드명 같은 별칭은 지침이 모델에게 맡긴다.

제외 규칙의 원본 자리는 [ADR-20261202 / career-exclusion-source](ADR-20261202-career-exclusion-source.md) 가 갖는다. 현재 원본은 [판정 명령](../../scripts/position-recommender/check_exclusions.ts), [비교 함수](../../scripts/position-recommender/feedback/exclusion-match.ts), 부르는 절차는 [`career-connector` 스킬](../../plugin/agent-skills/career-connector/SKILL.md) 에 있다.
