// 브라우저 컨테이너의 프로세스 수와 서비스 메모리가 상한 안에 있는지 확인한다.

import { SERVICE_HEAP_MB } from "../entrypoint.ts";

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
