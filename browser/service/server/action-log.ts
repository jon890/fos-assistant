// 서비스가 한 동작마다 한 줄을 남기는 기록이다. 자리는 프로필 폴더 안의 .fos-service/log/ 다.
//
// 파일은 actions-<UTC 날짜>-<순번>.jsonl 이고 파일 하나가 2MiB 를 넘으면 그날의 다음 순번으로 넘어간다.
// 이름의 날짜가 7일보다 오래된 파일은 서비스가 뜰 때와 날짜가 바뀔 때 지운다. 프로필 하나에 16MiB 를 넘으면 가장 오래된 파일부터 지운다.
// 정한 칸 밖의 값은 받지 않는다. 주소의 경로와 쿼리, 화면 글, 넣은 글은 이 함수에 넘기지 않는다.
// 폴더가 링크이면 쓰지 않는다. 쓰기에 실패해도 동작은 그대로 답하고 실패의 종류만 오류 출력에 남긴다.
// 결정과 근거는 docs/features/browser/browser-service/design.md 의 "동작 기록" 이 갖는다.

import {
  closeSync,
  constants,
  fstatSync,
  lstatSync,
  mkdirSync,
  openSync,
  readdirSync,
  statSync,
  unlinkSync,
  writeSync,
} from "node:fs";
import { join } from "node:path";

export const LOG_DIR = [".fos-service", "log"];
export const FILE_LIMIT = 2 * 1024 * 1024;
export const TOTAL_LIMIT = 16 * 1024 * 1024;
export const KEEP_DAYS = 7;
const FILE_NAME = /^actions-(\d{4}-\d{2}-\d{2})-(\d{3,})\.jsonl$/;
const DAY_MS = 24 * 60 * 60 * 1000;

/** 기록 한 줄의 칸이다. 이 밖의 칸은 받지 않는다. */
export interface ActionEntry {
  op: string;
  caller: string;
  site?: string;
  ms: number;
  result: "ok" | "failed";
  code?: string;
  steps?: number;
  kind?: string;
}

/** 칸의 순서다. 없는 칸은 뺀다. */
export const FIELDS = [
  "at",
  "op",
  "caller",
  "site",
  "ms",
  "result",
  "code",
  "steps",
  "kind",
] as const;

export interface ActionLogOptions {
  clock?: () => number;
  out?: (line: string) => void;
  fileLimit?: number;
  totalLimit?: number;
}

/** UTC 날짜 글이다. */
export function utcDate(ms: number): string {
  return new Date(ms).toISOString().slice(0, 10);
}

/** 이름이 기록 파일인 것만 날짜, 순번 순서로 돌려준다. */
export function logFiles(names: string[]): string[] {
  return names
    .filter((name) => FILE_NAME.test(name))
    .sort((a, b) => {
      const [, dateA, seqA] = FILE_NAME.exec(a)!;
      const [, dateB, seqB] = FILE_NAME.exec(b)!;
      return dateA === dateB
        ? Number(seqA) - Number(seqB)
        : dateA < dateB
          ? -1
          : 1;
    });
}

/** 지금 시각에서 보아 이름의 날짜가 보관 기간을 지난 파일이다. */
export function expired(
  name: string,
  now: number,
  keepDays = KEEP_DAYS,
): boolean {
  const match = FILE_NAME.exec(name);
  if (!match) return false;
  const day = Date.parse(`${match[1]}T00:00:00Z`);
  return (
    Number.isFinite(day) &&
    day < Date.parse(`${utcDate(now)}T00:00:00Z`) - keepDays * DAY_MS
  );
}

/** 정한 칸만 골라 한 줄로 만든다. */
export function formatEntry(at: number, entry: ActionEntry): string {
  const source: Record<string, unknown> = {
    ...entry,
    at: new Date(at).toISOString(),
  };
  const line: Record<string, unknown> = {};
  for (const field of FIELDS) {
    if (source[field] !== undefined) line[field] = source[field];
  }
  return JSON.stringify(line) + "\n";
}

function isRealDirectory(target: string): boolean {
  try {
    return lstatSync(target).isDirectory();
  } catch {
    return false;
  }
}

export class ActionLog {
  private readonly directory: string;
  private readonly parent: string;
  private readonly clock: () => number;
  private readonly out: (line: string) => void;
  private readonly fileLimit: number;
  private readonly totalLimit: number;
  private day = "";
  private current: string | null = null;
  private currentSize = 0;
  private total = 0;

