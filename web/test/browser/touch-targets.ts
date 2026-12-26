import type { Page } from "../../node_modules/@playwright/test/index.js";

/** 누르는 자리를 44px 로 넓히지 않는 자리다. 새로 더할 때는 넓힐 수 없는 이유를 함께 적는다. */
export const TOUCH_EXCEPTIONS: { selector: string; reason: string }[] = [
  {
    selector:
      '[data-testid="task-progress"], [data-testid="status-line"], [data-testid="live-line"]',
    reason:
      "비서 이름 아래의 한 줄이다. 넓히면 바로 위의 이름 단추와 아래 대화를 덮는다",
  },
  {
    selector: 'nav[aria-label="문서 목록"] :is(a, summary)',
    reason: "개발 문서 목록이다. 넓은 화면은 한눈에 훑도록 줄을 붙여 둔다",
  },
  {
    selector: "article :is(p, li, td, th) a",
    reason: "개발 문서 본문의 링크다. 글 안의 링크라 줄 간격을 따른다",
  },
  {
    selector: '[aria-label="이 사진으로 답장"]',
    reason:
      "마우스를 올릴 때만 보이고 휴대폰은 길게 누르기 메뉴를 쓴다. 넓히면 사진을 여는 단추를 덮는다",
  },
];

/** 누르는 자리의 최소 크기다(docs/features/platform/ui-redesign/spec.md 의 REQ2). */
const TOUCH_SIZE = 44;

export type TouchProblem = {
  /** `small` 은 눌리는 자리가 작은 것, `covered` 는 이웃의 넓힌 자리가 보이는 단추를 덮은 것이다. */
  kind: "small" | "covered";
  target: string;
  detail: string;
};

/**
 * 화면에 보이는 단추, 링크, 입력 칸이 실제로 눌리는 크기를 잰다. 요소의 크기나 CSS 값이 아니라 그 자리를 눌렀을 때 무엇이
 * 받는지(`elementFromPoint`)로 재므로, 잘리거나 다른 것에 덮인 자리는 세지 않는다.
 *
 * <p>글 안에 섞인 링크는 재지 않는다. 줄 간격이 자리를 정하고, 넓히면 위아래 줄의 링크를 덮는다(WCAG 2.5.8 의 예외).
 */
