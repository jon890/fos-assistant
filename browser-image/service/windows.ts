import { randomUUID } from "node:crypto";
import { mkdirSync, readFileSync, renameSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import type { Browser, CDPSession } from "playwright-core";
import { BLANK, type CdpHttp, type CdpPage, DeadlineExceeded } from "./operations.ts";
import type { BrowserConnection } from "./connection.ts";

export interface PluginTab { id: string; active: boolean; guarded: boolean }

export class WindowOrder {
  order: string[] = [];
  parents = new Map<string, string>();
  private plugins = new Map<string, PluginTab>();

  ancestors(id: string): string[] {
    const parents = new Set<string>();
    let next = this.parents.get(id);
    while (next && next !== id && !parents.has(next)) {
      parents.add(next);
      next = this.parents.get(next);
    }
    return [...parents];
  }

  snapshot(pages: CdpPage[], parents: Map<string, string>, plugins: PluginTab[], temporary: Set<string>) {
    for (const [id, parent] of parents) this.parents.set(id, parent);
    for (const plugin of this.plugins.values()) plugin.active = plugin.guarded = false;
    for (const plugin of plugins) this.plugins.set(plugin.id, { ...plugin });
    const ids = new Set(pages.map(page => page.id));
    const retained = new Set(ids);
    for (const id of ids) for (const parent of this.ancestors(id)) retained.add(parent);
    for (const id of this.parents.keys()) if (!retained.has(id)) this.parents.delete(id);
    for (const id of this.plugins.keys()) if (!retained.has(id)) this.plugins.delete(id);
    this.order = this.order.filter(id => ids.has(id) && !temporary.has(id));
    const fresh = pages.toReversed().map(page => page.id).filter(id => !temporary.has(id) && !this.order.includes(id));
    while (fresh.length) {
      const index = fresh.findIndex(id => !fresh.includes(this.parents.get(id) ?? ""));
      this.order.push(...fresh.splice(Math.max(index, 0), 1));
    }
    const live = new Set(this.order.filter(id => {
      for (const candidate of [id, ...this.ancestors(id)]) {
        const plugin = this.plugins.get(candidate);
        if (plugin) return plugin.active || plugin.guarded;
      }
      return true;
    }));
    return { currentTabId: [...live].at(-1) ?? null, tabs: pages.filter(page => live.has(page.id)) };
  }
}

interface Temporary { marker: string; kind: "document" | "login"; id?: string }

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

  constructor(cdp: CdpHttp, connection: BrowserConnection, directory = join(tmpdir(), "fos-browser-windows")) {
    this.cdp = cdp;
    this.connection = connection;
    mkdirSync(directory, { recursive: true, mode: 0o700 });
    this.ledger = join(directory, "windows.json");
    try { this.entries = JSON.parse(readFileSync(this.ledger, "utf8")); }
    catch (error) {
      if ((error as NodeJS.ErrnoException).code !== "ENOENT") throw error;
      this.entries = [];
    }
    this.stale = new Set(this.entries.filter(entry => entry.kind === "document"));
  }

  private save(): void {
    writeFileSync(this.ledger + ".new", JSON.stringify(this.entries), { mode: 0o600 });
    renameSync(this.ledger + ".new", this.ledger);
  }

  exclusive<T>(signal: AbortSignal, work: () => Promise<T>): Promise<T> {
    const result = this.pending.then(() => {
      if (signal.aborted) throw new DeadlineExceeded();
      return work();
    });
    this.pending = result.catch(() => {});
    return result;
  }

  async temporary(kind: Temporary["kind"], signal: AbortSignal) {
    const entry: Temporary = { kind, marker: BLANK + "#" + randomUUID() };
    this.entries.push(entry);
    this.save();
    let tab: CdpPage;
    try { tab = await this.cdp.create(entry.marker, signal); }
    catch (error) {
      this.stale.add(entry);
      throw error;
    }
    entry.id = tab.id;
    this.save();
    return tab;
  }

  async closeTemporary(id: string) {
    for (const entry of this.entries) if (entry.id === id) this.stale.add(entry);
    await this.cdp.close(id, AbortSignal.timeout(2000));
    for (const entry of this.entries) if (entry.id === id) this.stale.delete(entry);
    this.entries = this.entries.filter(entry => entry.id !== id);
    this.save();
  }

  async snapshot(plugins: PluginTab[], signal: AbortSignal, wait: boolean) {
    const browser = await this.connection.get(signal, wait);
    if (this.browser !== browser || !this.targets) {
      const targets = await browser.newBrowserCDPSession();
      targets.on("Target.targetCrashed", event => this.crashed.add(event.targetId));
      targets.on("Target.targetDestroyed", event => this.crashed.delete(event.targetId));
      await targets.send("Target.setDiscoverTargets", { discover: true });
      targets.on("Target.targetCreated", ({ targetInfo }) => {
        if (targetInfo.type !== "page") return;
        if (targetInfo.openerId) this.order.parents.set(targetInfo.targetId, targetInfo.openerId);
        if (!this.order.order.includes(targetInfo.targetId)) this.order.order.push(targetInfo.targetId);
      });
      this.browser = browser;
      this.targets = targets;
    }
    const { targetInfos } = await this.targets.send("Target.getTargets");
    const parents = new Map(targetInfos.filter(t => t.openerId).map(t => [t.targetId, t.openerId!]));
    const pages = await this.cdp.pages(signal);
    const hidden = new Set<string>();
    for (const entry of [...this.entries]) {
      const page = pages.find(p => entry.id ? p.id === entry.id : p.url === entry.marker);
      if (page) hidden.add(page.id);
      if (page && this.stale.has(entry)) await this.cdp.close(page.id, signal);
      if (!page || this.stale.has(entry)) {
        this.entries.splice(this.entries.indexOf(entry), 1);
        this.stale.delete(entry);
        this.save();
      }
    }
    return this.order.snapshot(pages, parents, plugins, hidden);
  }

  async session(id: string, signal: AbortSignal, newlyCreated = false) {
    const browser = await this.connection.get(signal);
    const context = browser.contexts()[0];
    const pages = new Set(context.pages());
    let changed = Promise.withResolvers<void>();
    const added = (page: import("playwright-core").Page) => { pages.add(page); changed.resolve(); };
    const abort = () => changed.resolve();
    context.on("page", added);
    signal.addEventListener("abort", abort, { once: true });
    try {
      do {
        signal.throwIfAborted();
        for (const page of pages) {
          pages.delete(page);
          if (page.isClosed()) continue;
          const session = await context.newCDPSession(page).catch(() => null);
          if (!session) continue;
          try {
            const { targetInfo } = await session.send("Target.getTargetInfo");
            if (targetInfo.targetId === id) return session;
          } catch {
            // 목록에 있던 창이 닫힌 경우 다음 창으로 간다.
          }
          await session.detach().catch(() => {});
        }
        if (!newlyCreated) return null;
        await changed.promise;
        changed = Promise.withResolvers<void>();
      } while (!signal.aborted);
      throw new DeadlineExceeded();
    } finally {
      context.off("page", added);
      signal.removeEventListener("abort", abort);
    }
  }
}
