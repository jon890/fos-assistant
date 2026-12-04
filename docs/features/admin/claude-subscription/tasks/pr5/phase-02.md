# Phase 02. 개인 구독 실행의 구독 환산 비용과 provider 이름

**Execution profile**: standard

## 목표

실행의 provider 가 개인 구독 선언의 `hermesProvider` 면 에이전트의 비용 방식과 상관없이 구독 환산으로 적고, 가격은 선언의 별칭과 모델 이름 정리로 찾는다. 실행 기록과 사용량 응답에 `providerLabel` 을 더해 화면이 "Claude 구독" 으로 보인다.

**범위 외**: 실패한 실행의 안내와 알림(phase 03). 가격표 자체의 갱신.

## 컨텍스트

**요구사항**: REQ10

**근거 문서**: `docs/features/admin/claude-subscription/design.md` 의 "비용 기록", "provider 선언" 의 `pricing`

- 선언 record 는 `backend/src/main/java/com/bifos/assistant/hermes/application/dto/ModelProviderDeclaration.java` 이고 대시보드 응답을 읽는 곳은 `hermes/infra/HttpHermesModelProviderClient.java` 다. 지금 `pricing` 과 `failures` 를 읽지 않는다.
- 선언 캐시는 `model/provider/application/ModelProviderDeclarations.java` 다. `usage` 는 `model` 보다 위층이라 그대로 부른다(`TopLevelPackageOrder`).
- 비용은 `usage/pricing/application/CostEstimator.estimate(provider, model, usage, costMode)` 가 정한다. `CostMode.API` 일 때만 실제 청구액을 채운다. 가격 찾기는 `usage/pricing/infra/ModelsDevPriceCatalog.find` 다.
- 실행 줄의 `cost_mode` 는 시작할 때 에이전트 값으로 적힌다(`AgentExecution` 의 builder). 완료 기록은 `usage/execution/application/ExecutionCompletionRecorder` 의 세 자리다.
- 응답: `usage/summary/presentation/UsageDtos.ExecutionView`, `usage/tree/application/dto/ExecutionNode`(`ExecutionTreeService.node`), `admin/usage/presentation/UsageBreakdownAdminDtos.BreakdownRow.ofModel`. 화면: `web/src/components/usage/execution-table.tsx`, `execution-card.tsx`, `web/src/components/execution/execution-node.tsx`, `execution-detail.tsx`, 사용량 내역 표.

## 의도 메모

- 비용 방식을 바꾸는 판정은 `CostEstimator` 한 곳에 둔다. 기록하는 쪽 셋이 같은 판정을 부르게 한다.
- `providerLabel` 은 선언을 읽지 못했으면 비운다. 화면은 지금 `provider-label.ts` 로 돌아간다. 실행 기록이 선언 캐시가 없어서 실패하지 않게 한다.
- `internal` 이 거짓인 응답은 provider 처럼 `providerLabel` 도 비운다(지금 provider 칸과 같은 규칙).

## 작업 항목

### 1. 선언 record 의 `pricing` 과 `failures`

`ModelProviderDeclaration` 에 `Pricing pricing`(provider, stripSuffixes)과 `List<Failure> failures` 를 더한다. `Failure` 는 `kind`(record 안의 enum `FailureKind`: `QUOTA`, `AUTH`, `BILLING`, `OVERLOAD`, `UNAVAILABLE`), `pattern`(정규식 글, 생성자가 컴파일해 확인한다. 값으로 비교되게 글로 든다), `notice` 다. 지금 생성자 둘은 남기고 새 칸을 비운 값으로 채운다. `HttpHermesModelProviderClient` 가 두 칸을 읽는다. 모르는 kind 나 읽히지 않는 패턴의 항목은 그 항목만 빼고 경고를 남긴다. phase 03 이 쓰는 분류 메서드 `Optional<FailureMatch> classify(String text)` 도 여기 둔다(첫 번째로 맞는 항목, `resetAt` group 이 있으면 그 글).

### 2. `ModelProviderDeclarations.byHermesProvider(String)`

읽은 선언 가운데 그 `hermesProvider` 의 선언이다. 읽지 못했거나 없으면 비어 있다.

### 3. `CostEstimator`

