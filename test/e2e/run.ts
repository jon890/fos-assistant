/**
 * 로컬에서 전체 흐름을 검사한다.
 *
 * <p>fake Hermes 와 Control Plane 을 띄우고 시나리오를 차례로 돌린다. 시나리오는 앞의 것이 만든
 * 상태 위에서 이어지므로 순서가 있다. 로그인이 되어야 바인딩을 걸고, 바인딩이 있어야 대화가 돌고,
 * 대화가 돌아야 사용량이 남는다.
 *
 *     node test/e2e/run.ts                                  # 전체. CI 가 도는 방식이다
 *     node test/e2e/run.ts --scenario '대화 이력'           # 고른 것과 그것이 기대는 앞 시나리오만. 여러 번 줄 수 있다
 *
 * <p>Node 의 TypeScript 실행을 쓰므로 빌드 단계가 없다. Node 24 이상이 필요하다.
 */
import { execFileSync, spawn, type ChildProcess } from "node:child_process";
import { mkdtemp, rm, writeFile, chmod, mkdir } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import { createWriteStream } from "node:fs";
import { readFile } from "node:fs/promises";

import {
  mintSignInToken,
  mintToken,
  pickScenarios,
  readPrimaryOriginals,
  rememberPrimaryOriginals,
  requestedScenarios,
  rerunCommand,
  restorePrimaries,
  ScenarioFailure,
  UsageError,
  type Context,
  type Scenario,
} from "./harness.ts";
import {
  FAKE_DASHBOARD_TOKEN,
  TOOL_DETAIL_SECRETS,
  startFakeHermes,
  type FakeHermes,
} from "./fake-hermes.ts";
import { maskBackendLog, backendFailureExcerpt } from "./backend-log.ts";
import { authScenario } from "./scenarios/auth.ts";
import { signInScenario } from "./scenarios/signin.ts";
import { peopleScenario, NEW_PERSON } from "./scenarios/people.ts";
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
import {
  E2E_STREAM_HEARTBEAT,
  streamHeartbeatScenario,
} from "./scenarios/stream-heartbeat.ts";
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
import {
  deployCheckScenario,
  E2E_QUALITY_FEATURE_TIMEOUT,
} from "./scenarios/deploy-check.ts";
import {
  E2E_QUALITY_EVAL_TIMEOUT,
  evalRunScenario,
} from "./scenarios/eval-run.ts";
import { pickAppPort } from "./port-guard.ts";
import { smokeBundleCommand } from "./smoke-bundle.ts";
import {
  findJavaHome,
  gradleInvocation,
} from "../../scripts/lib/gradle-java.ts";

const ROOT = join(dirname(fileURLToPath(import.meta.url)), "..", "..");
const DEFAULT_APP_PORT = 18_080;
const JWT_SECRET = "smoke-secret-smoke-secret-smoke-secret";
const PROFILE_KEY = "dad-key";
const HEALTH_TIMEOUT_MS = 90_000;

/**
 * 표본 가격표다.
 *
 * <p>models.dev 카탈로그에서 필요한 모델만 뽑은 것이라 단가가 실제 값이다. 백엔드 테스트도 같은
 * 파일을 읽는다.
 */
const PRICING_CATALOG = join(
  ROOT,
  "backend/core/src/testFixtures/resources/pricing/models-dev-sample.json",
);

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

/** `smokeBundle` 이 classpath 를 모으는 폴더다. `backend/build.gradle.kts` 의 `smokeBundle` 과 같은 자리다. */
const SMOKE_BUNDLE_DIR = join(ROOT, "backend", "app", "build", "smoke-bundle");

/**
 * 컴파일과 classpath 모으기를 기동 전에 한 번 끝낸다.
 *
 * <p>기동과 재기동은 이 묶음을 java 로 바로 띄워 Gradle 을 다시 거치지 않는다. 처음 띄울 때 컴파일이 `HEALTH_TIMEOUT_MS`
 * 안에 들어가면 느린 러너에서 기동 한도를 넘기므로(#993), 기동 한도는 JVM 기동만 재고 컴파일은 job 의 시간 한도에 맡긴다.
 */
