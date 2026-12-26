# 커리어 플러그인 ADR 목록

커리어 플러그인 하나의 코드가 지키는 결정이다.
여러 모듈과 플러그인에 걸친 결정과 둘 곳, 작성 규칙은 [`docs/adr/INDEX.md`](../../../../docs/adr/INDEX.md) 가 갖는다.

## 결정 목록

| 식별자 | 제목 | 상태 |
| --- | --- | --- |
| [ADR-146](ADR-146-행이-많은-커리어-데이터는-커리어-에이전트-작업-폴더의-sqlite-가-갖는다.md) | 행이 많은 커리어 데이터는 커리어 에이전트 작업 폴더의 SQLite 가 갖는다 | Accepted. fos-agents career-os 에서 옮겼다 |
| [ADR-148](ADR-148-지원-준비는-비서의-셸-실행-공간에서-하고-작업본-동기화와-노트북-전용-스킬을-두지-않는다.md) | 지원 준비는 비서의 셸 실행 공간에서 하고 작업본 동기화와 노트북 전용 스킬을 두지 않는다 | Accepted. fos-agents career-os 에서 옮겼다 |
| [ADR-20261202 / application-profile-source](ADR-20261202-application-profile-source.md) | 지원서 공통 프로필의 원본은 fos-assistant 기억 하나이고 커리어 저장소에 복제하지 않는다 | Accepted |
| [ADR-20261202 / career-context-basis](ADR-20261202-career-context-basis.md) | 공부 추천의 기준 버전은 관심사 문서에서 계산하고, 후보 조회가 문서 본문과 기준 버전을 함께 준다 | Accepted |
| [ADR-20261202 / career-exclusion-source](ADR-20261202-career-exclusion-source.md) | 회사 근거와 개인 공고 제외 규칙은 커리어 저장소의 테이블이 원본이고, 제외 규칙은 통째로 바꾼다 | Accepted |
| [ADR-20261202 / career-query-unit-writes](ADR-20261202-career-query-unit-writes.md) | 커리어 저장소는 필요한 행만 질의로 읽고 바뀐 행만 쓰며, 동시 쓰기의 안전은 저장소 잠금에 둔다 | Accepted |
| [ADR-20261204 / career-exclusion-check](ADR-20261204-career-exclusion-check.md) | 대화에서 찾은 공고의 제외 판정은 수집기와 같은 코드가 하고, 판정하지 못한 공고는 보류한다 | Accepted |
| [ADR-20261204 / career-local-runner](ADR-20261204-career-local-runner.md) | 커리어 실행기는 scripts 원본을 실행 파일 하나로 묶어 부르고 셸 설정 파일을 읽지 않는다 | Accepted |
| [ADR-20261204 / interview-candidate-context](ADR-20261204-interview-candidate-context.md) | 면접 연습의 후보자 맥락은 정해진 칸의 계약 하나로 읽고, 공급자는 설정으로 명시한다 | Accepted |
