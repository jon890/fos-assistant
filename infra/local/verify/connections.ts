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
 * 이만큼 이어지면 확인에 실패했거나 떼어 둔 연결로 확정하고 더 기다리지 않는다.
 */
const UNSETTLED_LIMIT_MS = 60_000;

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
  /** 참이면 사용자가 뗄 수 있는 독립 기능이다. 거짓이면 서버가 기본 비서에 붙여 두며 화면에서 떼지 못한다. */
  needsShell: boolean;
  bindings: Binding[];
};

export type ConnectionState = {
  /** 관리자, 평가 사용자처럼 개인 정보가 없는 이름과 연결 id 다. */
  name: string;
  id: string;
  /**
   * `unchecked` 는 값 확인이 끝나지 않은 연결이고 이어지면 멈춘 것으로 본다. `unattached` 는 서버가 저절로
   * 붙이는 연결이 아직 붙지 않은 것이고 이어지면 붙이기가 실패한 것으로 본다. `detached` 는 사용자가 뗄 수 있는 연결이 붙어 있지
   * 않은 것이다. 일부러 뗐을 수 있어, 이름을 주어 기다린 연결만 실패로 센다.
   */
  state:
    | "ready"
    | "waiting"
    | "unchecked"
    | "unattached"
    | "detached"
    | "stopped";
  detail: string;
};

function bindingState(binding: Binding): Omit<ConnectionState, "name" | "id"> {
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
  const { id } = connector;
  const name = `${person} ${id}`;
  if (connector.myStatus === "DISCONNECTED") return [];
  if (connector.myStatus === "PENDING")
    return [
      {
        id,
        name,
        state: "unchecked",
        detail: "연결 값을 확인하지 못한 상태다",
      },
    ];
  if (connector.bindings.length === 0)
    return [
      attachFailure === undefined
        ? {
            id,
            name,
            state: connector.needsShell ? "detached" : "unattached",
            detail: connector.needsShell
              ? "에이전트에 붙어 있지 않다"
              : "저절로 붙는 연결인데 에이전트에 붙어 있지 않다. 일부러 뗐으면 wait-connections <연결 id>... 로 필요한 연결만 기다린다",
          }
        : {
            id,
            name,
            state: "stopped",
            detail: `에이전트에 붙이지 못했다(${attachFailure})`,
          },
    ];
  return connector.bindings.map((binding) => ({
    id,
    name: `${name} → ${binding.agentCode}`,
    ...bindingState(binding),
  }));
}

/** 한 사람의 연결 상태를 읽는다. 컴퓨터가 바빠 읽지 못했으면 undefined 이고, 권한 오류는 기다려도 풀리지 않아 멈춘다. */
async function readStates(
  person: SlotPerson,
  only: string[],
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
    if (only.length > 0 && !only.includes(connector.id)) continue;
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

/** 잠깐 이런 것은 정상이고 {@link UNSETTLED_LIMIT_MS} 동안 이어지면 더 기다리지 않는 상태다. */
const UNSETTLED: ConnectionState["state"][] = [
  "unchecked",
  "unattached",
  "detached",
];

const LABELS = {
  ready: "준비됨",
  waiting: "준비 안 됨",
  unchecked: "준비 안 됨",
  unattached: "준비 안 됨",
  detached: "붙지 않음",
  stopped: "멈춤",
};

export function stateLine(it: ConnectionState): string {
  return it.state === "ready"
    ? `${LABELS.ready}  ${it.name}`
    : `${LABELS[it.state]}  ${it.name}: ${it.detail}`;
}

/** `wait-connections` 의 인자에서 기다릴 연결 id 와 분을 읽는다. id 가 없으면 모든 연결이다. */
export function parseWaitArgs(args: string[]): {
  minutes: number;
  only: string[];
} {
  const at = args.indexOf("--minutes");
  const minutes = at < 0 ? CONNECTION_WAIT_MINUTES : Number(args[at + 1]);
  const only = at < 0 ? args : args.toSpliced(at, 2);
  if (
    !Number.isFinite(minutes) ||
    minutes <= 0 ||
    only.some((it) => it.startsWith("-"))
  )
    throw new LocalApiError(
      "사용법: wait-connections [연결 id...] [--minutes <분>]",
    );
  return { minutes, only };
}

/**
 * 연결이 모두 준비되거나 멈추거나 시간이 다 될 때까지 기다리고, 연결마다 상태 한 줄을 낸다.
 * 멈춘 연결은 기다리지 않고 알게 된 때 바로 한 번 알린다. 나머지는 계속 기다린다.
 *
 * @param only 기다릴 연결 id 다. 비우면 모든 연결이다. 적은 연결이 없거나 붙어 있지 않으면 실패다
 * @return 준비되지 않은 연결이 없으면 참. `only` 를 비웠으면 사용자가 뗄 수 있는 연결이 붙어 있지 않은 것은 세지 않고, 연결이 하나도 없어도 참이다
 */
export async function waitConnections(
  { minutes, only }: ReturnType<typeof parseWaitArgs>,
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
    const found = new Set<string>();
    const unread: string[] = [];
    for (const person of targets) {
      const read = await readStates(person, only, request);
      if (read)
        for (const it of read) {
          states.push(it);
          found.add(it.id);
        }
      else unread.push(person.name);
    }
    const left = new Set<ConnectionState>();
    for (const it of states) {
      if (!UNSETTLED.includes(it.state)) {
        unsettledSince.delete(it.name);
        if (it.state === "waiting") left.add(it);
        continue;
      }
      const since = unsettledSince.get(it.name) ?? now();
      unsettledSince.set(it.name, since);
      if (now() - since < UNSETTLED_LIMIT_MS) left.add(it);
      else if (it.state !== "detached" || only.length > 0) it.state = "stopped";
    }
    const done = left.size === 0 && unread.length === 0;
    if (done || now() >= deadline) {
      if (!done) write(`${minutes}분 안에 모두 준비되지 않았다`);
      for (const name of unread) write(`읽지 못함  ${name} 의 연결`);
      for (const it of states) write(stateLine(it));
      const absent = only.filter((id) => !found.has(id));
      for (const id of absent) write(`없음  ${id}: 이 슬롯에 그 연결이 없다`);
      if (done && states.length + absent.length === 0)
        write("이 슬롯에 연결이 없다");
      return (
        done &&
        absent.length === 0 &&
        states.every((it) => it.state === "ready" || it.state === "detached")
      );
    }
    for (const it of states)
      if (it.state === "stopped" && !announced.has(it.name)) {
        announced.add(it.name);
        write(`${stateLine(it)} (나머지는 계속 기다린다)`);
      }
    await wait(POLL_MS);
  }
}
