// 브라우저 컨테이너의 렌더러와 프로세스 수, 서비스 메모리가 상한 안에 있는지 확인한다.

import { SERVICE_HEAP_MB } from "../entrypoint/supervisor.ts";
import { sleepMs } from "./probe-docker.ts";
import { cgroup, inside, tabs } from "./probe-inside.ts";
import { emit } from "./probe-output.ts";
import { siteUrls } from "./probe-site.ts";
import type { Browser } from "./probe-stage.ts";

// 뜬 직후보다 GC 뒤에 남은 힙이 늘어도 되는 크기다. 처음 쓰는 코드와 연결 상태, 다루는 중인 응답이 차지하는 몫에 여유를 더했다.
// 측정값은 docs/features/browser/browser-service/design.md 의 "검증 전략" 이 갖는다.
export const HEAP_GROWTH_MB = 8;

/** GC 뒤에 남은 힙의 최대(live)로 상한의 여유를, 뜬 직후(start)와의 차이로 새는 메모리를 본다. 값은 바이트다. */
export function heapProblems(live: number, start: number): string[] {
  const problems: string[] = [];
  if (!(live > 0 && live * 2 <= SERVICE_HEAP_MB * 1024 ** 2))
    problems.push("서비스 힙 상한이 GC 뒤에 남은 최대 힙의 두 배보다 작다");
  if (!(start > 0 && live - start <= HEAP_GROWTH_MB * 1024 ** 2))
    problems.push("GC 뒤에 남은 힙이 뜬 직후보다 허용 넘게 늘었다");
  return problems;
}

export function checkRendererLimit(
  browser: Browser,
  expected: number,
): string[] {
  const actual = inside(browser, "renderer_limit");
  emit({ renderer_process_limit: actual });
  return Number(actual) === expected
    ? []
    : [`renderer process limit is ${actual}, expected ${expected}`];
}

/** 뜬 직후의 자원 사용량을 낸다. heapStart 는 새는 메모리를 견줄 기준이다. */
export function checkStartLoad(browser: Browser): {
  problems: string[];
  heapStart: number;
} {
  const heapStart = inside(browser, "heap_settled");
  const service = inside(browser, "service");
  emit({
    service_after_start: service,
    processes_after_start: inside(browser, "processes"),
    after_start_with_service: cgroup(browser),
  });
  return {
    problems:
      service === null ? ["service process was not found after start"] : [],
    heapStart,
  };
}

/** 서로 다른 사이트의 탭을 렌더러 상한만큼 열고 프로세스 수와 서비스 메모리를 잰다(REQ15). */
export function checkSiteTabs(
  browser: Browser,
  {
    count,
    settle,
    pidsLimit,
  }: { count: number; settle: number; pidsLimit: number | null },
): string[] {
  const problems: string[] = [];
  tabs(browser, "open", { PROBE_URLS: JSON.stringify(siteUrls(count)) });
  sleepMs(settle * 1000);
  const loaded = cgroup(browser);
  const service = inside(browser, "service");
  emit({
    after_site_tabs: loaded,
    processes: inside(browser, "processes"),
    service_after_tabs: service,
  });
  if (service === null)
    problems.push("service process was not found after opening tabs");
  if (pidsLimit !== null && loaded.pids_current >= pidsLimit)
    problems.push(`pids ${loaded.pids_current} reached limit ${pidsLimit}`);
  return problems;
}
