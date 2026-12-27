// 시나리오가 적은 가짜 플러그인을 평가 사용자에게 붙이고, 끝나면 뗀다.
import {
  call,
  EVALUATION_USER_TIMEOUT_MS,
} from "../../../infra/local/shared/api.ts";
import { FAKE_ACCOUNT_SEQ } from "../../../infra/local/shared/config.ts";
import { firstLine, RegressError } from "./error.ts";

/** 붙인 연결을 떼는 요청을 거듭 보내는 횟수다. Hermes 가 바쁘면 한 번에 떼지 못한다. */
const DETACH_TRIES = 3;
const POLL_MS = 5_000;

/** 붙인 가짜 플러그인을 다 떼지 못했다. 다음 시나리오가 그 도구를 받으므로 남은 시나리오를 멈춘다. */
export class LeftoverError extends RegressError {}

/** 가짜 플러그인이 받는 자리표시 값이다. 가짜 서버는 값을 보지 않고 실제 서버로 보내지도 않는다. */
export const FAKE_CONNECTION_VALUES: Record<string, Record<string, string>> = {
  "valuation-ontology": { token: `fwb_${"0".repeat(43)}` },
  "gasang-securities": { key: "placeholder", account: FAKE_ACCOUNT_SEQ },
  "gasang-ledger": { key: "placeholder" },
  "gasang-github": { key: "placeholder" },
};
/**
 * 붙인 연결은 Control Plane 이 반영 지연(기본 150초) 뒤에 스스로 확인해 준비됨으로 바꾼다.
 * 회차마다 비서에서 뗐다 다시 붙이면 그 서버를 껐다 켜느라 반영 지연을 두 번 지나 6분쯤 걸린다.
 */
const BINDING_WAIT_MS = 10 * 60_000;

/**
 * 평가 사용자에게 로컬 가짜 플러그인을 연결하고, 되돌리는 함수를 돌려준다.
 * 연결하면 서버가 붙일 에이전트를 정한다. 보통은 기본 비서에 붙고, 셸이 필요한 독립 기능만 자기 에이전트가 생긴다. 실행기는 응답이 알려 준 에이전트에서 준비를 기다린다.
 * 다른 시나리오에 도구가 남지 않게 끝나면 연결과, 연결하면서 생긴 에이전트를 지운다. 돌려주는 함수가 그 일을 하고, 거듭 시도해도
 * 지우지 못한 것의 이름을 준다. 하나가 실패해도 나머지는 지운다.
 */
export async function attachConnectors(
  token: () => string,
  connectors: string[],
  request = call,
  wait = (ms: number) => new Promise((done) => setTimeout(done, ms)),
): Promise<() => Promise<string[]>> {
  const send = async (method: string, route: string, body?: unknown) => {
    const response = await request(token(), method, route, body, {
      timeoutMs: EVALUATION_USER_TIMEOUT_MS,
    });
    if (!response.ok)
      throw new RegressError(
        `${method} ${route} 실패: HTTP ${response.status}`,
      );
    return response;
  };
  if (connectors.length === 0) return async () => [];
  for (const id of connectors)
    if (!Object.hasOwn(FAKE_CONNECTION_VALUES, id))
      throw new RegressError(`${id}: 로컬 가짜 플러그인만 붙일 수 있다`);
  const codes = async () =>
    ((await (await send("GET", "/agents")).json()) as { code: string }[]).map(
      (agent) => agent.code,
    );
  const before = new Set(await codes());
  const created = async () => (await codes()).filter((it) => !before.has(it));
  const attached: string[] = [];
  /** `gone` 은 이미 없다는 응답이다. 없으면 지운 것과 같다. */
  const removed = async (route: string, gone: number[]) => {
    for (let tried = 1; ; tried++) {
      const response = await request(token(), "DELETE", route, undefined, {
        timeoutMs: EVALUATION_USER_TIMEOUT_MS,
      }).catch(() => null);
      if (response?.ok || (response && gone.includes(response.status)))
        return true;
      if (tried === DETACH_TRIES) return false;
      await wait(POLL_MS);
    }
  };
  const detach = async () => {
    const left: string[] = [];
    for (const id of attached.splice(0))
      // 등록이 확인 단계에서 실패해 연결이 만들어지지 않았으면 서버가 400 을 준다. 본문이 없는 요청이라 다른 뜻의 400 은 없다
      if (!(await removed(`/connections/${id}`, [400, 404])))
        left.push(`연결 ${id}`);
    let agents: string[] | null = null;
    for (let tried = 1; agents === null && tried <= DETACH_TRIES; tried++) {
      if (tried > 1) await wait(POLL_MS);
      agents = await created().catch(() => null);
    }
    if (agents === null) left.push("새로 생긴 에이전트(목록을 읽지 못함)");
    for (const code of agents ?? [])
      if (!(await removed(`/agents/${code}`, [404])))
        left.push(`에이전트 ${code}`);
    return left;
  };
  try {
    const agentOf = new Map<string, string>();
    for (const id of connectors) {
      attached.push(id);
      const response = await send("POST", `/connections/${id}`, {
        values: FAKE_CONNECTION_VALUES[id],
      });
      const { bindings, attachment } = (await response.json()) as {
        bindings: { agentCode: string }[];
        attachment?: { reason: string | null } | null;
      };
      if (bindings.length === 0)
        throw new RegressError(
          `${id}: 에이전트에 붙지 않았다(${attachment?.reason ?? "까닭 없음"})`,
        );
      agentOf.set(id, bindings[0].agentCode);
    }
    for (let waited = 0; ; waited += POLL_MS) {
      const ready = new Set<string>();
      for (const agent of new Set(agentOf.values())) {
        // 컴퓨터가 바쁘면 Hermes 가 늦어 503 이 온다. 읽지 못했으면 준비 전으로 보고 다시 읽는다
        const response = await request(
          token(),
          "GET",
          `/agents/${agent}/connections`,
          undefined,
          { timeoutMs: EVALUATION_USER_TIMEOUT_MS },
        );
        if (!response.ok) continue;
        const view = (await response.json()) as {
          connections: { connectorId: string; status: string | null }[];
        };
        for (const item of view.connections)
          if (
            agentOf.get(item.connectorId) === agent &&
            item.status === "READY"
          )
            ready.add(item.connectorId);
      }
      const waiting = connectors.filter((id) => !ready.has(id));
      if (waiting.length === 0) return detach;
      if (waited >= BINDING_WAIT_MS)
        throw new RegressError(
          `붙인 가짜 플러그인이 준비되지 않았다: ${waiting.join(", ")}`,
        );
      await wait(POLL_MS);
    }
  } catch (error) {
    const left = await detach();
    if (left.length > 0)
      throw new LeftoverError(`${firstLine(error)}. ${leftoverText(left)}`);
    throw error;
  }
}

export const leftoverText = (left: string[]) =>
  `가짜 플러그인을 떼지 못했다: ${left.join(", ")}`;
