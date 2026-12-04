# 지난 대화 화면과 예전 대화 정리

## 목표

지난 대화 화면을 없애고 예전 대화를 정리한다.

**범위 외**: PR1의 살펴보기 실행과 배포.

## 컨텍스트

REQ1, REQ2, REQ3, REQ4, REQ5, REQ8을 맡는다. 설계의 PR2 범위를 따른다. 목록 코드 중 파일째 삭제하는 부분을 빼면 운영 코드 상한 안에서 처리할 수 있다.

**근거 문서**: `docs/features/chat/history-removal/spec.md`, `docs/features/chat/history-removal/design.md`

## 작업 항목

### 1. 화면, API, 데이터 정리

- 대화 목록 API, 웹 보관함과 provider, 이어서 하기 후보와 보고 열기 API를 지운다. 기존 주소는 한 줄 조회로 기본 대화만 연다.
- 목록 응답은 살아 있는 대화의 식별자만 돌려준다.
- Java 마이그레이션에서 옛 대화의 제안, 피드백, 보고 본문을 정리하고 지운 시각을 적는다. 이후 본문 정리는 기존 작업에 맡긴다.
- 기능 문서와 검사를 갱신한다.

## 변경 파일

| 경로 | 변경 |
| --- | --- |
| `backend/src/main/**` | 신규/수정 (목록 API, 마이그레이션, 링크 )|
| `backend/src/test/**` | 신규/수정 (API, 마이그레이션, 링크 검증 )|
| `web/src/**` | 신규/수정 (목록 제거, 주소 넘기기 )|
| `web/test/**` | 신규/수정 (데스크톱과 모바일 검증 )|
| `test/repo/**` | 수정 (판정 계약) |
| `web/docs/**` | 수정 (화면 경로) |
| `test/e2e/**` | 신규/수정 (HTTP 시나리오) |
| `docs/**` | 신규/수정 (현재 동작과 대체 기록 )|
| `backend/src/main/java/com/bifos/assistant/attention/application/RecentConversationCandidates.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/application/dto/ConversationCursor.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/application/dto/ConversationPage.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/presentation/ProactiveCheckReportController.java` | 삭제 |
| `backend/src/test/java/com/bifos/assistant/chat/ConversationPagingTest.java` | 삭제 |
| `web/src/app/api/proactive-checks/[checkId]/report/open/route.ts` | 삭제 |
| `web/src/components/chat/read-only-notice.tsx` | 삭제 |
| `web/src/components/shell/conversation-page.ts` | 삭제 |
| `web/src/components/shell/conversations-provider.tsx` | 삭제 |
| `web/src/components/shell/group-by-date.ts` | 삭제 |
| `web/src/components/shell/group-by-task.ts` | 삭제 |
| `web/src/components/shell/history-list.tsx` | 삭제 |
| `web/src/lib/conversation-list.ts` | 삭제 |
| `web/src/lib/proactive-report-api.ts` | 삭제 |
| `web/test/browser/read-only-conversation.spec.ts` | 삭제 |
| `web/test/unit/conversation-paging.test.ts` | 삭제 |
| `web/test/unit/group-by-task.test.ts` | 삭제 |

## 검증

```bash
node scripts/checks/check-mysql-migration.ts --tests '*LegacyChatHistoryMigrationTest'
cd web && pnpm test:browser conversation-requests.spec.ts
node scripts/dev/check-local.ts --fast
```

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 로그인 | 설정과 옛 설정 주소를 연다 | 메뉴가 없고 설정으로 이동한다 | 데스크톱과 모바일 브라우저 | worker | 없음 | PR 전 |
| REQ2 | 옛 대화, 없는 대화, 다른 사용자 대화 | 각 주소를 연다 | 기본 대화로 이동한다 | 데스크톱과 모바일 브라우저 | worker | 없음 | PR 전 |
| REQ3 | 옛 대화와 새 점검 자리 | 마이그레이션한다 | 옛 대화에만 지운 시각이 생긴다 | MySQL Testcontainers | worker | 없음 (이전 스키마 준비) | PR 전 |
| REQ4 | 옛 대화의 제안, 피드백, 보고 | 마이그레이션한다 | 대상 기록만 정리된다 | MySQL Testcontainers | worker | 없음 (이전 스키마 준비) | PR 전 |
| REQ5 | 기본 대화와 평가 대화 | 마이그레이션한다 | 두 대화가 보존된다 | MySQL Testcontainers | worker | 없음 (이전 스키마 준비) | PR 전 |
| REQ8 | 지운 대화의 기록 | 목록을 읽는다 | 식별자가 비고 링크가 없다 | 격리된 API와 웹 | worker | 없음 | PR 전 |

코디네이터가 PR1 배포를 확인한다. PR2 배포 전 대상 수와 배포 뒤 정리 대기 수는 fos-home-infra 기준으로 확인한다.
