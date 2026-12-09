# 계획 검사

파일 길이의 언어별 적용 범위와 상한은 [rule-44](../docs/code-rules/rule-44.md)가 가리키는 검사기를 따른다.
계획에서는 운영 Java 파일을 먼저 확인한다.
패키지 클래스 상한은 `PackageLayoutRules.APPLICATION_SIZE_LIMIT`(application 바로 아래 클래스 수) 와 같은 값이어야 한다. `test/repo/plan-overlay.test.ts` 가 두 값을 대조한다.

| 값 | 값 |
| --- | --- |
| 파일 길이 상한 | `500` |
| 파일 길이 대상 | `backend/core/src/main/**/*.java`, `backend/admin/src/main/**/*.java`, `backend/app/src/main/**/*.java` |
| 패키지 클래스 상한 | `30` |
| 패키지 클래스 대상 | `backend/core/src/main/java/**/application/*.java`, `backend/admin/src/main/java/**/application/*.java`, `backend/app/src/main/java/**/application/*.java` |
| 느린 e2e | `web/test/browser/**/*.spec.ts` |

## 저장소 배치

| 값 | 값 |
| --- | --- |
| tasks 경로 | 새 기능은 `docs/features/<영역>/<기능>/tasks/`, 기존·기능 없는 작업은 `tasks/` |
| ADR 폴더 | `docs/adr` `backend/docs/adr` `web/docs/adr` `hermes/docs/adr` `connectors/*/docs/adr` |
| ADR 색인 생성 | 하지 않는다 |
| ADR 대체 배치 | `archive/` 폴더 |

ADR 목록(`docs/adr/INDEX.md` 와 모듈마다의 `INDEX.md`)은 직접 관리한다. `adr-docs.ts write-index` 를 돌리지 않는다.

## PR 단위

plan 은 줄 수가 아니라 층으로 나눈다. 기능은 backend PR(서버 계약, 저장, API 와 그 테스트) 다음에 web 연동 PR(화면과 브라우저 테스트)이 기본이다.
운영 코드 줄 수는 막는 상한이 아니라 경고 기준이라 이 오버레이에 「PR 줄 수 상한」 을 두지 않는다. 기준과 층 섞임 판정은 `scripts/pr/pr-size.mjs` 가, 규칙은 `AGENTS.md` 「머지는 PR 로 한다」 가 갖는다.

구현 PR 이 기능 README 의 `상태:` 줄을 바꾸면 `node scripts/docs/move-features.ts` 로 영역 목록을 다시 만든다.
