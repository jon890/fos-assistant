import { filledValues } from "./filled-values.ts";
import { clip } from "./targets.ts";
import type { ChildProcess } from "node:child_process";
import { setTimeout as pause } from "node:timers/promises";
import { connectBrowser, ScreenCdp } from "../stream/stream-cdp.ts";
import { parseKey, STREAM } from "../server/protocol.ts";
import { Submissions } from "./submissions.ts";
import type { CdpHttp } from "../server/operations.ts";

/**
 * truncated 는 상한을 넘어 글의 뒤가 잘렸는가다.
 * pageUrl 은 창이 뜬 순간 그 탭에 열려 있던 문서의 주소, loader 는 그 문서의 번호다. 화면 동작이 보는 창에만 있다.
 */
export type Dialog = {
  id: number;
  kind: string;
  message: string;
  truncated?: boolean;
  pageUrl?: string;
  loader?: string;
};
/**
 * 화면 동작이 보는 창이다. urls 는 창이 뜬 순간의 탭 주소와 창을 띄운 프레임의 주소이고, 닫아도 되는 사이트인지 정할 때만 쓴다.
 * framed 는 탭의 맨 위 문서가 아니라 끼운 프레임이 띄웠는가다.
 */
export type TabDialog = Dialog & { urls: string[]; framed: boolean };
type OpenDialog = {
  view: Dialog;
  pageUrl?: string;
  loader?: string;
  urls: string[];
  framed: boolean;
  defaultPrompt?: string;
  /** 비서의 답을 보냈다. 결과를 몰라도 같은 창에 다시 보내지 않는다. */
  sent?: boolean;
};
/**
 * 비서의 답을 전한 결과다. answered 는 창이 답을 받았다, changed 는 그 번호의 창이 지금 없다, watched 는 사람이 원격 화면으로 그 탭을 보고 있다,
 * unknown 은 보냈지만 결과를 모른다. changed 와 watched 는 아무것도 보내지 않았거나 Chromium 이 받지 않은 것이다.
 */
export type AgentAnswer = "answered" | "changed" | "watched" | "unknown";
type Frame = { parentId?: string; url: string; loaderId?: string };
type FrameTree = { frame: Frame & { id: string }; childFrames?: FrameTree[] };
type Selection = { tabId: string; watch: string };
type Request = Selection &
  (
    | { type: "watch" | "forget" }
    | { type: "answer"; id: number; accept: boolean }
  );
// 화면 동작이 쓰는 요청이다. 사람의 구독과 달리 모든 탭의 창을 받는다. 스스로는 alert 만 닫는다.
// 비서가 번호로 가리킨 창의 답(agent_answer)은 종류를 가리지 않고 결과를 요청에 바로 답한다. 사람의 answer 는 결과를 알림으로 따로 준다.
type ToolRequest =
  | { type: "sync" }
  | { type: "dismiss"; tabId: string; id: number }
  | {
      type: "agent_answer";
      tabId: string;
      id: number;
      accept: boolean;
      text?: string;
    };
type Notice = Selection &
  (
    | { type: "dialog"; dialog?: Dialog }
    | { type: "answered"; id: number; ok: boolean }
  );
type ToolNotice =
  | { type: "open"; tabId: string; dialog?: TabDialog }
  | { type: "moving"; tabId: string; moving: boolean }
  | { type: "waiting"; tabId: string; id?: number }
  | { type: "sending"; tabId: string; sending: boolean }
  | { type: "dismissed"; id: number; ok: boolean }
  | { type: "agent_answered"; id: number; result: AgentAnswer };

/** 서비스에 넘기는 창 글의 상한이다. 넣은 값은 서비스만 알아, 가리고 자르는 것은 받은 쪽(shown)이 한다. 넣은 값 하나가 잘리지 않게 넉넉히 둔다. */
const SENT_CHARS = STREAM.dialogChars + 5_000;

/** 받은 창의 글을 가리고 자른다. */
const shown = <T extends Dialog>(dialog: T): T => {
  const whole = filledValues.shorten(dialog.message, SENT_CHARS);
  return {
    ...dialog,
    message: clip(whole, STREAM.dialogChars),
    ...(dialog.truncated || whole.length > STREAM.dialogChars
      ? { truncated: true }
      : {}),
  };
};

