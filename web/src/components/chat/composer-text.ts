export const PASTE_ATTACHMENT_THRESHOLD = 4_000;
export const MAX_MESSAGE_LENGTH = 8_000;
export const PASTED_TEXT_FILENAME = "붙여넣은 글.txt";
export const MESSAGE_LENGTH_NOTICE = "메시지는 8,000자까지 보낼 수 있어요.";
export const PASTE_ATTACHMENT_HINT =
  "긴 글을 붙여 넣으면 파일로 보낼 수 있어요.";

/** 첨부로 바꾸지 못한 붙여넣은 글을 붙여 넣던 자리에 되돌린 입력값과 커서 위치다 */
export function insertPastedText(
  current: string,
  start: number,
  end: number,
  text: string,
): { value: string; caret: number } {
  return {
    value: current.slice(0, start) + text + current.slice(end),
    caret: start + text.length,
  };
}
