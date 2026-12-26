// 화면 사진을 찍어도 되는지 본다(docs/features/browser/assistant-login/design.md 의 "화면 사진"). 칸에 글이 있다는 것만으로 막지 않고,
// 비밀값이 글자로 드러난 칸이 있거나 확인하지 못한 끼워진 화면이 보일 때만 막는다. 값은 화면 밖으로 돌려주지 않는다.

import type { CDPSession, Frame, Page, Protocol } from "playwright-core";
import { screenParts } from "./screen-parts.ts";

/** 끼워진 화면 하나의 확인을 기다리는 상한이다. 넘으면 확인하지 못한 것으로 본다. */
const FRAME_CHECK_MS = 1_500;

/** 격리된 실행 공간에서 돈다. 이 문서에 비밀값이 글자로 보이는 칸이 없으면 참이다. 사이트가 띄운 코드로 보고 넘긴 값은 codes 에 남긴다. */
export const photoSafe = (screenParts, codes = []) => {
  const parts = screenParts();
  const { dom } = parts;
  parts.watchPasswords();
  // 본인 정보를 넣은 결제 창은 칸이 글로 바뀌어도 값이 보일 수 있어 그 문서를 벗어날 때까지 찍지 않는다
  if (parts.identityFilled()) return false;
  // 값이 글자로 보이지 않는 종류다. 브라우저가 정리한 종류(el.type)로 봐서 모르는 종류는 text 다
  const UNSEEN = [
    "password",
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
  ];
  const typed = (el) => !UNSEEN.includes(el.type) && parts.visible(el);
  const RESIDENT =
    /(?:주민|외국인)\s*(?:등록)?\s*번호|resident\s*(?:registration)?\s*number/i;
  // 나눠 넣는 번호의 이름이다. 둘째 칸부터는 칸에 이름표가 없는 때가 많아 가까운 글을 본다
  const SPLIT =
    /(?:주민|외국인)\s*(?:등록)?\s*번호|카드\s*번호|card\s*number|resident/i;
  const CODE = /인증\s*번호|인증\s*코드|verification\s*code/i;
  const near = (el) => {
    for (
      let box = dom.parent(el), depth = 0;
      box && depth < 5 && !dom.matches(box, "body, form, main");
      box = dom.parent(box), depth++
    ) {
      const fields = Array.from(dom.all(box, "input")).filter(typed);
      const text = dom.text(box) || "";
      // 인증번호와 주민등록번호는 한 글자씩 나눈 칸이 여럿이기도 하다
      const digits = fields.every((field) => field.maxLength === 1);
      if (fields.length > (digits ? 8 : 4) || text.length > 200) return false;
      if (
        SPLIT.test(text) ||
        ((digits || fields.length === 1) && CODE.test(text))
      )
        return true;
    }
    return false;
  };
  // 이름을 알 수 없는 칸이라도 값이 주민등록번호나 카드 번호면 막는다. 카드 번호는 검증 숫자까지 맞을 때다
  const numbered = (value) => {
    const text = value.replace(/[\s-]/g, "");
    if (/^\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\d|3[01])[1-8]\d{6}$/.test(text))
      return true;
    if (!/^\d{14,16}$/.test(text)) return false;
    const sum = Array.from(text)
      .reverse()
      .reduce((total, digit, index) => {
        const each = Number(digit) * (index % 2 ? 2 : 1);
        return total + (each > 9 ? each - 9 : each);
      }, 0);
    return sum % 10 === 0;
  };
  const secret = (el) => {
    const value = el.value;
    if (!value || !typed(el)) return false;
    if (
      ["disc", "circle", "square"].includes(
        getComputedStyle(el).webkitTextSecurity,
      )
    )
      return false;
    // 사이트가 띄운 앱에 옮겨 적을 코드는 사용자에게 알려 줄 값이라 찍는다. 사용자가 넣은 인증번호는 찍지 않는다.
    // 끼워진 화면은 사용자가 넣은 표시가 닿지 않을 수 있어 찍지 않는다
    const code = parts.shownCode(el);
    if (code) {
      codes.push(code);
      return window !== window.top;
    }
    const name = parts.fieldName(el);
    return (
      parts.wasPassword(el) ||
      parts.secretField(el, name) ||
      parts.headings(el).some(parts.secretName) ||
      RESIDENT.test(name) ||
      numbered(value) ||
      (/^\d{1,8}$/.test(value) && near(el))
    );
  };
  // 다섯 겹보다 깊은 shadow DOM 은 다 보지 못했으므로 찍지 않는다
  const safe = (root, depth) =>
    depth <= 5 &&
    Array.from(root.querySelectorAll("*")).every(
      (el) =>
        (!dom.shadow(el) || safe(dom.shadow(el), depth + 1)) &&
        (!dom.matches(el, "input, textarea") || !secret(el)),
    );
  return safe(document, 0);
};