/** 서버의 응답을 기다리는 이동으로 보는 상한이다. 화면 동작 한 단계의 상한과 같다. */
const MOVING_MS = 10_000;

const addressed = (url: unknown): url is string =>
  typeof url === "string" && url !== "" && !url.startsWith("about:");

/**
 * 창이 뜬 순간의 탭 주소와 창을 띄운 프레임의 주소다.
 * 주소 없는 프레임(about:blank, about:srcdoc)은 부모로 올라가며 주소가 있는 첫 프레임의 것으로 본다.
 * 찾지 못하면 비운다. 어느 사이트의 창인지 모르므로 닫지 않는다.
 */
function openedAt(
  frames: Map<string, Frame>,
  top: string | undefined,
  { url, frameId }: Record<string, unknown>,
): string[] {
  let owner = url;
  let frame = frames.get(String(frameId));
  while (!addressed(owner) && frame) {
    owner = frame.url;
    frame = frame.parentId ? frames.get(frame.parentId) : undefined;
  }
  if (!addressed(owner)) return [];
  return [...new Set([top, owner].filter(addressed))];
}

// Chromium 은 확인 창이 열릴 때 붙어 있던 연결에서만 답을 받는다.
// 시작 프로세스가 그 연결을 유지하고, 다시 뜬 서비스가 요청하면 지금 열린 창을 보낸다.
export class Dialogs {
  private pages = new Map<string, ScreenCdp>();
  private open = new Map<string, OpenDialog>();
  private moving = new Map<string, number>();
  /** 탭마다 응답을 기다리는 이동의 번호다. moving 과 달리 오래 걸려도 이동이 끝날 때까지 남는다. */
  private waiting = new Map<string, number>();
  /** 제출이 응답을 기다리는 탭이다. */
  private sending = new Set<string>();
  private selected?: Selection;
  private synced = false;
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
    this.moving.clear();
    this.waiting.clear();
    this.sending.clear();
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
            .targetInfos) {
            if (tab.type !== "page") continue;
            attach(tab.targetId);
            // 응답은 왔는데 다른 창에 막힌 렌더러가 문서를 넘겨받지 못하면 주소가 빈다. 서버를 기다리는 이동이 아니다.
            // 앞 문서와 같은 렌더러면 주소도 그대로라, 오래 끝나지 않는 이동도 더는 기다리는 것으로 보지 않는다
            const since = this.moving.get(tab.targetId) ?? Infinity;
            if (!tab.url) this.arrived(tab.targetId);
            else if (performance.now() - since > MOVING_MS)
              this.move(tab.targetId, false);
          }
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
    // 창을 띄운 프레임이 어느 사이트 안에 있는지 부모로 올라가며 찾는 데 쓴다
    const frames = new Map<string, Frame>();
    let top: string | undefined;
    let loader: string | undefined;
    const submit = (sending: boolean) => {
      if (this.sending.has(tabId) === sending) return;
      if (sending) this.sending.add(tabId);
      else this.sending.delete(tabId);
      if (this.synced) this.send({ type: "sending", tabId, sending });
    };
    const submissions = new Submissions(page, submit);
    page.lost = () => {
      this.pages.delete(tabId);
      this.arrived(tabId);
      submit(false);
      if (this.open.delete(tabId)) this.publish(tabId);
    };
    page.event = (method, params, session) => {
      submissions.event(method, params, session);
      if (session) return;
      if (method === "Page.frameNavigated") {
        const frame = params.frame as Frame & { id: string };
        if (!frame.parentId) {
          frames.clear();
          top = frame.url;
          loader = frame.loaderId;
          this.arrived(tabId);
        }
        frames.set(frame.id, frame);
        return;
      }
      // 문서를 바꾸지 않고 주소만 바꾼 것이다(history.pushState)
      if (method === "Page.navigatedWithinDocument") {
        const id = String(params.frameId);
        const frame = frames.get(id);
        if (frame) frames.set(id, { ...frame, url: String(params.url) });
        if (id === tabId) top = String(params.url);
        return;
      }
      // 탭의 맨 위 프레임 번호는 탭 번호와 같다
      if (method === "Page.frameStartedNavigating") {
        if (
          params.frameId === tabId &&
          !/sameDocument/i.test(String(params.navigationType))
        ) {
          this.move(tabId, true);
          const id = ++this.serial;
          this.wait(tabId, id);
          // 이동이 응답을 기다리는 동안 렌더러가 답할 명령은 답이 오지 않는다(2026-12-25 실측). 답이 왔으면 떠나기를 취소했거나
          // 누가 끊은 것이다. 끝났다는 사건이 빠져도 끝난 이동을 기다리는 것으로 남기지 않는다
          void page.send("Page.getFrameTree").then(
            () => {
              if (this.waiting.get(tabId) === id) this.wait(tabId);
            },
            () => {},
          );
        }
        return;
      }
      if (method === "Page.frameStoppedLoading") {
        // 내려받기나 끊긴 요청은 문서를 바꾸지 않고 끝난다
        if (params.frameId === tabId) this.arrived(tabId);
        return;
      }
      if (method === "Page.frameDetached") {
        // 다른 프로세스로 옮겨 간 프레임도 여기로 온다. 그 안의 주소는 이 연결이 모른다
        frames.delete(String(params.frameId));
        return;
      }
      if (method === "Page.javascriptDialogOpening") {
        this.open.set(tabId, {
          urls: openedAt(frames, top, params),
          // 주소를 열다 떠나기 확인에 멈추면 탭 목록은 아직 열리지 않은 새 주소를 준다(2026-12-27 실측)
          pageUrl: params.frameId === tabId ? String(params.url) : top,
          loader,
          framed: params.frameId !== tabId,
          view: {
            id: ++this.serial,
            kind: String(params.type),
            message: String(params.message).slice(0, SENT_CHARS),
            ...(String(params.message).length > SENT_CHARS
              ? { truncated: true }
              : {}),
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
    submissions.start();
    void page
      .send("Page.enable")
      .then(() => page.send("Page.getFrameTree"))
      .then(
        // 답이 오는 사이에 이동했으면 사건으로 받은 주소가 더 새것이다
        (tree) => {
          top ??= tree?.frameTree?.frame.url;
          loader ??= tree?.frameTree?.frame.loaderId;
          const add = (node?: FrameTree) => {
            if (!node) return;
            if (!frames.has(node.frame.id))
              frames.set(node.frame.id, node.frame);
            node.childFrames?.forEach(add);
          };
          add(tree?.frameTree);
        },
        () => {
          page.lost();
          page.close();
        },
      );
  }
  private move(tabId: string, moving: boolean) {
    if (this.moving.has(tabId) === moving) return;
    if (moving) this.moving.set(tabId, performance.now());
    else this.moving.delete(tabId);
    if (this.synced) this.send({ type: "moving", tabId, moving });
  }
  private wait(tabId: string, id?: number) {
    if (this.waiting.get(tabId) === id) return;
    if (id) this.waiting.set(tabId, id);
    else this.waiting.delete(tabId);
    if (this.synced) this.send({ type: "waiting", tabId, id });
  }
  /** 이동이 끝났다. */
  private arrived(tabId: string) {
    this.move(tabId, false);
    this.wait(tabId);
  }
  private publish(tabId: string) {
    const open = this.open.get(tabId);
    if (this.synced)
      this.send({
        type: "open",
        tabId,
        dialog: open && {
          ...open.view,
          pageUrl: open.pageUrl,
          loader: open.loader,
          urls: open.urls,
          framed: open.framed,
        },
      });
    if (this.selected?.tabId === tabId)
      this.send({
        ...this.selected,
        type: "dialog",
        dialog: open?.view,
      });
  }
  private send(message: Notice | ToolNotice) {
    if (this.child?.connected) this.child.send(message, () => {});
  }
  bind(child: ChildProcess) {
    this.child = child;
    this.selected = undefined;
    this.synced = false;
    child.on("message", (m: Request | ToolRequest) => {
      if (child !== this.child) return;
      if (m.type === "sync") {
        this.synced = true;
        for (const tabId of this.open.keys()) this.publish(tabId);
        for (const tabId of this.moving.keys())
          this.send({ type: "moving", tabId, moving: true });
        for (const [tabId, id] of this.waiting)
          this.send({ type: "waiting", tabId, id });
        for (const tabId of this.sending)
          this.send({ type: "sending", tabId, sending: true });
        return;
      }
      if (m.type === "dismiss") return this.dismiss(m.tabId, m.id);
      if (m.type === "agent_answer")
        return void this.agentAnswer(m.tabId, m.id, m.accept, m.text).then(
          (result) => {
            if (child === this.child)
              this.send({ type: "agent_answered", id: m.id, result });
          },
        );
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
  // 닫기는 답이 하나뿐인 alert 에만 한다. 사람이 원격 화면으로 보는 탭의 창은 사람이 답한다.
  private dismiss(tabId: string, id: number) {
    const child = this.child;
    const reply = (ok: boolean) => {
      if (child === this.child) this.send({ type: "dismissed", id, ok });
    };
    const page = this.pages.get(tabId);
    const view = this.open.get(tabId)?.view;
    if (
      !page ||
      view?.id !== id ||
      view.kind !== "alert" ||
      this.selected?.tabId === tabId
    )
      return reply(false);
    void page.send("Page.handleJavaScriptDialog", { accept: true }).then(
      () => reply(true),
      () => reply(false),
    );
  }
  /** 비서가 번호로 가리킨 창에 답한다. alert 는 서비스가 닫으므로 받지 않는다. */
  private async agentAnswer(
    tabId: string,
    id: number,
    accept: boolean,
    text?: string,
  ): Promise<AgentAnswer> {
    const page = this.pages.get(tabId);
    const open = this.open.get(tabId);
    if (!page || open?.view.id !== id || open.view.kind === "alert")
      return "changed";
    if (this.selected?.tabId === tabId) return "watched";
    if (open.sent) return "unknown";
    open.sent = true;
    const promptText = accept && open.view.kind === "prompt" ? text : undefined;
    try {
      await page.send("Page.handleJavaScriptDialog", {
        accept,
        ...(promptText === undefined ? {} : { promptText }),
      });
      return "answered";
    } catch (error) {
      // 답을 기다리다 연결이 끊긴 것만 결과를 모른다. 나머지는 보내지 못했거나 Chromium 이 창이 없다고 거절했다
      if ((error as Error).message === "disconnected") return "unknown";
      open.sent = false;
      return "changed";
    }
  }
}

/** 비서의 답이 전해졌다는 말을 기다리는 상한이다. 답은 몇 ms 안에 온다. */
const ANSWER_MS = 2000;

/** 화면 동작이 보는, 탭마다 열린 창이다. */
export interface OpenDialogs {
  current(tabId: string): TabDialog | undefined;
  /** 탭이 새 문서를 요청하고 서버의 응답을 기다리는가. 그동안은 창이 없어도 렌더러가 답하지 않는다. */
  moving(tabId: string): boolean;
  /** 탭이 응답을 기다리는 이동의 번호다. 아무리 오래 기다려도 이동이 끝날 때까지 같은 번호다. */
  waiting(tabId: string): number | undefined;
  /** 탭이나 끼운 프레임이 보낸 제출이 응답을 기다리는가. 이동을 끊으면 그 제출도 끊긴다. */
  sending(tabId: string): boolean;
  /** 그 탭의 이동을 끊었다. 더는 기다리는 것으로 보지 않는다. */
  stopped(tabId: string): void;
  /** 창이 열리거나 닫힐 때마다, 이동을 시작하거나 끝낼 때마다 부른다. 돌려준 함수가 구독을 끝낸다. */
  watch(changed: () => void): () => void;
  /** alert 를 확인으로 닫는다. 시작 프로세스가 거절하면 false 다. */
  dismiss(tabId: string, dialog: Dialog): Promise<boolean>;
  /** 비서가 번호로 가리킨 창에 답을 한 번 전한다. 제때 결과가 오지 않으면 unknown 이다. */
  agentAnswer(
    tabId: string,
    dialog: Dialog,
    accept: boolean,
    text?: string,
  ): Promise<AgentAnswer>;
}

/**
 * 이 창이 남은 탭을 닫으면 Chromium 이 통째로 죽는가.
 * 끼운 프레임이 띄운 창은 탭과 함께 닫힐 때 이미 없어진 프레임을 찾다 죽는다(Chromium 156, 2026-12-22 실측). beforeunload 는 죽지 않는다.
 */
export const crashesOnClose = (dialog?: TabDialog) =>
  dialog?.framed === true && dialog.kind !== "beforeunload";

/**
 * 창 정리가 닫지 않고 남길 창인가. 죽는 창에 더해 고르는 답이 있는 창도 남긴다.
 * 서로 연 탭은 렌더러를 함께 써서, 탭을 닫으면 사이트가 취소를 받은 것으로 이어서 돈다. 렌더러를 함께 쓰는지는 미리 알 수 없다.
 */
export const leftOpen = (dialog?: TabDialog) =>
  crashesOnClose(dialog) ||
  dialog?.kind === "confirm" ||
  dialog?.kind === "prompt";

/** 닫으면 Chromium 이 죽는 탭은 닫지 않고 false 를 준다. 탭을 닫는 모든 동작이 이것을 거친다. */
export function safeClose(cdp: CdpHttp, dialogs: OpenDialogs): CdpHttp {
  return {
    ...cdp,
    close: async (id, signal) =>
      crashesOnClose(dialogs.current(id)) ? false : cdp.close(id, signal),
  };
}

/** 시작 프로세스가 지켜보는 창을 받는다. 시작 프로세스 없이 뜬 서비스에서는 늘 비어 있다. */
export function openDialogs(): OpenDialogs {
  const open = new Map<string, TabDialog>();
  const moving = new Set<string>();
  const waits = new Map<string, number>();
  const sends = new Set<string>();
  const listeners = new Set<() => void>();
  const waiting = new Map<number, (ok: boolean) => void>();
  const answering = new Map<number, (result: AgentAnswer) => void>();
  const send = (m: ToolRequest) => {
    if (process.connected) process.send?.(m, () => {});
  };
  if (process.connected) {
    process.on("message", (m: Notice | ToolNotice) => {
      if (m.type === "dismissed") {
        waiting.get(m.id)?.(m.ok);
        waiting.delete(m.id);
      } else if (m.type === "agent_answered") {
        answering.get(m.id)?.(m.result);
      } else if (m.type === "waiting") {
        if (m.id) waits.set(m.tabId, m.id);
        else waits.delete(m.tabId);
      } else if (m.type === "sending") {
        if (m.sending) sends.add(m.tabId);
        else sends.delete(m.tabId);
      } else if (m.type === "open" || m.type === "moving") {
        if (m.type === "moving") {
          if (m.moving) moving.add(m.tabId);
          else moving.delete(m.tabId);
        } else if (m.dialog) open.set(m.tabId, shown(m.dialog));
        else open.delete(m.tabId);
        for (const changed of [...listeners]) changed();
      }
    });
    send({ type: "sync" });
  }
  return {
    current: (tabId) => open.get(tabId),
    moving: (tabId) => moving.has(tabId),
    waiting: (tabId) => waits.get(tabId),
    sending: (tabId) => sends.has(tabId),
    stopped: (tabId) => void waits.delete(tabId),
    watch(changed) {
      listeners.add(changed);
      return () => void listeners.delete(changed);
    },
    dismiss(tabId, { id }) {
      const job = Promise.withResolvers<boolean>();
      waiting.set(id, job.resolve);
      send({ type: "dismiss", tabId, id });
      return job.promise;
    },
    async agentAnswer(tabId, { id }, accept, text) {
      if (!process.connected) return "changed";
      const job = Promise.withResolvers<AgentAnswer>();
      answering.set(id, job.resolve);
      const late = setTimeout(() => job.resolve("unknown"), ANSWER_MS);
      send({ type: "agent_answer", tabId, id, accept, text });
      try {
        return await job.promise;
      } finally {
        clearTimeout(late);
        answering.delete(id);
      }
    },
  };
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
      const next = m.dialog && shown(m.dialog);
      if (current || next) changed(next);
      current = next;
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
