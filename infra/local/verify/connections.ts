// 슬롯에 있는 플러그인 연결이 모두 준비될 때까지 기다린다. local-stack.ts 의 wait-connections 가 쓴다.
// 상태는 화면이 읽는 API 의 값만 보고, 연결이나 바인딩을 바꾸지 않는다.
import { setTimeout as sleep } from "node:timers/promises";

import { LocalApiError, call } from "../shared/api.ts";
import { type SlotPerson, slotPeople } from "./people.ts";

/** 붙인 연결은 반영 지연(150초)을 한두 번 지나 준비된다. 5분을 조금 넘는 일이 잦아 넉넉히 둔다. */
export const CONNECTION_WAIT_MINUTES = 10;
const POLL_MS = 5_000;
/**
 * 막 등록한 연결은 값을 확인하고 에이전트에 붙이는 동안 잠깐 PENDING 이거나 붙은 곳이 없다. 둘 다 등록 요청 안에서 끝나므로,
 * 이만큼 이어지면 확인에 실패했거나 떼어 둔 연결로 보고 기다리지 않는다.
 */
const UNSETTLED_LIMIT_MS = 30_000;

type Binding = {
  agentCode: string;
  status: "PENDING" | "READY";
  restartRequired: boolean;
  applyFailed: boolean;
  removed: boolean;
  installStalled: boolean;
  preparing: boolean;
};

export type Connector = {
  id: string;
  myStatus: "PENDING" | "READY" | "DISCONNECTED";
  bindings: Binding[];
};

export type ConnectionState = {
  /** 관리자, 평가 사용자처럼 개인 정보가 없는 이름과 연결 id 다. */
  name: string;
  /** `unsettled` 는 값 확인이나 붙이기가 끝나지 않은 연결이다. 이어지면 멈춘 것으로 본다. */
  state: "ready" | "waiting" | "unsettled" | "stopped";
  detail: string;
};

function bindingState(binding: Binding): Omit<ConnectionState, "name"> {
  const stopped = (detail: string) => ({ state: "stopped" as const, detail });
  if (binding.removed) return stopped("없앤 플러그인이라 쓸 수 없다");
  if (binding.applyFailed) return stopped("반영에 실패했다");
  if (binding.installStalled) return stopped("첫 설치가 실패해 멈췄다");
  if (binding.status === "READY" && !binding.restartRequired)
    return { state: "ready", detail: "준비됨" };
  if (!binding.preparing)
    return stopped("서버가 더 진행하지 않는다. 연결을 다시 확인해야 한다");
  return {
    state: "waiting",
    detail: binding.restartRequired
      ? "Hermes 가 다시 뜨기를 기다린다"
      : "반영하는 중",
  };
}

/**
 * 연결 하나의 상태를 에이전트마다 한 줄로 낸다. 해제한 연결은 내지 않는다.
 * `attachFailure` 는 어느 에이전트에도 붙지 않은 연결의 붙이기가 멈춘 까닭 코드다. 멈추지 않았으면 undefined 다.
 */
export function connectionStates(
  person: string,
  connector: Connector,
  attachFailure?: string,
): ConnectionState[] {
  const name = `${person} ${connector.id}`;
  if (connector.myStatus === "DISCONNECTED") return [];
  if (connector.myStatus === "PENDING")
    return [
      { name, state: "unsettled", detail: "연결 값을 확인하지 못한 상태다" },
    ];
  if (connector.bindings.length === 0)
    return [
      attachFailure === undefined
        ? { name, state: "unsettled", detail: "에이전트에 붙어 있지 않다" }
        : {
            name,
            state: "stopped",
            detail: `에이전트에 붙이지 못했다(${attachFailure})`,
          },
    ];
  return connector.bindings.map((binding) => ({
    name: `${name} → ${binding.agentCode}`,
    ...bindingState(binding),
  }));
}

