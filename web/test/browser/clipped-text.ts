import type { Page } from "../../node_modules/@playwright/test/index.js";

/**
 * 잘려도 되는 글자다. 사용자가 정한 이름처럼 길이를 모르는 글만 둔다. 메뉴 이름과 단추 글자는 넣지 않는다.
 */
export const CLIP_EXCEPTIONS: { selector: string; reason: string }[] = [
  {
    selector: '[data-testid="connector-card"] [data-slot="card-title"]',
    reason:
      "서비스가 정한 이름이라 길이를 모른다. 버전과 한 줄에 두고 말줄이며 `title` 로 전체를 읽는다",
  },
  {
    selector: '[data-testid="reply-box"] .line-clamp-2',
    reason:
      "원래 메시지의 글이라 길이를 모른다. 두 줄만 미리 보이고 상자를 누르면 원래 메시지로 간다",
  },
];

/**
 * 메뉴 이름과 화면 제목, 단추 글자 가운데 다 보이지 않는 것을 찾는다. 글자가 놓인 자리를 글자마다 재므로 말줄임(`…`)과 잘라 낸 줄, 단추
 * 밖으로 나간 글자를 모두 잡는다. 스크롤해 볼 수 있는 상자는 잘린 것으로 보지 않는다.
 */
export function clippedText(page: Page, scope = "body"): Promise<string[]> {
  return page.evaluate(
    ({ scope, exceptions }) => {
      const SELECTOR =
        "a[href], button, summary, [role=button], [role=menuitem], [role=menuitemradio], [role=tab], label, h1, h2";
      /** 소수점 자리의 배치와 글꼴의 옆 여백만큼은 봐준다. */
      const SLACK = 1.5;
      const hides = (value: string) => value === "hidden" || value === "clip";
      const scrolls = (value: string) => value === "auto" || value === "scroll";
      const inHiddenBox = (element: Element | null): boolean =>
        element !== null &&
        ((element.clientWidth <= 1 &&
          getComputedStyle(element).position === "absolute" &&
          hides(getComputedStyle(element).overflowX)) ||
          inHiddenBox(element.parentElement));
      const describe = (control: Element, text: string, why: string) =>
        `${control.tagName.toLowerCase()} "${text.trim().slice(0, 30)}" ${why}`;

      const problems = new Set<string>();
      for (const control of document.querySelectorAll(
        `${scope} :is(${SELECTOR})`,
      )) {
        if (!control.checkVisibility({ visibilityProperty: true })) continue;
        if (exceptions.some((selector) => control.closest(selector))) continue;
        const walker = document.createTreeWalker(control, NodeFilter.SHOW_TEXT);
        for (let node = walker.nextNode(); node; node = walker.nextNode()) {
          const text = node.textContent ?? "";
          const parent = node.parentElement!;
          if (!text.trim() || !parent.checkVisibility()) continue;
          // 낭독기만 읽는 글은 1px 상자에 둔다. 폭에 따라 숨기는 것도 있어 이름이 아니라 크기로 본다.
          if (inHiddenBox(parent)) continue;
          if (exceptions.some((selector) => parent.closest(selector))) continue;
          const range = document.createRange();
          range.selectNodeContents(node);
          const line = range.getBoundingClientRect();
          if (line.width === 0) continue;

          const box = control.getBoundingClientRect();
          if (
            getComputedStyle(control).display !== "inline" &&
            (line.right > box.right + SLACK || line.left < box.left - SLACK)
          )
            problems.add(describe(control, text, "단추 밖으로 나간다"));

          // 스크롤하는 상자를 만나면 그 방향은 밀어서 볼 수 있으므로 더 바깥을 보지 않는다.
          let [checkX, checkY] = [true, true];
          // 글자의 줄 상자는 글자보다 크다. 줄 상자의 4분의 1 넘게 가려야 글자가 잘린다.
          const spare = range.getClientRects()[0].height / 4;
          for (
            let around: Element | null = parent;
            around && around !== document.body;
            around = around.parentElement
          ) {
            const style = getComputedStyle(around);
            if (style.display === "inline") continue;
            const edge = around.getBoundingClientRect();
            if (
              checkX &&
              hides(style.overflowX) &&
              (line.right > edge.right + SLACK || line.left < edge.left - SLACK)
            )
              problems.add(describe(control, text, "가로로 잘린다"));
            if (
              checkY &&
              hides(style.overflowY) &&
              (line.bottom > edge.bottom + spare || line.top < edge.top - spare)
            )
              problems.add(describe(control, text, "세로로 잘린다"));
            checkX &&= !scrolls(style.overflowX);
            checkY &&= !scrolls(style.overflowY);
          }
          // 고정된 자리(메뉴)는 스크롤해도 보이지 않으므로 창 밖으로 나간 글자도 잘린 것이다.
          if (checkX && (line.left < -SLACK || line.right > innerWidth + SLACK))
            problems.add(describe(control, text, "창 밖으로 나간다"));
        }
      }
      return [...problems].sort();
    },
    { scope, exceptions: CLIP_EXCEPTIONS.map(({ selector }) => selector) },
  );
}
