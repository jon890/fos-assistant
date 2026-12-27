"use client";

import {
  useEffect,
  useLayoutEffect,
  useRef,
  useSyncExternalStore,
  type ReactNode,
} from "react";
import { createPortal } from "react-dom";

/** 빈 자리에 카드가 그려져 높이가 생겼다는 메시지 목록 사건이다. `usePageAnchors` 가 맨 아래를 따라가는 중이면 다시 맞춘다 */
export const CARD_PLACED_EVENT = "chat-card-placed";
/** 옮긴 카드의 초점 있는 칸을 보여 달라는 메시지 목록 사건이다. 대상은 그 칸이다. `usePageAnchors` 가 화면 밖일 때만 옮긴다 */
export const CARD_FOCUS_EVENT = "chat-card-focus";
/** 따라가는 카드(`CardDock.follow`)가 새 자리로 옮겨졌다는 메시지 목록 사건이다. 대상은 카드가 든 요소다. `usePageAnchors` 가 그 카드를 보인다 */
export const CARD_MOVED_EVENT = "chat-card-moved";

/** 옮긴 뒤 초점을 되돌리고 카드나 칸을 보이게 맞추는 시간(ms)이다. 펼쳐지며 나타나는 카드는 그동안 초점을 받지 못하고 높이도 자란다. 뒤에 있는 탭은 그리지 않아 펼쳐지지도 않으므로 처음 그릴 때부터 센다 */
const SETTLE_MS = 600;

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
  /** 화면이 따라가는 카드의 번호와 새로 뜬 카드인지, 사람이 움직이는지 듣는 것을 멈추는 손잡이다 */
  private followed: {
    id: string;
    fresh: boolean;
    person: AbortController;
  } | null = null;
  /** 카드의 첫 자리를 정하는 목록을 다 받았는가 */
  private settled = false;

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
    // 첫 자리에 놓일 때는 카드가 아직 그려지지 않았고, 그려지면서 카드의 이동 신호가 화면을 옮긴다
    if (this.followed?.id === id && berth.host.hasChildNodes())
      reveal(berth.host);
    this.notify();
    return () => {
      berth.slots = berth.slots.filter((item) => item !== slot);
      // 카드가 이미 다른 자리로 갔으면 초점도 그대로다. 적어 두면 다음에 옮길 때 지난 칸으로 되돌린다
      if (berth.host.parentElement === slot) {
        // 요소가 문서에서 빠지면 초점이 풀리므로 빠지기 전에 적어 둔다
        berth.focus = focusIn(berth.host);
        const rest = berth.slots.at(-1);
        if (rest) this.move(berth, rest);
      }
      this.notify();
    };
  }

  /** 카드를 지운 뒤 부른다. 요소와 적어 둔 초점을 버린다. */
  leave(id: string) {
    if (!this.placed(id)) this.berths.delete(id);
  }

  /**
   * 화면을 이 카드로 옮겼다. 첫 자리가 정해질 때까지(`settle`) 카드가 옮겨지면 화면도 따라간다. 카드가 다시 만들어지지 않아 카드의 이동 신호는
   * 옮긴 자리에서 다시 돌지 않는다. 대화를 보는 중에 새로 뜬 카드(`fresh`)는 목록을 이미 다 받은 뒤라 목록을 기다리지 않고 옮겨질 때마다 따라간다. 그사이 사람이 스크롤하거나 누르거나 글쇠를 치면 그만둔다.
   */
  follow(id: string, fresh = false) {
    this.unfollow();
    if (this.settled && !fresh) return;
    const person = new AbortController();
    this.followed = { id, fresh, person };
    onPerson([...PERSON_MOVES, "keydown"], () => this.unfollow(), person);
  }

  unfollow() {
    this.followed?.person.abort();
    this.followed = null;
  }

  /** 첫 자리를 정하는 목록을 다 받았는지 알린다. 받은 목록으로 카드를 옮긴 뒤에 부른다. */
  settle(settled: boolean) {
    this.settled = settled;
    if (settled && !this.followed?.fresh) this.unfollow();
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

/** 사람이 화면을 옮기거나 누르는 사건이다. */
export const PERSON_MOVES = ["pointerdown", "wheel", "touchstart"];

/** 그 사건이 오면 `act` 를 부른다. `until` 을 끊으면 듣기를 멈춘다. */
export function onPerson(
  types: string[],
  act: () => void,
  until: AbortController,
) {
  for (const type of types)
    window.addEventListener(type, act, {
      capture: true,
      passive: true,
      signal: until.signal,
    });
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

/**
 * 옮긴 카드를 화면에 보인다. 맡긴 일 카드가 펼쳐지며 나타나면 처음에는 높이가 거의 없어, 한 번만 맞추면 자란 카드가 화면 밖에 남는다. 그래서
 * 잠깐 되풀이하고, 그사이 사람이 움직이면 바로 그만둔다.
 */
function reveal(host: HTMLElement) {
  let until: number | null = null;
  const person = new AbortController();
  onPerson([...PERSON_MOVES, "keydown"], () => person.abort(), person);
  const show = () => {
    // 초점이 카드 안에 있으면 `restoreFocus` 가 그 칸을 보인다
    if (!person.signal.aborted && !host.contains(document.activeElement))
      host.dispatchEvent(new Event(CARD_MOVED_EVENT, { bubbles: true }));
  };
  const settle = () => {
    until ??= performance.now() + SETTLE_MS;
    if (person.signal.aborted) return;
    if (!host.isConnected || performance.now() > until) return person.abort();
    show();
    window.requestAnimationFrame(settle);
  };
  // 이번 그리기의 스크롤 맞춤이 끝난 바로 뒤에 알린다. 먼저 알리면 목록이 따라가기를 멈춘 것으로 보고 「새 메시지」 단추를 켠다
  queueMicrotask(show);
  window.requestAnimationFrame(settle);
}

/**
 * 풀린 초점을 되돌리고 그 칸을 화면에 보인다. 펼쳐지며 나타나는 맡긴 일 카드 안은 처음 몇 프레임 동안 초점을 받지 못하고 높이도 바뀌므로 잠깐
 * 되풀이한다. 그사이 사람이 다른 곳에 초점을 두거나 화면을 누르거나 스크롤하면 바로 그만둔다.
 */
function restoreFocus({ element, selection }: HeldFocus) {
  let until: number | null = null;
  const person = new AbortController();
  onPerson(PERSON_MOVES, () => person.abort(), person);
  /** 되돌렸거나 더 해 볼 수 있으면 참이다 */
  const refocus = () => {
    if (person.signal.aborted || !element.isConnected) return false;
    if (document.activeElement === element) return true;
    if (document.activeElement !== document.body) return false;
    element.focus({ preventScroll: true });
    if (
      document.activeElement === element &&
      selection &&
      element instanceof HTMLInputElement
    )
      element.setSelectionRange(...selection);
    return true;
  };
  const settle = () => {
    until ??= performance.now() + SETTLE_MS;
    if (!refocus() || performance.now() > until) return person.abort();
    if (document.activeElement === element)
      element.dispatchEvent(new Event(CARD_FOCUS_EVENT, { bubbles: true }));
    window.requestAnimationFrame(settle);
  };
  refocus();
  // 메시지 목록이 이번 그리기의 스크롤을 맞춘 뒤에 본다
  window.requestAnimationFrame(settle);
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
  // 자리는 카드보다 한 번 먼저 그려져 그때 맞춘 스크롤에는 카드의 높이가 없다
  useLayoutEffect(() => {
    if (placed)
      dock
        .host(id)
        .dispatchEvent(new Event(CARD_PLACED_EVENT, { bubbles: true }));
  }, [dock, id, placed]);
  useEffect(() => {
    if (!placed) return;
    return () => dock.leave(id);
  }, [dock, id, placed]);
  return placed ? createPortal(children, dock.host(id)) : null;
}
