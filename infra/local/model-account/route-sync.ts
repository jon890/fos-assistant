// 로컬 슬롯의 공용 모델이 한도에 걸리거나 사람이 쉬게 하면 다음 provider 로 바꾸고, 풀리면 되돌린다. 운영 제품은 이렇게 하지 않는다.
// 쓰는 법과 범위는 infra/local/README.md 의 "모델 계정" 이 갖는다.
//
// 한도는 모델을 불러 확인하지 않는다. Hermes 가 공용 로그인 파일(auth.json)에 적는 한도 기록을 읽는다.
// 바꾸는 것은 둘이다. 그룹 모델 단계표(대화, 판단 실행, 평가가 쓴다)와 Hermes 설정의 model 절(모델을 정하지 않은 실행과 보조 호출이 쓴다).
// 새 profile 이 받는 설정 틀의 model 절도 함께 바꿔, 단계표가 빈 동안 만든 에이전트가 처음부터 쓸 모델을 갖게 한다.
// Hermes 의 fallback_providers 는 쓰지 않는다. 한도가 아닌 실패까지 다른 모델로 넘겨 결함을 가리고, 판정 profile 은 그 칸이 비어야 준비된 것으로 친다.
//
// 무엇으로 바꿀지는 provider-route.ts, 설정 파일은 hermes-config.ts, 상태 파일은 route-state.ts, 감시는 route-watch.ts 가 갖는다.
// 이 파일은 그것들을 차례로 불러 Control Plane 과 Hermes 를 맞추고, 맞춘 결과를 알린다.
import { setTimeout as sleep } from "node:timers/promises";

import {
  LocalApiError,
  adminToken,
  call,
  evaluationToken,
} from "../shared/api.ts";
import { routeConfigs, type ConfigWriter } from "./hermes-config.ts";
import {
  categoryToEnable,
  listedSonnet,
  shareSubscription,
  sourceToken,
  type JudgeWriter,
  type PersonalCategory,
} from "./personal-subscription.ts";
import {
  LOCAL_PROVIDERS,
  clearRefused,
  describeRoute,
  kst,
  pending,
  routeTiers,
  usesSubscription,
  type ProviderState,
  type Tier,
} from "./provider-route.ts";
import {
  readRested,
  readRoute,
  readStates,
  writeRoute,
  type RoutePaths,
} from "./route-state.ts";
import { OLD_WATCH, watchAlive, watchReadsRest } from "./route-watch.ts";

/** 그룹 기본 범주와 단계는 한 쌍으로 저장된다. 범주를 빼고 보내면 관리자가 고른 범주가 공용으로 바뀐다. */
type GroupDefault = {
  defaultTier: string | null;
  defaultCategory?: string | null;
};
type TierTable = { tiers: Tier[] } & GroupDefault;

const routeNotice = (states: Map<string, ProviderState>) =>
  `모델 provider: ${describeRoute(states)}`;

/**
 * 쉬게 해서 갈 곳이 없어졌으면 그 안내를 돌려준다. 단계표와 설정은 바꿀 곳이 없어 그대로라 새 실행이 쉬게 한 provider 를 부른다.
 * 로그인한 적 없는 계정만 쉬게 했으면 쉬게 함 때문이 아니므로 돌려주지 않는다.
 */
export function restProblem(paths: RoutePaths): string | undefined {
  const states = readStates(paths);
  const all = [...states];
  if (all.some(([, state]) => state.kind === "ready")) return undefined;
  const unrested = readStates(paths, Date.now(), {});
  const restHides = all.some(
    ([provider, state]) =>
      state.kind === "rested" && unrested.get(provider)?.kind !== "login",
  );
  if (!restHides) return undefined;
  return `${describeRoute(states)}. 단계표와 Hermes 설정은 그대로라 새 실행을 보내면 쉬게 한 provider 가 불릴 수 있다`;
}

