# 커리어 플러그인 ADR 목록

커리어 플러그인 하나의 코드가 지키는 결정이다.
무엇을 ADR 로 두는지와 문서의 모양, 둘 곳은 [`docs/adr/INDEX.md`](../../../../docs/adr/INDEX.md) 가 갖는다.

<!-- adr-list begin: scripts/docs/adr-index.ts 가 만든다. 고치지 말고 ADR 을 고친 뒤 그 스크립트를 돌린다. -->

## 결정 목록

결론이 `-` 인 문서는 아직 [새 모양](../../../../docs/adr/INDEX.md#문서-하나의-모양)으로 다시 쓰지 않았다. 다른 ADR 이 고친 부분은 `scripts/docs/adr-old-form.json` 의 설명을 본다.

| 식별자 | 제목 | 결론 | 상태 |
| --- | --- | --- | --- |
| [ADR-146](ADR-146-행이-많은-커리어-데이터는-커리어-에이전트-작업-폴더의-sqlite-가-갖는다.md) | 공고, 회사, 공부, 면접 데이터는 커리어 작업 폴더의 SQLite 파일 하나에 둔다 | 줄이 많은 커리어 데이터는 에이전트 주인의 작업 폴더에 있는 SQLite 파일 하나가 원본이다. | Accepted |
| [ADR-148](ADR-148-지원-준비는-비서의-셸-실행-공간에서-하고-작업본-동기화와-노트북-전용-스킬을-두지-않는다.md) | 지원 준비는 비서의 셸 실행 공간 한 곳에서만 한다 | 커리어 스킬은 모두 비서 에이전트의 셸 실행 공간에서 돌고, 지원 자료는 커리어 작업 폴더에만 둔다. | Accepted |
| [ADR-20261202 / application-profile-source](ADR-20261202-application-profile-source.md) | 지원서 공통 프로필은 기억에만 두고 커리어 저장소에 복제하지 않는다 | 이름과 연락처가 든 지원서 공통 프로필의 원본은 그 사용자의 기억 하나다. | Accepted |
| [ADR-20261202 / career-context-basis](ADR-20261202-career-context-basis.md) | 공부 추천의 기준 버전은 관심사 글의 본문에서 계산한다 | 사람이 버전 번호를 올리지 않는다. | Accepted |
| [ADR-20261204 / career-local-runner](ADR-20261204-career-local-runner.md) | 커리어 실행기는 실행 파일 하나로 묶고 셸의 `.env` 를 읽지 않는다 | - | Accepted |

<!-- adr-list end -->
