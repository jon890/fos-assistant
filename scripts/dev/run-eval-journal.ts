import { createHash, randomUUID } from "node:crypto";
import {
  closeSync,
  constants,
  fstatSync,
  fsyncSync,
  lstatSync,
  mkdirSync,
  openSync,
  readFileSync,
  readdirSync,
  writeFileSync,
} from "node:fs";
import { homedir } from "node:os";
import { dirname, isAbsolute, join, resolve } from "node:path";

export const UUID =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const SHA = /^[0-9a-f]{64}$/;

export type ReceiptKey = { requestId: string; intentHash: string };
export type StartObservation = { status: 200 | 202; publicId: string };

export function fingerprint(value: unknown): string {
  return createHash("sha256").update(JSON.stringify(value)).digest("hex");
}

function missing(error: unknown): boolean {
  return (error as NodeJS.ErrnoException).code === "ENOENT";
}

function ownerId(): number {
  if (
    !process.getuid ||
    !process.geteuid ||
    process.getuid() !== process.geteuid()
  )
    throw new Error("평가 접수 기록의 소유자를 확인할 수 없다.");
  return process.getuid();
}

function unsafe(): never {
  throw new Error(
    "평가 접수 기록의 접근 권한을 확인할 수 없다. 시작하지 않는다.",
  );
}

function privateFile(path: string): void {
  const stat = lstatSync(path);
  if (!stat.isFile() || (stat.mode & 0o077) !== 0 || stat.uid !== ownerId())
    unsafe();
}

function trustedDirectory(path: string, privateDirectory: boolean): void {
  const stat = lstatSync(path);
  const uid = ownerId();
  if (!stat.isDirectory() || (stat.uid !== uid && stat.uid !== 0)) unsafe();
  if (privateDirectory) {
    if (stat.uid !== uid || (stat.mode & 0o077) !== 0) unsafe();
  } else if ((stat.mode & 0o022) !== 0) {
    // 운영체제가 소유한 sticky 폴더에서는 다른 사용자가 남의 하위 폴더를 옮기거나 지울 수 없다.
    if (stat.uid !== 0 || (stat.mode & 0o1000) === 0) unsafe();
  }
}

function directoryChain(path: string): string[] {
  const chain: string[] = [];
  for (let current = path; ; current = dirname(current)) {
    chain.unshift(current);
    if (current === dirname(current)) return chain;
  }
}

function syncDirectory(path: string): void {
  const expected = lstatSync(path);
  if (!expected.isDirectory()) unsafe();
  const fd = openSync(
    path,
    constants.O_RDONLY | constants.O_DIRECTORY | constants.O_NOFOLLOW,
  );
  try {
    const opened = fstatSync(fd);
    if (opened.dev !== expected.dev || opened.ino !== expected.ino) unsafe();
    fsyncSync(fd);
  } finally {
    closeSync(fd);
  }
}

/** 부모를 하나씩 확인한다. 다른 사용자가 옮길 수 있거나 심볼릭 링크인 경로는 쓰지 않는다. */
function prepareDirectories(path: string, create: boolean): boolean {
  const chain = directoryChain(path);
  for (const [index, directory] of chain.entries()) {
    // 끝 두 곳은 이 도구의 전용 보관함이다. 그 위도 안전한 조상이어야 한다.
    const privateDirectory = index >= chain.length - 2;
    try {
      trustedDirectory(directory, privateDirectory);
    } catch (error) {
      if (!missing(error)) throw error;
      if (!create) return false;
      try {
        mkdirSync(directory, { mode: 0o700 });
      } catch (mkdirError) {
        if ((mkdirError as NodeJS.ErrnoException).code !== "EEXIST")
          throw mkdirError;
      }
      trustedDirectory(directory, privateDirectory);
    }
  }
  // 다른 프로세스가 바로 앞에서 만들었을 수도 있어 기존 경로의 부모도 매번 디스크에 남긴다.
  if (create) for (const directory of chain.reverse()) syncDirectory(directory);
  return true;
}