`estimate(provider, model, usage, costMode)` 와 새 `CostMode modeOf(String provider, CostMode agentMode)` 가 개인 구독 provider 를 본다. 개인 구독이면 가격을 찾았든 못 찾았든 방식은 `SUBSCRIPTION`(실제 청구액 비움), 가격 찾기 provider 는 `pricing.provider`, 모델은 `stripSuffixes` 의 꼬리를 뗀 이름이다. `ExecutionCost` 에 그 실행의 비용 방식 칸을 더하고(지금 네 칸 생성자는 남겨 기존 호출을 그대로 둔다), `AgentExecution.recordUsage` 가 한 줄로 그 값을 실행 줄의 `costMode` 에 적는다. `AgentExecution` 은 파일 길이 기준(`scripts/checks/file-length-baseline.json`, 644줄)까지 두 줄만 남아 메서드를 더하지 않는다. `CostEstimator` 를 부르는 다른 곳(`SubagentUsageReconciler`)은 바뀐 칸을 그대로 넘긴다.

### 4. `providerLabel` 응답 칸

`ExecutionView`, `ExecutionNode` 에 `providerLabel` 을 더한다. 사용량 내역 모델 축의 `BreakdownRow` 는 칸을 더하지 않고 보조 설명(`detail`, 지금 provider id)에 선언의 이름을 넣는다. 선언의 provider 면 선언의 `providerLabel`, 아니면 null 이다. web 의 실행 줄, 카드, 트리 노드, 상세, 사용량 내역 표는 `providerLabel ?? providerLabel(provider)` 로 그린다. web 타입(`web/src/lib/` 의 실행, 사용량 타입)에 칸을 더한다.

### 5. 테스트

- `CostEstimatorTest`(또는 같은 패키지의 기존 테스트): 비용 방식이 `API` 인 에이전트라도 개인 구독 provider 면 청구액이 비고 환산액과 가격 버전이 채워진다. `sonnet-x[1m]` 같은 꼬리가 붙은 모델도 `anthropic` 가격으로 찾는다.
- `HttpHermesModelProviderClientTest`: `pricing` 과 `failures` 를 읽고, 모르는 kind 항목만 뺀다.
- `UsageControllerTest`: 개인 구독 실행 줄의 `providerLabel` 이 선언 값이고 공용 줄은 null, `MEMBER` 역할에게는 null 이다. 모델 축 줄의 보조 설명이 선언 이름이다. 트리는 같은 조회를 부른다(트리 테스트는 공유 Spring 문맥이라 선언 대역을 넣지 않는다).
- web: `provider-label.test.ts` 에서 `providerLabel` 칸이 있으면 그 글이고 없으면 지금 표다. 화면 다섯 곳은 그 도우미를 부른다.

## 검증

```bash
cd backend && ./gradlew test --tests '*CostEstimator*' --tests '*HttpHermesModelProviderClient*' --tests '*UsageControllerTest' --tests '*UsageBreakdown*' --tests '*SkillUsageQuery*' --tests '*ExecutionTree*'
cd web && node --test test/unit/provider-label.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/hermes/application/dto/ModelProviderDeclaration.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/HttpHermesModelProviderClient.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/model/provider/application/ModelProviderDeclarations.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/pricing/application/CostEstimator.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/application/ExecutionCompletionRecorder.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/domain/AgentExecution.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/summary/presentation/UsageDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/tree/application/dto/ExecutionNode.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/tree/application/ExecutionTreeService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/admin/usage/presentation/UsageBreakdownAdminDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/pricing/domain/ExecutionCost.java` | 수정 |
| `web/src/components/usage/execution-table.tsx` | 수정 |
| `web/src/components/usage/execution-card.tsx` | 수정 |
| `web/src/components/execution/execution-node.tsx` | 수정 |
| `web/src/components/execution/execution-detail.tsx` | 수정 |
| `web/src/lib/provider-label.ts` | 수정 (`providerLabel` 칸을 먼저 쓰는 도우미) |
| `backend/src/test/java/com/bifos/assistant/usage/CostEstimatorTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/hermes/HttpHermesModelProviderClientTest.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/summary/presentation/UsageController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/admin/usage/presentation/UsageBreakdownAdminController.java` | 수정 |
| `web/src/components/usage/execution-list.tsx` | 수정 (타입) |
| `web/src/components/execution/execution-tree.tsx` | 수정 (타입) |
| `backend/src/test/java/com/bifos/assistant/usage/UsageControllerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/usage/UsageBreakdownTest.java` | 수정 (생성자) |
| `backend/src/test/java/com/bifos/assistant/skill/SkillUsageQueryTest.java` | 수정 (생성자) |
| `web/test/unit/provider-label.test.ts` | 수정 |
