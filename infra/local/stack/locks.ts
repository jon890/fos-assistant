// 여러 프로세스와 슬롯이 같은 일을 겹쳐 하지 않게 폴더로 잠근다.
import { spawnSync } from "node:child_process";
import {
  existsSync,
  mkdirSync,
  readFileSync,
  readdirSync,
  rmSync,
  statSync,
  writeFileSync,
} from "node:fs";
import { dirname, join } from "node:path";

import { BUILD_LOCK } from "../shared/config.ts";
import { log } from "./process.ts";

/** 잠금을 잡은 프로세스가 아직 살아 있으면 참이다. */
function alive(pid: number): boolean {
  try {
    process.kill(pid, 0);
    return true;
  } catch {
    return false;
  }
}

/**
 * 그 pid 의 프로세스가 `since` 보다 1분 넘게 늦게 시작했으면 참이다. 잠금을 잡은 프로세스가 죽고 그 번호를 다른 프로세스가
 * 받은 것이다. 시작 시각을 읽지 못하면 거짓이라 잠금을 그대로 둔다. 1분은 시계 보정으로 산 소유자를 죽었다고 보지 않게 둔 여유다.
 */
function startedAfter(pid: number, since: number): boolean {
  const { stdout } = spawnSync("ps", ["-o", "lstart=", "-p", String(pid)], {
    encoding: "utf-8",
    env: { ...process.env, LC_ALL: "C" },
  });
  return Date.parse(stdout ?? "") > since + 60_000;
}

/** 잠금 소유자 pid 다. 파일이 없거나 아직 비었거나 읽는 사이 지워졌으면 undefined 다. */
function lockOwner(owner: string): number | undefined {
  try {
    const pid = Number(readFileSync(owner, "utf-8").trim());
    return pid > 0 ? pid : undefined;
  } catch (error) {
    if ((error as NodeJS.ErrnoException).code === "ENOENT") return undefined;
    throw error;
  }
}

/**
 * 잠금이 버려졌는지다. 소유자가 죽었거나(그 pid 를 다른 프로세스가 받은 때도 같다), 폴더만 있고 소유자 파일이 30초 넘게 없으면(쓰기 전에 죽었다) 버려진 것이다.
 * 폴더가 없으면 버려진 것이 아니다.
 */
function lockStale(lock: string, owner: string): boolean {
  const since = statSync(lock, { throwIfNoEntry: false })?.mtimeMs;
  if (since === undefined) return false;
  const pid = lockOwner(owner);
  if (pid === undefined) return Date.now() - since > 30_000;
  return !alive(pid) || startedAfter(pid, since);
}

/**
 * 버려진 잠금을 지운다. 기다리는 프로세스 여럿이 함께 지우면 한쪽이 지우고 새로 잡은 잠금을 다른 쪽이 또 지운다.
 * 그래서 회수는 `<잠금>.reclaim` 폴더를 배타적으로 만든 쪽만 하고, 그 안에서 버려졌는지를 다시 본 뒤 지운다.
 * 회수 폴더가 30초 넘게 남아 있으면 회수하던 프로세스가 죽은 것이라 지운다. 회수를 맡았으면 true 다.
 */
function reclaimLock(lock: string, owner: string): boolean {
  const guard = `${lock}.reclaim`;
  try {
    mkdirSync(guard);
  } catch (error) {
    if ((error as NodeJS.ErrnoException).code !== "EEXIST") throw error;
    const since = statSync(guard, { throwIfNoEntry: false })?.mtimeMs;
    if (since !== undefined && Date.now() - since > 30_000)
      rmSync(guard, { recursive: true, force: true });
    return false;
  }
  try {
    if (lockStale(lock, owner)) rmSync(lock, { recursive: true, force: true });
    return true;
  } finally {
    rmSync(guard, { recursive: true, force: true });
  }
}

/**
 * 슬롯끼리 이미지와 jar 빌드를 한 번에 하나만 한다. 슬롯 둘이 함께 이미지를 만들자 맥 부하가 100 까지 올라
 * 다른 슬롯의 Hermes 가 생존 확인에 답하지 못하고 내려갔다(2026-12-15). 잠금은 폴더 만들기로 잡고 잡은 pid 를 적는다.
 * 잡은 프로세스가 죽었으면 남은 잠금을 지우고 다시 잡는다.
 */
export function withBuildLock<T>(
  name: string,
  work: () => T,
  lock: string = BUILD_LOCK,
): T {
  const release = acquireLock(name, lock);
  try {
    return work();
  } finally {
    release();
  }
}

/** 잠금을 쥔 쪽이 적어 둔 설명이다. 적지 않았거나 그사이 풀렸으면 빈 글이다. */
function lockHolder(lock: string): string {
  try {
    return readFileSync(join(lock, "holder"), "utf-8").trim();
  } catch {
    return "";
  }
}

