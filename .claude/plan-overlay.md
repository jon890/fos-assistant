# 계획 검사

패키지 클래스 상한은 `PackageLayoutRules.APPLICATION_SIZE_LIMIT`(application 바로 아래 클래스 수) 와 같은 값이어야 한다. `test/repo/plan-overlay.test.ts` 가 두 값을 대조한다.

| 값 | 값 |
| --- | --- |
| 패키지 클래스 상한 | `30` |
| 패키지 클래스 대상 | `backend/shared/src/main/java/**/application/*.java`, `backend/user/src/main/java/**/application/*.java`, `backend/core/src/main/java/**/application/*.java`, `backend/quality/src/main/java/**/application/*.java`, `backend/admin/src/main/java/**/application/*.java`, `backend/app/src/main/java/**/application/*.java` |
| 느린 e2e | `web/test/browser/**/*.spec.ts` |

## 저장소 배치

| 값 | 값 |
| --- | --- |
| tasks 경로 | 새 기능은 `docs/features/<영역>/<기능>/tasks/`, 기존·기능 없는 작업은 `tasks/` |
| ADR 폴더 | `docs/adr` `backend/docs/adr` `web/docs/adr` `hermes/docs/adr` `connectors/*/docs/adr` |
| ADR 색인 생성 | 하지 않는다 |
| ADR 대체 배치 | `archive/` 폴더 |

조사는 phase 로 만들지 않는다. 조사 절차를 phase 에 적으면 구현 문서에 운영 서버 접근 명령이 섞이고 결론을 어디에 남길지 정하기 어렵다. 조사 결과를 ADR 이나 `docs/` 에 남긴 뒤 구현 계획을 세운다.

## PR 단위

PR 을 나누는 규칙은 [ADR-20261102 / feature-loop 6절](../docs/adr/ADR-20261102-feature-loop.md#pr-단위) 가 갖는다.
운영 코드 줄 수는 막는 상한이 아니라 경고 기준이라 이 오버레이에 "PR 줄 수 상한" 행을 두지 않는다.