/** 쉬게 함 때문에 멈출 까닭이다. 갈 곳이 없거나, 쉬게 함을 아직 단계표와 설정에 맞추지 못했을 때다. */
export function restBlocker(paths: RoutePaths): string | undefined {
  const problem = restProblem(paths);
  if (problem || Object.keys(readRested(paths.rest)).length === 0)
    return problem;
  const notice = routeNotice(readStates(paths));
  const { notice: applied, dirty } = readRoute(paths);
  return applied === notice && !dirty
    ? undefined
    : `쉬게 한 설정을 아직 맞추지 못해 쉬게 한 provider 가 불릴 수 있다. ${notice}. 데이터 자리의 logs/provider-route.log 를 본다`;
}

/** `up` 과 회귀 실행을 멈출 까닭이다. 쉬게 함의 문제와 Claude 범주를 켜지 못한 문제를 함께 본다. */
export function routeBlocker(paths: RoutePaths): string | undefined {
  return restBlocker(paths) ?? readRoute(paths).categoryProblem;
}

/** status 가 보일 줄이다. 지금 한도 기록대로 단계표와 설정을 모두 맞춘 적이 없으면 그것도 알린다. */
export function routeStatus(paths: RoutePaths): string[] {
  const notice = routeNotice(readStates(paths));
  const lines = [notice];
  const route = readRoute(paths);
  if (route.notice !== notice || route.dirty)
    lines.push(
      "아직 이 상태로 맞추지 못했다. 감시가 다음 주기에 맞춘다. 계속 이 줄이 보이면 데이터 자리의 logs/provider-route.log 를 본다",
    );
  if (route.categoryProblem) lines.push(route.categoryProblem);
  const rested = readRested(paths.rest);
  for (const { provider, label, login } of LOCAL_PROVIDERS)
    if (rested[provider] !== undefined)
      lines.push(
        `쉬는 provider: ${label}. ${kst.format(rested[provider])} KST 에 rest 명령으로 쉬게 했다. resume ${login} 으로 푼다`,
      );
  if (
    Object.keys(rested).length > 0 &&
    watchAlive(paths) &&
    !watchReadsRest(paths)
  )
    lines.push(OLD_WATCH);
  return lines;
}

/** 상태 파일의 `shared` 에 적는 평가 사용자의 이름이다. */
const EVALUATION = "평가 사용자";

/** 거절된 단계표를 다시 저장해 볼 때까지의 시간이다. 저장할 때마다 Control Plane 이 모델 목록을 다시 읽는다. */
const REFUSED_RETRY_MS = 10 * 60_000;

export type RouteOptions = {
  defaults?: TierTable;
  judge: JudgeWriter;
  writeConfigs: ConfigWriter;
  /** 참이면 Claude 로 도는 차례가 아니어도 구독 토큰을 나눠 넣는다. Claude 로 고정한 평가가 쓴다. */
  share?: boolean;
  request?: typeof call;
  admin?: () => string;
  evaluation?: () => string;
};

/**
 * 한도 기록을 읽어 단계표와 설정을 한 번 맞춘다. 모델이 바뀌었거나 쓸 곳이 없어졌으면 로그 한 줄을 남긴다.
 * `defaults` 를 주면 빈 단계표를 그 값으로 채운다. 쓸 수 있는 공용 provider 가 없는 동안에는 채우지 않는다.
 * Hermes 가 한도에 걸린 provider 를 모델 목록에서 빼므로 Control Plane 이 그 저장을 거절한다(2026-12-18 실측).
 */
