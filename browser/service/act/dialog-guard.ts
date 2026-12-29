// 화면 동작 하나가 도는 동안 사이트가 띄운 창(alert, confirm, prompt, beforeunload)을 처리한다.
// 창이 떠 있으면 렌더러가 답하지 않아 읽기와 누르기가 마감까지 멈춘다.
// alert 는 답이 하나뿐이라 닫고 글을 결과에 담는다. 나머지는 무엇을 고르든 사이트에 답하는 일이라 닫지 않고 곧바로 끝낸다.
// 취소도 답이다. "주문을 취소할까요?" 처럼 취소가 무엇을 뜻하는지는 사이트마다 다르다.
// beforeunload 는 답의 뜻이 늘 같지만 떠날지는 비서가 정한다. 여기서는 두 답이 무엇을 하는지만 알린다.

import { setTimeout as pause } from "node:timers/promises";
import type { ActDriver } from "./acts.ts";
import type { Blocked } from "../server/blocked-tab.ts";
import type { Dialog, OpenDialogs, TabDialog } from "./dialogs.ts";
import { ScreenFailure } from "../server/sites.ts";

/** 동작 하나가 닫는 alert 의 상한이다. 닫을 때마다 다시 띄우는 화면은 사람에게 넘긴다. */
export const MAX_ALERTS = 5;

/** 떠나기 확인의 글이다. Chromium 은 이 창의 글을 비워 보내고 사이트는 글을 정할 수 없어, 두 답이 무엇을 하는지를 대신 적는다. */
const LEAVE_MESSAGE =
  "지금 화면을 떠날지 묻는 창이다. 확인하면 화면을 떠나고 저장하지 않은 입력이 사라진다. 취소하면 이 화면에 남고 입력도 그대로 있다.";

/** 다른 탭에 창이 떠 있을 때 고른 탭이 이만큼 답하지 않으면 그 창에 막힌 것으로 본다. 멈추지 않은 렌더러는 몇 ms 안에 답한다. */
const SILENT_MS = 1000;
/** 답한 탭에 다시 물어볼 때까지와, 읽기를 시작하기 전에 답이 없는지 다시 볼 때까지의 시간이다. */
const ASK_AGAIN_MS = 500;
const LOOK_AGAIN_MS = 100;
/** 응답하기 전에 알림창 닫기의 답을 기다리는 상한이다. 답은 몇 ms 안에 온다. */
const SETTLE_MS = 300;

/** 고른 탭과 렌더러를 함께 쓸 수 있는 다른 탭들이다. 정말 함께 쓰는지는 주소나 연 관계로 알 수 없다. */
export interface OtherTabs {
  tabs: string[];
  /** 고른 탭의 렌더러가 답하면 끝난다. */
  answered(signal: AbortSignal): Promise<void>;
  /**
   * 동작 앞에서 그 탭이 답하기를 기다릴지다. 이동이 생길 수 있는 동작은 기다리지 않고 마감 직전에만 판단한다.
   * judge 는 답이 없으면 막힌 것으로 보고, answer 는 답이나 마감까지 기다린다.
   */
  wait?: "judge" | "answer";
  /** 막히면 원격 화면이 창이 뜬 탭을 보여 줘도 되는가. 지금 탭을 다루는 동작만 그렇다. */
  leads?: boolean;
}

/**
 * 결과에 담는 창이다. 떠나기 확인이 아니면 글은 사이트가 쓴 것이라 화면 글처럼 믿지 않는 자료다.
 * id 와 tabId, truncated(글의 뒤가 잘렸는가), url(창이 뜬 순간 그 탭에 열려 있던 문서의 주소)은 비서가 답할 수 있는 창에만 있다. 답할 창의 번호와 그 창이 뜬 탭이고, 탭은 지금 탭과 다를 수 있다.
 */
export type DialogView = {
  id?: number;
  tabId?: string;
  truncated?: boolean;
  url?: string;
  /** 이번에 연 주소의 문서가 띄웠다. 주소를 연 응답에만 있다. */
  arrived?: boolean;
  kind: string;
  message: string;
};

const view = ({ kind, message }: Dialog): DialogView => ({ kind, message });

