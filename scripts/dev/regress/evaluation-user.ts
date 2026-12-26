// 평가 전용 사용자를 준비하고, 그 profile 의 Control Plane MCP 연결이 붙을 때까지 기다린다.
import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";

import {
  fosMcpState,
  shareWithEvaluationUser,
} from "../../../infra/local/local-stack.ts";
import {
  EVALUATION_PROFILE,
  requestEvaluationUser,
} from "../../../infra/local/shared/api.ts";
import { dataPaths, DATA_ROOT } from "../../../infra/local/shared/config.ts";
import { RegressError } from "./error.ts";

const POLL_MS = 5_000;
const MCP_WAIT_MS = 8 * 60_000;

/**
 * 평가 전용 사용자를 준비한다. 이미 있으면 그대로 쓴다.
 * 있던 profile 은 Control Plane 을 다시 띄운 뒤 MCP 연결이 쉬고 있을 수 있어 다시 붙을 때까지 기다린다.
 *
 * `fresh` 는 방금 비운 스택에 profile 을 새로 만드는 경우다. 이때는 기다리지 않는다. Control Plane 이 MCP 토큰을 profile 만들기 요청에 함께 보내 만들기 안에서 MCP 가 붙는다
 * (hermes/docs/contract/profile-provisioning.md 의 "MCP 토큰은 틀보다 먼저 넣는다"). 그 순서가 깨지면 `fresh-profile-tools` 시나리오가 잡는다.
 */
export async function ensureEvaluationUser(
  token: string,
  fresh = false,
  pinnedProvider?: string,
): Promise<void> {
  const response = await requestEvaluationUser(token);
  if (response.status !== 200 && response.status !== 409)
    throw new RegressError(
      `평가 사용자를 준비하지 못했다: HTTP ${response.status}`,
    );
  await shareWithEvaluationUser(pinnedProvider);
  // 새 profile 은 만들기 안에서 MCP 가 붙으므로 기다리지 않는다. 기다리면 fresh-profile-tools 가 지키려는 결함을 가린다
  if (fresh) return;
  // Control Plane 을 다시 띄운 뒤 Hermes 기록에 끊긴 연결이 남을 틈을 준다
  await new Promise((done) => setTimeout(done, POLL_MS));
  await waitForMcp();
}

/**
 * 평가 profile 의 Control Plane MCP 연결이 마지막에 어떤 상태였는지 그 profile 의 agent.log 에서 읽는다.
 * Control Plane 을 다시 띄우면(`up backend`) 그동안 연결이 실패해 Hermes 가 연결을 쉬게 두고, 1~5분 안에 다시 붙인다(2026-12-15 실측).
 * 컨테이너 표준 출력은 읽지 않는다. fos-ctx 가 MCP 모듈의 INFO 를 거기 내지 않아 다시 붙었다는 줄이 없다.
 * 파일이나 줄이 없으면 unknown 이다.
 */
export function evaluationMcpState(
  hermesHome: string,
): "connected" | "down" | "unknown" {
  const file = join(
    hermesHome,
    "profiles",
    EVALUATION_PROFILE,
    "logs/agent.log",
  );
  return fosMcpState(existsSync(file) ? readFileSync(file, "utf-8") : "");
}

/** 평가 profile 의 Control Plane MCP 연결이 끊긴 채면 다시 붙을 때까지 기다린다. 상한을 넘기면 경고만 하고 돈다. */
async function waitForMcp(): Promise<void> {
  const read = () => evaluationMcpState(dataPaths(DATA_ROOT).hermesHome);
  if (read() !== "down") return;
  console.error(
    "[local-regress] 평가 profile 의 Control Plane MCP 연결이 끊겨 있다. Hermes 가 다시 붙일 때까지 기다린다",
  );
  const deadline = Date.now() + MCP_WAIT_MS;
  while (Date.now() < deadline) {
    await new Promise((done) => setTimeout(done, POLL_MS));
    if (read() === "connected") return;
  }
  console.error(
    "[local-regress] 경고: MCP 연결을 확인하지 못했다. 칸이 도구 없이 실패할 수 있다",
  );
}