/** 이 설치 주소와 인증된 관리자에 속한 번호만 보관한다. 비밀값과 주소 원문은 적지 않는다. */
export class EvalJournal {
  readonly #directory: string;

  constructor(baseUrl: string, adminId: number, stateRoot?: string) {
    const state = stateRoot ?? process.env.XDG_STATE_HOME;
    if (stateRoot !== undefined && !isAbsolute(stateRoot)) unsafe();
    const root =
      state && isAbsolute(state) ? state : join(homedir(), ".local", "state");
    this.#directory = resolve(
      root,
      "fos-eval",
      fingerprint([baseUrl, adminId]),
    );
  }

  #path(previous: ReceiptKey | null): string {
    return join(this.#directory, `${previous?.requestId ?? "first"}.json`);
  }

  #read(previous: ReceiptKey | null): ReceiptKey | null {
    const path = this.#path(previous);
    try {
      privateFile(path);
    } catch (error) {
      if (missing(error)) return null;
      throw error;
    }
    // 읽기나 형식 오류를 접수 기록 없음으로 바꾸지 않는다.
    const value = JSON.parse(
      readFileSync(path, "utf8"),
    ) as Partial<ReceiptKey> | null;
    if (
      !value ||
      typeof value.requestId !== "string" ||
      !UUID.test(value.requestId) ||
      typeof value.intentHash !== "string" ||
      !SHA.test(value.intentHash)
    )
      throw new Error("평가 접수 기록을 읽지 못했다. 시작하지 않는다.");
    return { requestId: value.requestId, intentHash: value.intentHash };
  }

  latest(): ReceiptKey | null {
    if (!prepareDirectories(this.#directory, false)) return null;
    let current: ReceiptKey | null = null;
    const remaining = new Set(readdirSync(this.#directory));
    const seen = new Set<string>();
    for (;;) {
      const next = this.#read(current);
      if (next === null) {
        if (remaining.size !== 0)
          throw new Error("평가 접수 기록의 일부가 없다. 시작하지 않는다.");
        return current;
      }
      remaining.delete(`${current?.requestId ?? "first"}.json`);
      remaining.delete(`${next.requestId}.response`);
      if (seen.has(next.requestId))
        throw new Error("평가 접수 기록이 올바르지 않다. 시작하지 않는다.");
      seen.add(next.requestId);
      current = next;
    }
  }

  observation(key: ReceiptKey): StartObservation | null {
    if (!prepareDirectories(this.#directory, false)) unsafe();
    const path = join(this.#directory, `${key.requestId}.response`);
    try {
      privateFile(path);
    } catch (error) {
      if (missing(error)) return null;
      throw error;
    }
    const value = JSON.parse(
      readFileSync(path, "utf8"),
    ) as Partial<StartObservation> | null;
    if (
      !value ||
      (value.status !== 200 && value.status !== 202) ||
      typeof value.publicId !== "string" ||
      !UUID.test(value.publicId)
    )
      throw new Error("평가 시작 응답 기록이 올바르지 않다.");
    return { status: value.status, publicId: value.publicId };
  }

  rememberObservation(key: ReceiptKey, value: StartObservation): void {
    if (!prepareDirectories(this.#directory, false)) unsafe();
    this.#write(join(this.#directory, `${key.requestId}.response`), value);
  }

  #write(path: string, value: ReceiptKey | StartObservation): void {
    const fd = openSync(path, "wx", 0o600);
    try {
      writeFileSync(fd, JSON.stringify(value));
      fsyncSync(fd);
    } finally {
      closeSync(fd);
    }
    syncDirectory(this.#directory);
  }

  /** 앞 번호 뒤의 파일은 한 실행만 만들 수 있다. 중간 실패나 경합에서 새 요청을 보내지 않는다. */
  claim(previous: ReceiptKey | null, intentHash: string): ReceiptKey {
    prepareDirectories(this.#directory, true);
    const next = { requestId: randomUUID(), intentHash };
    this.#write(this.#path(previous), next);
    return next;
  }
}