/** 잠금을 한 번 잡아 본다. 버려진 잠금은 지우고 다시 잡는다. 다른 프로세스가 쥐고 있으면 거짓이다. */
function tryLock(lock: string, holder?: () => string): boolean {
  const owner = join(lock, "pid");
  // 처음 쓰는 맥에는 잠금의 상위 폴더가 없다. 상위만 만들고 잠금 폴더는 배타적으로 만든다
  mkdirSync(dirname(lock), { recursive: true });
  for (;;) {
    try {
      mkdirSync(lock);
      writeFileSync(owner, String(process.pid));
      if (holder) writeFileSync(join(lock, "holder"), holder());
      return true;
    } catch (error) {
      if ((error as NodeJS.ErrnoException).code !== "EEXIST") throw error;
      // 소유자가 확인과 읽기 사이에 잠금을 풀 수 있다. 잠금 폴더가 사라졌으면 바로 다시 잡는다
      if (!existsSync(lock)) continue;
      // 회수 폴더를 다른 프로세스가 잡고 있으면 그쪽이 회수하도록 기다린다
      if (lockStale(lock, owner) && reclaimLock(lock, owner)) continue;
      return false;
    }
  }
}

/** 빌드 잠금을 한 번만 잡아 보고, 푸는 함수를 돌려준다. 다른 프로세스가 쥐고 있으면 기다리지 않고 undefined 다. */
export function tryBuildLock(
  lock: string = BUILD_LOCK,
): (() => void) | undefined {
  return tryLock(lock)
    ? () => rmSync(lock, { recursive: true, force: true })
    : undefined;
}

/**
 * 기다린다고 알리는 함수다. 거듭 불러도 처음 한 번과, 쥔 쪽이 바뀐 때만 알린다.
 * 자리가 여럿이면 쥔 쪽을 모두 적는다. 막 풀린 자리가 있으면 곧 다시 차므로 바뀐 것으로 알리지 않는다.
 */
function waitNotice(name: string, seats: string[]): () => void {
  let announced: string | undefined;
  return () => {
    const holders = seats.map(lockHolder);
    const held = holders.filter(Boolean).join(" | ");
    if (announced !== undefined && (holders.includes("") || held === announced))
      return;
    log(
      `${name} 차례를 기다린다. ${held ? `쥐고 있는 쪽: ${held}` : `잠금: ${seats.join(", ")}`}`,
    );
    announced = held;
  };
}

/** 잠금을 기다리는 쪽이 다시 보는 간격이다. */
export const LOCK_POLL_MS = 500;

/** 잠금을 잡고, 푸는 함수를 돌려준다. */
export function acquireLock(name: string, lock: string): () => void {
  const notice = waitNotice(name, [lock]);
  while (!tryLock(lock)) {
    notice();
    Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, LOCK_POLL_MS);
  }
  return () => rmSync(lock, { recursive: true, force: true });
}

/** 줄에서 내 번호표보다 앞에 살아 있는 프로세스가 없으면 참이다. 죽은 프로세스의 번호표는 지운다. */
function firstInLine(line: string, mine: string): boolean {
  for (const ticket of readdirSync(line).sort()) {
    if (ticket === mine) break;
    const [since, pid] = ticket.split("-").map(Number);
    if (alive(pid) && !startedAfter(pid, since)) return false;
    rmSync(join(line, ticket), { force: true });
  }
  return true;
}

/**
 * 온 순서대로 잠금을 잡고, 푸는 함수를 돌려준다. 풀자마자 다시 잡으려는 프로세스가 먼저 온 쪽을 앞지르지 못한다.
 * 줄은 `<잠금>.line` 폴더이고 번호표 하나가 `<온 시각>-<pid>` 파일이다. 오래 기다리는 동안 Ctrl+C 와 연결 정리가 되게 비동기로 쉰다.
 * `holder` 는 잡은 뒤 불러 적는 한 줄이고, 기다리는 쪽이 누가 쥐고 있는지로 보인다.
 * `count` 가 2 이상이면 그 수만큼 함께 잡을 수 있다. 자리마다 `<잠금>.<번호>` 폴더 하나이고 줄은 모든 자리가 함께 쓴다.
 */
export async function acquireLockInTurn(
  name: string,
  lock: string,
  holder: () => string,
  count = 1,
): Promise<() => void> {
  const seats =
    count === 1
      ? [lock]
      : Array.from({ length: count }, (_, index) => `${lock}.${index + 1}`);
  const line = `${lock}.line`;
  mkdirSync(line, { recursive: true });
  const ticket = `${Date.now()}-${process.pid}`;
  writeFileSync(join(line, ticket), "");
  const notice = waitNotice(name, seats);
  try {
    for (;;) {
      const seat = firstInLine(line, ticket)
        ? seats.find((candidate) => tryLock(candidate, holder))
        : undefined;
      if (seat !== undefined)
        return () => rmSync(seat, { recursive: true, force: true });
      notice();
      await new Promise((done) => setTimeout(done, LOCK_POLL_MS));
    }
  } finally {
    rmSync(join(line, ticket), { force: true });
  }
}
