import { setTimeout as pause } from "node:timers/promises";

type Send = (
  method: string,
  params: Record<string, unknown>,
) => Promise<unknown>;

const KEY_INTERVAL_MS = 5;
const digits = "0123456789";
const shiftedDigits = ")!@#$%^&*(";
const punctuation = [
  ["`", "~", "Backquote", 192],
  ["-", "_", "Minus", 189],
  ["=", "+", "Equal", 187],
  ["[", "{", "BracketLeft", 219],
  ["]", "}", "BracketRight", 221],
  ["\\", "|", "Backslash", 220],
  [";", ":", "Semicolon", 186],
  ["'", '"', "Quote", 222],
  [",", "<", "Comma", 188],
  [".", ">", "Period", 190],
  ["/", "?", "Slash", 191],
  [" ", " ", "Space", 32],
] as const;

function characterKey(text: string) {
  if (text.length !== 1) return;
  if (/[a-z]/i.test(text)) {
    const upper = text.toUpperCase();
    return [text.toLowerCase(), `Key${upper}`, upper.charCodeAt(0)] as const;
  }
  const digit = digits.indexOf(text);
  const shifted = shiftedDigits.indexOf(text);
  const index = Math.max(digit, shifted);
  if (index >= 0) return [digits[index], `Digit${index}`, 48 + index] as const;
  const entry = punctuation.find(([a, b]) => text === a || text === b);
  if (entry) return [entry[0], entry[2], entry[3]] as const;
}

export function pressCharacter(send: Send, text: string) {
  const definition = characterKey(text);
  if (!definition) return;
  const [unmodifiedText, code, windowsVirtualKeyCode] = definition;
  const key = {
    key: text,
    code,
    windowsVirtualKeyCode,
    modifiers: text === unmodifiedText ? 0 : 8,
  };
  // text 가 있는 keyDown 은 Chromium 에서 keydown 뒤 keypress 를 만든다.
  return Promise.all([
    send("Input.dispatchKeyEvent", {
      ...key,
      type: "keyDown",
      text,
      unmodifiedText,
    }),
    send("Input.dispatchKeyEvent", { ...key, type: "keyUp" }),
  ]);
}

export async function typeText(
  send: Send,
  text: string,
  checkFocus: () => Promise<void>,
) {
  const parts = text.match(/[ -~]|[^ -~]+/gu) ?? [];
  for (const [i, part] of parts.entries()) {
    if (i > 0) await pause(KEY_INTERVAL_MS);
    await checkFocus();
    // 한글과 이모지 등 영어 키 배열로 표현할 수 없는 글자는 조합을 마친 글로 넣는다.
    // 줄바꿈과 탭도 글로 넣어 Enter 나 Tab 의 제출·초점 이동을 일으키지 않는다.
    await (pressCharacter(send, part) ??
      send("Input.insertText", { text: part }));
  }
}
