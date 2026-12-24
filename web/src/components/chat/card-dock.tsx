"use client";

import {
  useEffect,
  useLayoutEffect,
  useRef,
  useSyncExternalStore,
  type ReactNode,
} from "react";
import { createPortal } from "react-dom";

/** 옮기는 동안 풀린 초점과 글자 고른 자리다. */
type HeldFocus = {
  element: HTMLElement;
  selection: [start: number, end: number] | null;
};

type Berth = {
  /** 카드를 그려 두는 요소다. 자리를 옮길 때 이 요소를 통째로 옮긴다 */
  host: HTMLElement;
  /** 지금 화면에 있는 자리다. 마지막에 생긴 자리에 카드를 둔다 */
  slots: HTMLElement[];
  focus: HeldFocus | null;
};

/**
 * 대화 안에서 자리를 옮기는 카드를 다시 만들지 않고 옮긴다. 카드는 대화 화면의 한 곳(`DockedCard`)에서 그리고, 답 아래나 맡긴 일 카드
 * 안에는 빈 자리(`CardSlot`)만 둔다. 자리가 바뀌면 카드가 든 요소만 새 자리로 옮기므로 카드 안의 입력 값과 열린 입력창이 컴포넌트 상태에
 * 그대로 남는다(rule-61).
 *
 * <p>여기에는 요소와 옮기는 순간의 초점만 두고 넣던 값은 두지 않는다. 카드를 그릴 자리가 하나도 없으면 카드를 지워 값도 함께 버린다.
 */
export class CardDock {
  private readonly berths = new Map<string, Berth>();
  private readonly listeners = new Set<() => void>();

  readonly subscribe = (listener: () => void) => {
    this.listeners.add(listener);
    return () => void this.listeners.delete(listener);
  };

  placed(id: string): boolean {
    return (this.berths.get(id)?.slots.length ?? 0) > 0;
  }

  host(id: string): HTMLElement {
    return this.berth(id).host;
  }

  /** 자리가 생겼다. 카드를 그 자리로 옮긴다. 돌려준 함수는 자리가 사라지기 직전에 부른다. */
  enter(id: string, slot: HTMLElement): () => void {
    const berth = this.berth(id);
    berth.slots.push(slot);
    this.move(berth, slot);
    this.notify();
    return () => {
      // 요소가 문서에서 빠지면 초점이 풀리므로 빠지기 전에 적어 둔다
      berth.focus ??= focusIn(berth.host);
      berth.slots = berth.slots.filter((item) => item !== slot);
      const rest = berth.slots.at(-1);
      if (rest && berth.host.parentElement === slot) this.move(berth, rest);
      this.notify();
    };
  }

  /** 카드를 지운 뒤 부른다. 요소와 적어 둔 초점을 버린다. */
  leave(id: string) {
    if (!this.placed(id)) this.berths.delete(id);
  }

  private move(berth: Berth, slot: HTMLElement) {
    const focus = berth.focus ?? focusIn(berth.host);
    berth.focus = null;
    slot.append(berth.host);
    if (focus) restoreFocus(focus);
  }

  private berth(id: string): Berth {
    let berth = this.berths.get(id);
    if (!berth) {
      berth = { host: document.createElement("div"), slots: [], focus: null };
      this.berths.set(id, berth);
    }
    return berth;
  }

  private notify() {
    for (const listener of this.listeners) listener();
  }
}

function focusIn(host: HTMLElement): HeldFocus | null {
  const element = document.activeElement;
  if (!(element instanceof HTMLElement) || !host.contains(element)) return null;
  const selection =
    element instanceof HTMLInputElement &&
    element.selectionStart !== null &&
    element.selectionEnd !== null
      ? ([element.selectionStart, element.selectionEnd] as [number, number])
      : null;
  return { element, selection };
}

/** 그사이 사람이 다른 곳에 초점을 두었으면 빼앗지 않는다. */
function restoreFocus({ element, selection }: HeldFocus) {
  if (!element.isConnected || document.activeElement !== document.body) return;
  element.focus({ preventScroll: true });
  if (selection && element instanceof HTMLInputElement)
    element.setSelectionRange(...selection);
}

/** 카드가 놓일 빈 자리다. */
export function CardSlot({ dock, id }: { dock: CardDock; id: string }) {
  const slot = useRef<HTMLDivElement>(null);
  useLayoutEffect(
    () => (slot.current ? dock.enter(id, slot.current) : undefined),
    [dock, id],
  );
  return <div ref={slot} data-card-slot={id} />;
}

/** 카드를 그린다. 자리가 바뀌어도 이 컴포넌트는 같은 곳에 남아 카드가 새로 만들어지지 않는다. */
export function DockedCard({
  dock,
  id,
  children,
}: {
  dock: CardDock;
  id: string;
  children: ReactNode;
}) {
  // 자리가 한 커밋 안에서 사라지고 생기면 값이 그대로라 카드를 지우지 않는다
  const placed = useSyncExternalStore(
    dock.subscribe,
    () => dock.placed(id),
    () => false,
  );
  useEffect(() => {
    if (!placed) return;
    return () => dock.leave(id);
  }, [dock, id, placed]);
  return placed ? createPortal(children, dock.host(id)) : null;
}
