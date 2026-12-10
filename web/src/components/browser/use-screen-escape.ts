"use client";

import { useEffect, useRef } from "react";

/**
 * 열린 넘겨받은 화면과 보기 화면의 쌓임과 Esc 다. 동작은 `docs/features/browser/handoff-screen/design.md` 의 「Esc 와 뒤로 가기」 가
 * 갖는다. 스펙 DECISION37 이 바뀌면 고칠 곳은 이 파일 하나다.
 *
 * <p>화면이 하나라도 열려 있으면 창의 붙잡기 단계에서 Esc 를 먼저 받아 맨 위(가장 나중에 연) 화면만 접고 사건을 멈춘다. 그래서 입력창에서
 * 누른 Esc 도 대화 화면의 처리기(도는 답 멈추기)에 닿지 않고 원격 페이지로도 가지 않는다. 화면 밖의 확인 창, 메뉴, 목록이 열려 있으면
 * 그 층이 Esc 를 받게 넘긴다.
 */

type Entry = { close: () => void };

const stack: Entry[] = [];

/** 화면 밖에서 열려 Esc 를 먼저 받아야 하는 층이다. 화면 껍데기 자신과 그 안의 것은 세지 않는다. */
const INNER_LAYERS = [
  '[role="dialog"][data-state="open"]',
  '[role="alertdialog"][data-state="open"]',
  '[role="menu"]',
  '[role="listbox"]',
].join(", ");

/** 이 Esc 로 맨 위 화면을 접는가. 조합 중인 글자의 Esc 와 다른 층이 열린 동안은 접지 않는다. */
export function escapeFolds(
  event: { key: string; isComposing: boolean },
  innerOpen: boolean,
): boolean {
  return event.key === "Escape" && !event.isComposing && !innerOpen;
}

/** 화면 껍데기 밖에 Esc 를 먼저 받을 층이 열려 있는가. */
export function innerLayerOpen(
  doc: Pick<Document, "querySelectorAll">,
): boolean {
  for (const element of doc.querySelectorAll(INNER_LAYERS)) {
    if (element.closest("[data-screen-stage]") === null) return true;
  }
  return false;
}

/** 화면을 쌓임에 올린다. 쌓임이 비었다 첫 화면이 오르면 참을 돌려줘 부르는 쪽이 처리기를 붙인다. */
export function pushScreen(entry: Entry): boolean {
  stack.push(entry);
  return stack.length === 1;
}

/** 화면을 쌓임에서 내린다. 쌓임이 비면 참을 돌려줘 부르는 쪽이 처리기를 뗀다. */
export function popScreen(entry: Entry): boolean {
  const index = stack.indexOf(entry);
  if (index !== -1) stack.splice(index, 1);
  return stack.length === 0;
}

/** 이 Esc 로 맨 위 화면만 접는다. 접었으면 참이고 부르는 쪽이 사건을 멈춘다. */
export function foldTop(
  event: { key: string; isComposing: boolean },
  innerOpen: boolean,
): boolean {
  const top = stack[stack.length - 1];
  if (!top || !escapeFolds(event, innerOpen)) return false;
  top.close();
  return true;
}

function onKeyDown(event: KeyboardEvent) {
  if (stack.length === 0) return;
  if (!foldTop(event, innerLayerOpen(document))) return;
  event.preventDefault();
  event.stopPropagation();
}

/** 열린 동안 이 화면을 쌓임에 올린다. Esc 는 맨 위 화면의 `onClose` 만 부른다. */
export function useScreenEscape(open: boolean, onClose: () => void): void {
  const latest = useRef(onClose);
  useEffect(() => {
    latest.current = onClose;
  });
  useEffect(() => {
    if (!open) return;
    const entry: Entry = { close: () => latest.current() };
    if (pushScreen(entry))
      window.addEventListener("keydown", onKeyDown, { capture: true });
    return () => {
      if (popScreen(entry))
        window.removeEventListener("keydown", onKeyDown, { capture: true });
    };
  }, [open]);
}