/** 한 사람의 연결 상태를 읽는다. 컴퓨터가 바빠 읽지 못했으면 undefined 이고, 권한 오류는 기다려도 풀리지 않아 멈춘다. */
async function readStates(
  person: SlotPerson,
  request: typeof call,
): Promise<ConnectionState[] | undefined> {
  const read = async <T>(route: string): Promise<T | undefined> => {
    const response = await request(person.token, "GET", route).catch(
      () => undefined,
    );
    if (response?.status === 401 || response?.status === 403)
      throw new LocalApiError(
        `${person.name} 의 연결을 읽을 수 없다 (HTTP ${response.status})`,
      );
    return response?.ok ? ((await response.json()) as T) : undefined;
  };
  const connectors = await read<Connector[]>("/connectors");
  if (!connectors) return undefined;
  const states: ConnectionState[] = [];
  for (const connector of connectors) {
    let failure: string | undefined;
    if (connector.myStatus === "READY" && connector.bindings.length === 0) {
      const view = await read<{
        attachment: { status: string; reason: string | null } | null;
      }>(`/connections/${encodeURIComponent(connector.id)}`);
      if (!view) return undefined;
      if (view.attachment?.status === "FAILED")
        failure = view.attachment.reason ?? "까닭 없음";
    }
    states.push(...connectionStates(person.name, connector, failure));
  }
  return states;
}

const LABELS = {
  ready: "준비됨",
  waiting: "준비 안 됨",
  unsettled: "준비 안 됨",
  stopped: "멈춤",
};

export function stateLine(it: ConnectionState): string {
  return it.state === "ready"
    ? `${LABELS.ready}  ${it.name}`
    : `${LABELS[it.state]}  ${it.name}: ${it.detail}`;
}

/** `wait-connections` 의 인자에서 기다릴 분을 읽는다. */
export function parseWaitMinutes(args: string[]): number {
  if (args.length === 0) return CONNECTION_WAIT_MINUTES;
  const minutes = Number(args[1]);
  if (
    args.length !== 2 ||
    args[0] !== "--minutes" ||
    !Number.isFinite(minutes) ||
    minutes <= 0
  )
    throw new LocalApiError("사용법: wait-connections [--minutes <분>]");
  return minutes;
}

/**
 * 모든 연결이 준비되거나 멈추거나 시간이 다 될 때까지 기다리고, 연결마다 상태 한 줄을 낸다.
 * 멈춘 연결은 기다리지 않고 알게 된 때 바로 한 번 알린다. 나머지는 계속 기다린다.
 *
 * @return 모두 준비됐으면 참. 연결이 하나도 없어도 참이다
 */
export async function waitConnections(
  minutes: number,
  write: (line: string) => void,
  {
    request = call,
    people = () => slotPeople(request),
    wait = sleep as (ms: number) => Promise<unknown>,
    now = Date.now,
  } = {},
): Promise<boolean> {
  const targets = await people();
  const deadline = now() + minutes * 60_000;
  const announced = new Set<string>();
  const unsettledSince = new Map<string, number>();
  for (;;) {
    const states: ConnectionState[] = [];
    const unread: string[] = [];
    for (const person of targets) {
      const read = await readStates(person, request);
      if (read) states.push(...read);
      else unread.push(person.name);
    }
    for (const it of states) {
      if (it.state !== "unsettled") {
        unsettledSince.delete(it.name);
        continue;
      }
      const since = unsettledSince.get(it.name) ?? now();
      unsettledSince.set(it.name, since);
      if (now() - since >= UNSETTLED_LIMIT_MS) it.state = "stopped";
    }
    const left = states.filter(
      (it) => it.state === "waiting" || it.state === "unsettled",
    );
    const done = left.length === 0 && unread.length === 0;
    if (done || now() >= deadline) {
      if (!done) write(`${minutes}분 안에 모두 준비되지 않았다`);
      for (const name of unread) write(`읽지 못함  ${name} 의 연결`);
      for (const it of states) write(stateLine(it));
      if (done && states.length === 0) write("이 슬롯에 연결이 없다");
      return done && states.every((it) => it.state === "ready");
    }
    for (const it of states)
      if (it.state === "stopped" && !announced.has(it.name)) {
        announced.add(it.name);
        write(`${stateLine(it)} (나머지는 계속 기다린다)`);
      }
    await wait(POLL_MS);
  }
}
