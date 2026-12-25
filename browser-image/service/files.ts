// 사이트에서 내려받은 파일과 페이지가 인쇄해 만든 PDF 를 임시 폴더 하나에서 찾아 Control Plane 에 넘긴다.
//
// 두 길 모두 Chromium 이 같은 폴더에 쓴다. 인쇄는 --kiosk-printing 이 미리보기 창 없이 "PDF 로 저장" 으로 끝낸다.
// 사이트 이름으로 나누지 않고 페이지의 객체도 읽지 않는다. 결정과 근거는 docs/features/browser/browser-files/design.md 가 갖는다.
// 파일 이름에는 개인 정보가 들어 있을 수 있어 로그에 남기지 않는다.

import { createHash } from "node:crypto";
import {
  closeSync,
  constants,
  lstatSync,
  mkdirSync,
  openSync,
  readFileSync,
  readSync,
  readdirSync,
  renameSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { setTimeout as pause } from "node:timers/promises";
import type { Operation } from "./protocol.ts";
import { ScreenFailure } from "./sites.ts";

/** 페이지가 부른 인쇄를 미리보기 창 없이 바로 저장하게 하는 Chromium 실행 인자다. 없으면 창이 떠서 그 탭이 멈춘다. */
export const PRINT_FLAG = "--kiosk-printing";
/** 한 번에 넘기는 조각의 크기다. Control Plane 이 받는 응답의 상한(4MiB) 안에서 base64 로 늘어난 크기까지 들어간다. */
export const PART_BYTES = 2 * 1024 * 1024;
/** 넘기지 않은 파일을 지우는 시간이다. 앞선 일의 파일이 나중 일에 섞이지 않게 짧게 둔다. */
export const KEEP_MS = 10 * 60_000;
/** 넘기지 않은 파일을 두는 수다. 넘으면 오래된 것부터 지운다. */
export const KEEP_FILES = 20;
/** 지울 파일을 찾는 간격이다. */
export const SWEEP_MS = 60_000;
/** 누른 뒤 파일이 생기기를 기다리는 상한이다. */
export const WAIT_MS = 8_000;
/** 이보다 전에 받은 파일은 이번 것으로 보지 않는다. */
export const FRESH_MS = 30_000;
/** 이 시간 동안 바뀌지 않은 파일만 다 쓴 것으로 본다. */
export const QUIET_MS = 700;
const POLL_MS = 200;
/** 받는 중인 파일이 이만큼 자라지 않으면 멈춘 것으로 보고 기다리지 않는다. */
const STALLED_MS = 60_000;
/** Chromium 이 받는 중인 내려받기에 붙이는 이름이다. */
const PARTIAL = ".crdownload";

export function filesDirectory(base = tmpdir()): string {
  return join(base, "fos-browser-files");
}

/**
 * Chromium 을 띄우기 전에 부른다. 앞 실행이 남긴 파일을 지우고, 내려받기와 인쇄가 이 폴더로 가게 프로필에 적는다.
 * 새 프로필이면 설정 파일을 만든다. 프로필의 설정 파일이 링크이거나 읽을 수 없으면 건드리지 않는다.
 */
export function prepareFiles(
  profile: string,
  directory = filesDirectory(),
): void {
  rmSync(directory, { recursive: true, force: true });
  mkdirSync(directory, { recursive: true, mode: 0o700 });
  const folder = join(profile, "Default");
  const file = join(folder, "Preferences");
  try {
    let prefs: Record<string, unknown> = {};
    const found = lstatSync(file, { throwIfNoEntry: false });
    if (found) {
      if (!found.isFile()) return;
      const read: unknown = JSON.parse(readFileSync(file, "utf-8"));
      if (typeof read !== "object" || read === null) return;
      prefs = read as Record<string, unknown>;
    }
    prefs.download = {
      ...(prefs.download as object | undefined),
      default_directory: directory,
      prompt_for_download: false,
    };
    // 인쇄가 만든 PDF 는 내려받기 폴더가 아니라 이 설정을 따른다(2026-12-26 실측)
    prefs.savefile = {
      ...(prefs.savefile as object | undefined),
      default_directory: directory,
    };
    mkdirSync(folder, { recursive: true, mode: 0o700 });
    writeFileSync(`${file}.fos-tmp`, JSON.stringify(prefs), { mode: 0o600 });
    renameSync(`${file}.fos-tmp`, file);
  } catch (error) {
    console.error(
      `file preference skipped: ${(error as NodeJS.ErrnoException).code ?? (error as Error).name}`,
    );
  }
}

interface Found {
  id: string;
  /** 폴더 안의 실제 이름이다. */
  entry: string;
  size: number;
  /** 받기 시작한 때다. 받는 중의 임시 이름이 바뀌어도 그대로다. */
  started: number;
  /** 다 받은 때다. */
  changed: number;
}

const FILE_ID = /^[0-9a-f]{32}$/;

/** 받은 파일을 찾고, 조각으로 넘기고, 지운다. */
export class ReceivedFiles {
  private readonly directory: string;
  private readonly clock: () => number;
  private actedAt = 0;

  constructor(directory = filesDirectory(), clock: () => number = Date.now) {
    this.directory = directory;
    this.clock = clock;
  }

  /** 비서가 화면을 조작하기 시작했다. 그 전에 받기 시작한 파일은 이번 조작이 받은 것이 아니다. */
  acted(): void {
    this.actedAt = this.clock();
  }

  /** 새것부터 준다. started 는 아직 쓰는 중인 파일마다 받기 시작한 때다. */
  private list(): { files: Found[]; started: number[] } {
    const files: Found[] = [];
    const started: number[] = [];
    let names: string[] = [];
    try {
      names = readdirSync(this.directory);
    } catch (error) {
      if ((error as NodeJS.ErrnoException).code !== "ENOENT") throw error;
    }
    for (const entry of names) {
      const stat = lstatSync(join(this.directory, entry), {
        throwIfNoEntry: false,
      });
      if (!stat?.isFile()) continue;
      // 점으로 시작하는 이름과 빈 파일은 Chromium 이 받기 시작할 때 잡아 두는 자리다
      if (entry.endsWith(PARTIAL)) {
        if (this.clock() - stat.ctimeMs < STALLED_MS)
          started.push(stat.birthtimeMs);
        continue;
      }
      if (entry.startsWith(".") || stat.size === 0) continue;
      if (this.clock() - stat.ctimeMs < QUIET_MS) {
        started.push(stat.birthtimeMs);
        continue;
      }
      files.push({
        id: createHash("sha256")
          .update(`${stat.ino}:${stat.size}:${stat.ctimeMs}`)
          .digest("hex")
          .slice(0, 32),
        entry,
        size: stat.size,
        started: stat.birthtimeMs,
        changed: stat.ctimeMs,
      });
    }
    files.sort((a, b) => b.changed - a.changed);
    return { files, started };
  }

  private bytes(file: Found, offset: number, length: number): Buffer {
    const fd = openSync(
      join(this.directory, file.entry),
      constants.O_RDONLY | constants.O_NOFOLLOW,
    );
    try {
      const buffer = Buffer.alloc(length);
      return buffer.subarray(0, readSync(fd, buffer, 0, length, offset));
    } finally {
      closeSync(fd);
    }
  }

  /** 사이트가 확장자 없이 준 PDF 는 이름에 확장자를 붙인다. 보관은 확장자로 형식을 정한다. */
  private nameOf(file: Found): string {
    return !/\.pdf$/i.test(file.entry) &&
      this.bytes(file, 0, 5).toString("latin1") === "%PDF-"
      ? `${file.entry}.pdf`
      : file.entry;
  }

  /**
   * 마지막 조작보다 먼저 받기 시작했거나 다 받은 지 오래된 파일인가. 다른 부탁으로 받은 문서일 수 있다.
   * 큰 파일은 조작 전에 시작해 조작 뒤에 끝날 수 있어, 조작과는 받기 시작한 때를 비교한다.
   */
  private earlier(file: Found): boolean {
    return (
      file.started < this.actedAt || this.clock() - file.changed > FRESH_MS
    );
  }

  private answer(file: Found | undefined, busy: boolean, count: number) {
    if (!file) return { file: null, downloading: busy, remaining: count };
    return {
      file: {
        id: file.id,
        name: this.nameOf(file),
        size: file.size,
        secondsAgo: Math.max(
          0,
          Math.round((this.clock() - file.changed) / 1000),
        ),
        earlier: this.earlier(file),
      },
      downloading: false,
      remaining: count - 1,
    };
  }

  /** 가장 새 파일이다. 쓰는 중이거나 앞서 받은 것뿐이면 새 파일을 잠시 기다린다. */
  private async latest(signal: AbortSignal, waitMs: number) {
    const until = this.clock() + waitMs;
    for (;;) {
      const { files, started } = this.list();
      const busy = started.length > 0;
      // 앞서 시작한 큰 파일이 나중에 끝나도 이번 조작 뒤에 시작한 파일을 먼저 고른다
      const mine = files.find((file) => file.started >= this.actedAt);
      const pending = started.some((time) => time >= this.actedAt);
      if (mine && !pending && !this.earlier(mine))
        return this.answer(mine, false, files.length);
      if (this.clock() >= until)
        // 받는 중인 것이 있으면 앞서 받은 파일을 이번 것으로 넘기지 않는다
        return this.answer(
          busy ? undefined : (mine ?? files[0]),
          busy,
          files.length,
        );
      await pause(POLL_MS, undefined, { signal });
    }
  }

  /** 비서가 이름을 보고 고른 파일이다. 새 파일을 기다리지 않는다. */
  private named(name: string) {
    const { files, started } = this.list();
    return this.answer(
      files.find((file) => this.nameOf(file) === name),
      started.length > 0,
      files.length,
    );
  }

  private find(id: unknown): Found | undefined {
    if (typeof id !== "string" || !FILE_ID.test(id))
      throw new ScreenFailure("internal");
    return this.list().files.find((file) => file.id === id);
  }

  async run(
    operation: Operation,
    body: Record<string, unknown>,
    signal: AbortSignal,
    waitMs = WAIT_MS,
  ): Promise<Record<string, unknown>> {
    if (operation === "file.latest")
      return typeof body.name === "string"
        ? this.named(body.name)
        : this.latest(signal, waitMs);
    const file = this.find(body.id);
    if (operation === "file.remove") {
      if (file) rmSync(join(this.directory, file.entry), { force: true });
      return { removed: file !== undefined };
    }
    const { offset } = body;
    if (!file) throw new ScreenFailure("page_changed");
    if (!Number.isSafeInteger(offset) || (offset as number) < 0)
      throw new ScreenFailure("internal");
    const part = this.bytes(file, offset as number, PART_BYTES);
    return { size: file.size, dataBase64: part.toString("base64") };
  }

  /** 넘기지 않은 오래된 파일과 멈춘 내려받기를 지운다. */
  sweep(): void {
    try {
      const { files } = this.list();
      const extra = new Set(files.slice(KEEP_FILES).map((file) => file.entry));
      for (const entry of readdirSync(this.directory)) {
        const file = join(this.directory, entry);
        const stat = lstatSync(file, { throwIfNoEntry: false });
        if (!stat) continue;
        if (extra.has(entry) || this.clock() - stat.ctimeMs >= KEEP_MS)
          rmSync(file, { recursive: true, force: true });
      }
    } catch (error) {
      const code = (error as NodeJS.ErrnoException).code;
      if (code !== "ENOENT")
        console.error(`file sweep failed: ${code ?? (error as Error).name}`);
    }
  }
}
