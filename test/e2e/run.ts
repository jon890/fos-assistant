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
import { type ChildProcess } from "node:child_process";
import { mkdtemp, readFile, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";

import {
  mintSignInToken,
  mintToken,
  pickScenarios,
  readPrimaryOriginals,
  rememberPrimaryOriginals,
  requestedScenarios,
  rerunCommand,
  restorePrimaries,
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
import {
  buildSmokeBundle,
  JWT_SECRET,
  killControlPlane,
  makeArtifactRoot,
  makeAttachmentRoot,
  makeSkillRoot,
  PROFILE_KEY,
  startControlPlane,
  waitForHealth,
  writeProfileKeys,
} from "./control-plane.ts";
import { elapsedSeconds, failureReason, printAppLog } from "./run-report.ts";
import { BASE_SCENARIOS, SCENARIOS } from "./scenario-list.ts";
import { NEW_PERSON } from "./scenarios/people.ts";
import { bindingScenario, DAD_BINDING } from "./scenarios/binding.ts";
import { AGENT_TOOLS_PROFILE } from "./scenarios/agent-tools.ts";
import { MCP_PRINCIPAL_PROFILE } from "./scenarios/mcp-principal.ts";
import { FOLLOW_UP_MCP_PROFILE } from "./scenarios/follow-up-mcp.ts";
import { FILE_SPACE_READ_PROFILE } from "./scenarios/file-space-read-mcp.ts";
import { MEMORY_REMEMBER_MCP_PROFILE } from "./scenarios/memory-remember-mcp.ts";
import { NATIVE_DELEGATION_PROFILE } from "./scenarios/native-delegation-mcp.ts";
import { CONTENT_DRAFT_PROFILE } from "./scenarios/content-draft-mcp.ts";
import { MEDIA_OBSERVATION_PROFILE } from "./scenarios/media-observation-mcp.ts";
import { DELEGATION_PROFILE } from "./scenarios/delegation.ts";
import { CHAT_QUEUE_PROFILE } from "./scenarios/chat-queue.ts";
import { pickAppPort } from "./port-guard.ts";

const DEFAULT_APP_PORT = 18_080;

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
