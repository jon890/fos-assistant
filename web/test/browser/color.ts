import type { Locator } from "../../node_modules/@playwright/test/index.js";

/**
 * 화면 색을 비교하는 검사가 함께 쓰는 계산이다.
 *
 * <p>spec 파일끼리 import 하면 그 파일의 검사가 두 번 등록되므로 계산만 여기에 둔다.
 */

/** `#rgb`, `#rrggbb`, `#rrggbbaa`, `rgb(...)` 를 세 채널 값으로 읽는다. 불투명도는 버린다. */
export function parseRgb(color: string): [number, number, number] {
  if (/^#[\da-f]{3}$/i.test(color)) {
    return color
      .slice(1)
      .split("")
      .map((channel) => Number.parseInt(channel.repeat(2), 16)) as [
      number,
      number,
      number,
    ];
  }
  if (/^#[\da-f]{6}(?:[\da-f]{2})?$/i.test(color)) {
    return color
      .slice(1, 7)
      .match(/.{2}/g)!
      .map((channel) => Number.parseInt(channel, 16)) as [
      number,
      number,
      number,
    ];
  }
  const channels = color
    .match(/\d+(?:\.\d+)?/g)
    ?.slice(0, 3)
    .map(Number);
  if (!channels || channels.length !== 3)
    throw new Error(`RGB 색을 읽지 못했다: ${color}`);
  return channels as [number, number, number];
}

function luminance(color: string): number {
  const [red, green, blue] = parseRgb(color).map((channel) => {
    const value = channel / 255;
    return value <= 0.04045 ? value / 12.92 : ((value + 0.055) / 1.055) ** 2.4;
  });
  return 0.2126 * red + 0.7152 * green + 0.0722 * blue;
}

/** WCAG 대비율이다. 본문 글자는 4.5 이상이어야 한다. */
export function contrast(foreground: string, background: string): number {
  const values = [luminance(foreground), luminance(background)].sort(
    (left, right) => right - left,
  );
  return (values[0] + 0.05) / (values[1] + 0.05);
}

/**
 * 그려진 글자와 그 글자가 실제로 놓인 바탕을 읽는다.
 *
 * <p>바탕은 그 요소부터 위로 올라가며 처음 칠해진(투명하지 않은) `backgroundColor` 다. 끝까지 없으면 `html` 의 바탕이다.
 * 반투명 바탕은 칠해진 것으로 본다. 그런 바탕이 걸리는 곳에서는 이 함수를 쓰지 않는다.
 */
export async function readDrawnPair(
  element: Locator,
): Promise<{ color: string; background: string }> {
  return element.evaluate((node) => {
    const color = getComputedStyle(node).color;
    for (
      let current: Element | null = node;
      current;
      current = current.parentElement
    ) {
      const background = getComputedStyle(current).backgroundColor;
      if (background !== "rgba(0, 0, 0, 0)" && background !== "transparent")
        return { color, background };
    }
    return {
      color,
      background: getComputedStyle(document.documentElement).backgroundColor,
    };
  });
}
