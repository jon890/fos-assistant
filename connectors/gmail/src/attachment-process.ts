import { readFileSync } from "node:fs";
import { join } from "node:path";
import {
  ATTACHMENT_EXTRACT_MAX_RSS_BYTES,
  ATTACHMENT_EXTRACT_TIMEOUT_MS,
} from "./constants.ts";
import { logDiagnostic } from "./errors.ts";
import type {
  AttachmentFormat,
  UnreadableReason,
} from "./attachment-format.ts";

export interface ExtractRequest {
  bytes: Uint8Array;
  format: AttachmentFormat;
  charset: string;
  startPage: number;
  startChar: number;
}

export type ExtractResult =
  | { reason: UnreadableReason | "out_of_range" }
  | {
      text: string;
      /** 이어 읽을 자리다. 끝까지 읽었으면 null 이다. */
      next: { startPage: number; startChar: number } | null;
      /** PDF 에만 있다. */
      pages?: { total: number; first: number; last: number; blank: number[] };
      /** 글꼴이나 바이트를 글자로 바꾸지 못해 빠지거나 깨진 글이 있을 수 있다. */
      incomplete?: boolean;
    };

const EXTRACT_ARGUMENT = "--extract-attachment";
const RSS_CHECK_MS = 50;
const CPU_LIMIT_FACTOR = 4;

export const isExtractProcess = (argv: string[]) =>
  argv.includes(EXTRACT_ARGUMENT);

/** 묶은 실행 파일에서는 이 파일이 곧 entry 이고, 소스로 돌 때는 옆의 server.ts 가 entry 다. */
const entry = import.meta.path.endsWith(".js")
  ? import.meta.path
  : join(import.meta.dir, "server.ts");

/** Linux 의 실제 메모리 사용량이다. `/proc` 이 없는 개발 기기에서는 시간 상한만 지킨다. */
function residentBytes(pid: number) {
  try {
    const status = readFileSync(`/proc/${pid}/status`, "utf8");
    return Number(/^VmRSS:\s+(\d+) kB$/m.exec(status)?.[1] ?? 0) * 1024;
  } catch {
    return 0;
  }
}

/**
 * 명령이 CPU 를 `seconds` 넘게 쓰면 커널이 끝내게 한다. 부모가 먼저 죽으면 시간 상한을 지킬 사람이 없고,
 * 자식이 파일을 푸는 동안에는 `disconnect` 도 받지 못하기 때문이다. `exec` 라서 PID 와 IPC 는 그대로다.
 */
export const limitCpu = (seconds: number, command: string[]) => [
  "/bin/sh",
  "-c",
  `ulimit -t ${Math.ceil(seconds)} && exec "$@"`,
  "sh",
  ...command,
];

export interface ExtractLimits {
  timeoutMs: number;
  maxRssBytes: number;
}

async function extract(
  request: ExtractRequest,
  limits: ExtractLimits,
): Promise<ExtractResult> {
  const answer = Promise.withResolvers<ExtractResult>();
  let stopped: string | undefined;
  // 환경을 비워 자격 증명을 넘기지 않는다. 내용은 IPC 로만 오가고 디스크에 쓰지 않는다.
  const child = Bun.spawn(
    // CPU 시간은 스레드마다 더해져 실제 시간보다 빨리 는다. 부모의 시간 상한이 먼저 닿게 넉넉히 둔다.
    limitCpu((limits.timeoutMs / 1000) * CPU_LIMIT_FACTOR, [
      process.execPath,
      "--no-env-file",
      entry,
      EXTRACT_ARGUMENT,
    ]),
    {
      env: {},
      stdin: "ignore",
      stdout: "ignore",
      stderr: "ignore",
      serialization: "advanced",
      ipc: (message) => answer.resolve(message as ExtractResult),
    },
  );
  const stop = (reason: string) => {
    stopped = reason;
    child.kill("SIGKILL");
  };
  const deadline = setTimeout(() => stop("timeout"), limits.timeoutMs);
  const memory = setInterval(() => {
    if (residentBytes(child.pid) > limits.maxRssBytes) stop("memory");
  }, RSS_CHECK_MS);
  try {
    child.send(request);
    const result = await Promise.race([
      answer.promise,
      child.exited.then(() => undefined),
    ]);
    if (result) return result;
  } finally {
    clearTimeout(deadline);
    clearInterval(memory);
    child.kill("SIGKILL");
  }
  logDiagnostic("read_attachment", {
    stage: "extract",
    reason: stopped ?? "crashed",
  });
  return { reason: "too_complex" };
}

let queue: Promise<unknown> = Promise.resolve();

/**
 * 첨부의 글을 따로 띄운 프로세스에서 뽑는다. 압축을 풀면 커지는 파일이나 끝나지 않는 파일이 서버를 멈추지 못하게 한다.
 * 한 번에 하나씩 풀어 메모리 상한이 겹치지 않게 한다.
 */
export function extractAttachment(
  request: ExtractRequest,
  limits: ExtractLimits = {
    timeoutMs: ATTACHMENT_EXTRACT_TIMEOUT_MS,
    maxRssBytes: ATTACHMENT_EXTRACT_MAX_RSS_BYTES,
  },
): Promise<ExtractResult> {
  const work = queue.then(() => extract(request, limits));
  queue = work.catch(() => undefined);
  return work;
}

/** 자식 프로세스의 몸통이다. 요청 하나에 답하면 부모가 끝낸다. 쉬는 동안 부모가 사라지면 스스로 끝난다. */
export function runExtractProcess() {
  process.once("disconnect", () => process.exit(0));
  process.once("message", async (message) => {
    const { extractText } = await import("./attachment-extract.ts");
    process.send!(await extractText(message as ExtractRequest));
  });
}
