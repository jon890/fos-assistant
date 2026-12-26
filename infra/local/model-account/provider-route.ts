// 로컬 슬롯의 공용 모델이 한도에 걸리거나 사람이 쉬게 하면 다음 provider 로 바꾸고, 풀리면 되돌린다. 운영 제품은 이렇게 하지 않는다.
// 쓰는 법과 범위는 infra/local/README.md 의 "모델 계정" 이 갖는다.
//
// 한도는 모델을 불러 확인하지 않는다. Hermes 가 공용 로그인 파일(auth.json)에 적는 한도 기록을 읽는다.
// 바꾸는 것은 둘이다. 그룹 모델 단계표(대화, 판단 실행, 평가가 쓴다)와 Hermes 설정의 model 절(모델을 정하지 않은 실행과 보조 호출이 쓴다).
// 새 profile 이 받는 설정 틀의 model 절도 함께 바꿔, 단계표가 빈 동안 만든 에이전트가 처음부터 쓸 모델을 갖게 한다.
// Hermes 의 fallback_providers 는 쓰지 않는다. 한도가 아닌 실패까지 다른 모델로 넘겨 결함을 가리고, 판정 profile 은 그 칸이 비어야 준비된 것으로 친다.
import {
  existsSync,
  mkdirSync,
  readFileSync,
  readdirSync,
  renameSync,
  rmSync,
  statSync,
  utimesSync,
  writeFileSync,
} from "node:fs";
import { dirname, join } from "node:path";
import { setTimeout as sleep } from "node:timers/promises";

import {
  LocalApiError,
  adminToken,
  call,
  evaluationToken,
} from "../shared/api.ts";
import { SLOT } from "../shared/config.ts";
import {
  SUBSCRIPTION,
  categoryToEnable,
  listedSonnet,
  readyForSubscription,
  shareSubscription,
  sourceToken,
  type JudgeWriter,
  type PersonalCategory,
} from "./personal-subscription.ts";

export type Model = { provider: string; model: string };

export type LocalProvider = Model & {
  /** `local-stack.ts login <이름>` 의 이름이다. 개인 구독에는 없다. */
  login?: string;
  label: string;
};

/**
 * 앞의 것부터 쓴다. 첫 줄이 로컬 기본 모델이다. Codex 와 Grok 은 Hermes root 에 한 번 로그인해 모든 슬롯이 함께 쓴다.
 * 마지막 Claude 는 사용자의 개인 구독이다. 토큰이 있는지만 알고 한도는 미리 알 수 없다(personal-subscription.ts).
 */
export const LOCAL_PROVIDERS: readonly LocalProvider[] = [
  {
    provider: "openai-codex",
    model: "gpt-6.2-sol",
    login: "codex",
    label: "Codex",
  },
  { provider: "xai-oauth", model: "grok-4.7", login: "grok", label: "Grok" },
  {
    provider: SUBSCRIPTION.provider,
    model: SUBSCRIPTION.model,
    label: "Claude 구독",
  },
];

export type ProviderState =
  /** `model` 은 LOCAL_PROVIDERS 의 모델 대신 쓸 모델이다. 개인 구독은 슬롯의 모델 목록에서 찾은 Sonnet 을 쓴다. */
  | { kind: "ready"; model?: string }
  /** 로그인이 없거나 끊겨 다시 로그인해야 한다. */
  | { kind: "login" }
  | { kind: "limited"; until: number }
  /** 사람이 `local-stack.ts rest` 로 쉬게 했다. 한도가 남아도 쓰지 않는다. */
  | { kind: "rested"; since: number };

/** 쉬게 한 provider 와 쉬게 한 시각(밀리초)이다. */
export type Rested = Record<string, number>;

/** 쉬게 할 수 있는 것은 공용 계정이다. Claude 구독은 마지막으로 갈 곳이라 쉬게 하지 않는다. */
function restable(names: string[]): LocalProvider[] {
  const known = LOCAL_PROVIDERS.flatMap((it) => it.login ?? []).join(", ");
  if (names.length === 0) throw new Error(`${known} 가운데 하나 이상을 준다`);
  return names.map((name) => {
    const found = LOCAL_PROVIDERS.find((it) => it.login === name);
    if (!found)
      throw new Error(`${name} 은 쉬게 할 수 없다. ${known} 만 받는다`);
    return found;
  });
}

