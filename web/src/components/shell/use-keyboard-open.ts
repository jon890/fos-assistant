"use client";

import { useEffect, useState } from "react";

/** 글을 쓰는 칸이다. 누르면 휴대폰 키보드가 올라온다 */
const EDITABLE =
  'textarea, input:not([type="checkbox"]):not([type="radio"]):not([type="button"]):not([type="submit"]):not([type="file"]):not([type="range"])';

/** 보이는 화면이 창보다 이만큼 줄면 키보드가 올라온 것으로 본다. 주소창이 접히고 펴지는 차이보다 크다 */
const KEYBOARD_MIN_HEIGHT = 120;

function keyboardOpen(): boolean {
  const active = document.activeElement;
  const editing =
    active instanceof HTMLElement &&
    (active.isContentEditable || active.matches(EDITABLE));
  const viewport = window.visualViewport;
  if (!editing || !viewport) return false;
  return window.innerHeight - viewport.height > KEYBOARD_MIN_HEIGHT;
}

/**
 * 휴대폰 키보드가 올라와 있는지다(single-chat-ui design 「화면 틀(PR1)」). 글 칸에 초점이 있고 보이는 화면(`visualViewport`)의
 * 높이가 줄었으면 참이다. 아래 탭 바가 이 값으로 숨는다.
 */
export function useKeyboardOpen(): boolean {
  const [open, setOpen] = useState(false);
  useEffect(() => {
    const update = () => setOpen(keyboardOpen());
    // 초점이 다른 칸으로 옮겨 가는 중에는 activeElement 가 잠깐 body 다. 옮긴 뒤에 다시 본다.
    const later = () => window.requestAnimationFrame(update);
    const viewport = window.visualViewport;
    document.addEventListener("focusin", update);
    document.addEventListener("focusout", later);
    viewport?.addEventListener("resize", update);
    return () => {
      document.removeEventListener("focusin", update);
      document.removeEventListener("focusout", later);
      viewport?.removeEventListener("resize", update);
    };
  }, []);
  return open;
}
