// 인증이 끝난 전용 창을 작업 창으로 돌려도 되는지 본다(docs/features/connectors/chat-service-connection/design.md 의 「인증이 끝난 창을 이어 쓰기」).
// 끼워진 화면까지 모든 문서에서 본인 정보, 비밀번호, 인증번호가 든 칸이 없을 때만 참이다. 칸의 값은 화면 밖으로 돌려주지 않는다.

import type { Page } from "playwright-core";

/** 문서 하나의 확인을 기다리는 상한이다. 넘으면 확인하지 못한 것으로 본다. */
const DOCUMENT_CHECK_MS = 1_500;

/**
 * 이 문서에 사람의 정보가 든 칸이 없으면 참이다. 칸의 이름으로 종류를 가리지 않고 값이 든 글자 칸은 모두 남은 것으로 본다. 한 화면짜리 사이트는
 * 넣은 양식을 지우지 않고 감추기만 하므로 보이지 않는 칸도 본다. 고를 칸은 처음부터 값이 있어 통신사와 생년월일 칸만 본다.
 */
export const noValuesLeft = () => {
  const HARMLESS = [
    "hidden",
    "checkbox",
    "radio",
    "button",
    "submit",
    "reset",
    "image",
    "file",
    "range",
    "color",
    "search",
  ];
  const PERSONAL =
    /통신사|알뜰폰|SKT|SK\s*텔레콤|LG\s*U|LG\s*유플러스|생년|생일|태어난|carrier|telecom|birth/i;
  const left = (el: Element) => {
    if (el instanceof HTMLInputElement)
      return !HARMLESS.includes(el.type) && el.value !== "";
    if (el instanceof HTMLTextAreaElement) return el.value !== "";
    if (!(el instanceof HTMLSelectElement) || el.value === "") return false;
    const names = [
      el.name,
      el.id,
      el.getAttribute("aria-label"),
      ...Array.from(el.labels, (label) => label.textContent),
      ...Array.from(el.options, (option) => option.text),
    ];
    return PERSONAL.test(names.join(" "));
  };
  const empty = (root: Document | ShadowRoot): boolean =>
    Array.from(root.querySelectorAll("*")).every(
      (el) => !left(el) && (!el.shadowRoot || empty(el.shadowRoot)),
    );
  return document.readyState !== "loading" && empty(document);
};

/** 창의 모든 문서에 사람의 정보가 남지 않았는가. 한 문서라도 읽지 못했거나 보는 동안 화면이 바뀌면 거짓이다. */
export async function released(page: Page): Promise<boolean> {
  const url = page.url();
  const frames = page.frames();
  let timer: NodeJS.Timeout | undefined;
  const late = new Promise<false>((resolve) => {
    timer = setTimeout(() => resolve(false), DOCUMENT_CHECK_MS);
  });
  try {
    const checked = await Promise.all(
      frames.map((frame) =>
        Promise.race([frame.evaluate(noValuesLeft).catch(() => false), late]),
      ),
    );
    const now = page.frames();
    return (
      checked.every((each) => each === true) &&
      page.url() === url &&
      now.length === frames.length &&
      now.every((frame) => frames.includes(frame))
    );
  } finally {
    clearTimeout(timer);
  }
}