async function buildSmokeBundle(logPath: string): Promise<void> {
  const log = createWriteStream(logPath, { flags: "a" });
  const gradle = gradleInvocation(ROOT, [
    "--no-daemon",
    "--quiet",
    "smokeBundle",
  ]);
  const build = spawn(gradle.command, gradle.args, {
    cwd: join(ROOT, "backend"),
    env: gradle.env,
    stdio: ["ignore", "pipe", "pipe"],
  });
  build.stdout?.pipe(log);
  build.stderr?.pipe(log);
  const code = await new Promise<number | null>((done, fail) => {
    build.once("error", fail);
    build.once("close", done);
  });
  if (code !== 0) {
    const text = await readFile(logPath, "utf-8").catch(() => "");
    throw new Error(
      `Control Plane 묶음을 만들지 못했다 (exit ${code})\n${text.split("\n").slice(-40).join("\n")}`,
    );
  }
}

async function waitForHealth(url: string, logPath: string): Promise<void> {
  const deadline = Date.now() + HEALTH_TIMEOUT_MS;
  while (Date.now() < deadline) {
    try {
      const response = await fetch(url);
      if (response.ok) return;
    } catch {
      // 아직 듣지 않는다. 다시 두드린다
    }
    await new Promise((done) => setTimeout(done, 1_000));
  }
  const log = await readFile(logPath, "utf-8").catch(() => "");
  throw new Error(
    `Control Plane 이 뜨지 않았다\n${log.split("\n").slice(-40).join("\n")}`,
  );
}

/**
 * 결과물 폴더의 루트를 실행마다 만든다.
 *
 * <p>Control Plane 이 보는 경로와 에이전트가 보는 경로가 같은 기계의 같은 디렉터리다. 대역이 입력에 적힌 폴더에 곧바로 쓴다.
 */
async function makeArtifactRoot(work: string): Promise<string> {
  const artifactRoot = join(work, "artifacts");
  await mkdir(artifactRoot, { recursive: true });
  return artifactRoot;
}

/**
 * 첨부 루트를 실행마다 만든다.
 *
 * <p>운영에서는 붙여 둔 디렉터리다. Control Plane 은 Hermes 에 도구 설정을 보내기 전에 이 아래에 주인의 디렉터리를 만들고,
 * 루트가 없으면 설정 쓰기를 409 로 멈춘다(ADR-091).
 */
async function makeAttachmentRoot(work: string): Promise<string> {
  const attachmentRoot = join(work, "attachments");
  await mkdir(attachmentRoot, { recursive: true });
  return attachmentRoot;
}

/**
 * 스킬 버전 디렉터리의 루트를 실행마다 만든다.
 *
 * <p>Control Plane 이 쓰는 경로와 Hermes 가 보는 경로가 같은 기계의 같은 디렉터리다. 대역이 게시된 경로에서 `SKILL.md` 를 읽는다.
 */
async function makeSkillRoot(work: string): Promise<string> {
  const skillRoot = join(work, "skills");
  await mkdir(skillRoot, { recursive: true });
  return skillRoot;
}

/** profile 이름을 파일 이름으로 쓰는 mode 600 key 디렉터리를 만든다. 운영과 같은 모양이다. */
async function writeProfileKeys(work: string): Promise<string> {
  const keyDir = join(work, "keys");
  await mkdir(keyDir, { recursive: true });
  for (const profileName of [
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
  ]) {
    const keyFile = join(keyDir, profileName);
    await writeFile(keyFile, PROFILE_KEY);
    await chmod(keyFile, 0o600);
  }
  return keyDir;
}

