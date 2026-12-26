#!/usr/bin/env node
// 로컬 실제 검증 스택을 띄우고 내리는 얇은 명령이다. 구성은 infra/local/compose.yml 이 갖고,
// compose 앞뒤의 준비(비밀값, 원본, 묶음, jar)와 사용자 파일 칸 검사는 맡은 일마다 stack/ 아래 파일이 갖는다. 이 파일은 명령을 읽어 넘기기만 한다.
// 띄우는 법과 필요한 칸은 infra/local/README.md 가 갖는다. 운영 값은 쓰지 않는다.
//
//   node infra/local/local-stack.ts up [서비스...] [--no-deps] [--take-over] [--no-reattach]  # 준비하고 compose 로 띄운다. --no-deps 는 지정한 서비스만 띄운다. --take-over 는 다른 워크트리가 띄운 슬롯을 이어받는다. --no-reattach 는 연결을 기본 비서에 다시 붙이는 예약을 끈다
//   node infra/local/local-stack.ts down            # 컨테이너만 내린다. 로컬 데이터와 볼륨은 남는다
//   node infra/local/local-stack.ts reset-db        # Control Plane DB 와 그것이 만든 profile 만 비우고 다시 띄운다. Codex 로그인은 남는다
//   node infra/local/local-stack.ts reset-user <admin|evaluation|메일 주소> [--keep-connections] # 사용자 한 명의 대화, 기억, 할 일, 연결만 처음 상태로 되돌린다
//   node infra/local/local-stack.ts wait-connections [연결 id...] [--minutes <분>] # 슬롯의 연결이 모두 준비될 때까지 기다리고 연결마다 상태를 낸다
//   node infra/local/local-stack.ts open [경로] [--file-only] # 첫 관리자 세션으로 이 슬롯의 화면을 연다
//   node infra/local/local-stack.ts status
//   node infra/local/local-stack.ts logs <서비스> [--follow]
//   node infra/local/local-stack.ts login codex|grok # Hermes root 에 공용 모델 계정을 기기 코드로 연결한다
//   node infra/local/local-stack.ts rest codex|grok... # 모든 슬롯에서 그 공용 계정을 쉬게 한다. resume 으로 푼다
//   node infra/local/local-stack.ts compose <인자...> # 같은 env 파일로 docker compose 를 그대로 부른다
//   node infra/local/local-stack.ts --slot <이름> remove # 기본 슬롯이 아닌 슬롯을 내리고 그 데이터와 번호를 지운다
//   node infra/local/local-stack.ts remove-owned <워크트리 절대 경로>... # 그 워크트리가 주인인 내려간 슬롯을 remove 로 지우고 빌드 캐시 상한을 본다. orch 의 정리 핸들러가 부른다
//   node infra/local/local-stack.ts langfuse up|down|status  # 로컬 Langfuse 를 켜고 끈다. 켜면 모든 에이전트 profile 의 모델 호출이 거기 남는다
//
// 어느 명령이든 `--slot <이름>` 을 주면 그 슬롯의 스택을 다룬다. 없으면 메인 체크아웃에서는 기본 슬롯이고, 연결된 워크트리에서는 멈춘다. 슬롯은 README 의 "슬롯" 이 갖는다.
// 비밀값은 출력하지 않는다. 사용자 파일은 칸이 있는지만 보고, 만든 비밀값은 데이터 자리의 mode 600 파일에 둔다.
import { spawnSync } from "node:child_process";

import { DockerHostError } from "./docker/docker-host.ts";
import { watchRoute } from "./model-account/provider-route.ts";
import { LocalApiError } from "./shared/api.ts";
import {
  DATA_ROOT,
  SERVICES,
  SLOT,
  USER_ENV_FILE,
  withoutSlotArgument,
} from "./shared/config.ts";
import { parseWaitArgs, waitConnections } from "./verify/connections.ts";
import { composeArgs } from "./stack/compose.ts";
import { langfuse } from "./stack/langfuse-command.ts";
import {
  ROUTE_WATCH,
  loginProvider,
  restProviders,
  routePaths,
  syncModelRoute,
} from "./stack/model-route.ts";
import { openWeb } from "./stack/open-web.ts";
import { StackError, log } from "./stack/process.ts";
import { removeOwnedSlots } from "./stack/remove-owned.ts";
import { resetDb, resetSlotUser } from "./stack/reset.ts";
import { logs, status } from "./stack/status.ts";
import { down, removeSlot } from "./stack/tear-down.ts";
import { up } from "./stack/up.ts";

