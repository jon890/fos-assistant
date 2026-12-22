// 화면 동작 하나가 도는 동안 사이트가 띄운 창(alert, confirm, prompt, beforeunload)을 처리한다.
// 창이 떠 있으면 렌더러가 답하지 않아 읽기와 누르기가 마감까지 멈춘다.
// alert 는 답이 하나뿐이라 닫고 글을 결과에 담는다. 나머지는 무엇을 고르든 사이트에 답하는 일이라 닫지 않고 곧바로 끝낸다.
// 취소도 답이다. "주문을 취소할까요?" 처럼 취소가 무엇을 뜻하는지는 사이트마다 다르다.

import { setTimeout as pause } from "node:timers/promises";
import type { ActDriver } from "./acts.ts";
import type { Dialog, OpenDialogs, TabDialog } from "./dialogs.ts";
import { ScreenFailure } from "./sites.ts";

/** 동작 하나가 닫는 alert 의 상한이다. 닫을 때마다 다시 띄우는 화면은 사람에게 넘긴다. */
export const MAX_ALERTS = 5;

/** 다른 탭의 창이 이 탭을 막지 않는다고 본 뒤 다시 물어볼 때까지의 시간이다. */
const ASK_AGAIN_MS = 500;

/** 결과에 담는 창이다. 글은 사이트가 쓴 것이라 화면 글처럼 믿지 않는 자료다. */
export type DialogView = { kind: string; message: string };

const view = ({ kind, message }: Dialog): DialogView => ({ kind, message });

export class DialogGuard {
  /** 이 동작이 닫은 alert 다. */
  readonly closed: Dialog[] = [];
  /** 닫지 않고 남긴 창이다. 있으면 이 동작은 끝난다. */
  left?: Dialog;
  private tabId?: string;
  private tabs: string[] = [];
  private mine: (tabId: string, dialog: TabDialog) => boolean = () => false;
  private answers: () => Promise<boolean> = async () => false;
  /** 다른 탭의 창 번호마다 고른 탭을 막는지 본 결과다. */
  private readonly others = new Map<number, "asking" | "free" | "blocking">();
  private wake = () => {};
  private ended = false;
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
   * 그 탭들의 창을 이제부터 처리하고, 이미 떠 있던 alert 가 닫힐 때까지 기다린다.
   *
   * @param tabId 동작이 고른 탭
   * @param tabs 그 탭의 답을 막을 수 있는 탭. 그 탭도 든다
   * @param mine 비서가 읽어도 되고 글을 전할 수 있는 창인가. 창이 뜬 순간에 본다. 아니면 alert 도 닫지 않고, 떠 있다는 사실만 글 없이 알린다
   * @param answers 고른 탭의 렌더러가 답하는가. 다른 탭의 창은 답하지 않을 때만 이 탭을 막은 것으로 본다
   */
  async start(
    tabId: string,
    tabs: string[],
    mine: (tabId: string, dialog: TabDialog) => boolean,
    signal: AbortSignal,
    answers: () => Promise<boolean> = async () => false,
  ): Promise<void> {
    this.tabId = tabId;
    this.answers = answers;
    this.tabs = tabs;
    this.mine = mine;
    this.check();
    while (!this.left && this.tabs.some((id) => this.waits(id))) {
      signal.throwIfAborted();
      const changed = Promise.withResolvers<void>();
      const wake = () => changed.resolve();
      this.wake = wake;
      signal.addEventListener("abort", wake, { once: true });
      try {
        await this.race(changed.promise);
      } finally {
        signal.removeEventListener("abort", wake);
      }
    }
    if (this.left) throw this.failure();
  }

  /** 고른 탭의 답을 막는지 아직 모르거나 막는 창이 그 탭에 떠 있는가. */
  private waits(id: string): boolean {
    const dialog = this.dialogs.current(id);
    return (
      !!dialog && (id === this.tabId || this.others.get(dialog.id) !== "free")
    );
  }

  /** 다른 탭의 창이 고른 탭을 막는가. 렌더러를 함께 쓰는지는 주소나 연 관계로 알 수 없어 고른 탭에 물어본다. */
  private blocks(tabId: string, { id }: Dialog): boolean {
    if (!this.others.has(id)) {
      this.others.set(id, "asking");
      void this.ask(tabId, id);
    }
    return this.others.get(id) === "blocking";
  }

  /** 막지 않던 창도 고른 탭이 그 창의 사이트로 이동하면 막는다. 창이 떠 있는 동안 다시 물어본다. */
  private async ask(tabId: string, id: number): Promise<void> {
    while (await this.answers()) {
      if (this.others.get(id) !== "free") {
        this.others.set(id, "free");
        this.check();
      }
      await pause(ASK_AGAIN_MS, undefined, { ref: false });
      if (this.ended || this.dialogs.current(tabId)?.id !== id) return;
    }
    this.others.set(id, "blocking");
    this.check();
  }

  private check() {
    if (this.ended) return;
    for (const id of this.tabs) {
      const dialog = this.dialogs.current(id);
      // 서비스가 창 목록을 다시 받으면 같은 창이 새 객체로 온다. 번호로 비교한다
      if (
        !dialog ||
        this.left ||
        this.closed.some((each) => each.id === dialog.id) ||
        (id !== this.tabId && !this.blocks(id, dialog))
      )
        continue;
      if (!this.mine(id, dialog)) {
        this.leave({ ...dialog, message: "" });
        continue;
      }
      if (dialog.kind !== "alert" || this.closed.length >= MAX_ALERTS) {
        this.leave(dialog);
        continue;
      }
      this.closed.push(dialog);
      void this.dialogs.dismiss(id, dialog).then((ok) => {
        // 사람이 보고 있는 탭이면 시작 프로세스가 거절한다. 그 사이 사람이 닫았으면 이미 없다
        if (ok || this.dialogs.current(id)?.id !== dialog.id) return;
        this.closed.splice(
          this.closed.findIndex((each) => each.id === dialog.id),
          1,
        );
        this.leave(dialog);
      });
    }
    this.wake();
  }

  private leave(dialog: Dialog) {
    if (this.left) return;
    this.left = dialog;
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
    return {
      ...(this.left ? { dialog: view(this.left) } : {}),
      ...(this.closed.length ? { dialogs: this.closed.map(view) } : {}),
    };
  }

  /** 실패 응답에 붙이는 칸이다. 글을 어느 탭에서 봤는지도 담아 Control Plane 이 지킬 탭의 글을 버리게 한다. */
  detail(): { tabId?: string; dialog?: DialogView; dialogs?: DialogView[] } {
    const report = this.report();
    return Object.keys(report).length ? { tabId: this.tabId, ...report } : {};
  }

  /** 닫은 alert 와 남긴 창은 실패에도 담는다. 닫은 글을 잃으면 비서가 까닭을 알 수 없다. */
  explain(error: unknown): unknown {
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
    // 늦게 온 답이 끝난 동작의 이름으로 창을 닫지 않게 한다
    this.ended = true;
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
  return {
    read: async () => {
      if (dialogs.closed.length) throw new Error("dialog");
      return dialogs.race(driver.read());
    },
    click: (...args) => dialogs.race(driver.click(...args)),
    focus: (...args) => dialogs.race(driver.focus(...args)),
    insert: (...args) => dialogs.race(driver.insert(...args)),
    command: (...args) => dialogs.race(driver.command(...args)),
    goto: (...args) => dialogs.race(driver.goto(...args)),
  };
}
