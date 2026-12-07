# Phase 05. 알림 본문의 호칭과 말투

**Execution profile**: standard

## 목표

알림을 만드는 자리마다 본문 성격을 넘기고, 문장 본문만 받는 사람의 말투로 고르고 호칭을 붙인다.

**범위 외**: 알림 제목(바꾸지 않는다).

## 컨텍스트

**요구사항**: REQ5

**근거 문서**: `docs/features/memory/user-profile/design.md` 의 "알림 본문의 호칭과 말투"

- `NotificationService.notify` 계열이 `String body` 대신 `NoticeBody` 를 받는다
- port `notification.application.port.NoticeVoices` 를 `memory.userprofile` 이 구현한다. 꺼졌거나 실패하면 존댓말 문구에 호칭 없이 보낸다

## 작업 항목

### 1. `NoticeBody`, `NoticeVoices`, 서비스 시그니처

### 2. 생성 자리 옮기기

### 3. 테스트

`NoticeBodyTest`, 기존 알림 테스트의 호출 고침.

## 검증

```bash
cd backend && ./gradlew :app:test --tests '*NoticeBody*' --tests '*UserProfileApi*' --tests '*Notification*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/notification/domain/NoticeBody.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/notification/domain/NoticeVoice.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/notification/application/port/NoticeVoices.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/notification/application/NotificationService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/userprofile/application/UserProfileNoticeVoices.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/notification/application/VapidKeyService.java` | 수정 (본문 성격) |
| `backend/core/src/main/java/com/bifos/assistant/quality/application/DeployCheckRuns.java` | 수정 (본문 성격) |
| `backend/core/src/main/java/com/bifos/assistant/deploy/application/DeployAdminNotice.java` | 수정 (본문 성격) |
| `backend/core/src/main/java/com/bifos/assistant/agent/application/AgentPendingToolsets.java` | 수정 (본문 성격) |
| `backend/core/src/main/java/com/bifos/assistant/subscription/application/ProviderCredentialNotices.java` | 수정 (본문 성격) |
| `backend/core/src/main/java/com/bifos/assistant/subscription/application/ProviderCredentialStore.java` | 수정 (본문 성격) |
| `backend/core/src/main/java/com/bifos/assistant/subscription/application/ProviderCredentialFailures.java` | 수정 (본문 성격) |
| `backend/core/src/main/java/com/bifos/assistant/subscription/application/ProviderCredentialExpiryNotice.java` | 수정 (본문 성격) |
| `backend/core/src/main/java/com/bifos/assistant/task/application/TaskNotices.java` | 수정 (본문 성격) |
| `backend/core/src/main/java/com/bifos/assistant/task/application/EventWatchNotices.java` | 수정 (본문 성격) |
| `backend/core/src/main/java/com/bifos/assistant/connector/oauth/application/ConnectorOAuthAlerts.java` | 수정 (본문 성격) |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/ConnectorHandoffs.java` | 수정 (본문 성격) |
| `backend/core/src/main/java/com/bifos/assistant/connector/connection/application/ConnectorBindingAlerts.java` | 수정 (본문 성격) |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/application/BrowserLoginRequester.java` | 수정 (본문 성격) |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/application/SavedLoginAlerts.java` | 수정 (본문 성격) |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/application/ConnectorActionSignals.java` | 수정 (본문 성격) |
| `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/PurchasePaymentExecutions.java` | 수정 (본문 성격) |
| `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorFinancialProducer.java` | 수정 (본문 성격) |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/application/ServiceConnects.java` | 수정 (본문 성격) |
| `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorFinancialApproval.java` | 수정 (본문 성격) |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/application/DelegatedAsks.java` | 수정 (본문 성격) |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/application/ControlPlaneApprovals.java` | 수정 (본문 성격) |
| `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/BriefingFinish.java` | 수정 (본문 성격) |
| `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/CheckResultMessages.java` | 수정 (본문 성격) |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/application/DeferredAskNotices.java` | 수정 (본문 성격) |
| `backend/app/src/test/java/com/bifos/assistant/notification/NoticeBodyTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/memory/userprofile/UserProfileApiTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/proactive/check/application/CheckResultMessagesShellNoticeTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/chat/RoomNoticesTest.java` | 수정 (본문 성격) |
| `backend/app/src/test/java/com/bifos/assistant/notification/NotificationContentEncryptionTest.java` | 수정 (본문 성격) |
| `backend/app/src/test/java/com/bifos/assistant/notification/NotificationControllerTest.java` | 수정 (본문 성격) |
| `backend/app/src/test/java/com/bifos/assistant/notification/NotificationPlaintextBackfillTest.java` | 수정 (본문 성격) |
| `backend/app/src/test/java/com/bifos/assistant/notification/NotificationServiceTest.java` | 수정 (본문 성격) |
| `backend/app/src/test/java/com/bifos/assistant/notification/PushDispatcherTest.java` | 수정 (본문 성격) |