/** 비서에게 알리는 창의 글이다. */
export const described = <T extends Dialog>(dialog: T): T =>
  dialog.kind === "beforeunload"
    ? { ...dialog, message: LEAVE_MESSAGE }
    : dialog;

export class DialogGuard {
  /** 이 동작이 닫은 alert 다. */
  readonly closed: Dialog[] = [];
  /** 닫으라고 보내고 답을 기다리는 alert 다. 닫혔다는 답이 온 뒤에만 closed 로 옮긴다. */
  private readonly closing = new Map<
    number,
    { tabId: string; dialog: Dialog }
  >();
  private readonly dismissing = new Set<Promise<void>>();
  /** 닫지 않고 남긴 창이다. 있으면 이 동작은 끝난다. */
  left?: Dialog;
  /** 남긴 창이 뜬 탭이다. */
  private leftTabId?: string;
  /** 비서가 읽어도 되는 창이라 번호를 알려도 되는가. */
  private leftMine = false;
  /** 주소를 열기 전에 그 탭에 있던 문서의 번호다. 모르면 남긴 창을 새 문서의 것으로 보지 않는다. */
  leaving?: string;
  private tabId?: string;
  private others?: OtherTabs;
  private mine: (tabId: string, dialog: TabDialog) => boolean = () => false;
  /** 고른 탭에 물었는데 답이 없기 시작한 때다. 서버를 기다리는 이동 중에는 세지 않으려고 Infinity 를 둔다. */
  private silentSince?: number;
  private asking = false;
  private answered = false;
  /** 고른 탭을 막는다고 판단한 다른 탭의 창 번호다. */
  private readonly blocking = new Set<number>();
  private wake = () => {};
  private readonly ended = new AbortController();
  private readonly dialogs: OpenDialogs;
  private readonly stopped = new AbortController();
  private readonly failed = Promise.withResolvers<never>();
  private readonly unwatch: () => void;

  constructor(dialogs: OpenDialogs) {
    this.dialogs = dialogs;
    void this.failed.promise.catch(() => {});
    this.unwatch = dialogs.watch(() => this.check());
  }

  /** 닫지 않는 창이 뜨면 온다. 브라우저에 남은 일을 끊는 데 쓴다. */
  get signal(): AbortSignal {
    return this.stopped.signal;
  }

  /**
   * 고른 탭의 창을 이제부터 처리하고, 이미 떠 있던 alert 가 닫힐 때까지 기다린다.
   *
   * @param tabId 동작이 고른 탭
   * @param mine 비서가 읽어도 되고 글을 전할 수 있는 창인가. 창이 뜬 순간에 본다. 아니면 alert 도 닫지 않고, 떠 있다는 사실만 글 없이 알린다
   * @param others 고른 탭의 답을 막을 수 있는 다른 탭들. 그 창은 고른 탭이 막혔다고 판단한 뒤에만 처리한다
   */
  async start(
    tabId: string,
    mine: (tabId: string, dialog: TabDialog) => boolean,
    signal: AbortSignal,
    others?: OtherTabs,
  ): Promise<void> {
    this.tabId = tabId;
    this.mine = mine;
    this.others = others;
    this.answered = false;
    this.check();
    while (!this.left && this.waits()) {
      signal.throwIfAborted();
      if (others?.wait === "judge") this.judge();
      const changed = Promise.withResolvers<void>();
      const wake = () => changed.resolve();
      this.wake = wake;
      signal.addEventListener("abort", wake, { once: true });
      const again = setTimeout(wake, LOOK_AGAIN_MS);
      try {
        await this.race(changed.promise);
      } finally {
        clearTimeout(again);
        signal.removeEventListener("abort", wake);
      }
    }
    if (this.left) throw this.failure();
  }

  private waits(): boolean {
    if (this.closing.size) return true;
    if (this.dialogs.current(this.tabId!)) return true;
    return !!this.others?.wait && !this.answered && this.elsewhere().length > 0;
  }

  /** 다른 탭에 떠 있는 창이다. */
  private elsewhere(): [string, TabDialog][] {
    return (this.others?.tabs ?? []).flatMap((id) => {
      const dialog = this.dialogs.current(id);
      return dialog ? [[id, dialog] as [string, TabDialog]] : [];
    });
  }

