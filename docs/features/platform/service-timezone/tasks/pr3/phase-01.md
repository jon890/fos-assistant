# 서버와 화면의 시간대 값 통합

## 목표

서버와 화면이 공통 시간대 값을 읽고, 기존 서울 기준 결과를 유지한다.

**범위 외**: 예약 작업의 저장 컬럼 제거와 운영 배포.

## 컨텍스트

**요구사항**: REQ5, REQ6, REQ7

**근거 문서**: `docs/features/platform/service-timezone/spec.md`, `docs/features/platform/service-timezone/design.md`

## 작업 항목

### REQ5

서버의 날짜 경계와 날짜 표시에 ServiceTimeProperties를 주입한다. 화면의 포매터와 날짜 입력 변환은 service-time.ts를 사용한다. 저장소 검사로 값이 흩어지는 것을 막는다.
### REQ6

사용량 조회는 실행 시작 시각과 합산 대상 값을 조회하고 날짜를 서버에서 묶는다. 매일 깨우기, 새 항목 살펴보기, 아침 브리핑의 응답에서 호환용 시간대 칸을 지우고 옛 요청 값 검사는 유지한다.
### REQ7

작업 도구와 할 일 도구, 브리핑의 안내에 설정 이름을 사용한다.

### 4. 회귀 테스트

`service-time-zone.test.ts` 에서 설정 값과 중복을 검사한다. `UsageBreakdownTest` 에서 서울 자정 전후 두 실행이 다른 날인지 확인한다. `TaskAgentRequestsTest` 에서 내일 9시 작업의 저장 시각을 확인한다. `McpToolCatalogTest`, `McpFollowUpDirectToolTest`, `BriefingRunTest` 에서 사용자와 도구에 들어가는 안내 문구를 확인한다.

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ5 | 서버와 화면 공통 파일 | 저장소 검사를 실행한다 | 값은 서버 설정과 화면 공통 모듈에만 있다 | 저장소 | 코디네이터 | push | PR 전 |
| REQ6 | 자정 직전과 직후의 실행 | 날짜별 사용량과 기존 브리핑, 기한, 허락, 금융 상한 테스트를 실행한다 | 두 실행이 서로 다른 날에 집계되고 기존 기대값이 유지된다 | H2와 화면 단위 테스트 | 코디네이터 | push | PR 전 |
| REQ7 | 고정 시계 | 작업을 생성하고 도구 안내와 브리핑 입력을 확인한다 | 안내 문구가 유지되고 예약은 서울 9시에 저장된다 | 서버 단위 테스트 | 코디네이터 | push | PR 전 |

## 검증

```bash
node --test test/repo/service-time-zone.test.ts test/repo/attention.test.ts
cd backend && ./gradlew test --tests '*UsageBreakdownTest' --tests '*TaskAgentRequestsTest' --tests '*EventWatchControllerTest' --tests '*McpToolCatalogTest' --tests '*McpFollowUpDirectToolTest' --tests '*BriefingRunTest'
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `backend/src/main/java/com/bifos/assistant/admin/usage/application/AdminOverviewService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/admin/usage/presentation/LatencyAdminDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/admin/usage/presentation/UsageBreakdownAdminController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/artifact/application/GeneratedImageService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/artifact/domain/GeneratedImageTitle.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/application/FirstResponseLatencyService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/application/dto/LatencyRow.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/room/application/RoomContext.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatDeliveryInput.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/MentionInputs.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/ConnectorConversationActionPurge.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/infra/ConnectorActionRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorActionApproval.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorActionResultSource.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorActionService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/financial/application/ConnectorExecutionClaims.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/financial/application/ConnectorFinancialGate.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/financial/application/FinancialOrderLimits.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/financial/application/dto/FinancialLimitStatus.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/financial/application/dto/FinancialLimitsView.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/financial/config/ConnectorFinancialProperties.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/context/application/ResultHeader.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/context/application/TurnDate.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/followup/application/FollowUpDueAt.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpFollowUpTools.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpTaskTools.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpToolService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/NativeDelegationResultSource.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckRun.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/port/CheckNotificationPolicy.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/application/AnswerQualityJudge.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/application/EvalRunner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/skill/library/application/dto/SkillFrontmatter.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/BriefingSchedules.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/ConnectorScheduledTasks.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/EventWatchService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/ProactiveScheduleService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/dto/BriefingSetting.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/dto/EventWatchView.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/dto/ProactiveSchedule.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/config/TaskProperties.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/presentation/TaskDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/domain/CostByDay.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/infra/AgentExecutionRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/summary/application/UsageSummaryService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/summary/presentation/UsageController.java` | 수정 |
| `backend/src/main/resources/application.yml` | 수정 |
| `backend/src/test/java/com/bifos/assistant/admin/usage/AdminOverviewServiceTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/ArtifactMcpValidationTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/ChatServiceTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/FirstResponseLatencyTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/artifact/domain/GeneratedImageTextTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorConditionalSnapshotTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/financial/application/ConnectorFinancialGateTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/financial/application/FinancialOrderLimitsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/context/ResultHeaderTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/context/application/TurnDateTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/application/McpToolCatalogTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/application/McpToolServiceTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/orchestration/AgentRunnerConnectorContextTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/orchestration/AgentRunnerSubmitFailureTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/proactive/EventWatchControllerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/quality/application/AnswerQualityJudgeTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/quality/application/EvalRunnerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/skill/SkillUsageQueryTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/usage/UsageBreakdownTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/usage/UsageControllerTest.java` | 수정 |
| `docs/features/platform/service-timezone/README.md` | 수정 |
| `docs/features/proactive/proactive/design.md` | 수정 |
| `web/src/components/admin/person-activity.tsx` | 수정 |
| `web/src/components/agent/agent-memory-section.tsx` | 수정 |
| `web/src/components/chat/conversation-grant-list.tsx` | 수정 |
| `web/src/components/chat/follow-up-dialog.tsx` | 수정 |
| `web/src/components/connector/connector-grants.tsx` | 수정 |
| `web/src/components/settings/briefing-settings.tsx` | 수정 |
| `web/src/components/usage/breakdown-table.tsx` | 수정 |
| `web/src/components/usage/fingerprint-section.tsx` | 수정 |
| `web/src/components/usage/latency-section.tsx` | 수정 |
| `web/src/lib/attention.ts` | 수정 |
| `web/src/lib/briefing.ts` | 수정 |
| `web/src/lib/connection-load.ts` | 수정 |
| `web/src/lib/format.ts` | 수정 |
| `web/src/lib/service-time.ts` | 수정 |
| `web/test/browser/briefing-settings.spec.ts` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/domain/DailyCostRow.java` | 신규 |
| `test/repo/service-time-zone.test.ts` | 신규 |
| `backend/src/test/java/com/bifos/assistant/proactive/BriefingRunTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpFollowUpDirectToolTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/task/TaskAgentRequestsTest.java` | 수정 |