export function readRested(file: string): Rested {
  return existsSync(file)
    ? (JSON.parse(readFileSync(file, "utf-8")) as Rested)
    : {};
}

/** `rest` 와 `resume` 이 부른다. 모르는 이름이 하나라도 있으면 아무것도 바꾸지 않는다. */
export function setRested(
  file: string,
  names: string[],
  rest: boolean,
  now = Date.now(),
): Rested {
  const rested = readRested(file);
  for (const { provider } of restable(names))
    if (rest) rested[provider] ??= now;
    else delete rested[provider];
  mkdirSync(dirname(file), { recursive: true });
  const draft = `${file}.${process.pid}`;
  writeFileSync(draft, JSON.stringify(rested, null, 2) + "\n");
  renameSync(draft, file);
  return rested;
}

type AuthEntry = {
  last_status?: string | null;
  last_status_at?: number | string | null;
  last_error_reset_at?: number | string | null;
};

/** 풀리는 시각이 적히지 않은 한도 기록을 다시 써 볼 때까지의 시간이다. */
const UNKNOWN_RESET_MS = 60 * 60_000;

/** Hermes 가 적은 시각(초 단위 숫자나 ISO 글)을 밀리초로 읽는다. */
function timeOf(value: number | string | null | undefined): number | undefined {
  if (typeof value === "number") return value * 1000;
  if (typeof value !== "string") return undefined;
  const parsed = Date.parse(value);
  return Number.isNaN(parsed) ? undefined : parsed;
}

/** auth.json 의 내용으로 provider 마다 지금 쓸 수 있는지 정한다. 토큰 값은 보지 않는다. 형식은 hermes/tests/contract/test_account_limit_contract.py 가 고정 Hermes 소스에서 지킨다. */
export function providerStates(
  auth: {
    providers?: Record<string, unknown>;
    credential_pool?: Record<string, AuthEntry[]>;
  },
  now: number,
  subscribed = false,
  rested: Rested = {},
  subscriptionModel?: string,
): Map<string, ProviderState> {
  return new Map(
    LOCAL_PROVIDERS.map(({ provider }): [string, ProviderState] => {
      if (rested[provider] !== undefined)
        return [provider, { kind: "rested", since: rested[provider] }];
      if (provider === SUBSCRIPTION.provider)
        return [
          provider,
          subscribed
            ? { kind: "ready", model: subscriptionModel }
            : { kind: "login" },
        ];
      const entries = auth.credential_pool?.[provider] ?? [];
      if (entries.length === 0)
        return [
          provider,
          { kind: auth.providers?.[provider] ? "ready" : "login" },
        ];
      const limits: number[] = [];
      for (const entry of entries) {
        if (entry.last_status === "dead") continue;
        if (entry.last_status !== "exhausted")
          return [provider, { kind: "ready" }];
        const until =
          timeOf(entry.last_error_reset_at) ??
          (timeOf(entry.last_status_at) ?? now) + UNKNOWN_RESET_MS;
        if (until <= now) return [provider, { kind: "ready" }];
        limits.push(until);
      }
      return [
        provider,
        limits.length > 0
          ? { kind: "limited", until: Math.min(...limits) }
          : { kind: "login" },
      ];
    }),
  );
}

/** 앞선 차례의 쓸 수 있는 provider 와 거기서 쓸 모델이다. 없으면 undefined 다. */
function activeProvider(
  states: Map<string, ProviderState>,
): LocalProvider | undefined {
  for (const it of LOCAL_PROVIDERS) {
    const state = states.get(it.provider);
    if (state?.kind === "ready")
      return { ...it, model: state.model ?? it.model };
  }
  return undefined;
}

/** 바꾸기 전 값과 우리가 쓴 값이다. 지금 값이 쓴 값과 같을 때만 되돌려, 그 사이 사람이 고친 값을 지우지 않는다. */
export type Replaced = {
  before: Model;
  /** 지금 이 자리에 있을 수 있는, 우리가 쓴 값이다. 쓰는 동안에는 앞서 쓴 값과 쓸 값이 함께 있다. */
  written: Model[];
  effort?: string;
};

/** 비운 단계다. 고른 단계가 비면 Control Plane 이 채운 단계의 모델을, 모두 비면 profile 의 실제 기본 모델을 적어 보낸다. */
const EMPTY: Model = { provider: "", model: "" };

