// 공용 모델 계정의 상태만 보고 어느 provider 와 모델로 돌지 정한다. 파일을 읽거나 쓰지 않고 프로세스와 Control Plane 도 부르지 않는다.
// 정한 것을 단계표와 설정에 맞추는 일은 route-sync.ts 가 한다.
import { SLOT } from "../shared/config.ts";
import { SUBSCRIPTION } from "./personal-subscription.ts";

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

export const UNSELECTED = "fos-unselected";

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
export function pending(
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

export type Tier = {
  tier: string;
  provider?: string | null;
  model?: string | null;
  reasoningEffort?: string | null;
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

/** Hermes 설정 파일 하나에서 모델을 정하는 데 드는 값이다. */
export type ConfigModel = {
  model: Model;
  /** 이 파일의 기록이 없을 때 원래 모델을 찾을 파일의 이름이다. 바꾼 동안 만든 profile 은 그 파일의 바꾼 모델을 물려받는다. */
  origin: string;
  /** Claude 구독으로 바꿔도 되는지다. */
  subscribable: boolean;
};

/**
 * 설정 파일마다 모델을 정한다. `models` 에는 바꿀 파일만 담는다. `emptyTiers` 는 그룹 단계표에 모델이 하나도 없는지다.
 * 토큰을 받지 못한 profile 은 Claude 로 바꾸지 않는다. root 에서 물려받았으면 원래 모델을 쓸 수 있을 때 돌린다.
 * 쓸 수 없는 모델로 돌리면, 토큰이 몇 초 뒤에 오는 새 에이전트의 첫 실행이 로그인 없는 계정으로 가서 실패한다.
 */
export function routeConfigModels(
  configs: Record<string, ConfigModel>,
  replaced: Record<string, Replaced>,
  states: Map<string, ProviderState>,
  emptyTiers: boolean,
): { models: Record<string, Model>; replaced: Record<string, Replaced> } {
  const all = new Map(states).set(
    UNSELECTED,
    unselectedState(states, emptyTiers),
  );
  const unsubscribed = new Map(all).set(SUBSCRIPTION.provider, {
    kind: "login",
  });
  const models: Record<string, Model> = {};
  const kept: Record<string, Replaced> = {};
  for (const [name, { model, origin, subscribable }] of Object.entries(
    configs,
  )) {
    const routed = routeModel(
      model,
      replaced[name] ?? replaced[origin],
      subscribable ? all : unsubscribed,
    );
    if (routed.replaced) kept[name] = routed.replaced;
    if (!same(routed.model, model)) models[name] = routed.model;
  }
  return { models, replaced: kept };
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

export const kst = new Intl.DateTimeFormat("sv-SE", {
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
