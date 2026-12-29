import { setTimeout as pause } from "node:timers/promises";
import { randomUUID } from "node:crypto";
import { mkdirSync, readFileSync, renameSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import type { Browser, CDPSession } from "playwright-core";
import {
  BLANK,
  type CdpHttp,
  type CdpPage,
  DeadlineExceeded,
} from "./operations.ts";
import { ApartFrames } from "../act/apart-frames.ts";
import { KeptFrames } from "../act/followed-frames.ts";
import { BlockedTab } from "./blocked-tab.ts";
import type { BrowserConnection } from "./connection.ts";
import { PaymentWatches } from "../payment/payment-watch.ts";
import {
  OpenedWindows,
  type Press,
  WindowLines,
} from "../act/opened-window.ts";
import { type Cutting, Openings } from "../act/openings.ts";

export class WindowOrder {
  order: string[] = [];
  parents = new Map<string, string>();

  ancestors(id: string): string[] {
    const parents = new Set<string>();
    let next = this.parents.get(id);
    while (next && next !== id && !parents.has(next)) {
      parents.add(next);
      next = this.parents.get(next);
    }
    return [...parents];
  }

  snapshot(
    pages: CdpPage[],
    parents: Map<string, string>,
    temporary: Set<string>,
  ) {
    for (const [id, parent] of parents) this.parents.set(id, parent);
    const ids = new Set(pages.map((page) => page.id));
    const retained = new Set(ids);
    for (const id of ids)
      for (const parent of this.ancestors(id)) retained.add(parent);
    for (const id of this.parents.keys())
      if (!retained.has(id)) this.parents.delete(id);
    this.order = this.order.filter((id) => ids.has(id) && !temporary.has(id));
    const fresh = pages
      .toReversed()
      .map((page) => page.id)
      .filter((id) => !temporary.has(id) && !this.order.includes(id));
    while (fresh.length) {
      const index = fresh.findIndex(
        (id) => !fresh.includes(this.parents.get(id) ?? ""),
      );
      this.order.push(...fresh.splice(Math.max(index, 0), 1));
    }
    const live = new Set(this.order);
    return {
      currentTabId: this.order.at(-1) ?? null,
      tabs: pages.filter((page) => live.has(page.id)),
    };
  }
}

interface Temporary {
  marker: string;
  kind: "document" | "dedicated";
  id?: string;
  /** 값을 넣은 적이 있는가. */
  filled?: boolean;
}

/** Chromium과 수명이 같은 컨테이너에만 남긴다. 주소를 열기 전에 난수 표지를 기록한다. */
export class BrowserWindows {
  readonly order = new WindowOrder();
  readonly cdp: CdpHttp;
  readonly connection: BrowserConnection;
  private ledger: string;
  private entries: Temporary[];
  private stale: Set<Temporary>;
  private pending: Promise<unknown> = Promise.resolve();
  private browser?: Browser;
  private targets?: CDPSession;
  readonly crashed = new Set<string>();
  /** 비서의 조작이 열었고 곧 닫힐 창이다. 닫힐 때까지 목록에서 숨긴다. */
  private readonly leaving = new Set<string>();
  /** 새 창 감시가 함께 쓰는 연결이다. */
  private readonly lines = new WindowLines();
  private readonly apart = new Map<string, Promise<ApartFrames>>();
  private readonly keeping = new Map<string, KeptFrames>();
  readonly blocked = new BlockedTab();
  readonly payments = new PaymentWatches();
  readonly openings: Openings;

  constructor(
    cdp: CdpHttp,
    connection: BrowserConnection,
    directory = join(tmpdir(), "fos-browser-windows"),
    cutting: Cutting = {
      current: () => undefined,
      watch: () => () => {},
      sending: () => false,
      stopped: () => {},
    },
  ) {
    this.openings = new Openings((id) => connection.page(id), cutting);
    this.cdp = cdp;
    this.connection = connection;
    mkdirSync(directory, { recursive: true, mode: 0o700 });
    this.ledger = join(directory, "windows.json");
    try {
      this.entries = JSON.parse(readFileSync(this.ledger, "utf8"));
    } catch (error) {
      if ((error as NodeJS.ErrnoException).code !== "ENOENT") throw error;
      this.entries = [];
    }
    this.stale = new Set(
      this.entries.filter((entry) => entry.kind === "document"),
    );
  }

  private save(): void {
    writeFileSync(this.ledger + ".new", JSON.stringify(this.entries), {
      mode: 0o600,
    });
    renameSync(this.ledger + ".new", this.ledger);
  }

  /** 사람이나 비서가 화면을 조작한 횟수다. 오르기만 한다. 보기만 하는 동작(LOOKS)과 저장한 값 넣기는 세지 않는다. */
  acts = 0;
  /**
   * 저장한 아이디를 넣어 낸 일과 계정, 그때의 조작 횟수다. 다음 화면이 계정을 보이지 않아도 그 계정의 비밀번호를 넣는다.
   * 그 뒤에 누가 화면을 조작해 횟수가 달라졌으면 다른 계정의 화면일 수 있어 쓰지 않는다.
   */
  entered?: { fill: string; account: string; acts: number };

  exclusive<T>(signal: AbortSignal, work: () => Promise<T>): Promise<T> {
    const result = this.pending.then(() => {
      if (signal.aborted) throw new DeadlineExceeded();
      return work();
    });
    this.pending = result.catch(() => {});
    return result;
  }

  loginId(opening: string) {
    return this.entries.find(
      (e) => e.kind === "dedicated" && e.marker === BLANK + "#" + opening,
    )?.id;
  }

  isLogin(id: string) {
    return [id, ...this.order.ancestors(id)].some((candidate) =>
      this.entries.some((e) => e.kind === "dedicated" && e.id === candidate),
    );
  }

  /** 전용 로그인 창에 값을 넣기 직전에 부른다. 전용 창이 아니면 아무것도 적지 않는다. */
  markFilled(id: string) {
    const entry = this.dedicated(id);
    if (!entry) return;
    entry.filled = true;
    this.save();
  }

  filled(id: string) {
    return this.dedicated(id)?.filled === true;
  }

  /** 새로 연 전용 창을 일반 탭으로 바꾼다. 값을 넣지 않았는지는 부르는 쪽이 확인한다. */
  release(id: string) {
    this.entries = this.entries.filter((entry) => entry !== this.dedicated(id));
    this.save();
  }

  private dedicated(id: string) {
    return this.entries.find((e) => e.kind === "dedicated" && e.id === id);
  }

  async temporary(
    kind: Temporary["kind"],
    signal: AbortSignal,
    opening = randomUUID().toString(),
  ) {
    const entry: Temporary = { kind, marker: BLANK + "#" + opening };
    this.entries.push(entry);
    this.save();
    let tab: CdpPage;
    try {
      tab = await this.cdp.create(entry.marker, signal);
    } catch (error) {
      this.stale.add(entry);
      throw error;
    }
    entry.id = tab.id;
    this.save();
    return tab;
  }

  /** 끼운 프레임의 창이 떠 있어 닫지 않고 남겼으면 false 다. */
  async closeTemporary(id: string): Promise<boolean> {
    for (const entry of this.entries)
      if (entry.id === id) this.stale.add(entry);
    const signal = AbortSignal.timeout(2000);
    if ((await this.cdp.close(id, signal)) === false) {
      // 문서를 받던 탭은 사람이 답한 뒤의 snapshot 이 닫는다. 로그인 창은 장부에 남겨 다음 login.close 가 닫게 한다
      for (const entry of this.entries)
        if (entry.id === id && entry.kind === "dedicated")
          this.stale.delete(entry);
      return false;
    }
    while ((await this.cdp.pages(signal)).some((p) => p.id === id))
      await new Promise((resolve) => setTimeout(resolve, 20));
    for (const entry of this.entries)
      if (entry.id === id) this.stale.delete(entry);
    this.entries = this.entries.filter((entry) => entry.id !== id);
    this.save();
    return true;
  }

  hiddenPages(pages: CdpPage[]) {
    return new Set(
      pages
        .filter(
          (page) =>
            this.leaving.has(page.id) ||
            this.entries.some(
              (entry) =>
                entry.kind !== "dedicated" &&
                (entry.id ? entry.id === page.id : entry.marker === page.url),
            ),
        )
        .map((page) => page.id),
    );
  }

  async snapshot(signal: AbortSignal, wait: boolean) {
    const browser = await this.connection.get(signal, wait);
    if (this.browser !== browser || !this.targets) {
      const targets = await browser.newBrowserCDPSession();
      targets.on("Target.targetCrashed", (event) =>
        this.crashed.add(event.targetId),
      );
      targets.on("Target.targetDestroyed", ({ targetId }) => {
        this.crashed.delete(targetId);
        this.keeping.get(targetId)?.release();
        this.keeping.delete(targetId);
      });
      await targets.send("Target.setDiscoverTargets", { discover: true });
      targets.on("Target.targetCreated", ({ targetInfo }) => {
        if (targetInfo.type !== "page") return;
        if (targetInfo.openerId)
          this.order.parents.set(targetInfo.targetId, targetInfo.openerId);
        if (!this.order.order.includes(targetInfo.targetId))
          this.order.order.push(targetInfo.targetId);
      });
      this.browser = browser;
      this.targets = targets;
    }
    const { targetInfos } = await this.targets.send("Target.getTargets");
    const parents = new Map(
      targetInfos
        .filter((t) => t.openerId)
        .map((t) => [t.targetId, t.openerId!]),
    );
    const pages = await this.cdp.pages(signal);
    const snapshot = this.order.snapshot(
      pages,
      parents,
      this.hiddenPages(pages),
    );
    for (const entry of [...this.entries]) {
      const page = pages.find((p) =>
        entry.id ? p.id === entry.id : p.url === entry.marker,
      );
      if (page && !entry.id && entry.kind === "dedicated") {
        entry.id = page.id;
        this.save();
      }
      if (page && this.stale.has(entry)) {
        await this.cdp.close(page.id, signal);
        if ((await this.cdp.pages(signal)).some((p) => p.id === page.id))
          continue;
      }
      // 사람이 전용 창을 먼저 닫아도 살아 있는 팝업이 어느 로그인에 속하는지 확인할 수 있어야 한다.
      if (
        !page &&
        entry.kind === "dedicated" &&
        entry.id &&
        pages.some((p) => this.order.ancestors(p.id).includes(entry.id!))
      )
        continue;
      if (!page || this.stale.has(entry)) {
        this.entries.splice(this.entries.indexOf(entry), 1);
        this.stale.delete(entry);
        this.save();
      }
    }
    return snapshot;
  }

  /**
   * 그 창과 그 창이 연 창이 지금부터 새로 여는 창을 닫는다. 켜기 전에 있던 창은 건드리지 않는다.
   * 돌려준 함수가 감시를 끄고 닫은 수를 준다. snapshot 뒤에 부른다. 창 목록을 읽지 못하면 던진다.
   */
  async closeOpened(
    openerId: string,
    keepChild?: (tabId: string) => boolean,
  ): Promise<() => Promise<number>> {
    const targets = this.targets;
    if (!targets) throw new Error("no target session");
    const pages = async () =>
      (await targets.send("Target.getTargets")).targetInfos.filter(
        (info) => info.type === "page",
      );
    const before = new Set((await pages()).map((info) => info.targetId));
    const family = new Set([openerId]);
    const closing = new Map<string, Promise<boolean>>();
    const kept = new Set<string>();
    const close = (info: { targetId: string; openerId?: string }) => {
      if (
        before.has(info.targetId) ||
        closing.has(info.targetId) ||
        kept.has(info.targetId) ||
        !info.openerId ||
        !family.has(info.openerId)
      )
        return;
      family.add(info.targetId);
      // 맡긴 탭이 직접 연 새 창만 이어받는다. 원래 있던 창과 손자 창에는 허락이 옮겨 가지 않는다.
      if (info.openerId === openerId && keepChild?.(info.targetId)) {
        kept.add(info.targetId);
        return;
      }
      closing.set(
        info.targetId,
        this.cdp.close(info.targetId, AbortSignal.timeout(2000)).then(
          (closed) => closed !== false,
          () => false,
        ),
      );
    };
    const created = (event: {
      targetInfo: { type: string; targetId: string; openerId?: string };
    }) => {
      if (event.targetInfo.type === "page") close(event.targetInfo);
    };
    targets.on("Target.targetCreated", created);
    return async () => {
      targets.off("Target.targetCreated", created);
      // 사건을 놓친 창이 있으면 목록에서 한 번 더 찾는다
      for (const info of await pages().catch(() => [])) close(info);
      return (await Promise.all(closing.values())).filter(Boolean).length;
    };
  }

  /** 그 창의 쓰기 누르기가 여는 창을 멈춘 채 받기 시작한다. 켜지 못하면 던진다. */
  async watchOpened(
    openerId: string,
    press: () => Press | undefined,
    signal: AbortSignal,
  ): Promise<OpenedWindows> {
    return OpenedWindows.watch(
      () => this.connection.whole(signal),
      openerId,
      press,
      this.lines,
    );
  }

  /** 그 창에서 세션이 따로인 끼워진 화면이다. 창마다 연결 하나를 창이 닫힐 때까지 이어 쓴다. */
  apartFrames(id: string): Promise<ApartFrames> {
    let frames = this.apart.get(id);
    if (!frames) {
      const forget = () => void this.apart.delete(id);
      frames = this.connection
        .page(id)
        .then((cdp) => new ApartFrames(cdp, forget, this.kept(id)));
      this.apart.set(id, frames);
      frames.catch(forget);
    }
    return frames;
  }

  /** 그 창에서 누르기에 답한 뒤에도 끝나지 않아 판정을 이어 가는 끼워진 화면이다. */
  kept(id: string): KeptFrames {
    let kept = this.keeping.get(id);
    if (!kept) this.keeping.set(id, (kept = new KeptFrames()));
    return kept;
  }

  /** 곧 닫힐 창을 목록에서 숨긴다. 돌려준 함수가 되돌린다. */
  hide(id: string): () => void {
    this.leaving.add(id);
    return () => void this.leaving.delete(id);
  }

  /**
   * 조작이 연 창을 닫고 창 목록에서 사라질 때까지 기다린다. 이미 닫힌 창이면 그대로 끝난다.
   * Chromium 은 창이 사라지기 전에 닫기에 답한다. 기다리지 않으면 다음 읽기가 닫히는 창을 읽는다.
   */
  async closeChild(id: string): Promise<void> {
    for (let attempt = 0; attempt < 3; attempt++) {
      const signal = AbortSignal.timeout(2000);
      try {
        await this.cdp.close(id, signal);
        while ((await this.cdp.pages(signal)).some((page) => page.id === id))
          await pause(20, undefined, { signal });
        return;
      } catch {
        // 컴퓨터가 바빠 시간 안에 닫히지 않았다. 남기지 않기로 한 창이라 다시 닫는다
      }
    }
    console.error("조작이 연 창을 닫지 못했다");
  }

  session(id: string, signal: AbortSignal) {
    return this.connection.session(id, signal);
  }
}