// 열린 PR 이 고치는 테스트와 회귀 실행기가 이 진입점에서 가져다 쓰는 이름이다. 새로 쓰는 쪽은 stack/ 아래 파일에서 바로 가져온다.
export {
  backendJarGradle,
  staleJars,
  upTouchesBackend,
} from "./stack/backend-jar.ts";
export { type CachePruneSteps, pruneBuildCache } from "./stack/build-cache.ts";
export { linkSharedCodexAuth } from "./stack/codex-login.ts";
export { envText } from "./stack/compose.ts";
export {
  fakePluginDeclarations,
  stageFakePlugins,
} from "./stack/fake-plugins.ts";
export { withPluginLoadTimeout, withRootModel } from "./stack/hermes-bundle.ts";
export {
  currentHealth,
  hermesNeedsFreshStart,
  removeStaleGatewaySocket,
} from "./stack/hermes-container.ts";
export {
  KEPT_IMAGES,
  type PruneSteps,
  pruneImages,
  recentStackImages,
  staleImages,
} from "./stack/images.ts";
export {
  acquireLockInTurn,
  tryBuildLock,
  withBuildLock,
} from "./stack/locks.ts";
export {
  removeManagedProfiles,
  syncPolicyPluginProfiles,
} from "./stack/managed-profiles.ts";
export { ensureMcpReady, fosMcpState, logMark } from "./stack/mcp-ready.ts";
export {
  ensureModelRoute,
  modelRouteProblem,
  pinnedModelProblem,
  shareWithEvaluationUser,
} from "./stack/model-route.ts";
export { sh } from "./stack/process.ts";
export { writeBundles } from "./stack/quality-bundles.ts";
export { reattachEnv } from "./stack/secrets.ts";
export {
  lastRequestText,
  runningContainers,
  slotMemoryProblem,
} from "./stack/slot-memory.ts";
export {
  readSlotOwner,
  slotOwnerProblem,
  startClaimed,
} from "./stack/slot-owner.ts";
export { type TearDownSteps, tearDown } from "./stack/tear-down.ts";
export { parseUpArgs, pyYamlProblem } from "./stack/up.ts";

const USAGE = `사용법: node infra/local/local-stack.ts [--slot <이름>] <up [서비스...] [--no-deps] [--take-over] [--no-reattach]|down|open [경로] [--file-only]|reset-db [--take-over] [--no-reattach]|reset-user <admin|evaluation|메일 주소> [--keep-connections]|wait-connections [연결 id...] [--minutes <분>]|status|logs <서비스> [--follow]|login codex/grok|rest <codex|grok>...|resume <codex|grok>...|compose <인자...>|remove|remove-owned <워크트리 절대 경로>...|langfuse up|down [--take-over]|langfuse status>
슬롯: ${SLOT.name} (없으면 기본 슬롯. 연결된 워크트리에서는 꼭 적고, 기본 슬롯은 default 다. FOS_LOCAL_SLOT 으로도 준다. langfuse 는 기본 슬롯만 쓴다)
서비스: ${SERVICES.join(", ")}
사용자 파일: ${USER_ENV_FILE} (FOS_LOCAL_ENV 로 바꾼다)
데이터 자리: ${DATA_ROOT} (FOS_LOCAL_STACK_HOME 으로 바꾼다)`;

async function main(argv: string[]): Promise<number> {
  const [command, ...rest] = withoutSlotArgument(argv);
  switch (command) {
    case "up":
      await up(rest);
      return 0;
    case "open":
      await openWeb(rest);
      return 0;
    case "down":
      down();
      return 0;
    case "reset-db":
      await resetDb(rest);
      return 0;
    case "reset-user":
      await resetSlotUser(rest);
      return 0;
    case "wait-connections":
      return (await waitConnections(parseWaitArgs(rest), console.log)) ? 0 : 1;
    case "status":
      return status();
    case "logs":
      logs(rest[0], rest.includes("--follow"));
      return 0;
    case "rest":
      restProviders(rest, true);
      return 0;
    case "resume":
      restProviders(rest, false);
      return 0;
    case "login":
      loginProvider(rest[0]);
      return 0;
    case ROUTE_WATCH:
      await watchRoute(routePaths(), log, (paths, write) =>
        syncModelRoute(paths, write),
      );
      return 0;
    case "remove":
      removeSlot();
      return 0;
    case "remove-owned":
      removeOwnedSlots(rest);
      return 0;
    case "langfuse":
      return langfuse(rest);
    case "compose":
      return (
        spawnSync("docker", composeArgs(rest), { stdio: "inherit" }).status ?? 1
      );
    default:
      console.log(USAGE);
      return command === undefined || command === "help" ? 0 : 2;
  }
}

export function runLocalStack(): void {
  main(process.argv.slice(2)).then(
    (code) => process.exit(code),
    (error: unknown) => {
      console.error(
        error instanceof StackError ||
          error instanceof DockerHostError ||
          error instanceof LocalApiError
          ? error.message
          : error,
      );
      process.exit(2);
    },
  );
}

if (import.meta.main) runLocalStack();
