// 인증이 끝난 전용 창을 작업 창으로 돌려도 되는지 본다(docs/features/connectors/chat-service-connection/design.md 의 「인증이 끝난 창을 이어 쓰기」).
// 끼워진 화면까지 모든 문서에서 본인 정보, 비밀번호, 인증번호가 든 칸이 없을 때만 참이다. 칸의 값은 화면 밖으로 돌려주지 않는다.

import type { CDPSession, Page, Protocol } from "playwright-core";
import { invoke } from "./login-page.ts";

/** 확인을 기다리는 상한이다. 넘으면 확인하지 못한 것으로 본다. */
const CHECK_MS = 1_500;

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

/**
 * 창의 모든 문서에 사람의 정보가 남지 않았는가. 한 문서라도 읽지 못했거나 보는 동안 화면이 바뀌면 거짓이다. 사이트가 바꿔 둔 함수가 결과를 바꾸지
 * 못하게 격리된 실행 공간에서 본다. 다른 프로세스에서 도는 끼워진 화면은 창의 세션이 보지 못해 그 화면의 세션을 따로 연다.
 */
export async function released(
  page: Page,
  session: CDPSession,
): Promise<boolean> {
  const url = page.url();
  const frames = page.frames();
  const own: CDPSession[] = [];
  let ended = false;
  const documents = async (at: CDPSession): Promise<[CDPSession, string][]> => {
    const ids: string[] = [];
    const collect = ({ frame, childFrames }: Protocol.Page.FrameTree) => {
      ids.push(frame.id);
      childFrames?.forEach(collect);
    };
    collect((await at.send("Page.getFrameTree")).frameTree);
    return ids.map((id) => [at, id]);
  };
  const check = async () => {
    await Promise.all(
      frames
        .filter((frame) => frame !== page.mainFrame())
        .map(async (frame) => {
          // 창과 같은 프로세스의 화면은 세션이 따로 없어 열지 못한다. 그 화면은 창의 프레임 트리에 있다
          const inner = await page
            .context()
            .newCDPSession(frame)
            .catch(() => null);
          if (ended) await inner?.detach().catch(() => {});
          else if (inner) own.push(inner);
        }),
    );
    const found = (
      await Promise.all([session, ...own].map((at) => documents(at)))
    ).flat();
    // 세션마다 본 문서를 모아도 창의 화면 수보다 적으면 보지 못한 화면이 있다
    if (new Set(found.map(([, id]) => id)).size !== frames.length) return false;
    const empty = await Promise.all(
      found.map(async ([at, frameId]) => {
        const { executionContextId } = await at.send(
          "Page.createIsolatedWorld",
          { frameId, worldName: "fos-login" },
        );
        return invoke(at, executionContextId, noValuesLeft);
      }),
    );
    const now = page.frames();
    return (
      empty.every((each) => each === true) &&
      page.url() === url &&
      now.length === frames.length &&
      now.every((frame) => frames.includes(frame))
    );
  };
  let timer: NodeJS.Timeout | undefined;
  const late = new Promise<false>((resolve) => {
    timer = setTimeout(() => resolve(false), CHECK_MS);
  });
  try {
    return await Promise.race([check().catch(() => false), late]);
  } finally {
    ended = true;
    clearTimeout(timer);
    for (const inner of own) void inner.detach().catch(() => {});
  }
}