const same = (a: Model, b: Model) =>
  a.provider === b.provider && a.model === b.model;

const UNSELECTED = "fos-unselected";

/**
 * 설정 틀의 이름만 있는 기본 제공자다. 공용 provider 를 쓸 수 있고 단계표에 모델이 있으면 실행마다 그 모델을 보내므로 그대로 둔다.
 * 단계표가 비었으면 Control Plane 이 이 자리의 모델을 찾으므로 쓸 수 있는 모델로 바꿀 대상이다.
 */
function unselectedState(
  states: Map<string, ProviderState>,
  emptyTiers: boolean,
): ProviderState {
  const shared = LOCAL_PROVIDERS.some(
    ({ provider }) =>
      provider !== SUBSCRIPTION.provider &&
      states.get(provider)?.kind === "ready",
  );
  return { kind: shared && !emptyTiers ? "ready" : "login" };
}

/**
 * 한 자리(단계 하나나 설정 파일 하나)가 지금 가리킬 모델을 정한다.
 * 원래 모델의 provider 를 쓸 수 있으면 원래 모델이고, 아니면 앞선 차례의 쓸 수 있는 provider 다.
 * 이 파일이 모르는 provider 는 사람이 고른 것이라 건드리지 않는다. 쓸 수 있는 곳이 없으면 그대로 둔다.
 */
export function routeModel(
  current: Model,
  replaced: Replaced | undefined,
  states: Map<string, ProviderState>,
  write: (next: Model) => Model = ({ provider, model }) => ({
    provider,
    model,
  }),
): { model: Model; replaced?: Replaced } {
  const kept = replaced?.written.some((it) => same(current, it))
    ? replaced
    : undefined;
  const before = kept?.before ?? current;
  const state = states.get(before.provider);
  if (!state || state.kind === "ready") return { model: before };
  const next = activeProvider(states);
  if (!next) return { model: current, replaced: kept };
  const written = write(next);
  return { model: written, replaced: { before, written: [written] } };
}

/**
 * 쓰기 전에 남길 기록이다. 앞선 기록과 쓸 값을 함께 둔다. 쓰기가 실패해 앞서 쓴 값이 남아도, 응답을 못 받아 새 값이 들어갔어도
 * 다음에 원래 모델을 찾는다. 연달아 바꾸다 실패하면 원래 모델을 잃던 것을 막는다.
 */
function pending(
  old: Record<string, Replaced>,
  next: Record<string, Replaced>,
): Record<string, Replaced> {
  const merged = { ...old };
  for (const [key, record] of Object.entries(next)) {
    const earlier = (old[key]?.written ?? []).filter(
      (it) => !record.written.some((other) => same(it, other)),
    );
    merged[key] = { ...record, written: [...earlier, ...record.written] };
  }
  return merged;
}

/** Hermes 설정의 최상위 `model:` 절에서 provider 와 기본 모델을 읽는다. 둘 중 하나라도 없으면 undefined 다. */
export function readModelSection(text: string): Model | undefined {
  const section = /^model:\n((?:[ \t]+.*\n?)*)/m.exec(text)?.[1] ?? "";
  const pick = (key: string) =>
    new RegExp(`^ {2}${key}: *["']?([^\\s"'#]+)`, "m").exec(section)?.[1];
  const provider = pick("provider");
  const model = pick("default");
  return provider && model ? { provider, model } : undefined;
}

/** 최상위 `model:` 절의 provider 와 기본 모델만 바꾼다. 다른 줄은 그대로다. */
export function withModelSection(text: string, next: Model): string {
  return text.replace(/^model:\n(?:[ \t]+.*\n?)*/m, (section) =>
    section
      .replace(/^( {2}provider:).*$/m, (_, key) => `${key} ${next.provider}`)
      .replace(/^( {2}default:).*$/m, (_, key) => `${key} ${next.model}`),
  );
}

type Tier = {
  tier: string;
  provider?: string | null;
  model?: string | null;
  reasoningEffort?: string | null;
};
/** 그룹 기본 범주와 단계는 한 쌍으로 저장된다. 범주를 빼고 보내면 관리자가 고른 범주가 공용으로 바뀐다. */
type GroupDefault = {
  defaultTier: string | null;
  defaultCategory?: string | null;
};
type TierTable = { tiers: Tier[] } & GroupDefault;