  /** 다른 탭에 창이 떠 있는 동안 고른 탭이 답하는지 지켜본다. 판단은 judge 가 한다. */
  private async ask(): Promise<void> {
    if (this.asking) return;
    this.asking = true;
    const { signal } = this.ended;
    while (!signal.aborted && this.elsewhere().length) {
      this.silentSince = this.dialogs.moving(this.tabId!)
        ? Infinity
        : performance.now();
      // 끊긴 연결 같은 실패는 막힌 것이 아니다. 이어지는 동작이 알린다
      await this.others!.answered(signal).catch(() => {});
      this.silentSince = undefined;
      this.answered = true;
      this.wake();
      await pause(ASK_AGAIN_MS, undefined, { ref: false });
    }
    this.asking = false;
  }

  /**
   * 고른 탭이 답하지 않고 있으면 다른 탭의 창에 막힌 것으로 보고 그 창을 처리한다.
   * 오래 걸리는 이동과 누르기도 잠시 답하지 않는다. 멀쩡한 동작을 끊지 않게, 읽기를 시작할 때와 동작이 실패로 끝나려는 때에만 부른다.
   */
  judge(): void {
    if (
      this.silentSince === undefined ||
      performance.now() - this.silentSince < SILENT_MS ||
      this.dialogs.moving(this.tabId!)
    )
      return;
    for (const [, dialog] of this.elsewhere()) this.blocking.add(dialog.id);
    this.check();
  }

  private check() {
    if (this.ended.signal.aborted || !this.tabId) return;
    // 서버의 응답을 기다리는 동안 답이 없던 시간은 빼고 센다
    if (this.silentSince !== undefined && this.dialogs.moving(this.tabId))
      this.silentSince = Infinity;
    else if (this.silentSince === Infinity)
      this.silentSince = performance.now();
    const elsewhere = this.elsewhere();
    if (elsewhere.length) void this.ask();
    const own = this.dialogs.current(this.tabId);
    for (const [id, dialog] of [
      ...(own ? [[this.tabId, own] as const] : []),
      ...elsewhere.filter(([, { id }]) => this.blocking.has(id)),
    ]) {
      // 서비스가 창 목록을 다시 받으면 같은 창이 새 객체로 온다. 번호로 비교한다
      if (
        this.left ||
        this.closing.has(dialog.id) ||
        this.closed.some((each) => each.id === dialog.id)
      )
        continue;
      if (!this.mine(id, dialog)) {
        this.leave(id, { ...dialog, message: "" });
        continue;
      }
      if (
        dialog.kind !== "alert" ||
        this.closed.length + this.closing.size >= MAX_ALERTS
      ) {
        // 먼저 남긴 창이 읽으면 안 되는 창이면 그 번호를 알리지 않는다
        this.leftMine ||= !this.left;
        this.leave(id, described(dialog));
        continue;
      }
      this.closing.set(dialog.id, { tabId: id, dialog });
      const done = this.dialogs.dismiss(id, dialog).then((ok) => {
        this.closing.delete(dialog.id);
        this.dismissing.delete(done);
        // 사람이 보고 있는 탭이면 시작 프로세스가 거절한다. 그 사이 사람이 닫았으면 이미 없다
        if (ok) this.closed.push(dialog);
        else this.leaveIfOpen(id, dialog);
        this.wake();
      });
      this.dismissing.add(done);
    }
    this.wake();
  }

  /** 지금 탭이 다른 탭의 창에 막혀 끝났으면 그 탭들이다. */
  get blocked(): Blocked | undefined {
    if (!this.others?.leads || !this.leftTabId || this.leftTabId === this.tabId)
      return;
    return {
      tabId: this.tabId!,
      askingTabId: this.leftTabId,
      tabs: this.others.tabs,
    };
  }

  /** 비서가 닫았거나 닫는 중인 alert 가 있는가. */
  get touched(): boolean {
    return this.closed.length + this.closing.size > 0;
  }

  /** 닫는 중인 alert 의 답을 기다린다. 결과를 적기 전에 부른다. 답이 오지 않으면 남은 창으로 적는다. */
  async settle(): Promise<void> {
    if (!this.closing.size) return;
    await Promise.race([Promise.all(this.dismissing), pause(SETTLE_MS)]);
    for (const { tabId, dialog } of this.closing.values())
      this.leaveIfOpen(tabId, dialog);
  }

