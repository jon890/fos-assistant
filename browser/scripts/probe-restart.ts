// 브라우저 서비스가 살아 있고, 서비스만 죽었다 다시 떠도 브라우저가 그대로인지 확인한다.

import { SERVICE_HEAP_MB } from "../entrypoint/supervisor.ts";
import { containerExited, docker } from "./probe-docker.ts";
import { runServiceCheck } from "./probe-image-check.ts";
import { inside, tabs } from "./probe-inside.ts";
import { heapProblems } from "./probe-load.ts";
import { emit } from "./probe-output.ts";
import { waitService } from "./probe-service-call.ts";
import type { Browser } from "./probe-stage.ts";

/** 앞 목록의 탭이 모두 같은 번호와 주소로 뒤 목록에 남아 있는지 본다. */
export function tabsKept(
  before: { id: string; url: string }[],
  after: { id: string; url: string }[],
): boolean {
  return before.every((tab) =>
    after.some((item) => item.id === tab.id && item.url === tab.url),
  );
}

export function checkHealth({ identifier }: Browser): string[] {
  const health = docker([
    "inspect",
    "-f",
    "{{.State.Health.Status}}",
    identifier,
  ]);
  emit({ service_health: health });
  return health === "healthy" ? [] : ["browser service health check failed"];
}

/**
 * 원격 화면을 쓰는 도중에 서비스를 죽이고 다시 뜬 뒤를 본다. 죽을 때까지 남은 힙도 여기서 판정한다.
 * handoffDialogSessions 는 그 사이 원격 화면을 열고 닫은 횟수로, 동작 기록과 견준다.
 */
export function checkServiceRestart(
  browser: Browser,
  key: string,
  heapStart: number,
): { problems: string[]; handoffDialogSessions: number } {
  const problems: string[] = [];
  const tabsBefore = tabs(browser, "list");
  const cookiesBefore = tabs(browser, "cookies");
  const killed = inside(browser, "service")!.pid;
  // 이 검사에서 만든 서비스에만 신호를 보낸다. 브라우저는 계속 실행한다.
  const reconnected = runServiceCheck(
    browser,
    key,
    ["stream-image.mjs", "reconnect-image.mjs"],
    { env: { PROBE_SERVICE_PID: killed } },
  );
  emit(reconnected);
  const heap = inside(browser, "heap", { PROBE_SERVICE_PID: killed });
  emit({
    heap_live_peak_bytes: heap.live,
    heap_used_peak_bytes: heap.used,
    heap_start_bytes: heapStart,
    heap_limit_mib: SERVICE_HEAP_MB,
  });
  problems.push(...heapProblems(heap.live, heapStart));
  const restarted = waitService(browser, key);
  const serviceAfter = inside(browser, "service");
  const tabsAfter = tabs(browser, "list");
  const cookiesAfter = tabs(browser, "cookies");
  emit({
    service_restart: {
      killed: killed !== null,
      answered: restarted?.status === 200,
      new_pid: serviceAfter?.pid !== killed,
    },
    tabs_before: tabsBefore.length,
    tabs_after: tabsAfter.length,
    cookies: cookiesBefore.length,
  });
  if (killed === null) problems.push("service process was not found to kill");
  if (serviceAfter === null || serviceAfter.pid === killed)
    problems.push("service did not restart as a new process");
  if (restarted?.status !== 200 || !restarted.verified)
    problems.push("service did not come back after it was killed");
  if (!tabsKept(tabsBefore, tabsAfter))
    problems.push("tabs changed after the service restarted");
  if (
    cookiesBefore.length === 0 ||
    JSON.stringify(cookiesBefore) !== JSON.stringify(cookiesAfter)
  )
    problems.push("synthetic cookie changed after the service restarted");
  if (!inside(browser, "downloads"))
    problems.push("서비스가 다시 뜬 뒤 내려받은 파일이 없어지거나 달라졌다");
  if (containerExited(browser.identifier))
    problems.push("browser container exited while the service restarted");
  return {
    problems,
    handoffDialogSessions: reconnected.handoff_dialog_sessions,
  };
}
