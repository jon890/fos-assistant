// 에이전트 profile 의 로그로 Control Plane MCP 가 붙었는지 읽고, 붙을 때까지 기다린다.
import { existsSync, readFileSync, readdirSync, statSync } from "node:fs";
import { join } from "node:path";

import { restartHermes } from "./hermes-container.ts";
import { PATHS } from "./paths.ts";
import { StackError, log } from "./process.ts";

/** Control Plane MCP 연결의 마지막 상태다. 기록이 없으면 unknown 이다. */
export type McpState = "connected" | "down" | "unknown";

/**
 * 에이전트 profile 하나의 agent.log 에서 Control Plane MCP(fos-assistant) 연결의 마지막 상태를 읽는다.
 * 쉬게 두는 줄은 "parking" 을 쓰고, 다시 붙은 줄은 "revived", 붙은 줄은 "(<전송>): registered N tool(s)" 다.
 * 0개로 붙은 줄과 연결 실패 줄은 붙지 않은 것이다. 기록에 그 서버 줄이 없으면 unknown 이다.
 * 로그 문구는 hermes/tests/contract/test_mcp_park_log_contract.py 가 고정 Hermes 소스에서 지킨다.
 */
export function fosMcpState(log: string): McpState {
  let state: McpState = "unknown";
  for (const line of log.split("\n")) {
    if (!line.includes("'fos-assistant'")) continue;
    const registered = /\([^)]*\): registered (\d+) tool/.exec(line);
    if (registered) state = Number(registered[1]) > 0 ? "connected" : "down";
    else if (line.includes("revived")) state = "connected";
    else if (
      line.includes("parking") ||
      line.includes("→ parked") ||
      line.includes("Failed to connect to MCP server 'fos-assistant'")
    )
      state = "down";
  }
  return state;
}

/** up 끝에 Control Plane MCP 가 붙기를 기다리는 단계마다의 상한이다. Hermes 를 한 번 다시 띄우면 그때부터 다시 재므로 최대 약 10분이다. */
const MCP_READY_MS = 5 * 60_000;

/** 로그를 어디까지 봤는지다. 같은 경로에 새로 만든 파일을 알아보려고 길이와 함께 파일의 식별자를 둔다. */
export interface LogMark {
  length: number;
  id: string;
}

export function logMark(file: string): LogMark {
  const stat = statSync(file, { throwIfNoEntry: false });
  return stat === undefined
    ? { length: 0, id: "" }
    : { length: stat.size, id: `${stat.ino}:${stat.birthtimeMs}` };
}

/** 표시한 뒤 덧붙은 부분이다. Control Plane 이 profile 을 지우고 다시 만들어 파일이 바뀌었으면 처음부터 읽는다. */
function readSince(file: string, mark: LogMark): string {
  if (!existsSync(file)) return "";
  const now = logMark(file);
  const same = now.id === mark.id && now.length >= mark.length;
  return readFileSync(file)
    .subarray(same ? mark.length : 0)
    .toString("utf-8");
}

/**
 * up 이 Hermes 를 띄웠거나 Control Plane 을 다시 만들었으면 에이전트 profile 마다 Control Plane MCP 도구가 붙을 때까지 기다린다.
 * Hermes 는 Control Plane 보다 먼저 떠야 해서(Control Plane 이 Hermes healthy 를 기다린다) 처음 연결이 실패하면
 * "다시 연결을 요청할 때까지" 쉬고 스스로 붙지 않는다. 밖에서 다시 붙이라고 부를 길이 Hermes 에 없다.
 * 2026-12-15 에 슬롯 a 의 평가 profile 이 이렇게 쉬어 회귀가 8분을 기다렸고, 기본 슬롯은 사람이 Hermes 를 다시 띄워야 했다.
 * 그래서 쉬는 profile 이 보이면 Control Plane 이 뜬 지금 Hermes 를 한 번 다시 띄우고 다시 본다. 그래도 안 붙거나 상한을 넘으면 멈춘다.
 * Hermes 를 다시 띄우지 않은 up(Control Plane 만 다시 만듦)은 연결이 끊기지 않았으면 기록이 없을 수 있어 unknown 을 붙은 것으로 본다.
 */
export async function ensureMcpReady(
  offsets: Map<string, LogMark>,
  hermesStarted: boolean,
  deps: {
    restart: () => void;
    currentOffsets: () => Map<string, LogMark>;
    sleep?: (ms: number) => Promise<void>;
    now?: () => number;
    limitMs?: number;
  } = { restart: restartHermes, currentOffsets: agentLogOffsets },
): Promise<void> {
  if (offsets.size === 0) return;
  const now = deps.now ?? Date.now;
  const sleep =
    deps.sleep ?? ((ms: number) => new Promise<void>((r) => setTimeout(r, ms)));
  const limitMs = deps.limitMs ?? MCP_READY_MS;
  let since = new Map(offsets);
  let restarted = false;
  let deadline = now() + limitMs;
  const profileOf = (file: string) => file.split("/").at(-3) ?? file;
  for (;;) {
    const states = [...since].map(([file, mark]) => {
      const added = readSince(file, mark);
      return { file, state: fosMcpState(added) };
    });
    const down = states.filter((s) => s.state === "down").map((s) => s.file);
    const unknown = states
      .filter((s) => s.state === "unknown")
      .map((s) => s.file);
    const waitUnknown = hermesStarted || restarted;
    if (down.length === 0 && (unknown.length === 0 || !waitUnknown)) {
      log(
        `MCP 확인: 에이전트 profile ${states.length}개에 Control Plane 도구가 붙었다`,
      );
      return;
    }
    if (down.length > 0) {
      const names = down.map(profileOf).join(", ");
      if (restarted)
        throw new StackError(
          `Hermes 를 다시 띄워도 ${names} 의 Control Plane MCP 가 붙지 않았다. Control Plane 이 healthy 인지 status 로 보고, logs hermes 와 그 profile 의 logs/agent.log 를 본다`,
        );
      log(
        `${names} 의 Control Plane MCP 가 쉬는 상태다(Control Plane 이 뜨기 전에 연결을 시도했다). Hermes 를 한 번 다시 띄운다`,
      );
      since = deps.currentOffsets();
      deps.restart();
      restarted = true;
      deadline = now() + limitMs;
      continue;
    }
    if (now() > deadline)
      throw new StackError(
        `${unknown.map(profileOf).join(", ")} 의 Control Plane MCP 연결 기록이 ${limitMs / 60_000}분 안에 보이지 않았다. logs hermes 와 그 profile 의 logs/agent.log 를 본다`,
      );
    await sleep(5_000);
  }
}

/** 에이전트 profile 마다 agent.log 의 지금 길이다. 다시 띄운 뒤 덧붙은 부분만 읽는다. */
export function agentLogOffsets(): Map<string, LogMark> {
  const offsets = new Map<string, LogMark>();
  const profilesDir = join(PATHS.hermesHome, "profiles");
  if (!existsSync(profilesDir)) return offsets;
  for (const name of readdirSync(profilesDir)) {
    if (!existsSync(join(profilesDir, name, "plugins/fos-ctx"))) continue;
    const file = join(profilesDir, name, "logs/agent.log");
    offsets.set(file, logMark(file));
  }
  return offsets;
}