export type RouteState = {
  tiers: Record<string, Replaced>;
  files: Record<string, Replaced>;
  /** Control Plane 이 저장을 거절한 단계표와 다시 해 볼 시각이다. */
  held?: { table: string; until: number };
  /** 구독 토큰을 넣은 계정과 그 값의 해시다. 값은 남기지 않는다. */
  shared?: Record<string, string>;
  /** 슬롯의 모델 목록에서 마지막으로 찾은 개인 구독의 Sonnet 이다. */
  subscriptionModel?: string;
  /** Claude 범주를 처음 값으로 켜지 못한 까닭이다. 있으면 `up` 과 회귀 실행이 멈춘다. */
  categoryProblem?: string;
  /** 참이면 설정이나 단계표를 쓰기 시작했고 맞추기를 끝내지 못했다. `notice` 가 지금 상태를 말하지 않는다. */
  dirty?: boolean;
  /** 마지막으로 남긴 로그 줄이다. 같은 줄을 주기마다 되풀이하지 않으려고 둔다. */
  notice?: string;
};

/**
 * 단계표의 칸마다 모델을 정한다. 추론 강도는 바꾸지 않는다.
 * 제품이 개인 구독을 공용 단계에 저장하지 못하게 하므로, 개인 구독으로 갈 때는 칸을 비우고 강도를 기억해 둔다.
 */
export function routeTiers(
  tiers: Tier[],
  replaced: Record<string, Replaced>,
  states: Map<string, ProviderState>,
): { tiers: Tier[]; replaced: Record<string, Replaced>; changed: boolean } {
  const kept: Record<string, Replaced> = {};
  let changed = false;
  const next = tiers.map(({ tier, provider, model, reasoningEffort }) => {
    const current = provider && model ? { provider, model } : EMPTY;
    const routed = routeModel(current, replaced[tier], states, (it) =>
      it.provider === SUBSCRIPTION.provider
        ? EMPTY
        : { provider: it.provider, model: it.model },
    );
    const effort =
      current === EMPTY
        ? replaced[tier]?.effort
        : (reasoningEffort ?? undefined);
    if (routed.replaced) kept[tier] = { ...routed.replaced, effort };
    if (!same(routed.model, current)) changed = true;
    return same(routed.model, EMPTY)
      ? { tier }
      : { tier, ...routed.model, reasoningEffort: effort };
  });
  return { tiers: next, replaced: kept, changed };
}

/**
 * 저장이 거절된 단계표 대신 쓸 표다. 바꾸려던 칸을 비워 profile 의 기본 모델로 돌게 하고, 원래 모델을 기억한다.
 * Hermes 의 모델 목록에서 빠진 모델은 실행은 되지만 단계에 저장할 수 없다(2026-12-20 gpt-6.2-sol 실측).
 */
export function clearRefused(
  now: Tier[],
  wanted: { tiers: Tier[]; replaced: Record<string, Replaced> },
): { tiers: Tier[]; replaced: Record<string, Replaced>; changed: boolean } {
  const replaced = { ...wanted.replaced };
  let changed = false;
  const tiers = wanted.tiers.map((want) => {
    const stored = now.find((it) => it.tier === want.tier);
    const { provider, model } = want;
    if (
      !provider ||
      !model ||
      (stored?.provider === provider && stored.model === model)
    )
      return want;
    replaced[want.tier] = {
      before: replaced[want.tier]?.before ?? { provider, model },
      written: [EMPTY],
      effort: want.reasoningEffort ?? undefined,
    };
    if (stored?.model) changed = true;
    return { tier: want.tier };
  });
  return { tiers, replaced, changed };
}

const kst = new Intl.DateTimeFormat("sv-SE", {
  timeZone: "Asia/Seoul",
  dateStyle: "short",
  timeStyle: "short",
});

