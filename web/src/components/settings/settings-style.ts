/**
 * 설정 화면의 카드 면이다. 본문을 바탕 그림이 비치지 않는 면에 둔다(ui-redesign 스펙 REQ1). 할 일 화면의 줄과 같은 면과 모서리다.
 */
export const SETTINGS_CARD = "rounded-lg border border-border bg-card p-4";

/**
 * 설정 화면의 단추 크기다. 768px 부터는 테마 팩이 정한 높이보다 0.5rem 낮고(물유리와 살구는 36px, 큰 글자는 44px), 그보다 좁으면 팩의 높이 그대로다.
 * 넓은 화면에서도 누르는 자리는 44px 로 넓힌다(ui-redesign 스펙 REQ2).
 */
export const SETTINGS_BUTTON =
  "touch-area md:h-[calc(var(--control-height)-0.5rem)]";
