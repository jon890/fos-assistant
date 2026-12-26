/** 실행 결과를 job 로그에 남긴다. 비밀값과 본문은 가린다. */
import { mkdtemp, readFile, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

import { backendFailureExcerpt, maskBackendLog } from "./backend-log.ts";

const ROOT = join(dirname(fileURLToPath(import.meta.url)), "..", "..");

/** 실패한 단계의 메시지와 검사 코드 쪽 호출 위치를 가린 채 한 덩어리로 만든다. */
export function failureReason(
  error: unknown,
  secrets: readonly string[],
): string {
  if (!(error instanceof Error)) return maskBackendLog(String(error), secrets);
  // 메시지는 한 줄로 가린다. 여러 줄이면 줄마다 따로 가려져 JSON 본문이 가림 규칙을 비켜 간다.
  const message = maskBackendLog(
    `${error.name}: ${error.message}`.replaceAll("\n", " "),
    secrets,
  );
  const frames = (error.stack ?? "")
    .split("\n")
    .filter(
      (line) => line.trimStart().startsWith("at ") && line.includes("/test/"),
    )
    .slice(0, 8)
    .map((line) => `    ${line.trim().replace(ROOT, "")}`);
  return [message, ...frames].join("\n");
}

/** 실패한 자리에서 Control Plane 로그를 보여준다. */
export async function printAppLog(
  logPath: string,
  secrets: readonly string[],
): Promise<void> {
  const log = maskBackendLog(
    await readFile(logPath, "utf-8").catch(() => ""),
    secrets,
  );
  if (log.length === 0) return;
  // Playwright 실패 산출물처럼 실행별 임시 폴더에 두며, 원문 로그와 DB는 기존 finally에서 지운다.
  const results = await mkdtemp(join(tmpdir(), "fos-assistant-e2e-results-"));
  await writeFile(join(results, "backend.log"), log, { mode: 0o600 });
  console.error(`합성 Control Plane 로그: ${results}`);
  console.error("--- Control Plane 로그 ---");
  console.error(backendFailureExcerpt(log));
}

/** `since` 부터 지난 시간을 소수 한 자리 초로 돌려준다. */
export function elapsedSeconds(since: number): string {
  return ((performance.now() - since) / 1000).toFixed(1);
}