/** status 와 로그에 쓸 한 줄이다. 어느 provider 와 모델로 도는지와 그 까닭을 담는다. */
export function describeRoute(states: Map<string, ProviderState>): string {
  const active = activeProvider(states);
  const at = LOCAL_PROVIDERS.findIndex(
    (it) => it.provider === active?.provider,
  );
  // 지금 쓰는 것보다 앞선 provider 를 왜 쓰지 못하는지만 적는다
  const reason = LOCAL_PROVIDERS.slice(0, active ? at : undefined)
    .flatMap(({ provider, label, login }) => {
      const state = states.get(provider);
      if (state?.kind === "limited")
        return [`${label} 한도, ${kst.format(state.until)} KST 에 풀림`];
      if (state?.kind === "rested") return [`${label} 쉬게 함`];
      return state?.kind === "login"
        ? [`${label} ${login ? "로그인" : "토큰"} 없음`]
        : [];
    })
    .join(" / ");
  if (active)
    return `${active.provider}/${active.model}${reason ? ` (${reason})` : ""}`;
  const steps = LOCAL_PROVIDERS.filter(
    (it) => states.get(it.provider)?.kind === "login",
  ).map(({ login, label }) =>
    login
      ? `터미널에서 node infra/local/local-stack.ts --slot ${SLOT.name} login ${login} 을 돌린다`
      : `기본 슬롯 web 설정의 "AI 구독" 에 ${label} 토큰을 넣는다`,
  );
  const resting = LOCAL_PROVIDERS.filter(
    (it) => states.get(it.provider)?.kind === "rested",
  ).flatMap((it) => it.login ?? []);
  if (resting.length > 0)
    steps.push(
      `node infra/local/local-stack.ts --slot ${SLOT.name} resume ${resting.join(" ")} 로 쉬는 것을 푼다`,
    );
  return `쓸 수 있는 모델 계정이 없다 (${reason}). 하나만 하면 된다: ${steps.join(", 또는 ")}`;
}

/** 지금 Claude 구독으로 도는 차례인지다. */
export const usesSubscription = (states: Map<string, ProviderState>) =>
  activeProvider(states)?.provider === SUBSCRIPTION.provider;

const routeNotice = (states: Map<string, ProviderState>) =>
  `모델 provider: ${describeRoute(states)}`;

export type RoutePaths = {
  /** 공용 로그인 파일이다. */
  auth: string;
  hermesHome: string;
  /** 사용자가 구독 토큰을 넣는 기본 슬롯의 Hermes 집이다. */
  sourceHome: string;
  /** 상태, 감시 표식을 두는 슬롯의 run 폴더다. */
  run: string;
  /** 쉬게 한 provider 파일이다. 모든 슬롯이 함께 쓴다. */
  rest: string;
};

const stateFile = (paths: RoutePaths) => join(paths.run, "provider-route.json");
const watchFile = (paths: RoutePaths) => join(paths.run, "provider-route.pid");
/** 감시가 쉬게 함 설정을 읽는 코드인지 남기는 표식이다. 옛 코드의 감시는 이 파일을 고치지 않아 pid 가 어긋난다. */
const restAwareFile = (paths: RoutePaths) =>
  join(paths.run, "provider-route.rest-aware");

export function readStates(
  paths: RoutePaths,
  now = Date.now(),
  rested = readRested(paths.rest),
): Map<string, ProviderState> {
  return providerStates(
    existsSync(paths.auth) ? JSON.parse(readFileSync(paths.auth, "utf-8")) : {},
    now,
    sourceToken(paths.sourceHome) !== undefined,
    rested,
    readRoute(paths).subscriptionModel,
  );
}

export function readRoute(paths: RoutePaths): RouteState {
  const file = stateFile(paths);
  return existsSync(file)
    ? (JSON.parse(readFileSync(file, "utf-8")) as RouteState)
    : { tiers: {}, files: {} };
}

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

const OLD_WATCH =
  "도는 감시가 쉬게 함 설정을 모르는 옛 코드다. 이 설정이 든 체크아웃에서 이 슬롯을 up 해야 적용된다";

/** `rest`, `resume` 뒤에 떠 있는 슬롯마다 설정이 어떻게 적용되는지 알리는 줄이다. 다른 슬롯은 건드리지 않는다. */
export function restSlotReport(
  slots: { name: string; paths: RoutePaths }[],
): string[] {
  return slots.map(({ name, paths }) => {
    if (!watchAlive(paths))
      return `슬롯 ${name}: 감시가 멈춰 바뀌지 않는다. 그 슬롯을 up 한다`;
    return watchReadsRest(paths)
      ? `슬롯 ${name}: 감시의 다음 주기(${WATCH_MS / 1000}초 안)에 바뀐다`
      : `슬롯 ${name}: ${OLD_WATCH}`;
  });
}

