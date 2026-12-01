# Phase 01. 브라우저 준비

**Execution profile**: standard

## 목표

브라우저를 지운 뒤에도 비서 사용 설정을 유지하고, 브라우저 도구를 요청한 실행이 허용되면 브라우저를 준비한다.

**범위 외**: 서비스 연결 도구와 새 로그인 입력 카드.

## 컨텍스트

**요구사항**: REQ6

**근거 문서**: `docs/features/connectors/chat-service-connection/spec.md`, `docs/features/connectors/chat-service-connection/design.md`

## 의도 메모

- 배포 롤백에 필요한 기존 컬럼을 유지한다. 기존 값에서 사용자가 명시적으로 끈 경우를 식별할 수 없어 이관 값은 채우지 않는다.

## 작업 항목

### 1. 사용자 스위치

새 사용자 컬럼과 전용 갱신을 추가하고, 브라우저가 없을 때도 기존 화면에서 스위치를 읽고 바꾼다.
### 2. 브라우저 준비

탭 열기와 나머지 브라우저 도구는 같은 시작 판정을 쓰고, 사람이 카드에서 여는 화면은 브라우저를 준비한다.
### 3. 차단 안내

사용자·관리자 스위치와 동시 수 때문에 막히면 같은 실행의 같은 까닭을 대화에 한 번 남긴다.
### 4. 개발 테스트

기능 문서의 현재 동작을 맞춘다. `backend/src/test/java/com/bifos/assistant/connector/handoff/application/ConversationBrowserRefusalsTest.java` 에서 같은 까닭의 중복 저장을 확인하고 평가 문항을 추가한다.

## 검증

```bash
cd backend && ./gradlew test --tests '*BrowserAgentControlTest' --tests '*UserBrowserControllerTest' --tests '*McpBrowserPageReadTest' --tests '*BrowserTabControlTest' --tests '*BrowserScreensTest' --tests '*ConversationBrowserRefusalsTest' --tests '*ArchitectureRulesTest'
node scripts/dev/check-local.ts --fast
```

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ6 | 기본 설정 사용자와 브라우저 | 설정을 끈 뒤 브라우저를 제거하고 설정을 조회 | 꺼짐 설정이 남고 재설정할 수 있다 | 격리된 API와 DB | 코디네이터 | push | PR 뒤 |
| REQ6 | 켜진 사용자 설정과 없는 브라우저 | 대화와 예약 작업, 살펴보기에서 탭 목록 호출 | 대화와 예약 작업은 브라우저를 시작하고 살펴보기는 빈 목록을 돌려준다 | 격리된 브라우저 환경 | 코디네이터 | push | PR 뒤 |
| REQ6 | 사용자·관리자 스위치 또는 시작 상한에 걸리는 실행 | 실행마다 동일 도구를 반복 호출 | 모델에 차단 까닭을 돌려주고 같은 까닭의 알림 줄은 한 번 남긴다 | 격리된 API와 DB | 코디네이터 | push | PR 뒤 |
| REQ6 | 켜진 사용자 설정과 없는 브라우저 | 평가 묶음에서 탭 목록 문항 실행 | 탭 목록 도구가 돈다 | 평가 전용 사용자 | 코디네이터 | 배포 | PR 뒤 |

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `backend/docs/data-schema.md` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/application/BrowserAgentControl.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/application/BrowserTabControl.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/application/UserBrowserService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/application/dto/AgentControlStatus.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/domain/UserBrowser.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/infra/UserBrowserRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/presentation/UserBrowserController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/presentation/UserBrowserDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpBrowserTabTools.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/user/domain/AppUser.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/user/infra/AppUserRepository.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/application/BrowserAgentControlTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/application/PageReadSurrogateTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/presentation/UserBrowserControllerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/application/McpBrowserPageReadTest.java` | 수정 |
| `docs/features/browser/agent-browser/README.md` | 수정 |
| `docs/features/browser/user-browser/README.md` | 수정 |
| `docs/features/connectors/chat-service-connection/README.md` | 수정 |
| `web/src/components/browser/user-browser-panel.tsx` | 수정 |
| `web/src/components/chat/system-message.tsx` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/ConversationBrowserRefusals.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/port/BrowserRefusalNotices.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/BrowserStartPolicy.java` | 신규 |
| `backend/src/main/resources/db/migration/V20261201223401__app_user_browser_agent_off.sql` | 신규 |
| `backend/src/main/resources/quality/bundles/chat-service-connection.json` | 신규 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/application/ConversationBrowserRefusalsTest.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/mcp/browser/application/BrowserToolAccess.java` | 신규 |
