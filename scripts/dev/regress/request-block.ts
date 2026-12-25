// 시나리오가 적은 주소의 요청을 회차 동안 막고, 막은 것을 기록에 더한다. 앞 실행이 남긴 막기도 여기서 끈다.
// 중계를 부르는 쪽은 infra/local/shared/request-block.ts, 막는 쪽은 infra/local/docker/request-block.ts 다.
import type { BlockReport } from "../../../infra/local/docker/request-block.ts";
import {
  BlockCallError,
  callRequestBlock,
  type ProxyCall,
} from "../../../infra/local/shared/request-block.ts";
import { stopRunningBrowsers } from "./browsers.ts";
import { firstLine, RegressError } from "./error.ts";
import type { RunRecord } from "./record.ts";
import type { Scenario } from "./scenario.ts";

/** 요청 막기를 켠 채 두었다. 남은 시나리오까지 막히고, 끄면 아직 도는 일의 요청이 나갈 수 있어 멈춘다. */
export class BlockLeftError extends RegressError {}

/**
 * 막기를 끈다. 중계는 막던 브라우저를 Control Plane 모르게 끄므로, Control Plane 으로 먼저 끈다. 그러지 않으면 줄이 켜짐으로 남아
 * 다음 회차의 첫 브라우저 호출이 되살리기 상한에 걸리거나 켜기에 실패한다.
 */
async function turnOff(
  ask: ProxyCall,
  stopBrowsers: () => Promise<void>,
): Promise<BlockReport> {
  await stopBrowsers();
  return ask("DELETE");
}

/** 실패한 켜기를 되돌린다. 답을 받지 못한 켜기도 중계에서는 이어져 막기가 남을 수 있다. 다른 실행이 켠 막기는 끄지 않는다. */
async function undoBlock(
  ask: ProxyCall,
  stopBrowsers: () => Promise<void>,
): Promise<void> {
  const { owner } = ask("GET");
  if (owner !== null && owner !== process.pid)
    throw new RegressError(`다른 회귀 실행(pid ${owner})이 켠 막기다`);
  await turnOff(ask, stopBrowsers);
}

/**
 * 시나리오가 막을 주소를 적었으면 막기를 켠 채 `work` 를 돌고, 막은 것을 기록에 더한다.
 * 켜지 못하면 `work` 를 부르지 않고 막기를 끈 뒤 던진다. `work` 가 실패하면 서버에서 일이 더 돌 수 있어 막기를 켠 채 둔다.
 */
export async function withRequestBlock<T>(
  scenario: Pick<Scenario, "name" | "blockRequests">,
  round: number,
  record: Pick<RunRecord, "blocks">,
  work: () => Promise<T>,
  ask: ProxyCall = callRequestBlock,
  stopBrowsers: () => Promise<void> = stopRunningBrowsers,
): Promise<T> {
  if (scenario.blockRequests.length === 0) return work();
  try {
    ask("PUT", { patterns: scenario.blockRequests, owner: process.pid });
  } catch (error) {
    const reason = `요청 막기를 켜지 못해 회차를 시작하지 않았다. ${firstLine(error)}`;
    try {
      await undoBlock(ask, stopBrowsers);
    } catch (left) {
      throw new BlockLeftError(
        `${reason}. 켜졌을 수 있는 막기를 끄지도 못해 멈춘다. ${firstLine(left)}`,
      );
    }
    throw new RegressError(reason);
  }
  const note = ({ blocked, broken }: BlockReport) =>
    (record.blocks ??= []).push({
      scenario: scenario.name,
      round,
      blocked,
      broken,
    });
  let result: T;
  let report: BlockReport;
  try {
    result = await work();
    report = await turnOff(ask, stopBrowsers);
  } catch (error) {
    try {
      note(ask("GET"));
    } catch {
      // 횟수를 읽지 못해도 원래 까닭을 알린다
    }
    throw new BlockLeftError(
      `${firstLine(error)}. 하던 일이 더 돌 수 있어 요청 막기를 켠 채 두고 멈춘다`,
    );
  }
  note(report);
  if (report.broken.length > 0)
    throw new RegressError(
      `요청 막기가 중간에 끊겨 회차를 실패로 센다: ${report.broken.join(", ")}`,
    );
  return result;
}

function isAlive(pid: number): boolean {
  try {
    process.kill(pid, 0);
    return true;
  } catch (error) {
    return (error as NodeJS.ErrnoException).code === "EPERM";
  }
}

/** 앞 실행이 켠 채 둔 막기를 끈다. 막아야 할 일이 아직 돌면 끄지 않고 멈춘다. */
export async function clearLeftBlock(
  evalRunning: () => Promise<boolean>,
  ask: ProxyCall = callRequestBlock,
  stopBrowsers: () => Promise<void> = stopRunningBrowsers,
): Promise<void> {
  let owner: number | null;
  try {
    ({ owner } = ask("GET"));
  } catch (error) {
    // 막기 길이 없는 옛 중계다. 막을 주소를 적은 시나리오는 켜기에서 멈춘다
    if (error instanceof BlockCallError && error.status === 404) return;
    throw new RegressError(
      `요청 막기가 남았는지 읽지 못했다. 슬롯을 local-stack 의 up 으로 다시 띄운 뒤 돌린다. ${firstLine(error)}`,
    );
  }
  if (owner === null) return;
  if (isAlive(owner))
    throw new RegressError(
      `이 슬롯에서 다른 회귀 실행(pid ${owner})이 요청을 막으며 돌고 있다. 끝난 뒤 다시 돌린다`,
    );
  if (await evalRunning())
    throw new RegressError(
      "앞 실행이 시작한 평가가 요청 막기를 켠 채 아직 돌고 있다. 끝난 뒤 다시 돌린다",
    );
  await turnOff(ask, stopBrowsers);
}