function startControlPlane(
  appPort: number,
  keyDir: string,
  dashboardBaseUrl: string,
  logPath: string,
  attachmentRoot: string,
  artifactRoot: string,
  skillRoot: string,
  databaseFile: string,
): ChildProcess {
  // 다시 띄울 때 앞 실행의 로그를 지우지 않고 이어 쓴다.
  const log = createWriteStream(logPath, { flags: "a" });
  // smokeRun 과 같은 classpath, 같은 작업 디렉터리로 띄운다. 설정은 모두 아래 환경 변수로 준다.
  const [command, args] = smokeBundleCommand(
    SMOKE_BUNDLE_DIR,
    findJavaHome(ROOT),
  );
  const app = spawn(command, args, {
    cwd: join(ROOT, "backend"),
    env: {
      ...process.env,
      // 파일이라 프로세스를 다시 띄워도 같은 데이터를 읽는다. WRITE_DELAY=0 은 커밋을 바로 디스크에 내려
      // 강제 종료 직전의 커밋도 남게 한다. 운영 데이터베이스의 커밋과 같은 약속이다.
      DB_URL: `jdbc:h2:file:${databaseFile};MODE=MySQL;WRITE_DELAY=0`,
      DB_USERNAME: "sa",
      DB_PASSWORD: "",
      SERVER_PORT: String(appPort),
      ASSISTANT_JWT_SECRET: JWT_SECRET,
      // 관찰 본문 저장은 공개 검사 전용 KEK만 쓴다.
      ASSISTANT_DATA_ENCRYPTION_KEK_FILE: join(
        ROOT,
        "backend/core/src/testFixtures/resources/data-encryption/test-kek.keys",
      ),
      ASSISTANT_DATA_ENCRYPTION_ACTIVE_KEK_ID: "test-kek-1",
      // 검사는 같은 사용자로 짧은 시간에 플러그인을 여러 번 부른다. 기본값 10회에 걸리지 않게 올린다.
      ASSISTANT_CONNECTOR_CALLS_PER_MINUTE: "1000",
      // 실제 대시보드처럼 방식을 아는 카탈로그면 로컬 플러그인은 값 받기 주소로 붙는다. 그 주소를 이 중계 주소에서 만든다.
      // 비면 바인딩 설치가 값 받기 주소를 만들지 못해 실패한다. 대역은 이 주소를 부르지 않는다.
      ASSISTANT_BROWSER_GATEWAY_BASE_URL: `http://127.0.0.1:${appPort}/internal/browser-gateway`,
      // 답이 없는 승인 요청이 만료되는 것을 기본값 24시간을 기다리지 않고 본다. 승인과 거절을 보는 단계는
      // 요청을 만든 직후에 답하므로 이 시간 안에 끝난다. 만료 정리도 1분이 아니라 1초마다 돌린다.
      ASSISTANT_CONNECTOR_POLICY_APPROVAL_TTL: "15s",
      ASSISTANT_CONNECTOR_POLICY_EXPIRE_CRON: "* * * * * *",
      // 재시작이 필요 없는 붙이기를 Control Plane 이 스스로 확인하는 것을 기본값 150초를 기다리지 않고 본다.
      ASSISTANT_CONNECTOR_BINDING_APPLY_DELAY: "10s",
      ASSISTANT_CONNECTOR_BINDING_APPLY_CRON: "* * * * * *",
      // 정의 어긋남 점검이 시나리오 도중 돌면 바인딩 상태가 실행 시각에 따라 달라진다. 끈다.
      ASSISTANT_CONNECTOR_BINDING_DRIFT_CRON: "-",
      // 예약 작업이 정한 시각에 발화하는 것을 기본값 30초를 기다리지 않고 본다.
      ASSISTANT_TASK_DISPATCH_CRON: "* * * * * *",
      // 배포 뒤 확인의 기능 마감. 예약 작업 발화 확인이 시간 초과로 끝나게 줄인다
      ASSISTANT_QUALITY_FEATURE_TIMEOUT: E2E_QUALITY_FEATURE_TIMEOUT,
      // 묶음 평가가 읽는 묶음 폴더와 문항 상한. 운영 묶음 대신 검사용 묶음을 돌린다
      ASSISTANT_QUALITY_BUNDLE_LOCATION: `file:${join(ROOT, "test/e2e/fixtures/quality-bundles")}/`,
      ASSISTANT_QUALITY_EVAL_TIMEOUT_OVERRIDE: E2E_QUALITY_EVAL_TIMEOUT,
      HERMES_PROFILE_KEY_DIR: keyDir,
      // 기본값이 없어 주지 않으면 기동하지 못한다. 실행마다 만든 임시 디렉터리 아래에 둔다.
      ASSISTANT_ATTACHMENT_ROOT: attachmentRoot,
      // 에이전트 쪽에서 보는 경로다. 검사는 그 경로를 열지 않고 입력에 적힌 글자만 본다.
      ASSISTANT_ATTACHMENT_AGENT_ROOT: "/agent-side/attachments",
      // 결과물 폴더는 두 루트에 같은 경로를 준다. 대역이 같은 기계에서 입력에 적힌 폴더에 파일을 쓴다.
      ASSISTANT_ARTIFACT_ROOT: artifactRoot,
      ASSISTANT_ARTIFACT_AGENT_ROOT: artifactRoot,
      // 스킬 디렉터리도 두 루트에 같은 경로를 준다. 대역이 게시된 경로의 SKILL.md 를 같은 기계에서 읽는다.
      ASSISTANT_SKILL_ROOT: skillRoot,
      ASSISTANT_SKILL_AGENT_ROOT: skillRoot,
      // 첫 로그인의 기본 도구는 backend 시험이 확인한다. 화면 시험의 도구 초기 상태를 바꾸지 않게 비운다.
      ASSISTANT_PEOPLE_DEFAULTTOOLSETS: "",
      // 새 대화는 기본 비서로만 열린다. 기본 비서를 정하고 다른 에이전트와의 지난 대화를 만드는 테스트 전용 API 를 켠다.
      ASSISTANT_TESTSUPPORT_ENABLED: "true",
      HERMES_DASHBOARD_BASE_URL: dashboardBaseUrl,
      HERMES_DASHBOARD_TOKEN: FAKE_DASHBOARD_TOKEN,
      // 띄운 대역이 실행마다 빈 포트를 받아 쓰므로 고정값으로 적을 수 없다. 실제 주소를 넘긴다.
      HERMES_SHARED_LISTENER_BASE_URL: dashboardBaseUrl,
      ASSISTANT_PRICING_CATALOG: PRICING_CATALOG,
      // 표본 가격표를 바깥에서 받은 가격표로 덮지 않게 가격표 받기를 끈다.
      ASSISTANT_PRICING_SYNC_CRON: "-",
      // 조용한 실행에서 주석 줄이 오는지 기본값 20초를 기다리지 않고 본다. 다른 시나리오의 스트림에도 섞여 흐른다.
      ASSISTANT_CHAT_STREAM_HEARTBEAT: E2E_STREAM_HEARTBEAT,
      // 답 중 글 판단(assistant.chat.mid-turn.enabled)은 끈 채 뜬다. 판단을 보는 검사만 테스트 지원 경로로 자기 사용자를 켠다.
      // 시나리오가 결과 자동 답을 기대한다. 맡긴 일 기다리기는 backend 통합 테스트가 본다
      ASSISTANT_DELEGATION_DELEGATE_WAIT_MAX: "0s",
      SPRING_FLYWAY_ENABLED: "true",
      // 스키마는 Flyway 가 만든다. H2 는 글자 칸의 타입 이름을 MySQL 과 다르게 답해 JSON 매핑 칸의 대조가 실패한다.
      // 엔티티와 스키마의 대조는 backend 의 MysqlMigrationTest 가 본다.
      SPRING_JPA_HIBERNATE_DDL_AUTO: "none",
      SPRING_DATASOURCE_DRIVER_CLASS_NAME: "org.h2.Driver",
    },
    // 프로세스 그룹으로 묶어 끝낼 때 JVM 이 띄운 자식까지 함께 내려가게 한다.
    detached: true,
    stdio: ["ignore", "pipe", "pipe"],
  });
  app.stdout?.pipe(log);
  app.stderr?.pipe(log);
  return app;
}