  private leaveIfOpen(tabId: string, dialog: Dialog) {
    if (this.dialogs.current(tabId)?.id === dialog.id)
      this.leave(tabId, dialog);
  }

  private leave(tabId: string, dialog: Dialog) {
    if (this.left) return;
    this.left = dialog;
    this.leftTabId = tabId;
    this.failed.reject(this.failure());
    this.stopped.abort();
  }

  private failure() {
    return new ScreenFailure("dialog_open", this.detail());
  }

  /** 렌더러의 답을 기다리되 닫지 않는 창이 뜨면 바로 끝낸다. */
  race<T>(work: Promise<T>): Promise<T> {
    void work.catch(() => {});
    return Promise.race([work, this.failed.promise]);
  }

  /** 응답에 붙이는 선택 칸이다. 창이 없었으면 비어 있다. */
  report(): { dialog?: DialogView; dialogs?: DialogView[] } {
    const { left, leftTabId: tabId } = this;
    // alert 는 답이 하나뿐이라 비서가 답하지 않는다
    const numbered = this.leftMine && left && left.kind !== "alert";
    return {
      ...(left
        ? {
            dialog: {
              ...(numbered
                ? {
                    id: left.id,
                    tabId,
                    truncated: !!left.truncated,
                    url: left.pageUrl,
                    ...(this.leaving &&
                    left.loader &&
                    left.loader !== this.leaving &&
                    tabId === this.tabId
                      ? { arrived: true }
                      : {}),
                  }
                : {}),
              ...view(left),
            },
          }
        : {}),
      ...(this.closed.length ? { dialogs: this.closed.map(view) } : {}),
    };
  }

  /** 실패 응답에 붙이는 칸이다. 글을 어느 탭에서 봤는지도 담아 Control Plane 이 지킬 탭의 글을 버리게 한다. */
  detail(): { tabId?: string; dialog?: DialogView; dialogs?: DialogView[] } {
    const report = this.report();
    return Object.keys(report).length ? { tabId: this.tabId, ...report } : {};
  }

  /** 닫은 alert 와 남긴 창은 실패에도 담는다. 닫은 글을 잃으면 비서가 까닭을 알 수 없다. */
  async explain(error: unknown): Promise<unknown> {
    this.judge();
    await this.settle();
    // 시작한 단계가 있을 수 있는 실패를 아무것도 하지 않은 dialog_open 으로 바꾸지 않는다
    if (!(error instanceof ScreenFailure)) return error;
    if (this.left) return this.failure();
    if (this.closed.length)
      return new ScreenFailure(error.code, {
        ...this.detail(),
        ...error.detail,
      });
    return error;
  }

  end(): void {
    this.ended.abort();
    this.unwatch();
  }
}

/**
 * 화면을 다루는 손에 확인 창 처리를 붙인다. 닫지 않는 창이 뜨면 기다림 상한을 채우지 않고 그 단계를 끝낸다.
 * alert 를 닫았으면 다음 단계의 읽기를 막아 거기서 멈춘다. 비서가 그 글을 보지 않고 정한 누르기를 이어서 하지 않는다.
 */
export function guardedDriver(
  driver: ActDriver,
  dialogs: DialogGuard,
): ActDriver {
  const unseen = () => {
    if (dialogs.touched) throw new Error("dialog");
  };
  return {
    read: async () => {
      unseen();
      const value = await dialogs.race(driver.read());
      // 읽는 도중 뜬 alert 는 닫힌 뒤에야 렌더러가 답한다. 그 읽기로 다음 누르기를 하면 비서가 글을 보지 못한다
      unseen();
      return value;
    },
    click: (...args) => dialogs.race(driver.click(...args)),
    focus: (...args) => dialogs.race(driver.focus(...args)),
    insert: (...args) => dialogs.race(driver.insert(...args)),
    command: (...args) => dialogs.race(driver.command(...args)),
    goto: (...args) => dialogs.race(driver.goto(...args)),
    upload: (...args) => dialogs.race(driver.upload(...args)),
  };
}
