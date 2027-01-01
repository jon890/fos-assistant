// 공용 모델 계정을 연결하고 쉬게 하며, 한도에 맞춰 슬롯의 모델을 바꾸는 감시를 띄운다. 무엇으로 바꿀지는 ../model-account 가 정한다.
import { spawn, spawnSync } from "node:child_process";
import { closeSync, lstatSync, openSync } from "node:fs";
import { join } from "node:path";

import { currentDockerHost, userSpec } from "../docker/docker-host.ts";
import { type ConfigChange } from "../model-account/hermes-config.ts";
import { SUBSCRIPTION } from "../model-account/personal-subscription.ts";
import {
  LOCAL_PROVIDERS,
  describeRoute,
  usesSubscription,
} from "../model-account/provider-route.ts";
import {
  type RoutePaths,
  readStates,
  setRested,
} from "../model-account/route-state.ts";
import {
  type RouteOptions,
  restProblem,
  routeBlocker,
  syncPastStaleList,
  syncRoute,
} from "../model-account/route-sync.ts";
import {
  restSlotReport,
  routeCheck,
  stopWatch,
} from "../model-account/route-watch.ts";
import {
  CODEX_AUTH_ROOT,
  CONTAINER_PREFIX,
  REST_FILE,
  SLOT,
  dataPaths,
  knownSlots,
  isOrdinarySlotData,
  requireOrdinaryControlFile,
  resolveSlot,
} from "../shared/config.ts";
import { runningProjects } from "./containers.ts";
import { acquireLock, withBuildLock } from "./locks.ts";
import { ENTRY, PATHS } from "./paths.ts";
import { StackError, log } from "./process.ts";

/** 빈 DB 에 채우는 그룹 모델 단계표다. 로컬 기본 모델 하나를 추론 강도만 달리해 세 칸에 둔다. */
export const LOCAL_MODEL_TIERS = {
  tiers: [
    ...(["INSTANT", "MEDIUM", "HIGH"] as const).map((tier, index) => ({
      tier,
      provider: LOCAL_PROVIDERS[0].provider,
      model: LOCAL_PROVIDERS[0].model,
      reasoningEffort: ["low", "medium", "high"][index],
    })),
    { tier: "EXTRA_HIGH" },
    { tier: "PRO" },
  ],
  defaultTier: "MEDIUM",
};

/** 감시 프로세스를 띄우는 안쪽 명령 이름이다. 사람이 부르지 않는다. */
export const ROUTE_WATCH = "route-watch";

/** 모델 전환이 보는 자리다. 로그인 파일은 공용 폴더의 것이고, 이 슬롯만의 파일을 쓰는 슬롯은 그 파일이다. */
export function routePaths(): RoutePaths {
  const own = join(PATHS.hermesHome, "auth.json");
  const ownFile = lstatSync(own, { throwIfNoEntry: false })?.isFile();
  return {
    auth: ownFile ? own : join(CODEX_AUTH_ROOT, "auth.json"),
    hermesHome: PATHS.hermesHome,
    sourceHome: dataPaths(resolveSlot("default").dataRoot).hermesHome,
    run: PATHS.run,
    rest: REST_FILE,
  };
}

/** Hermes 컨테이너 안에서 대시보드 plugin 의 토큰 경로를 부르는 Python 이다. 본문은 표준 입력, 서비스 토큰은 컨테이너의 환경에서 읽는다. */
const JUDGE_REQUEST = `
import json, os, sys, urllib.error, urllib.request
call = json.load(sys.stdin)
request = urllib.request.Request(
    "http://localhost:" + os.environ["HERMES_DASHBOARD_PORT"] + "/api/model-provider-credentials",
    data=json.dumps(call["body"]).encode(), method=call["method"],
    headers={"Content-Type": "application/json",
             "Authorization": "Bearer " + os.environ["HERMES_DASHBOARD_PROFILE_API_SECRET"]})
try:
    answer = json.load(urllib.request.urlopen(request, timeout=30))
except urllib.error.HTTPError as error:
    sys.exit("HTTP %d" % error.code)
if answer.get("refused"):
    sys.exit(str(answer.get("reason")))
`;

/**
 * Hermes 설정 파일들을 컨테이너 안에서 바꾸는 Python 이다. 파일의 권한은 그대로 둔다.
 * 맥에서 이름을 바꿔 쓰면 컨테이너가 그 파일을 길게는 1초 동안 보지 못한다(2026-12-20 실측). 그 틈에 도는 실행과
 * 대시보드는 설정이 없는 것으로 본다. 컨테이너 안에서 바꾸면 그 틈이 사실상 없다.
 */