  constructor(profile: string, options: ActionLogOptions = {}) {
    this.parent = join(profile, LOG_DIR[0]);
    this.directory = join(this.parent, LOG_DIR[1]);
    this.clock = options.clock ?? Date.now;
    this.out = options.out ?? ((line) => console.error(line));
    this.fileLimit = options.fileLimit ?? FILE_LIMIT;
    this.totalLimit = options.totalLimit ?? TOTAL_LIMIT;
  }

  /** 한 줄을 남긴다. 실패해도 예외를 던지지 않는다. */
  write(entry: ActionEntry): void {
    try {
      if (!this.ready()) return;
      const now = this.clock();
      const today = utcDate(now);
      if (today !== this.day) {
        this.day = today;
        this.current = null;
        this.prune();
      }
      const line = Buffer.from(formatEntry(now, entry));
      if (
        this.current === null ||
        this.currentSize + line.length > this.fileLimit
      )
        this.current = this.nextFile(today, line.length);
      const fd = openSync(
        join(this.directory, this.current),
        constants.O_WRONLY |
          constants.O_APPEND |
          constants.O_CREAT |
          constants.O_NOFOLLOW,
        0o600,
      );
      try {
        if (!fstatSync(fd).isFile())
          throw Object.assign(new Error("not a file"), { code: "ENOTFILE" });
        writeSync(fd, line);
      } finally {
        closeSync(fd);
      }
      this.currentSize += line.length;
      this.total += line.length;
      if (this.total > this.totalLimit) this.prune();
    } catch (error) {
      this.out(
        `browser service action log failed kind=${(error as NodeJS.ErrnoException).code ?? (error as Error).name}`,
      );
    }
  }

  /** 보관 기간이 지난 파일과 상한을 넘는 오래된 파일을 지운다. 이미 없는 파일은 지운 것으로 본다. */
  prune(): void {
    try {
      if (!this.ready()) return;
      const now = this.clock();
      let names = logFiles(readdirSync(this.directory));
      for (const name of names.filter((item) => expired(item, now)))
        this.remove(name);
      names = names.filter((item) => !expired(item, now));
      const sizes = new Map(names.map((name) => [name, this.size(name)]));
      let total = [...sizes.values()].reduce((sum, value) => sum + value, 0);
      for (const name of names) {
        if (total <= this.totalLimit || name === this.current) break;
        this.remove(name);
        total -= sizes.get(name) ?? 0;
      }
      this.total = total;
    } catch (error) {
      this.out(
        `browser service action log prune failed kind=${(error as NodeJS.ErrnoException).code ?? (error as Error).name}`,
      );
    }
  }

  /** 기록 폴더가 링크가 아닌 실제 폴더인지 보고 없으면 만든다. 링크이면 false 다. */
  private ready(): boolean {
    for (const target of [this.parent, this.directory]) {
      if (isRealDirectory(target)) continue;
      try {
        mkdirSync(target, { mode: 0o700 });
      } catch (error) {
        if ((error as NodeJS.ErrnoException).code !== "EEXIST") throw error;
      }
      if (!isRealDirectory(target)) {
        this.out("browser service action log skipped kind=not_directory");
        return false;
      }
    }
    return true;
  }

  /** 오늘의 마지막 순번 파일에 이 줄이 상한 안으로 들어가면 그 파일을, 아니면 다음 순번을 고른다. */
  private nextFile(today: string, lineLength: number): string {
    const todays = logFiles(readdirSync(this.directory)).filter((name) =>
      name.startsWith(`actions-${today}-`),
    );
    const last = todays.at(-1);
    let sequence = last === undefined ? 1 : Number(FILE_NAME.exec(last)![2]);
    if (this.current === last && last !== undefined) sequence += 1;
    else if (
      last !== undefined &&
      this.size(last) + lineLength > this.fileLimit
    )
      sequence += 1;
    const name = `actions-${today}-${String(sequence).padStart(3, "0")}.jsonl`;
    this.currentSize = this.size(name);
    return name;
  }

  private size(name: string): number {
    try {
      return statSync(join(this.directory, name)).size;
    } catch {
      return 0;
    }
  }

  private remove(name: string): void {
    try {
      unlinkSync(join(this.directory, name));
    } catch (error) {
      if ((error as NodeJS.ErrnoException).code !== "ENOENT") throw error;
    }
  }
}
