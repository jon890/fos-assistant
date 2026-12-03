# Phase 03. 사용자 정리의 profile 사본 지우기와 문서

**Execution profile**: standard

## 목표

사용자를 정리할 때 그 사용자의 토큰을 쓴 profile 모두에서 사본을 지운 뒤 칸을 비우고, 지금 동작을 기능 README 와 계약 문서에 맞춘다.

**범위 외**: 데이터 key 와 사용자 줄 지우기(이미 정리의 뒤 단계가 한다).

## 컨텍스트

**요구사항**: REQ13

**근거 문서**: `docs/features/admin/claude-subscription/design.md` 의 REQ13 줄, `people/application/UserPurgeWriter.java` 의 개인 데이터 단계.

- `ProviderCredentialUserPurge` 는 정리 트랜잭션 안에서 불린다. 에이전트 잠금을 기다리면 교착이 생길 수 있으므로 잠금은 시도만 하고, 잡지 못하거나 `DELETE` 가 실패하면 예외를 던져 정리가 다음 차례에 다시 하게 한다.
- 지울 provider 는 선언이 아니라 그 사용자의 저장된 항목에서 읽는다. 선언을 읽지 못해도 지울 수 있다.

## 작업 항목

### 1. `ProviderCredentialUserPurge`

항목마다 그 사용자의 지우지 않은 에이전트 profile 에 `DELETE` 를 보낸 뒤 칸을 비운다.

### 2. 문서

기능 README 의 지금 동작(토큰 반영, 지우는 중, 정리), 설계의 `pluginSettings` 줄에 정한 key, `hermes/docs/hermes-contract.md` 의 "우리가 더하는 것" 에 provider 플러그인 적재 자리를 맞춘다.

### 3. 테스트 `AiSubscriptionTest`

정리 참여자가 각 에이전트 profile 에 `DELETE` 를 보내고 칸을 비움, `DELETE` 가 실패하면 예외가 나고 칸이 남음.

## 검증

```bash
cd backend && ./gradlew test --tests '*subscription*' --tests '*UserPurge*'
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/subscription/application/ProviderCredentialUserPurge.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/subscription/AiSubscriptionTest.java` | 수정 |
| `docs/features/admin/claude-subscription/README.md` | 수정 |
| `docs/features/admin/claude-subscription/design.md` | 수정 |
| `hermes/docs/hermes-contract.md` | 수정 |