export const CONFIG_WRITE = `
import json, os, sys, tempfile
call = json.load(sys.stdin)
changed = []
for name, change in call["files"].items():
    path = os.path.join(call["root"], name)
    fd, draft = tempfile.mkstemp(prefix=os.path.basename(path) + ".route-", dir=os.path.dirname(path))
    try:
        with os.fdopen(fd, "wb") as file:
            file.write(change["to"].encode())
        os.chmod(draft, os.stat(path).st_mode & 0o777)
        with open(path, "rb") as file:
            same = file.read() == change["from"].encode()
        if same:
            os.replace(draft, path)
        else:
            changed.append(name)
    finally:
        if os.path.lexists(draft):
            os.remove(draft)
if changed:
    sys.exit("맞추는 사이 바뀐 설정이 있어 다음 주기에 다시 한다: " + ", ".join(changed))
`;

/** Hermes 컨테이너 안에서 파일 주인의 계정으로 Python 을 돌린다. 입력은 표준 입력으로만 넘기고, 실패하면 오류의 마지막 줄만 알린다. */
function hermesPython(what: string, script: string, input: unknown): void {
  const user = userSpec(currentDockerHost().hermes);
  const result = spawnSync(
    "docker",
    [
      "exec",
      "-i",
      "-u",
      user,
      `${CONTAINER_PREFIX}hermes`,
      "/opt/hermes/.venv/bin/python",
      "-c",
      script,
    ],
    { input: JSON.stringify(input), encoding: "utf-8" },
  );
  if (result.status !== 0)
    throw new StackError(
      `${what} (${(result.stderr ?? "").trim().split("\n").at(-1)})`,
    );
}

/** 모델 전환이 슬롯의 Hermes 에 쓰는 길이다. */
export const ROUTE_WRITERS = {
  judge: (method: "PUT" | "DELETE", body: Record<string, string>) =>
    hermesPython("판정 profile 의 구독 토큰을 맞추지 못했다", JUDGE_REQUEST, {
      method,
      body,
    }),
  writeConfigs: (files: Record<string, ConfigChange>) =>
    hermesPython("Hermes 기본 모델을 바꾸지 못했다", CONFIG_WRITE, {
      root: "/opt/data",
      files,
    }),
};

const ROUTE_OPTIONS: RouteOptions = {
  defaults: LOCAL_MODEL_TIERS,
  ...ROUTE_WRITERS,
};

/**
 * 모델 전환을 한 번 맞춘다. 멈추는 중인 감시와 up 이 함께 돌면 늦게 쓴 쪽이 원래 모델의 기록을 지운다(2026-12-20 실측).
 * 그래서 슬롯마다 한 번에 하나만 한다.
 */
export async function syncModelRoute(
  paths: RoutePaths,
  write: (message: string) => void,
  share = false,
): Promise<void> {
  const release = acquireLock(
    "모델 provider 맞추기",
    join(paths.run, "provider-route.lock"),
  );
  try {
    await syncRoute(paths, write, { ...ROUTE_OPTIONS, share });
  } finally {
    release();
  }
}

/** 한도 기록을 보는 감시를 이 명령과 따로 도는 프로세스로 띄운다. 먼저 돌던 감시는 표식이 바뀐 것을 보고 끝난다. */
function startRouteWatch(): void {
  const out = openSync(join(PATHS.logs, "provider-route.log"), "a");
  spawn(
    process.execPath,
    [ENTRY, "--slot", SLOT.name, ROUTE_WATCH],
    // 워크트리를 지워도 도는 프로세스가 그 폴더를 붙잡지 않게 한다
    { cwd: "/", detached: true, stdio: ["ignore", out, out] },
  ).unref();
  closeSync(out);
}

/** 한 번 맞춘다. 실패하면 까닭만 알린다. 돌면 안 되는 상태는 modelRouteProblem 이 잡는다. */
async function trySyncModelRoute(): Promise<void> {
  try {
    await syncModelRoute(routePaths(), log);
  } catch (error) {
    if (!(error instanceof Error)) throw error;
    log(
      `모델 단계표를 맞추지 못했다: ${error.message}. 모델 provider: ${describeRoute(readStates(routePaths()))}`,
    );
  }
}

/**
 * 그룹 모델 단계표가 비었으면 로컬 기본값으로 채우고, 한도에 걸린 provider 를 바꾼 뒤 감시를 띄운다.
 * 단계표가 비면 Control Plane 이 profile 의 실제 기본 모델만 적어 보내고, 그것도 없으면 실행을 거절한다.
 * 실패해도 띄우기는 끝난 것으로 두고 까닭만 알린다. 쓸 수 있는 계정이 아직 없으면 로그인하거나 한도가 풀린 뒤 감시가 채운다.
 */
export async function prepareModelRoute(): Promise<void> {
  const paths = routePaths();
  stopWatch(paths);
  await syncPastStaleList(paths, log, trySyncModelRoute);
  startRouteWatch();
}

