// 한도 기록을 주기마다 보는 감시의 표식과 도는 차례다. 프로세스를 띄우는 것은 ../stack/model-route.ts 가 한다.
import {
  existsSync,
  readFileSync,
  rmSync,
  statSync,
  utimesSync,
  writeFileSync,
} from "node:fs";
import { join } from "node:path";
import { setTimeout as sleep } from "node:timers/promises";

import { readRested, readRoute, type RoutePaths } from "./route-state.ts";

const watchFile = (paths: RoutePaths) => join(paths.run, "provider-route.pid");
/** 감시가 쉬게 함 설정을 읽는 코드인지 남기는 표식이다. 옛 코드의 감시는 이 파일을 고치지 않아 pid 가 어긋난다. */
const restAwareFile = (paths: RoutePaths) =>
  join(paths.run, "provider-route.rest-aware");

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

export const OLD_WATCH =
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