export function touchProblems(
  page: Page,
  scope = "body",
): Promise<TouchProblem[]> {
  return page.evaluate(
    ({ scope, min, exceptions }) => {
      const SELECTOR =
        "a[href], button, summary, select, textarea, input:not([type=hidden]), [role=button], [role=menuitem], [role=menuitemradio], [role=tab]";
      // 막힌 단추도 풀리면 눌리므로 함께 잰다. 막힌 동안에는 pointer-events 가 꺼져 있다.
      const style = document.createElement("style");
      style.textContent =
        ":disabled, [data-disabled] { pointer-events: auto !important; }";
      document.head.append(style);

      const nameOf = (el: Element) =>
        `${el.tagName.toLowerCase()} "${(
          el.getAttribute("aria-label") ||
          el.textContent?.trim() ||
          el.getAttribute("name") ||
          el.getAttribute("placeholder") ||
          el.getAttribute("type") ||
          ""
        )
          .replace(/\s+/g, " ")
          .slice(0, 40)}"`;

      /** 체크 상자와 고르는 단추는 감싼 이름표를 눌러도 되므로 이름표가 누르는 자리다. */
      const targetOf = (el: Element): Element =>
        el instanceof HTMLInputElement ? (el.closest("label") ?? el) : el;

      const isInlineLink = (el: Element) => {
        if (el.tagName !== "A" || getComputedStyle(el).display !== "inline")
          return false;
        // 같은 줄에 놓이는 글만 본다. 위아래 문단은 줄 간격이 아니라 간격으로 떨어뜨릴 수 있다.
        return [...(el.parentElement?.childNodes ?? [])].some(
          (node) =>
            node !== el &&
            Boolean(node.textContent?.trim()) &&
            (!(node instanceof Element) ||
              getComputedStyle(node).display.startsWith("inline")),
        );
      };

      const isVisible = (el: Element) => {
        const box = el.getBoundingClientRect();
        // 화면 읽기에만 보이는 요소는 자신이나 바깥 상자를 1px 로 줄여 자른다.
        for (let up = el.parentElement; up; up = up.parentElement) {
          const outer = up.getBoundingClientRect();
          if (
            outer.width <= 1 &&
            outer.height <= 1 &&
            getComputedStyle(up).overflow === "hidden"
          )
            return false;
        }
        return (
          box.width > 2 &&
          box.height > 2 &&
          el.checkVisibility({
            opacityProperty: true,
            visibilityProperty: true,
          })
        );
      };

      const targets = [
        ...new Set(
          [...document.querySelectorAll(`:is(${scope}) :is(${SELECTOR})`)]
            .filter((el) => !isInlineLink(el) && !el.matches(exceptions))
            .map(targetOf),
        ),
      ].filter(isVisible);

      const ownerAt = (x: number, y: number) => {
        for (
          let el: Element | null = document.elementFromPoint(x, y);
          el;
          el = el.parentElement
        )
          if (targets.includes(el)) return el;
        return null;
      };

      const problems: {
        kind: "small" | "covered";
        target: string;
        detail: string;
      }[] = [];
      for (const el of targets) {
        el.scrollIntoView({
          block: "center",
          inline: "nearest",
          behavior: "instant",
        });
        const box = el.getBoundingClientRect();
        const cx = box.x + box.width / 2;
        const cy = box.y + box.height / 2;
        // 창이나 덮개 뒤에 있어 지금은 누를 수 없는 것은 재지 않는다.
        const top = document.elementFromPoint(cx, cy);
        const layer = top?.closest(
          "[role=dialog], [role=alertdialog], [role=menu]",
        );
        if (!top || (layer && !layer.contains(el) && !el.contains(layer)))
          continue;

        const owns = (x: number, y: number) => {
          const owner = ownerAt(x, y);
          return owner !== null && (owner === el || el.contains(owner));
        };
        const span = (dx: number, dy: number) => {
          let length = 0;
          for (const sign of [-1, 1])
            for (let step = 0.5; step <= min; step += 0.5) {
              if (!owns(cx + dx * sign * step, cy + dy * sign * step)) break;
              length += 0.5;
            }
          return length;
        };
        const width = span(1, 0);
        const height = span(0, 1);
        // 반 픽셀씩 재므로 양 끝에서 1px 까지 모자랄 수 있다.
        if (width < min - 1 || height < min - 1)
          problems.push({
            kind: "small",
            target: nameOf(el),
            detail: `눌리는 크기 ${width}x${height}, 보이는 크기 ${Math.round(box.width)}x${Math.round(box.height)}`,
          });

        // 둥근 모서리를 빼고 보이는 단추 안을 눌렀을 때 이웃이 받으면 안 된다.
        const inset = 4;
        const radius = Math.min(
          Number.parseFloat(getComputedStyle(el).borderTopLeftRadius) || 0,
          box.width / 2,
          box.height / 2,
        );
        /** 알약처럼 크게 둥근 단추는 네 귀퉁이가 보이는 모양 밖이다. 떠 있는 메뉴의 귀퉁이에서는 뒤의 본문이 눌리는 것이 맞다. */
        const inShape = (x: number, y: number) => {
          const dx = Math.abs(x - cx) - (box.width / 2 - radius);
          const dy = Math.abs(y - cy) - (box.height / 2 - radius);
          return dx <= 0 || dy <= 0 || Math.hypot(dx, dy) <= radius;
        };
        const covering = new Set<string>();
        for (const fx of [0, 0.25, 0.5, 0.75, 1])
          for (const fy of [0, 0.25, 0.5, 0.75, 1]) {
            const x = box.x + inset + (box.width - inset * 2) * fx;
            const y = box.y + inset + (box.height - inset * 2) * fy;
            if (!inShape(x, y)) continue;
            const owner = ownerAt(x, y);
            if (!owner || el.contains(owner) || owner.contains(el)) continue;
            const other = owner.getBoundingClientRect();
            const shown =
              x >= other.left - 1 &&
              x <= other.right + 1 &&
              y >= other.top - 1 &&
              y <= other.bottom + 1;
            // 이웃이 보이는 모습 그대로 겹친 자리는 넓힌 자리 때문이 아니다.
            if (!shown) covering.add(nameOf(owner));
          }
        for (const other of covering)
          problems.push({
            kind: "covered",
            target: nameOf(el),
            detail: `${other} 의 넓힌 자리가 덮는다`,
          });
      }
      style.remove();
      return problems;
    },
    {
      scope,
      min: TOUCH_SIZE,
      exceptions: TOUCH_EXCEPTIONS.map((item) => item.selector).join(", "),
    },
  );
}
