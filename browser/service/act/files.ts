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
import type { Operation } from "../server/protocol.ts";
import { ScreenFailure } from "../server/sites.ts";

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
/** Control Plane 이 보내는 대화 번호다. */
const CONVERSATION = /^[1-9][0-9]{0,18}$/;

/** 한 대화가 이어서 조작한 동안이다. 대화를 모르는 조작이면 conversation 이 null 이다. */
interface Turn {
  conversation: string | null;
  from: number;
  to: number;
  /** 아직 끝나지 않은 조작의 수다. 있으면 to 와 상관없이 지금도 조작하는 중이다. */
  running: number;
}

const endOf = (turn: Turn) => (turn.running > 0 ? Infinity : turn.to);

/** 받은 파일을 찾고, 조각으로 넘기고, 지운다. */
export class ReceivedFiles {
  private readonly directory: string;
  private readonly clock: () => number;
  /** 이때보다 먼저 받기 시작한 파일은 주인을 모른다. Chromium 을 둔 채 서비스만 다시 떴으면 뜨기 전의 조작을 모르기 때문이다. */
  private readonly knownFrom: number;
  private actedAt = 0;
  /** 시작한 순서다. 필요 없어진 것은 sweep 이 지운다. */
  private turns: Turn[] = [];

  /** @param restarted Chromium 을 둔 채 서비스만 다시 떴는가. 처음 켤 때는 폴더가 비고 Chromium 도 새로 떠 앞선 조작이 없다 */
  constructor(
    directory = filesDirectory(),
    clock: () => number = Date.now,
    restarted = false,
  ) {
    this.directory = directory;
    this.clock = clock;
    this.knownFrom = restarted ? clock() + FRESH_MS : 0;
  }

  /**
   * 비서가 화면을 조작하기 시작했다. 그 전에 받기 시작한 파일은 이번 조작이 받은 것이 아니다.
   *
   * @param conversation 조작을 시킨 대화의 번호. Control Plane 이 서명한 요청에서만 받는다
   * @returns 조작이 끝날 때 부른다. 오래 걸린 조작의 끝에서 시작한 내려받기를 그 뒤에 조작한 대화의 것으로 보지 않게 한다
   */
  acted(conversation: unknown): () => void {
    const now = this.clock();
    this.actedAt = now;
    const known =
      typeof conversation === "string" && CONVERSATION.test(conversation)
        ? conversation
        : null;
    return this.turned(known, now);
  }

  /**
   * 사람이나 로그인이 화면을 움직였다. 어느 대화의 일인지 이 요청으로는 알 수 없다.
   * 남아 있을 수 있는 파일의 시간 안에 한 대화만 조작했으면 그 대화의 일로 보고, 여러 대화가 조작했으면 모르는 일로 적는다.
   */
  touched(): void {
    const now = this.clock();
    const recent = new Set(
      this.turns
        .filter((turn) => turn.to >= now - KEEP_MS)
        .map((turn) => turn.conversation),
    );
    this.turned(recent.size === 1 ? [...recent][0] : null, now)();
  }

  private turned(conversation: string | null, now: number): () => void {
    let turn = this.turns.at(-1);
    // 그사이 다른 대화가 더 늦게까지 조작했으면 앞 기록을 늘리지 않는다. 늘리면 그 틈에 받은 파일의 주인이 나중에 바뀐다
    const last = turn;
    if (
      last?.conversation !== conversation ||
      this.turns.some((other) => endOf(other) > endOf(last))
    ) {
      turn = { conversation, from: now, to: now, running: 0 };
      this.turns.push(turn);
    }
    const held = turn;
    held.to = now;
    held.running++;
    return () => {
      held.running--;
      held.to = this.clock();
    };
  }

  /**
   * 그때 받기 시작한 파일이 어느 대화의 것인가. 그 직전까지 조작한 대화다.
   * 누른 뒤 늦게 시작하는 내려받기가 있어, FRESH_MS 안에 여러 대화가 조작했거나 조작하는 중이었으면 가릴 수 없어 null 이다.
   * 서비스만 다시 뜬 지 FRESH_MS 가 지나지 않았을 때도 뜨기 전에 누가 조작했는지 몰라 null 이다.
   */
  private ownerAt(started: number): string | null {
    if (started < this.knownFrom) return null;
    let last: Turn | undefined;
    const near = new Set<string | null>();
    // 먼저 시작한 조작이 나중에 끝날 수 있어 시작한 순서가 아니라 끝난 때로 고른다
    for (const turn of this.turns) {
      if (turn.from > started) break;
      if (endOf(turn) >= started - FRESH_MS) near.add(turn.conversation);
      if (!last || endOf(turn) >= endOf(last)) last = turn;
    }
    return near.size > 1 ? null : (last?.conversation ?? null);
  }

  private entries(): string[] {
    try {
      return readdirSync(this.directory);
    } catch (error) {
      if ((error as NodeJS.ErrnoException).code === "ENOENT") return [];
      throw error;
    }
  }