const STOP_TIMEOUT_MS = 30_000;

/** `root` 와 그 자손의 pid 를 모은다. 자손이 별도 프로세스 그룹으로 떨어질 수 있어 그룹만으로는 다 못 잡는다. */
function processTree(root: number): number[] {
  const table = execFileSync("ps", ["-axo", "pid=,ppid="], {
    encoding: "utf-8",
  });
  const children = new Map<number, number[]>();
  for (const line of table.split("\n")) {
    const [pid, ppid] = line.trim().split(/\s+/).map(Number);
    if (
      pid === undefined ||
      ppid === undefined ||
      Number.isNaN(pid) ||
      Number.isNaN(ppid)
    )
      continue;
    children.set(ppid, [...(children.get(ppid) ?? []), pid]);
  }
  const found: number[] = [];
  const pending = [root];
  while (pending.length > 0) {
    const next = pending.pop()!;
    found.push(next);
    pending.push(...(children.get(next) ?? []));
  }
  return found;
}

function alive(pid: number): boolean {
  try {
    process.kill(pid, 0);
    return true;
  } catch {
    return false;
  }
}

/** 프로세스 그룹과 그 자손 모두에 SIGKILL 을 보내고 전부 끝날 때까지 기다린다. */
async function killControlPlane(app: ChildProcess): Promise<void> {
  if (app.pid === undefined) return;
  const victims = processTree(app.pid);
  try {
    process.kill(-app.pid, "SIGKILL");
  } catch {
    // 이미 내려갔다
  }
  for (const pid of victims) {
    try {
      process.kill(pid, "SIGKILL");
    } catch {
      // 이미 내려갔다
    }
  }
  const deadline = Date.now() + STOP_TIMEOUT_MS;
  while (victims.some(alive)) {
    if (Date.now() > deadline)
      throw new ScenarioFailure("Control Plane 이 30초 안에 내려가지 않았다");
    await new Promise((done) => setTimeout(done, 100));
  }
}

