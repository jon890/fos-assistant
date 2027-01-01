// 모델 전환이 기억하는 파일을 읽고 쓴다. 슬롯마다의 상태 파일과 모든 슬롯이 함께 쓰는 쉬게 함 파일이다.
// 공용 로그인 파일은 읽기만 하고, 이 파일들과 함께 provider-route.ts 의 판단에 넘긴다.
import { randomUUID } from "node:crypto";
import {
  closeSync,
  existsSync,
  mkdirSync,
  openSync,
  readFileSync,
  renameSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { dirname, join } from "node:path";

import { sourceToken } from "./personal-subscription.ts";
import {
  LOCAL_PROVIDERS,
  providerStates,
  type LocalProvider,
  type ProviderState,
  type Replaced,
  type Rested,
} from "./provider-route.ts";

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

/** PID 가 다시 쓰여도 옛 임시 파일을 덮어쓰지 않는다. 같은 폴더의 독점 생성 파일로 완성 글만 교체한다. */
function writeStateFile(file: string, value: unknown, mode: number): void {
  const draft = `${file}.${randomUUID()}`;
  const fd = openSync(draft, "wx", mode);
  try {
    try {
      writeFileSync(fd, JSON.stringify(value, null, 2) + "\n");
    } finally {
      closeSync(fd);
    }
    renameSync(draft, file);
  } finally {
    rmSync(draft, { force: true });
  }
}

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
  writeStateFile(file, rested, 0o666);
  return rested;
}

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

export function readRoute(paths: RoutePaths): RouteState {
  const file = stateFile(paths);
  return existsSync(file)
    ? (JSON.parse(readFileSync(file, "utf-8")) as RouteState)
    : { tiers: {}, files: {} };
}

/** 상태 파일은 맥에서만 읽고 쓴다. 임시 파일에 쓰고 이름을 바꿔 읽는 쪽이 반만 쓴 파일을 보지 않게 한다. */
export function writeRoute(paths: RoutePaths, state: RouteState): void {
  const file = stateFile(paths);
  writeStateFile(file, state, 0o600);
}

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
