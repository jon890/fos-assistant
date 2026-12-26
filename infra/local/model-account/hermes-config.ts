// Hermes 설정 파일들의 model 절을 읽고 바꾼다. 어느 모델로 바꿀지는 provider-route.ts 가 정한다.
import { existsSync, readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";

import { SUBSCRIPTION, readyForSubscription } from "./personal-subscription.ts";
import {
  UNSELECTED,
  pending,
  routeModel,
  same,
  unselectedState,
  type Model,
  type ProviderState,
  type Replaced,
} from "./provider-route.ts";
import { type RouteState } from "./route-state.ts";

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