  /** 새것부터 준다. started 는 아직 쓰는 중인 파일마다 받기 시작한 때다. */
  private list(): { files: Found[]; started: number[] } {
    const files: Found[] = [];
    const started: number[] = [];
    for (const entry of this.entries()) {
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

  /** 그 대화가 받은 것만 고른다. others 는 다른 대화가 받았거나, 누구의 것인지 모르는(받는 중 포함) 파일의 수다. */
  private listFor(conversation: string) {
    const { files, started } = this.list();
    const own = files.filter(
      (file) => this.ownerAt(file.started) === conversation,
    );
    // 누구의 것인지 모르는 받는 중 파일도 센다. 빼면 주인을 확인할 수 없다는 까닭 대신 받은 파일이 없다는 틀린 까닭을 알린다
    const unknown = started.filter((time) => this.ownerAt(time) === null);
    return {
      files: own,
      started: started.filter((time) => this.ownerAt(time) === conversation),
      others: files.length - own.length + unknown.length,
    };
  }

  private answer(
    conversation: string,
    file: Found | undefined,
    busy: boolean,
    count: number,
    others: number,
  ) {
    if (!file)
      return {
        conversation,
        file: null,
        downloading: busy,
        remaining: count,
        others,
      };
    return {
      conversation,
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
      others,
    };
  }

  /** 가장 새 파일이다. 쓰는 중이거나 앞서 받은 것뿐이면 새 파일을 잠시 기다린다. */
  private async latest(
    conversation: string,
    signal: AbortSignal,
    waitMs: number,
  ) {
    const until = this.clock() + waitMs;
    for (;;) {
      const { files, started, others } = this.listFor(conversation);
      const busy = started.length > 0;
      // 앞서 시작한 큰 파일이 나중에 끝나도 이번 조작 뒤에 시작한 파일을 먼저 고른다
      const mine = files.find((file) => file.started >= this.actedAt);
      const pending = started.some((time) => time >= this.actedAt);
      if (mine && !pending && !this.earlier(mine))
        return this.answer(conversation, mine, false, files.length, others);
      if (this.clock() >= until)
        // 받는 중인 것이 있으면 앞서 받은 파일을 이번 것으로 넘기지 않는다
        return this.answer(
          conversation,
          busy ? undefined : (mine ?? files[0]),
          busy,
          files.length,
          others,
        );
      await pause(POLL_MS, undefined, { signal });
    }
  }

  /** 비서가 이름을 보고 고른 파일이다. 새 파일을 기다리지 않는다. */
  private named(conversation: string, name: string) {
    const { files, started, others } = this.listFor(conversation);
    return this.answer(
      conversation,
      files.find((file) => this.nameOf(file) === name),
      started.length > 0,
      files.length,
      others,
    );
  }

  private find(conversation: string, id: unknown): Found | undefined {
    if (typeof id !== "string" || !FILE_ID.test(id))
      throw new ScreenFailure("internal");
    return this.listFor(conversation).files.find((file) => file.id === id);
  }

  async run(
    operation: Operation,
    body: Record<string, unknown>,
    signal: AbortSignal,
    waitMs = WAIT_MS,
  ): Promise<Record<string, unknown>> {
    const { conversation } = body;
    if (typeof conversation !== "string" || !CONVERSATION.test(conversation))
      throw new ScreenFailure("internal");
    if (operation === "file.latest")
      return typeof body.name === "string"
        ? this.named(conversation, body.name)
        : this.latest(conversation, signal, waitMs);
    const file = this.find(conversation, body.id);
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

  /** 넘기지 않은 오래된 파일과 멈춘 내려받기를 지우고, 남은 파일에 필요 없는 조작 기록을 지운다. */
  sweep(): void {
    try {
      const { files } = this.list();
      const extra = new Set(files.slice(KEEP_FILES).map((file) => file.entry));
      for (const entry of this.entries()) {
        const file = join(this.directory, entry);
        const stat = lstatSync(file, { throwIfNoEntry: false });
        if (!stat) continue;
        if (extra.has(entry) || this.clock() - stat.ctimeMs >= KEEP_MS)
          rmSync(file, { recursive: true, force: true });
      }
      this.forget();
    } catch (error) {
      const code = (error as NodeJS.ErrnoException).code;
      console.error(`file sweep failed: ${code ?? (error as Error).name}`);
    }
  }

  /**
   * 지워도 남은 파일과 앞으로 받을 파일의 주인이 달라지지 않는 기록만 지운다. 받는 중인 파일도 남은 파일이다.
   * 그보다 앞서 끝난 것 가운데 가장 늦게 끝난 하나는 남긴다. 그 뒤로 조작이 없었으면 다음 파일의 주인이다.
   */
  private forget(): void {
    let oldest = this.clock() - KEEP_MS;
    for (const entry of this.entries()) {
      const stat = lstatSync(join(this.directory, entry), {
        throwIfNoEntry: false,
      });
      // 목록을 읽은 뒤 이름이 바뀌었을 수 있다. 그 파일에 필요한 기록을 모르므로 다음 정리에 맡긴다
      if (!stat) return;
      oldest = Math.min(oldest, stat.birthtimeMs);
    }
    let last: Turn | undefined;
    const old = (turn: Turn) => endOf(turn) < oldest - FRESH_MS;
    for (const turn of this.turns)
      if (old(turn) && (!last || turn.to >= last.to)) last = turn;
    this.turns = this.turns.filter((turn) => turn === last || !old(turn));
  }
}
