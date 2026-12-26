# 계획 검사

패키지 클래스 상한은 `PackageLayoutRules.APPLICATION_SIZE_LIMIT`(`application` 직하와 `service`, `support` 를 더한 클래스 수) 와 같은 값이어야 한다. `test/repo/plan-overlay.test.ts` 가 두 값을 대조한다.
계획 검사는 폴더마다 따로 세어 미리 알리고, 세 폴더를 더한 수는 구조 검사가 막는다.

| 값 | 값 |
| --- | --- |
| 패키지 클래스 상한 | `30` |
| 패키지 클래스 대상 | `backend/shared/src/main/java/**/application/*.java`, `backend/shared/src/main/java/**/application/service/*.java`, `backend/shared/src/main/java/**/application/support/*.java`, `backend/user/src/main/java/**/application/*.java`, `backend/user/src/main/java/**/application/service/*.java`, `backend/user/src/main/java/**/application/support/*.java`, `backend/core/src/main/java/**/application/*.java`, `backend/core/src/main/java/**/application/service/*.java`, `backend/core/src/main/java/**/application/support/*.java`, `backend/quality/src/main/java/**/application/*.java`, `backend/quality/src/main/java/**/application/service/*.java`, `backend/quality/src/main/java/**/application/support/*.java`, `backend/admin/src/main/java/**/application/*.java`, `backend/admin/src/main/java/**/application/service/*.java`, `backend/admin/src/main/java/**/application/support/*.java`, `backend/app/src/main/java/**/application/*.java`, `backend/app/src/main/java/**/application/service/*.java`, `backend/app/src/main/java/**/application/support/*.java` |
| 느린 e2e | `web/test/browser/**/*.spec.ts` |

## 저장소 배치

| 값 | 값 |
| --- | --- |
| tasks 경로 | 새 기능은 `docs/features/<영역>/<기능>/tasks/`, 기존·기능 없는 작업은 `tasks/` |
| ADR 폴더 | `docs/adr` `backend/docs/adr` `web/docs/adr` `hermes/docs/adr` `browser-image/docs/adr` `connectors/docs/adr` `connectors/*/docs/adr` |
| ADR 색인 생성 | 하지 않는다 |
| ADR 대체 배치 | `지운다` |
| ADR 개정 방식 | `본문을 고친다` |
| ADR 작성 안내 | `한다` |
| 도메인 규칙 자리 | 기능 README 의 "정한 규칙" 절 |

조사는 phase 로 만들지 않는다. 조사 절차를 phase 에 적으면 구현 문서에 운영 서버 접근 명령이 섞이고 결론을 어디에 남길지 정하기 어렵다. 조사 결과를 [기준에 맞는 자리](../docs/adr/INDEX.md#무엇을-adr-로-두는가)에 남긴 뒤 구현 계획을 세운다.

## PR 단위

PR 을 나누는 규칙은 루트 [`AGENTS.md`](../AGENTS.md#머지는-pr-로-한다) 의 「머지는 PR 로 한다」 가 갖는다.
운영 코드 줄 수는 막는 상한이 아니라 경고 기준이라 이 오버레이에 "PR 줄 수 상한" 행을 두지 않는다.
