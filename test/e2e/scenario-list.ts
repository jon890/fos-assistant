/**
 * E2E 가 도는 시나리오와 그 순서다. 시나리오를 더할 때 고친다.
 *
 * <p>시나리오는 앞의 것이 만든 상태 위에서 이어지므로 순서가 있다.
 */
import { type Scenario } from "./harness.ts";
import { authScenario } from "./scenarios/auth.ts";
import { signInScenario } from "./scenarios/signin.ts";
import { peopleScenario } from "./scenarios/people.ts";
import { meScenario } from "./scenarios/me.ts";
import { bindingScenario, DAD_BINDING } from "./scenarios/binding.ts";
import { agentsScenario } from "./scenarios/agents.ts";
import { agentAddressScenario } from "./scenarios/agent-address.ts";
import { personaScenario } from "./scenarios/persona.ts";
import { startersScenario } from "./scenarios/starters.ts";
import { skillsScenario } from "./scenarios/skills.ts";
import { memoryScenario } from "./scenarios/memory.ts";
import { memoryDocumentScenario } from "./scenarios/memory-document.ts";
import { chatScenario } from "./scenarios/chat.ts";
import { followUpScenario } from "./scenarios/follow-up.ts";
import { conversationHistoryScenario } from "./scenarios/conversation-history.ts";
import { conversationManageScenario } from "./scenarios/conversation-manage.ts";
import { usageCostScenario } from "./scenarios/usage-cost.ts";
import { streamingScenario } from "./scenarios/streaming.ts";
import { interimScenario } from "./scenarios/interim.ts";
import { stopScenario } from "./scenarios/stop.ts";
import { streamHeartbeatScenario } from "./scenarios/stream-heartbeat.ts";
import { regenerateScenario } from "./scenarios/regenerate.ts";
import { modelSelectionScenario } from "./scenarios/model-selection.ts";
import { busyScenario } from "./scenarios/busy.ts";
import { chatAttachmentScenario } from "./scenarios/chat-attachment.ts";
import { artifactScenario } from "./scenarios/artifact.ts";
import {
  AGENT_TOOLS_PROFILE,
  agentToolsScenario,
} from "./scenarios/agent-tools.ts";
import {
  MCP_PRINCIPAL_PROFILE,
  mcpPrincipalScenario,
} from "./scenarios/mcp-principal.ts";
import {
  FOLLOW_UP_MCP_PROFILE,
  followUpMcpScenario,
} from "./scenarios/follow-up-mcp.ts";
import {
  FILE_SPACE_READ_PROFILE,
  fileSpaceReadMcpScenario,
} from "./scenarios/file-space-read-mcp.ts";
import {
  MEMORY_REMEMBER_MCP_PROFILE,
  memoryRememberMcpScenario,
} from "./scenarios/memory-remember-mcp.ts";
import { agentLifecycleScenario } from "./scenarios/agent-lifecycle.ts";
import {
  NATIVE_DELEGATION_PROFILE,
  nativeDelegationScenario,
} from "./scenarios/native-delegation-mcp.ts";
import {
  CONTENT_DRAFT_PROFILE,
  contentDraftMcpScenario,
} from "./scenarios/content-draft-mcp.ts";
import {
  MEDIA_OBSERVATION_PROFILE,
  mediaObservationMcpScenario,
} from "./scenarios/media-observation-mcp.ts";
import {
  DELEGATION_PROFILE,
  delegationScenario,
} from "./scenarios/delegation.ts";
import { connectorScenario } from "./scenarios/connector.ts";
import { connectorBindingScenario } from "./scenarios/connector-binding.ts";
import { connectorPolicyScenario } from "./scenarios/connector-policy.ts";
import { contentSnapshotSaveScenario } from "./scenarios/content-snapshot-save.ts";
import { notificationsScenario } from "./scenarios/notifications.ts";
import { deliveryRetryScenario } from "./scenarios/delivery-retry.ts";
import { scheduledTaskScenario } from "./scenarios/scheduled-task.ts";
import { proactiveCheckScenario } from "./scenarios/proactive-check.ts";
import {
  CHAT_QUEUE_PROFILE,
  chatQueueRestartScenario,
  chatQueueScenario,
} from "./scenarios/chat-queue.ts";
import { hermesV023RestartScenario } from "./scenarios/hermes-v023-restart.ts";
import { restartReconcileScenario } from "./scenarios/restart-reconcile.ts";
import { userExecutionLimitScenario } from "./scenarios/user-execution-limit.ts";
import { deployCheckScenario } from "./scenarios/deploy-check.ts";
import { evalRunScenario } from "./scenarios/eval-run.ts";