/** 실패한 단계의 메시지와 검사 코드 쪽 호출 위치를 가린 채 한 덩어리로 만든다. */
function failureReason(error: unknown, secrets: readonly string[]): string {
  if (!(error instanceof Error)) return maskBackendLog(String(error), secrets);
  // 메시지는 한 줄로 가린다. 여러 줄이면 줄마다 따로 가려져 JSON 본문이 가림 규칙을 비켜 간다.
  const message = maskBackendLog(
    `${error.name}: ${error.message}`.replaceAll("\n", " "),
    secrets,
  );
  const frames = (error.stack ?? "")
    .split("\n")
    .filter(
      (line) => line.trimStart().startsWith("at ") && line.includes("/test/"),
    )
    .slice(0, 8)
    .map((line) => `    ${line.trim().replace(ROOT, "")}`);
  return [message, ...frames].join("\n");
}

/** 실패한 자리에서 Control Plane 로그를 보여준다. */
async function printAppLog(
  logPath: string,
  secrets: readonly string[],
): Promise<void> {
  const log = maskBackendLog(
    await readFile(logPath, "utf-8").catch(() => ""),
    secrets,
  );
  if (log.length === 0) return;
  // Playwright 실패 산출물처럼 실행별 임시 폴더에 두며, 원문 로그와 DB는 기존 finally에서 지운다.
  const results = await mkdtemp(join(tmpdir(), "fos-assistant-e2e-results-"));
  await writeFile(join(results, "backend.log"), log, { mode: 0o600 });
  console.error(`합성 Control Plane 로그: ${results}`);
  console.error("--- Control Plane 로그 ---");
  console.error(backendFailureExcerpt(log));
}

