import { BrowserWindows, type PluginTab } from "./windows.ts";
import { BLANK, DeadlineExceeded } from "./operations.ts";
import { allowSite, ScreenFailure, type SiteRules } from "./sites.ts";
import { readScreen } from "./screenshot.ts";
import { firstDocument, checkedDocument } from "./document.ts";
import type { Operation } from "./protocol.ts";

function invalid(): never { throw new ScreenFailure("internal"); }
function list<T>(input: unknown, valid: (item: T) => boolean): T[] {
  if (!Array.isArray(input) || !input.every(item => item != null && valid(item))) invalid();
  return input;
}
const isString = (s: unknown): s is string => typeof s === "string";
const strings = (s: unknown) => list<string>(s, isString);

function rules(body: Record<string, unknown>): SiteRules {
  return {
    blockedSites: strings(body.blockedSites),
    ownedSites: list<SiteRules["ownedSites"][number]>(body.ownedSites, item => isString(item.host) && isString(item.connectorId)),
  };
}

export class ScreenService {
  private windows: BrowserWindows;
  constructor(windows: BrowserWindows) { this.windows = windows; }

  run(op: Operation, body: Record<string, unknown>, caller: string, signal: AbortSignal, inspected?: (url: string) => void) {
    return this.windows.exclusive(signal, () => this.execute(op, body, caller, signal, inspected));
  }

  private async execute(op: Operation, body: Record<string, unknown>, caller: string, signal: AbortSignal, inspected?: (url: string) => void): Promise<Record<string, unknown>> {
    const windows = this.windows;
    const plugins = op === "document.read" || op === "screen.temporary.open" || op === "screen.recover" ? []
      : list<PluginTab>(body.pluginTabs, p => isString(p.id) && typeof p.active === "boolean" && typeof p.guarded === "boolean");
    const snapshot = await windows.snapshot(plugins, signal, caller !== "screen");
    const id = snapshot.currentTabId;
    const page = snapshot.tabs.find(tab => tab.id === id);
    signal.throwIfAborted();
    switch (op) {
      case "screen.tabs": return snapshot;
      case "screen.ensure": {
        const tab = page ?? await windows.cdp.create(BLANK, signal);
        return { tabId: tab.id, url: tab.url };
      }
      case "screen.trim": {
        if (!Number.isSafeInteger(body.maxAttached) || Number(body.maxAttached) < 0 || typeof body.finishing !== "boolean"
          || typeof body.onlyOverflow !== "boolean") invalid();
        const protectedIds = new Set([...strings(body.guardedTabIds), ...plugins.filter(p => p.guarded).map(p => p.id)]);
        const order = windows.order.order;
        const limit = body.finishing ? 1 : Number(body.maxAttached) + 1;
        let remaining = order.length;
        for (const candidate of order) {
          if (remaining <= limit) break;
          if (candidate === id || protectedIds.has(candidate) || (!body.finishing && candidate === order[0])) continue;
          await windows.cdp.close(candidate, signal);
          remaining--;
        }
        return {};
      }
      case "screen.recover": {
        if (!isString(body.tabId)) invalid();
        if (windows.order.order.includes(body.tabId) && await windows.connection.isCrashed(body.tabId, signal)) {
          if (windows.order.order[0] === body.tabId) await windows.cdp.create(BLANK, signal);
          await windows.cdp.close(body.tabId, signal);
        }
        return {};
      }
      case "screen.temporary.open": return { tabId: (await windows.temporary("login", signal)).id };
      case "document.read": {
        if (!isString(body.url)) invalid();
        inspected?.(body.url);
        const url = checkedDocument(body.url, rules(body));
        const tab = await windows.temporary("document", signal);
        const close = () => windows.closeTemporary(tab.id);
        let closing: Promise<void> | undefined;
        const abort = () => { closing ??= close(); void closing.catch(() => {}); };
        signal.addEventListener("abort", abort, { once: true });
        try {
          signal.throwIfAborted();
          const selected = await windows.session(tab.id, signal);
          if (!selected) throw new ScreenFailure("page_changed");
          return await firstDocument(selected.session, url, signal);
        } finally {
          signal.removeEventListener("abort", abort);
          await (closing ?? close());
        }
      }
      case "screen.read":
      case "screen.screenshot": {
        if (!page || !id) throw new ScreenFailure("blocked_site");
        const ancestors = windows.order.ancestors(id);
        const busy = body.busyRootTabIds as Record<string, unknown>;
        if (typeof busy !== "object" || !busy) invalid();
        const relay = new Set(strings(busy.relay));
        const login = new Set(strings(busy.login));
        if (strings(body.excludedTabIds).includes(id) || relay.has(id) || ancestors.slice(0, 5).some(tab => relay.has(tab) || login.has(tab))) throw new ScreenFailure("tab_in_use");
        const siteRules = rules(body);
        inspected?.(page.url);
        allowSite(page.url, siteRules);
        const crashed = () => windows.crashed.has(id);
        windows.crashed.delete(id);
        if (await windows.connection.isCrashed(id, signal) || crashed()) throw new ScreenFailure("tab_crashed", { tabId: id });
        const selected = await windows.session(id, signal);
        if (!selected) throw new ScreenFailure("page_changed");
        const { session } = selected;
        const detach = () => { void session.detach().catch(() => {}); };
        signal.addEventListener("abort", detach, { once: true });
        try {
          signal.throwIfAborted();
          const result = await readScreen(selected.page, session, page.url, siteRules, op === "screen.screenshot", signal);
          return { tabId: id, openerTabIds: ancestors, ...result };
        } catch (error) {
          if (signal.aborted) throw new DeadlineExceeded();
          if (crashed()) throw new ScreenFailure("tab_crashed", { tabId: id });
          if (error instanceof ScreenFailure) throw error;
          throw new ScreenFailure("page_changed");
        } finally {
          signal.removeEventListener("abort", detach);
          await session.detach().catch(() => {});
        }
      }
      default: return invalid();
    }
  }
}