export async function syncRoute(
  paths: RoutePaths,
  log: (message: string) => void,
  {
    defaults,
    judge,
    writeConfigs,
    share = false,
    request = call,
    admin = adminToken,
    evaluation = evaluationToken,
  }: RouteOptions,
): Promise<void> {
  const state = readRoute(paths);
  const save = () => writeRoute(paths, state);
  const auth = admin();
  const dirty = () => {
    state.dirty = true;
    save();
  };
  const readView = async () => {
    const read = await request(auth, "GET", "/admin/model-tiers");
    if (!read.ok)
      throw new LocalApiError(
        `그룹 모델 단계표를 읽지 못했다 (HTTP ${read.status})`,
      );
    return (await read.json()) as {
      tiers: Tier[];
      groupDefaultTier: string | null;
      groupDefaultCategory?: string | null;
      personal?: PersonalCategory[];
    };
  };
  const view = await readView();
  // 목록을 읽지 못한 주기에는 앞서 찾은 모델을 그대로 쓴다
  state.subscriptionModel =
    listedSonnet(view.personal) ?? state.subscriptionModel;
  save();
  const states = readStates(paths);
  const tableOf = (it: typeof view) =>
    JSON.stringify([
      it.tiers,
      it.groupDefaultTier,
      it.groupDefaultCategory ?? null,
    ]);
  /**
   * 저장했으면 참, 모델이 목록에 없어 거절됐으면(400) 거짓이다.
   * 저장은 표 전체를 바꾸므로 바로 앞에서 다시 읽는다. 그 사이 관리자가 바꿨으면 저장하지 않고 다음 주기에 새 표로 다시 정한다.
   */
  const saveTiers = async (table: TierTable, personal?: object) => {
    if (tableOf(await readView()) !== tableOf(view))
      throw new LocalApiError(
        "맞추는 사이 관리자가 단계표를 바꿨다. 다음 주기에 새 단계표로 맞춘다",
      );
    dirty();
    const saved = await request(auth, "PUT", "/chat/model-tiers/group", {
      ...table,
      personal,
    });
    if (!saved.ok && saved.status !== 400)
      throw new LocalApiError(
        `그룹 모델 단계표를 저장하지 못했다 (HTTP ${saved.status})`,
      );
    return saved.ok;
  };
  const storedDefault: GroupDefault = {
    defaultTier: view.groupDefaultTier,
    defaultCategory: view.groupDefaultCategory ?? null,
  };
  const category = categoryToEnable(view.personal);
  let problem =
    category && "problem" in category ? category.problem : undefined;
  if (category && "enable" in category) {
    const tiers = view.tiers.map(
      ({ tier, provider, model, reasoningEffort }) => ({
        tier,
        provider,
        model,
        reasoningEffort,
      }),
    );
    const { enable } = category;
    if (await saveTiers({ tiers, ...storedDefault }, enable))
      log("Claude 범주를 켰다");
    else
      problem =
        "Claude 범주를 켜지 못했다. Control Plane 이 처음 값의 저장을 거절했다 (HTTP 400)";
  }
  // 공용 계정 사이의 전환은 이 문제와 상관없이 이어 간다. Claude 토큰은 범주가 꺼진 동안 Control Plane 이 받지 않는다(409).
  // 멈추는 것은 이 기록을 보는 up 과 회귀 실행이다
  if (problem && problem !== state.categoryProblem) log(problem);
  state.categoryProblem = problem;
  save();

  // 토큰을 먼저 넣고 모델을 바꾼다. 거꾸로 하면 그 사이의 실행이 토큰 없이 Claude 로 간다
  const source = sourceToken(paths.sourceHome);
  if (share || usesSubscription(states) || source === undefined) {
    // 평가 토큰으로 부르기만 해도 Control Plane 이 사용자를 만든다. 준비보다 먼저 만들어지면 기본 비서 없이 남아 평가가
    // 시작되지 않는다(2026-12-22 새 슬롯 실측). 그래서 평가 사용자가 있을 때만 부른다
    // 넣거나 지울 토큰이 없으면 묻지 않는다. 이 조회는 도구와 플러그인 상태까지 읽어 무겁다
    let evaluationExists = false;
    if (source !== undefined || state.shared?.[EVALUATION]) {
      const prepared = await request(
        auth,
        "GET",
        "/admin/quality/evaluation-user",
      );
      if (!prepared.ok)
        throw new LocalApiError(
          `평가 사용자 상태를 읽지 못했다 (HTTP ${prepared.status})`,
        );
      const { missing } = (await prepared.json()) as { missing: string[] };
      evaluationExists = !missing.includes("USER");
    }
    await shareSubscription(
      source,
      (state.shared ??= {}),
      paths.hermesHome,
      [
        // 기본 슬롯의 관리자는 토큰을 직접 넣은 본인이다
        ...(paths.hermesHome === paths.sourceHome
          ? []
          : [{ name: "관리자", token: admin }]),
        ...(evaluationExists ? [{ name: EVALUATION, token: evaluation }] : []),
      ],
      request,
      judge,
      save,
    );
  }
  /** 지금 표나 곧 저장할 표 가운데 하나라도 비었으면 이름만 있는 기본 제공자를 실제 모델로 바꾼다. */
  const matchConfigs = (...tables: Tier[][]) =>
    routeConfigs(
      paths.hermesHome,
      state,
      states,
      tables.some((tiers) => !tiers.some((it) => it.model)),
      save,
      (files) => {
        dirty();
        writeConfigs(files);
      },
    );

  const empty =
    view.groupDefaultTier === null && !view.tiers.some((it) => it.provider);
  const usable = LOCAL_PROVIDERS.some(
    (it) => it.login && states.get(it.provider)?.kind === "ready",
  );
  const table: TierTable =
    empty && defaults && usable
      ? defaults
      : { tiers: view.tiers, ...storedDefault };
  let routed = routeTiers(table.tiers, state.tiers, states);
  // 단계표보다 먼저 맞춘다. 단계를 비운 뒤에 맞추면 그 사이 만든 에이전트의 실행이 보낼 모델이 없어 거절된다
  matchConfigs(view.tiers, routed.tiers);
  if (routed.changed || table === defaults) {
    const wanted = JSON.stringify(routed.tiers);
    const held = state.held?.table === wanted && Date.now() < state.held.until;
    state.tiers = pending(state.tiers, routed.replaced);
    save();
    if (held || !(await saveTiers({ ...table, tiers: routed.tiers }))) {
      if (!held) {
        state.held = { table: wanted, until: Date.now() + REFUSED_RETRY_MS };
        log(
          "단계표의 모델이 Hermes 모델 목록에 없어 저장이 거절됐다. 단계를 비워 두고 Hermes 기본 모델로 돈다",
        );
      }
      routed = clearRefused(view.tiers, routed);
      state.tiers = pending(state.tiers, routed.replaced);
      save();
      matchConfigs(routed.tiers);
      if (
        routed.changed &&
        !(await saveTiers({ ...storedDefault, tiers: routed.tiers }))
      )
        throw new LocalApiError("그룹 모델 단계표를 비우지 못했다 (HTTP 400)");
    } else state.held = undefined;
  }
  state.tiers = routed.replaced;
  // 비었던 표를 채웠으면 이름만 있는 기본 제공자로 되돌린다
  matchConfigs(routed.tiers);
  const notice = routeNotice(states);
  if (notice !== state.notice) log(notice);
  state.notice = notice;
  state.dirty = undefined;
  save();
}

/** Control Plane 이 provider 선언을 다시 묻는 간격(ModelProviderDeclarations.REFRESH_INTERVAL 30초)보다 조금 길다. */
const DECLARATION_REFRESH_MS = 31_000;

/**
 * 한 번 맞추고, Claude 범주를 켜지 못한 까닭이 남으면 선언을 다시 물을 때까지 기다려 한 번 더 맞춘다.
 * Hermes 만 다시 만든 직후에는 Control Plane 이 그 전에 읽은 모델 목록을 주기 때문이다.
 */
export async function syncPastStaleList(
  paths: RoutePaths,
  log: (message: string) => void,
  sync: () => Promise<void>,
  wait: (ms: number) => Promise<unknown> = sleep,
): Promise<void> {
  await sync();
  if (!readRoute(paths).categoryProblem) return;
  log("Control Plane 이 옛 모델 목록을 들고 있을 수 있어 31초 뒤 다시 맞춘다");
  await wait(DECLARATION_REFRESH_MS);
  await sync();
}