/** `since` 부터 지난 시간을 소수 한 자리 초로 돌려준다. */
function elapsedSeconds(since: number): string {
  return ((performance.now() - since) / 1000).toFixed(1);
}

async function main(scenarios: readonly Scenario[]): Promise<void> {
  const work = await mkdtemp(join(tmpdir(), "fos-assistant-e2e-"));
  const logPath = join(work, "app.log");
  let hermes: FakeHermes | undefined;
  let app: ChildProcess | undefined;
  let scenarioName = "기동";
  let scenarioStartedAt = performance.now();

  try {
    const appPort = await pickAppPort(DEFAULT_APP_PORT);
    const skillRoot = await makeSkillRoot(work);
    console.log("== fake Hermes 기동");
    hermes = await startFakeHermes(
      {
        [DAD_BINDING.profileName]: PROFILE_KEY,
        [AGENT_TOOLS_PROFILE]: PROFILE_KEY,
        [MCP_PRINCIPAL_PROFILE]: PROFILE_KEY,
        [FOLLOW_UP_MCP_PROFILE]: PROFILE_KEY,
        [FILE_SPACE_READ_PROFILE]: PROFILE_KEY,
        [MEMORY_REMEMBER_MCP_PROFILE]: PROFILE_KEY,
        [NATIVE_DELEGATION_PROFILE]: PROFILE_KEY,
        [MEDIA_OBSERVATION_PROFILE]: PROFILE_KEY,
        [CONTENT_DRAFT_PROFILE]: PROFILE_KEY,
        [DELEGATION_PROFILE]: PROFILE_KEY,
        [CHAT_QUEUE_PROFILE]: PROFILE_KEY,
      },
      undefined,
      {
        [DAD_BINDING.profileName]: ["fos-assistant"],
        [AGENT_TOOLS_PROFILE]: ["fos-assistant"],
        // 기본 toolset 에는 shell 과 file 이 있어 GROUP 에이전트로 등록되지 않는다. MCP 서버만 켠 profile 로 둔다.
        [MCP_PRINCIPAL_PROFILE]: ["fos-assistant"],
        [FOLLOW_UP_MCP_PROFILE]: ["fos-assistant"],
        [FILE_SPACE_READ_PROFILE]: ["fos-assistant"],
        [MEMORY_REMEMBER_MCP_PROFILE]: ["fos-assistant"],
        [NATIVE_DELEGATION_PROFILE]: ["fos-assistant"],
        [MEDIA_OBSERVATION_PROFILE]: ["fos-assistant"],
        [CONTENT_DRAFT_PROFILE]: ["fos-assistant"],
        [DELEGATION_PROFILE]: ["fos-assistant"],
        [CHAT_QUEUE_PROFILE]: ["fos-assistant"],
      },
      skillRoot,
    );
    console.log(`   ${hermes.baseUrl}`);
    // Control Plane 은 카탈로그를 잠시 메모리에 둔다. 도중에 켜면 그 시간만큼 못 볼 수 있어 기동 전에 켠다.
    hermes.setSnapshotConnector(true);

    console.log("== Control Plane 기동");
    const keyDir = await writeProfileKeys(work);
    const artifactRoot = await makeArtifactRoot(work);
    const attachmentRoot = await makeAttachmentRoot(work);
    const hermesBaseUrl = hermes.baseUrl;
    const healthUrl = `http://127.0.0.1:${appPort}/actuator/health`;
    const launch = (): ChildProcess =>
      startControlPlane(
        appPort,
        keyDir,
        hermesBaseUrl,
        logPath,
        attachmentRoot,
        artifactRoot,
        skillRoot,
        join(work, "smoke"),
      );
    await buildSmokeBundle(logPath);
    app = launch();
    await waitForHealth(healthUrl, logPath);
    console.log(
      `   http://127.0.0.1:${appPort} (${elapsedSeconds(scenarioStartedAt)}초)`,
    );

    // 에이전트 등록 시나리오부터 참이다. 그 뒤로는 시나리오가 test-support 로 기본 비서를 잠시 바꿀 수 있다.
    let primariesInUse = false;
    const context: Context = {
      api: `http://127.0.0.1:${appPort}/api/v1`,
      tokens: {
        dad: mintToken("dad@example.com", JWT_SECRET),
        kid: mintToken("kid@example.com", JWT_SECRET),
        aunt: mintToken(NEW_PERSON.email, JWT_SECRET),
        signin: mintSignInToken(JWT_SECRET),
      },
      hermesBaseUrl: hermes.baseUrl,
      hermesProfileKey: PROFILE_KEY,
      hermes,
      readBackendLog: () => readFile(logPath, "utf-8").catch(() => ""),
      restartControlPlane: async () => {
        // 잠시 바꾼 기본 비서의 처음 값은 test-support 가 메모리에만 들고 있어 재기동하면 잃는다. 읽어 두었다가 다시 넣는다.
        const originals = primariesInUse
          ? await readPrimaryOriginals(context)
          : undefined;
        if (app !== undefined) await killControlPlane(app);
        app = launch();
        await waitForHealth(healthUrl, logPath);
        if (originals !== undefined)
          await rememberPrimaryOriginals(context, originals);
      },
    };

    for (const scenario of scenarios) {
      scenarioName = scenario.name;
      scenarioStartedAt = performance.now();
      console.log(`== ${scenario.name}`);
      await scenario.run(context);
      // 느린 시나리오를 찾을 수 있게 시나리오마다 걸린 시간을 남긴다.
      console.log(`   (${elapsedSeconds(scenarioStartedAt)}초)`);
      // 시나리오가 잠시 바꾼 기본 비서를 되돌린다. 다음 시나리오의 dad 대화가 읽기 전용이 되지 않게 한다. 에이전트 등록 전에는
      // dad 토큰으로 부르면 그때 사용자가 생겨 첫 사용자 판정이 바뀌므로 등록 시나리오부터 부른다.
      if (scenario === bindingScenario || primariesInUse) {
        primariesInUse = true;
        await restorePrimaries(context);
      }
    }

    console.log("\n모두 통과했다");
  } catch (error) {
    // `실패:` 줄은 CI 가 정기 실행 실패 이슈로 옮기므로 고정 필드만 남긴다.
    console.error(
      "\n실패:",
      JSON.stringify({
        status: "FAILED",
        scenario: scenarioName,
        elapsedMs: Math.round(performance.now() - scenarioStartedAt),
      }),
    );
    // 원인은 job 로그에만 남긴다. 예외에는 요청과 응답 본문이 섞일 수 있어 Control Plane 로그와 같은 규칙으로 가린다.
    console.error(
      `원인: ${failureReason(error, [JWT_SECRET, PROFILE_KEY, FAKE_DASHBOARD_TOKEN, ...TOOL_DETAIL_SECRETS])}`,
    );
    await printAppLog(logPath, [
      JWT_SECRET,
      PROFILE_KEY,
      FAKE_DASHBOARD_TOKEN,
      ...TOOL_DETAIL_SECRETS,
    ]);
    // 기동하다 실패했으면 고를 시나리오가 없다.
    if (scenarios.some((scenario) => scenario.name === scenarioName))
      console.error(`\n이 시나리오만 다시: ${rerunCommand(scenarioName)}`);
    process.exitCode = 1;
  } finally {
    try {
      if (app !== undefined) await killControlPlane(app);
    } finally {
      try {
        await hermes?.close();
      } finally {
        await rm(work, { recursive: true, force: true });
      }
    }
  }
}

if (import.meta.main) {
  try {
    await main(
      pickScenarios(
        SCENARIOS,
        BASE_SCENARIOS,
        requestedScenarios(process.argv.slice(2)),
      ),
    );
  } catch (error) {
    if (!(error instanceof UsageError)) throw error;
    console.error(error.message);
    process.exitCode = 2;
  }
}