/** 읽기와 같은 실행 공간에서 돌리는 식이다. codes 는 사용자가 넣은 값인지 서비스가 견준다(typed-codes.ts). */
export const photoExpression = `((codes) => ({ url: location.href, safe: (${photoSafe.toString()})(${screenParts.toString()}, codes), codes }))([])`;

const within = <T>(work: Promise<T>): Promise<T> => {
  let timer: NodeJS.Timeout;
  work.catch(() => {});
  return Promise.race([
    work,
    new Promise<never>((_, reject) => {
      timer = setTimeout(() => reject(new Error("timeout")), FRAME_CHECK_MS);
    }),
  ]).finally(() => clearTimeout(timer));
};

/** 끼워진 화면이 사진에 담기는가. 바깥 화면 가운데 하나라도 보이지 않으면 담기지 않는다. 알 수 없으면 담긴다고 본다. */
async function shown(frame: Frame): Promise<boolean> {
  for (let at: Frame | null = frame; at?.parentFrame(); at = at.parentFrame()) {
    const owner = at;
    const visible = await within(
      owner.frameElement().then((element) => element.isVisible()),
    ).catch(() => !owner.isDetached());
    if (!visible) return false;
  }
  return true;
}

/**
 * 끼워진 화면마다 비밀값이 드러났는지 본다. 다른 출처의 화면은 최상위의 실행 공간과 CDP 프레임 트리에서 보이지 않을 수 있어 선택자 엔진을 그
 * 화면에서 돌린다. 읽을 때부터 기억한 비밀번호 칸은 읽기의 실행 공간에만 있어, 프레임 트리에 있는 화면은 그 공간에서도 본다.
 */
export async function framesSafe(
  page: Page,
  session: CDPSession,
  engine: string,
  tree: Protocol.Page.FrameTree,
): Promise<boolean> {
  const ids: string[] = [];
  const collect = (each: Protocol.Page.FrameTree) => {
    for (const child of each.childFrames ?? []) {
      ids.push(child.frame.id);
      collect(child);
    }
  };
  collect(tree);
  const remember = async (frameId: string) => {
    const { executionContextId } = await session.send(
      "Page.createIsolatedWorld",
      { frameId, worldName: "fos-read" },
    );
    const { result } = await session.send("Runtime.evaluate", {
      expression: photoExpression,
      contextId: executionContextId,
      returnByValue: true,
    });
    return result.value?.safe === true;
  };
  const remembered = await Promise.all(
    ids.map((frameId) => within(remember(frameId)).catch(() => false)),
  );
  const selector =
    engine + "=" + Buffer.from('{"op":"photo"}').toString("base64url");
  const inner = page.frames().filter((frame) => frame !== page.mainFrame());
  const checked = await Promise.all(
    inner.map(
      async (frame) =>
        (await within(frame.locator(selector).count()).catch(() => 0)) === 1,
    ),
  );
  if (remembered.every(Boolean) && checked.every(Boolean)) return true;
  // 확인하지 못했거나 비밀값이 있어도 사진에 담기지 않는 화면이면 찍는다
  const risky = remembered.every(Boolean)
    ? inner.filter((_, index) => !checked[index])
    : inner;
  return !(await Promise.all(risky.map(shown))).some(Boolean);
}