/**
 * 감시가 멈춰 있으면(맥을 다시 켠 뒤 등) 한 번 맞추고 다시 띄운다. 회귀 실행기도 돌기 전에 부른다.
 * 쉬게 한 provider 가 있으면 감시의 다음 주기를 기다리지 않고 지금 맞추고, 그 설정을 모르는 옛 감시는 바꿔 띄운다.
 * Claude 범주를 켜지 못한 까닭이 남았을 때도 바꿔 띄워, 고친 뒤의 `up hermes` 가 옛 까닭으로 실패하지 않게 한다.
 */
export async function ensureModelRoute(): Promise<void> {
  const check = routeCheck(routePaths());
  if (check === "restart") await prepareModelRoute();
  else if (check === "sync") await trySyncModelRoute();
}

/** 모델이 맞지 않아 돌면 안 되는 까닭이다. `up` 과 회귀 실행기가 보고 멈춘다. */
export function modelRouteProblem(): string | undefined {
  return routeBlocker(routePaths());
}

/** 설정 파일은 모든 슬롯이 함께 쓴다. 읽기부터 이름 바꾸기까지 잠가, 겹친 `rest` 가 먼저 저장한 것을 지우지 않게 한다. */
export function setRestedLocked(
  file: string,
  names: string[],
  on: boolean,
): ReturnType<typeof setRested> {
  requireOrdinaryControlFile(file);
  return withBuildLock(
    "쉬게 함 저장",
    () => setRested(file, names, on),
    `${file}.lock`,
  );
}

/** 공용 provider 를 모든 슬롯에서 쉬게 하거나 다시 쓰고, 떠 있는 슬롯마다 언제 바뀌는지 알린다. */
export function restProviders(names: string[], on: boolean): void {
  let rested: ReturnType<typeof setRested>;
  try {
    rested = setRestedLocked(REST_FILE, names, on);
  } catch (error) {
    throw new StackError((error as Error).message);
  }
  const labels = LOCAL_PROVIDERS.filter(
    (it) => rested[it.provider] !== undefined,
  ).map((it) => it.label);
  log(`쉬는 provider: ${labels.join(", ") || "없음"}`);
  const running = runningProjects();
  const slots = knownSlots()
    .filter(
      (slot) =>
        isOrdinarySlotData(slot.name, slot.dataRoot) &&
        running.has(slot.project),
    )
    .map((slot) => ({
      name: slot.name,
      paths: { ...routePaths(), run: dataPaths(slot.dataRoot).run },
    }));
  for (const line of restSlotReport(slots)) log(line);
  const problem = restProblem(routePaths());
  if (problem) log(problem);
}

/**
 * 새로 만든 평가 사용자에게 구독 토큰을 바로 넣는다. 감시를 기다리면 첫 평가가 토큰 없이 Claude 로 가서 실패한다.
 * 평가를 Claude 로 고정했으면 공용 계정이 남아 있어도 넣는다. 공용 기본 모델은 바꾸지 않는다.
 * 둘 다 아니면 아무것도 하지 않아, 새 profile 이 곧바로 도는지 보는 시나리오를 늦추지 않는다.
 */
export async function shareWithEvaluationUser(
  pinnedProvider?: string,
): Promise<void> {
  const pinned = pinnedProvider === SUBSCRIPTION.provider;
  if (pinned || usesSubscription(readStates(routePaths())))
    await syncModelRoute(routePaths(), log, pinned);
}

/** 고정한 모델의 provider 를 지금 쓸 수 없으면 그 까닭을 돌려준다. 이 스택이 모르는 provider 는 판단하지 않는다. */
export function pinnedModelProblem(
  provider: string | undefined,
): string | undefined {
  const states = readStates(routePaths());
  const state = provider === undefined ? undefined : states.get(provider);
  return state && state.kind !== "ready" ? describeRoute(states) : undefined;
}

/** 공용 모델 계정을 Hermes root 에 연결한다. 기기 코드를 사람이 브라우저에서 넣는다. 로그인은 모든 슬롯이 함께 쓴다. */
export function loginProvider(name: string | undefined): void {
  const target = LOCAL_PROVIDERS.find((it) => it.login && it.login === name);
  if (!target)
    throw new StackError(
      `login 뒤에는 ${LOCAL_PROVIDERS.flatMap((it) => it.login ?? []).join(", ")} 가운데 하나를 준다`,
    );
  const user = userSpec(currentDockerHost().hermes);
  const result = spawnSync(
    "docker",
    [
      "exec",
      "-it",
      "-u",
      user,
      "-e",
      "HERMES_HOME=/opt/data",
      `${CONTAINER_PREFIX}hermes`,
      "hermes",
      "auth",
      "add",
      target.provider,
    ],
    { stdio: "inherit" },
  );
  if (result.status !== 0)
    throw new StackError(`${target.label} 연결이 끝나지 않았다`);
}
