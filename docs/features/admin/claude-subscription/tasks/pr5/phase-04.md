# Phase 04. 만료 미리 알림 점검과 기능 문서

**Execution profile**: standard

## 목표

하루 한 번 도는 점검이 넣은 날로부터 `lifetimeDays - noticeBeforeDays` 일(처음 선언은 335일)이 지난 "입력됨" 항목에 알림 하나를 남기고 항목에 보낸 시각을 적는다. 관리자가 범주를 끈 동안에는 건너뛴다. 기능 README 와 품질 묶음을 이 PR 의 동작에 맞춘다.

**범위 외**: 만료된 토큰의 거절 표시(phase 03 의 인증 실패가 한다).

## 컨텍스트

**요구사항**: REQ9

**근거 문서**: `docs/features/admin/claude-subscription/design.md` 의 "토큰 보관" 의 `expiryNoticeAt`, 검증 전략 REQ9 행, 스펙 REQ9

- 토큰을 가진 사용자 목록은 `ProviderCredentialRepository.findUserIdsWithCredentials()` 다. 범주 켜짐은 `ProviderCredentialService` 가 `ModelSettingStore.read(groupId)` 의 `personal().get(id).enabled()` 로 본다.
- 맞추기 주기는 `@Scheduled(cron = "${assistant.subscription.reconcile-cron}")` 로만 읽고 `SubscriptionProperties` 칸이 아니다. 테스트 설정은 `-` 로 끈다. 같은 꼴로 `expiry-cron` 을 더한다.
- 시각은 주입한 `Clock` 으로 읽는다(rule-19).

## 의도 메모

- 거절됨 항목에는 미리 알리지 않는다. 이미 다시 넣으라는 알림을 받았다.
- 알림 글은 `"{providerLabel} 토큰이 {noticeBeforeDays}일 뒤 끝나요. 자기 PC 에서 새로 만들어 넣어 주세요."` 다. 서비스 이름은 선언에서 온다.
- 쓰기는 사용자 행을 잠그고 다시 읽어 같은 번호이고 `expiryNoticeAt` 이 비었을 때만 한다(rule-68). 알림과 항목을 한 트랜잭션에서 쓴다.

## 작업 항목

### 1. `subscription/application/ProviderCredentialExpiryNotice.java` 신규

`@Scheduled(cron = "${assistant.subscription.expiry-cron}")` 의 `runScheduled()` 와 테스트가 부르는 `checkAll()`. 사용자마다 예외를 삼키고 다음 사용자로 간다. 선언을 읽지 못했으면 아무것도 하지 않는다.

### 2. `ProviderCredentialStore.markExpiryNoticed(userId, provider, revision, title, body)`

잠그고 다시 읽어 조건이 맞으면 `expiryNoticeAt` 을 쓰고 `SUBSCRIPTION_TOKEN_EXPIRING` 알림(갈 곳 `AI_SUBSCRIPTION`)을 남긴다. 썼으면 참이다.

### 3. 설정

`application.yml` 에 `assistant.subscription.expiry-cron` 하루 한 번 값을, 테스트 설정에 `-` 를 둔다.

### 4. 기능 README 와 품질 묶음

`docs/features/admin/claude-subscription/README.md` 에 "실패와 알림" 절(종류별 안내, 거절됨 표시와 알림 하나, 관리자 알림, 만료 미리 알림)과 실행 기록의 "Claude 구독" 표시와 구독 환산 줄을 더한다. `covers:` 에 새 핵심 파일을 더한다. 상태 줄은 운영 파일럿이 남아 "일부 구현" 그대로 둔다.
`backend/src/main/resources/quality/bundles/claude-subscription.json` 에 공용 범주 실행이 개인 구독 실패 안내 없이 답하는 문항 하나를 더한다(평가 전용 사용자는 토큰이 없어 개인 구독 범주는 묶음으로 돌릴 수 없다, 설계 검증 전략 끝 단락).

### 5. 계획서 지우기

이 PR 이 머지되기 전 마지막 커밋에서 `docs/features/admin/claude-subscription/tasks/pr5/` 를 지운다(AGENTS.md "tasks 는 구현 문서만 담는다"). verify 가 끝난 뒤 코디네이터 요청에 맞춘다.

### 6. 테스트 `ProviderCredentialExpiryNoticeTest`

고정 시계로 넣은 날을 335일 전으로 둔 항목에 알림 하나가 생기고, 다시 돌려도 늘지 않는다. 334일이면 없다. 범주가 꺼졌으면 없다. 거절됨 항목은 없다. 알림 글에 선언의 이름과 일수가 들어간다.

## 검증

```bash
cd backend && ./gradlew test --tests '*ProviderCredentialExpiryNotice*' --tests '*ProviderCredentialStore*' --tests '*QualityBundle*'
node --test test/repo/doc-files.test.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/subscription/application/ProviderCredentialExpiryNotice.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/subscription/application/ProviderCredentialStore.java` | 수정 |
| `backend/src/main/resources/application.yml` | 수정 |
| `backend/src/test/resources/` 의 테스트 설정 | 수정 |
| `backend/src/main/resources/quality/bundles/claude-subscription.json` | 수정 |
| `docs/features/admin/claude-subscription/README.md` | 수정 |
| `backend/src/test/java/com/bifos/assistant/subscription/application/ProviderCredentialExpiryNoticeTest.java` | 신규 |