/** 상태 파일은 맥에서만 읽고 쓴다. 임시 파일에 쓰고 이름을 바꿔 읽는 쪽이 반만 쓴 파일을 보지 않게 한다. */
function writeRoute(paths: RoutePaths, state: RouteState): void {
  const file = stateFile(paths);
  const draft = `${file}.${process.pid}`;
  writeFileSync(draft, JSON.stringify(state, null, 2) + "\n", { mode: 0o600 });
  renameSync(draft, file);
}

/** 읽은 글과 바꿀 글이다. */
export type ConfigChange = { from: string; to: string };

/**
 * Hermes 설정 파일들을 바꾼다. 이름은 Hermes 집 기준의 상대 경로다.
 * 대시보드도 같은 파일에 도구와 플러그인 설정을 쓰고, 함께 쓸 잠금이 Hermes 에 없다. 그래서 지금 내용이 `from` 과 같을 때만 바꾸고,
 * 다른 파일이 있으면 그 파일은 두고 예외를 낸다. 다음 주기에 새 내용으로 다시 정한다.
 */
export type ConfigWriter = (changes: Record<string, ConfigChange>) => void;

/** 설치 묶음의 설정 틀이다. 대시보드 plugin 이 profile 을 만들 때마다 다시 읽으므로, 여기 적힌 모델로 새 에이전트가 시작한다. */
export const PROFILE_TEMPLATE =
  "plugins/dashboard-profile-api/default-config.yaml.template";

/** 모델을 맞출 설정 파일이다. Hermes root, 새 profile 의 설정 틀, profile 차례다. */
function configFiles(hermesHome: string): string[] {
  const profiles = join(hermesHome, "profiles");
  return [
    "config.yaml",
    PROFILE_TEMPLATE,
    ...(existsSync(profiles)
      ? readdirSync(profiles)
          .sort()
          .map((name) => join("profiles", name, "config.yaml"))
      : []),
  ].filter((name) => existsSync(join(hermesHome, name)));
}

/**
 * Hermes 설정 파일들의 model 절을 맞춘다. `emptyTiers` 는 그룹 단계표에 모델이 하나도 없는지다.
 * `save` 는 파일을 바꾸기 전과 바꾼 뒤에 부른다. 바꾸기 전에는 옛 기록과 새 기록을 함께 남긴다.
 * 중간에 멈춰도 원래 모델의 기록이 남고, 지금 값과 맞지 않는 기록은 다음에 버려진다.
 * 파일은 `write` 가 한꺼번에 바꾼다. 이름은 Hermes 집 기준의 상대 경로다.
 */
