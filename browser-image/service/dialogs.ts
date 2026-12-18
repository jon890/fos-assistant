import type { ChildProcess } from "node:child_process";
import { setTimeout as pause } from "node:timers/promises";
import { connectBrowser, ScreenCdp } from "./stream-cdp.ts";
import { parseKey, STREAM } from "./protocol.ts";
import { clip } from "./targets.ts";

type Dialog = { id: number; kind: string; message: string };
type OpenDialog = { view: Dialog; defaultPrompt?: string };
type Selection = { tabId: string; watch: string };
type Request = Selection &
  (
    | { type: "watch" | "forget" }
    | { type: "answer"; id: number; accept: boolean }
  );
type Notice = Selection &
  (
    | { type: "dialog"; dialog?: Dialog }
    | { type: "answered"; id: number; ok: boolean }
  );

// Chromium 은 확인 창이 열릴 때 붙어 있던 연결에서만 답을 받는다.
// 시작 프로세스가 그 연결을 유지하고, 다시 뜬 서비스에는 고른 탭의 열린 창만 보낸다.
export class Dialogs {
  private pages = new Map<string, ScreenCdp>();
  private open = new Map<string, OpenDialog>();
  private selected?: Selection;
  private child?: ChildProcess;
  private serial = 0;
  private life = new AbortController();
  static start(key: string | null, port: number) {
    if (!key || !parseKey(key)) return;
    const dialogs = new Dialogs();
    void dialogs.discover(port).catch(() => {});
    return dialogs;
  }
  close() {
    this.life.abort();
    this.pages.clear();
    this.open.clear();
    this.selected = undefined;
    this.child = undefined;
  }
  private async discover(port: number) {
    const signal = this.life.signal;
    while (!signal.aborted) {
      let browser: ScreenCdp | undefined;
      try {
        browser = await connectBrowser(port, signal);
        let lost = false;
        browser.lost = () => {
          lost = true;
        };
        const attach = (id: string) => {
          if (!/^[A-Za-z0-9]+$/.test(id) || this.pages.has(id)) return;
          void ScreenCdp.connect(
            "ws://127.0.0.1:" + port + "/devtools/page/" + id,
            signal,
          )
            .then((page) => this.track(id, page))
            .catch(() => {});
        };
        browser.event = (method, params) => {
          if (method !== "Target.targetCreated") return;
          const tab = params.targetInfo as { type: string; targetId: string };
          if (tab.type === "page") attach(tab.targetId);
        };
        await browser.send("Target.setDiscoverTargets", {
          discover: true,
          filter: [{ type: "page" }],
        });
        while (!signal.aborted) {
          await pause(STREAM.pollMs, undefined, { signal });
          if (lost) break;
          for (const tab of (await browser.send("Target.getTargets"))
            .targetInfos)
            if (tab.type === "page") attach(tab.targetId);
        }
      } catch {
        if (!signal.aborted) await pause(250, undefined, { signal });
      } finally {
        browser?.close();
      }
    }
  }
  track(tabId: string, page: ScreenCdp) {
    if (this.pages.has(tabId) || this.life.signal.aborted) {
      page.close();
      return;
    }
    this.pages.set(tabId, page);
    page.lost = () => {
      this.pages.delete(tabId);
      if (this.open.delete(tabId)) this.publish(tabId);
    };
    page.event = (method, params) => {
      if (method === "Page.javascriptDialogOpening") {
        this.open.set(tabId, {
          view: {
            id: ++this.serial,
            kind: String(params.type),
            message: clip(String(params.message), STREAM.dialogChars),
          },
          // prompt 기본값은 사람의 확인에만 쓰고 화면 서비스에는 보내지 않는다.
          defaultPrompt:
            params.type === "prompt" && typeof params.defaultPrompt === "string"
              ? params.defaultPrompt
              : undefined,
        });
      } else if (method === "Page.javascriptDialogClosed")
        this.open.delete(tabId);
      else return;
      this.publish(tabId);
    };
    void page.send("Page.enable").catch(() => {
      page.lost();
      page.close();
    });
  }
  private publish(tabId: string) {
    if (this.selected?.tabId === tabId)
      this.send({
        ...this.selected,
        type: "dialog",
        dialog: this.open.get(tabId)?.view,
      });
  }
  private send(message: Notice) {
    if (this.child?.connected) this.child.send(message, () => {});
  }
  bind(child: ChildProcess) {
    this.child = child;
    this.selected = undefined;
    child.on("message", (m: Request) => {
      if (child !== this.child) return;
      const { tabId, watch } = m;
      if (m.type === "watch") {
        this.selected = { tabId, watch };
        this.publish(tabId);
        return;
      }
      if (this.selected?.tabId !== tabId || this.selected.watch !== watch)
        return;
      if (m.type === "forget") {
        this.selected = undefined;
        return;
      }
      if (m.type !== "answer") return;
      const reply = (ok: boolean) => {
        if (child === this.child && this.selected?.watch === watch)
          this.send({ type: "answered", tabId, watch, id: m.id, ok });
      };
      const page = this.pages.get(tabId);
      const dialog = this.open.get(tabId);
      if (!page || !dialog || dialog.view.id !== m.id) return reply(false);
      void page
        .send("Page.handleJavaScriptDialog", {
          accept: m.accept,
          ...(m.accept && dialog.defaultPrompt !== undefined
            ? { promptText: dialog.defaultPrompt }
            : {}),
        })
        .then(
          () => reply(true),
          () => reply(false),
        );
    });
  }
}

// 새 세션의 세대 번호는 다시 1부터 시작하므로 구독 번호는 프로세스 안에서 따로 매긴다.
let serial = 0;
export function watchDialogs(
  tabId: string,
  changed: (dialog?: Dialog) => void,
) {
  const watch = String(++serial);
  let current: Dialog | undefined;
  let answer:
    | { id: number; job: ReturnType<typeof Promise.withResolvers<void>> }
    | undefined;
  const receive = (m: Notice) => {
    if (m.tabId !== tabId || m.watch !== watch) return;
    if (m.type === "dialog") {
      if (current || m.dialog) changed(m.dialog);
      current = m.dialog;
    } else if (answer && answer.id === m.id) {
      if (m.ok) answer.job.resolve();
      else answer.job.reject(new Error("dialog"));
      answer = undefined;
    }
  };
  const send = (m: Request) => {
    if (process.connected) process.send?.(m, () => {});
  };
  process.on("message", receive);
  send({ type: "watch", tabId, watch });
  return {
    answer(accept: boolean) {
      if (!current || answer || !process.connected)
        return Promise.reject(new Error("dialog"));
      const job = Promise.withResolvers<void>();
      answer = { id: current.id, job };
      send({ type: "answer", tabId, watch, id: current.id, accept });
      return job.promise;
    },
    close() {
      process.off("message", receive);
      send({ type: "forget", tabId, watch });
      answer?.job.reject(new Error("closed"));
    },
  };
}
