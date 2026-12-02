"use client";

import { useEffect } from "react";

/** 글을 쓰는 칸이다. 누르면 휴대폰 키보드가 올라온다 */
const EDITABLE =
  'textarea, input:not([type="checkbox"]):not([type="radio"]):not([type="button"]):not([type="submit"]):not([type="file"]):not([type="range"])';

/** 보이는 화면이 창보다 이만큼 줄면 키보드가 올라온 것으로 본다. 주소창이 접히고 펴지는 차이보다 크다 */
const KEYBOARD_MIN_HEIGHT = 120;

function keyboardOpen(viewport: VisualViewport): boolean {
  const active = document.activeElement;
  const editing =
    active instanceof HTMLElement &&
    (active.isContentEditable || active.matches(EDITABLE));
  return editing && window.innerHeight - viewport.height > KEYBOARD_MIN_HEIGHT;
}

/**
 * 휴대폰 키보드가 올라와 있는 동안 화면 틀을 보이는 화면(`visualViewport`)에 맞춘다(single-chat-ui design 「화면 틀(PR1)」).
 *
 * 아이폰 Safari 는 `interactive-widget=resizes-content` 를 따르지 않아 키보드가 올라와도 창(`h-dvh`)이 줄지 않고,
 * 화면 아래의 탭 바가 키보드 뒤에 가린다. 글 칸에 초점이 있고 보이는 화면이 창보다 120px 넘게 줄었으면 `<html>` 에
 * `data-keyboard="open"` 과 보이는 화면의 높이와 위치를 CSS 변수로 둔다. `globals.css` 가 그동안 body 를 그 자리에 고정해
 * 탭 바가 키보드 바로 위에, 입력창이 그 위에 온다. 창이 함께 주는 안드로이드 Chrome 과 키보드가 없는 PC 는 조건이
 * 맞지 않아 그대로다. React 상태를 바꾸지 않으므로 입력창이 다시 그려지지 않는다.
 */
export function useKeyboardViewport(): void {
  useEffect(() => {
    const viewport = window.visualViewport;
    if (!viewport) return;
    const root = document.documentElement;
    const update = () => {
      if (!keyboardOpen(viewport)) {
        delete root.dataset.keyboard;
        root.style.removeProperty("--keyboard-viewport-height");
        root.style.removeProperty("--keyboard-viewport-top");
        return;
      }
      root.dataset.keyboard = "open";
      root.style.setProperty(
        "--keyboard-viewport-height",
        `${viewport.height}px`,
      );
      root.style.setProperty(
        "--keyboard-viewport-top",
        `${viewport.offsetTop}px`,
      );
    };
    // 초점이 다른 칸으로 옮겨 가는 중에는 activeElement 가 잠깐 body 다. 옮긴 뒤에 다시 본다.
    const later = () => window.requestAnimationFrame(update);
    document.addEventListener("focusin", update);
    document.addEventListener("focusout", later);
    viewport.addEventListener("resize", update);
    // 아이폰은 키보드를 올리며 보이는 화면을 아래로 민다. 민 만큼(offsetTop) 따라간다.
    viewport.addEventListener("scroll", update);
    return () => {
      document.removeEventListener("focusin", update);
      document.removeEventListener("focusout", later);
      viewport.removeEventListener("resize", update);
      viewport.removeEventListener("scroll", update);
      delete root.dataset.keyboard;
      root.style.removeProperty("--keyboard-viewport-height");
      root.style.removeProperty("--keyboard-viewport-top");
    };
  }, []);
}