export function routeConfigs(
  hermesHome: string,
  state: RouteState,
  states: Map<string, ProviderState>,
  emptyTiers: boolean,
  save: () => void,
  write: ConfigWriter,
): void {
  const all = new Map(states).set(
    UNSELECTED,
    unselectedState(states, emptyTiers),
  );
  const kept: Record<string, Replaced> = {};
  const texts: Record<string, ConfigChange> = {};
  for (const name of configFiles(hermesHome)) {
    const text = readFileSync(join(hermesHome, name), "utf-8");
    const current = readModelSection(text);
    if (!current) continue;
    // 바꾼 동안 만든 profile 은 바꾼 틀의 모델을 받는다. 틀의 원래 값으로 되돌려야 한다. 틀에서 온 설정에는 이름만 있는
    // 제공자의 선언이 남는다. 그 선언이 없는 옛 profile 은 root 설정을 물려받은 것이다
    const origin = text.includes(UNSELECTED) ? PROFILE_TEMPLATE : "config.yaml";
    const record = state.files[name] ?? state.files[origin];
    // 토큰을 받지 못한 profile 은 Claude 로 바꾸지 않는다. root 에서 물려받았으면 원래 모델을 쓸 수 있을 때 돌린다.
    // 쓸 수 없는 모델로 돌리면, 토큰이 몇 초 뒤에 오는 새 에이전트의 첫 실행이 로그인 없는 계정으로 가서 실패한다.
    // 틀은 토큰을 받는 자리가 아니라 Claude 로도 바꾼다. 그래야 새 비공개 에이전트가 감시의 다음 주기를 기다리지 않는다
    const routed = routeModel(
      current,
      record,
      name === PROFILE_TEMPLATE || readyForSubscription(hermesHome, name)
        ? all
        : new Map(all).set(SUBSCRIPTION.provider, { kind: "login" }),
    );
    if (routed.replaced) kept[name] = routed.replaced;
    if (same(routed.model, current)) continue;
    texts[name] = { from: text, to: withModelSection(text, routed.model) };
  }
  state.files = pending(state.files, kept);
  save();
  if (Object.keys(texts).length > 0) write(texts);
  state.files = kept;
  save();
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

const WATCH_MS = 15_000;
/** 이만큼 이어서 실패하면 슬롯이 없어진 것으로 보고 감시를 끝낸다. 15초마다 돌아 1시간이다. */
const WATCH_FAILURES = 240;

/** 감시가 도는지다. 감시는 돌 때마다 표식 파일의 시각을 고치므로, 오래된 표식은 죽은 감시다. */
export function watchAlive(paths: RoutePaths, now = Date.now()): boolean {
  const since = statSync(watchFile(paths), { throwIfNoEntry: false })?.mtimeMs;
  return since !== undefined && now - since < 8 * WATCH_MS;
}

/** 도는 감시가 쉬게 함 설정을 읽는지다. */
export function watchReadsRest(paths: RoutePaths): boolean {
  const read = (file: string) =>
    existsSync(file) ? readFileSync(file, "utf-8") : undefined;
  const pid = read(watchFile(paths));
  return pid !== undefined && read(restAwareFile(paths)) === pid;
}

/**
 * 띄우기나 회귀 실행 앞에 할 일이다. `restart` 는 감시를 지금 코드로 바꿔 띄우며 맞추고, `sync` 는 맞추기만 한다.
 * Claude 범주를 켜지 못한 까닭이 남았으면 바꿔 띄운다. 이미 고쳤을 수 있고, 도는 감시는 옛 처음 값을 들고 있을 수 있다.
 */
export function routeCheck(paths: RoutePaths): "restart" | "sync" | undefined {
  const resting = Object.keys(readRested(paths.rest)).length > 0;
  if (
    !watchAlive(paths) ||
    (resting && !watchReadsRest(paths)) ||
    readRoute(paths).categoryProblem
  )
    return "restart";
  return resting ? "sync" : undefined;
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

/** 감시를 멈춘다. 감시는 표식이 자기 것이 아니면 스스로 끝나므로 프로세스를 죽이지 않는다. */
export function stopWatch(paths: RoutePaths): void {
  rmSync(watchFile(paths), { force: true });
}

/**
 * 슬롯이 떠 있는 동안 주기마다 맞춘다. 표식이 없어지거나 다른 감시의 것이 되면 끝난다.
 * Control Plane 이 내려가 있거나 파일을 쓰는 중이라 실패하면 다음 주기에 다시 한다. 같은 실패는 한 번만 적는다.
 * 실패가 WATCH_FAILURES 번 이어지면 끝낸다. 다음 up 이나 회귀 실행이 다시 띄운다.
 */
export async function watchRoute(
  paths: RoutePaths,
  log: (message: string) => void,
  sync: (paths: RoutePaths, log: (message: string) => void) => Promise<void>,
  wait: (ms: number) => Promise<unknown> = sleep,
): Promise<void> {
  const file = watchFile(paths);
  const id = String(process.pid);
  const mine = () => existsSync(file) && readFileSync(file, "utf-8") === id;
  writeFileSync(file, id);
  writeFileSync(restAwareFile(paths), id);
  let failure = "";
  let failures = 0;
  while (mine()) {
    try {
      await sync(paths, log);
      failure = "";
      failures = 0;
    } catch (error) {
      failures += 1;
      if (failures >= WATCH_FAILURES) {
        log("Control Plane 이 오래 답하지 않아 모델 provider 감시를 끝낸다");
        if (mine()) stopWatch(paths);
        return;
      }
      const message = error instanceof Error ? error.message : String(error);
      if (message !== failure)
        log(`모델 provider 를 맞추지 못했다: ${message}`);
      failure = message;
    }
    if (mine()) utimesSync(file, new Date(), new Date());
    await wait(WATCH_MS);
  }
}