export const SCENARIOS: readonly Scenario[] = [
  authScenario,
  signInScenario,
  peopleScenario,
  // 사용자 접근 해제와 복구를 확인하므로 aunt를 허용 목록에 더한 뒤에 둔다.
  // 문서를 지우고 끝나고 대화 turn 과 에이전트를 만들지 않아 뒤 시나리오의 Memory 주입과 사용량 세기에 걸리지 않는다.
  memoryDocumentScenario,
  // 대화 turn 을 돌리지 않고 들인 항목을 지우고 끝나므로 뒤 시나리오의 Memory 주입과 사용량 세기에 걸리지 않는다.
  meScenario,
  bindingScenario,
  agentsScenario,
  agentAddressScenario,
  personaScenario,
  startersScenario,
  skillsScenario,
  memoryScenario,
  chatScenario,
  // turn 을 돌리지 않는다. 바로 뒤의 사용량 시나리오가 실행 수를 앞의 대화 turn 수와 같은지 본다.
  followUpScenario,
  usageCostScenario,
  conversationHistoryScenario,
  conversationManageScenario,
  streamingScenario,
  interimScenario,
  stopScenario,
  streamHeartbeatScenario,
  regenerateScenario,
  chatAttachmentScenario,
  artifactScenario,
  mcpPrincipalScenario,
  followUpMcpScenario,
  fileSpaceReadMcpScenario,
  memoryRememberMcpScenario,
  nativeDelegationScenario,
  mediaObservationMcpScenario,
  contentDraftMcpScenario,
  agentToolsScenario,
  // 아이의 개인 에이전트와 꺼진 에이전트가 목록에서 빠지는 것을 보므로 그 둘을 만드는 시나리오 뒤에 둔다.
  delegationScenario,
  agentLifecycleScenario,
  // 플러그인 시나리오들은 저마다 연결을 등록하고 붙일 에이전트를 만들며, 그 에이전트를 지우고 연결을 해제하는 것으로 끝난다.
  // 지운 에이전트가 목록에서 빠지지만 에이전트 수를 세는 시나리오 뒤에 둔다.
  connectorScenario,
  connectorBindingScenario,
  connectorPolicyScenario,
  notificationsScenario,
  // 승인 요청을 하나 더 만드므로 알림 수를 세는 시나리오 뒤에 둔다.
  deliveryRetryScenario,
  // 예약 실행은 일반 쓰기 도구를 승인 카드 없이 호출하고 완료 알림을 남긴다.
  scheduledTaskScenario,
  // 시험 플러그인을 다시 등록해 쓰고 해제로 끝나므로 플러그인 시나리오들 뒤에 둔다. 도구 호출 상한을 바꿔 Control Plane 을 다시 띄웠다가
  // 기본값으로 되돌려 다시 띄운다.
  proactiveCheckScenario,
  // 에이전트를 하나 만들고 끄므로 에이전트 수를 세는 시나리오 뒤에 둔다.
  chatQueueScenario,
  // 사용량 합계를 세는 시나리오 뒤에 둔다. 실패한 실행을 하나 더 남기기 때문이다.
  busyScenario,
  // 실패한 turn 을 하나 남기고 가짜 Hermes 의 모양을 v0.23 으로 바꿨다 되돌린다. 사용량 합계를 세는 시나리오 뒤에 둔다.
  hermesV023RestartScenario,
  // snapshot 플러그인을 붙인 에이전트를 만들고 지우며 끝에 Control Plane 을 다시 띄운다. turn 을 돌리므로 막힌 provider 보다 앞에 둔다.
  contentSnapshotSaveScenario,
  // 막힌 provider 를 만들어 두고 끝나므로 turn 을 돌리는 시나리오 가운데 마지막에 둔다. 앞 시나리오가 그 막힘에 걸리지 않게 한다.
  modelSelectionScenario,
  // Control Plane 을 다시 띄우므로 맨 끝에 둔다. 막힌 provider 를 먼저 푼다.
  chatQueueRestartScenario,
  // 이것도 Control Plane 을 다시 띄운다. 앞 시나리오가 남긴 상태에 기대지 않는다.
  restartReconcileScenario,
  // 한도를 바꿔 Control Plane 을 다시 띄우므로 맨 끝에 둔다.
  userExecutionLimitScenario,
  // 평가 전용 사용자를 하나 더 만들므로 사람과 에이전트 수를 세는 시나리오 뒤, 맨 끝에 둔다.
  deployCheckScenario,
  // 앞 시나리오가 준비한 평가 전용 사용자를 쓴다.
  evalRunScenario,
];

/** 고른 시나리오 앞에 늘 도는 바탕이다. 첫 관리자와 사용자, 허용 목록에 더한 사람, dad 의 기본 비서를 만든다. */
export const BASE_SCENARIOS: readonly Scenario[] = [
  authScenario,
  peopleScenario,
  bindingScenario,
];

/**
 * 시나리오가 쓰는 미리 만든 profile 이다. 대역의 key, 운영과 같은 key 파일, 켜 둔 도구가 모두 이 목록에서 나온다.
 *
 * <p>기본 toolset 에는 shell 과 file 이 있어 GROUP 에이전트로 등록되지 않는다. 그래서 모두 MCP 서버만 켠 profile 로 둔다.
 */
export const SCENARIO_PROFILES: readonly string[] = [
  DAD_BINDING.profileName,
  AGENT_TOOLS_PROFILE,
  MCP_PRINCIPAL_PROFILE,
  FOLLOW_UP_MCP_PROFILE,
  FILE_SPACE_READ_PROFILE,
  MEMORY_REMEMBER_MCP_PROFILE,
  NATIVE_DELEGATION_PROFILE,
  MEDIA_OBSERVATION_PROFILE,
  CONTENT_DRAFT_PROFILE,
  DELEGATION_PROFILE,
  CHAT_QUEUE_PROFILE,
];
