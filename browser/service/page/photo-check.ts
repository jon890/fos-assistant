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
  // 등본처럼 칸이 아니라 글로 적힌 주민등록번호가 있는 자리다
  const residents = (text) =>
    Array.from(
      text.matchAll(
        /(?<!\d)\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\d|3[01])(\s*[-\u2010-\u2015\u2212\uff0d]\s*|\s+)?[1-8]\d{6}(?!\d)/g,
      ),
    )
      .filter((found) => found[1] || parts.residentDigits(found[0]))
      .map((found) => [found.index, found.index + found[0].length]);
  // 앞뒤를 다른 요소로 나눠 적어도 찾게 이 글부터 앞으로 이웃한 글을 하나씩 늘려 이어 본다. 한꺼번에 이으면 옆 칸의 날짜나 순번이 붙어
  // 번호로 보이지 않는다. 글자가 섞인 글은 앞에 이름표가 붙은 번호일 수 있어 거기까지만 잇는다. 줄표나 빈칸 없이 이어진 번호는 앞 여섯
  // 자리 바로 뒤에서 글이 갈릴 때만 번호로 본다. 달력의 날짜 칸(9, 10, 11, …)을 이으면 번호 모양이 되기 때문이다
  // 한 글자씩 나눠 적은 열세 자리는 기본적으로 번호로 본다. 점수표로 확인한 표만 예외다. 머리글 줄에 한 글자
  // 영문이 있거나, 맞춘 번호 양쪽에 붙은 순번 한 칸씩을 빼도 한 줄이 열세 칸보다 길다. 다른 줄의 짧은 등급이나
  // 번호에 붙은 한 글자 순번만으로는 점수표가 아니다. 검증 숫자가 맞거나, 이 문서에 주민등록번호라는 말이 있거나,
  // 끼워진 화면이면 점수표여도 번호로 본다
  const cellOf = (node) => {
    let el = dom.parent(node);
    while (el && !dom.matches(el, "td,th,tr,table,body")) el = dom.parent(el);
    return el && dom.matches(el, "td,th") ? el : null;
  };
  const plain = (cell) => String(dom.content(cell) ?? "").replace(/\s+/g, "");
  const numeric = (cell) => /^\d$/.test(plain(cell));
  const headerLetter = (table) =>
    Array.from(dom.all(table, "tr")).some((head) => {
      const cells = Array.from(dom.all(head, "td,th"));
      const heads = cells.filter((cell) => dom.matches(cell, "th"));
      return (
        cells.length >= 9 &&
        heads.length * 2 >= cells.length &&
        heads.some((cell) => /^[A-Za-z]$/.test(plain(cell)))
      );
    });
  const clearScoreboard = (pieces) => {
    const rows = [];
    const matched = new Set();
    for (const piece of pieces) {
      const cell = cellOf(piece.node);
      if (!cell) continue;
      matched.add(cell);
      const row = dom.parent(cell);
      if (row && dom.matches(row, "tr") && !rows.includes(row)) rows.push(row);
    }
    return rows.some((row) => {
      const cells = Array.from(dom.all(row, "td,th"));
      const indexes = cells
        .map((cell, index) => (matched.has(cell) && numeric(cell) ? index : -1))
        .filter((index) => index >= 0);
      if (!indexes.length) return false;
      const from = indexes[0];
      const to = indexes[indexes.length - 1];
      if (!cells.slice(from, to + 1).every(numeric)) return false;
      let start = from;
      let end = to;
      while (start > 0 && numeric(cells[start - 1])) start--;
      while (end + 1 < cells.length && numeric(cells[end + 1])) end++;
      // 바로 앞이나 뒤의 숫자 한 칸은 순번이라 점수 칸으로 세지 않는다
      if (start === from - 1) start = from;
      if (end === to + 1) end = to;
      const count = end - start + 1;
      if (count > 13) return true;
      const table = dom.closest(row, "table");
      return !!table && count >= 9 && headerLetter(table);
    });
  };
  let labelled = null;
  const documentLabelled = () => {
    if (labelled === null)
      labelled =
        window !== window.top || RESIDENT.test(document.body?.innerText ?? "");
    return labelled;
  };
  const spelledResident = (digits, root, pieces) => {
    if (parts.residentChecked(digits)) return true;
    if (documentLabelled()) return true;
    if (RESIDENT.test(root.textContent ?? "")) return true;
    return !clearScoreboard(pieces);
  };
  // 앞뒤의 순번 한 글자가 붙으면 열세 자리의 경계가 사라져 번호로 보이지 않는다. 그 창도 다시 본다
  const shape = /^\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\d|3[01])[1-8]\d{6}$/;
  const spansOf = (text) => {
    const found = residents(text);
    if (found.length) return found;
    const shift = text.length - text.trimStart().length;
    const digits = text.trim();
    if (!/^\d{14,}$/.test(digits)) return found;
    const spans = [];
    for (let from = 0; from + 13 <= digits.length; from++) {
      const slice = digits.slice(from, from + 13);
      if (shape.test(slice) && parts.residentDigits(slice))
        spans.push([shift + from, shift + from + 13]);
    }
    return spans;
  };
  const written = (root) => {
    const walker = Document.prototype.createTreeWalker.call(
      document,
      root,
      NodeFilter.SHOW_TEXT,
    );
    // shadow root 바로 아래의 글은 부모 요소가 없고, display: contents 인 부모는 상자가 없다. 이때는 글이 그려진 자리를 잰다
    const seen = (node) => {
      const parent = dom.parent(node);
      if (parent && parts.visible(parent)) return true;
      const owner = parent ?? dom.root(node).host;
      if (!owner) return false;
      const style = getComputedStyle(owner);
      if (parent && style.display !== "contents") return false;
      const range = new Range();
      range.selectNodeContents(node);
      const box = range.getBoundingClientRect();
      return box.width > 0 && box.height > 0 && style.visibility !== "hidden";
    };
    // 한 글자씩 나눠 적은 열세 자리와 줄표까지 잇게 열여섯 개를 기억한다
    const before = [];
    const remember = (data, node) => {
      before.unshift({ data, node });
      before.length = Math.min(before.length, 16);
    };
    let gap = null;
    for (let node; (node = walker.nextNode());) {
      if (!node.data) continue;
      // 판정할 때만 전각 숫자와 줄표를 바꾼다. 글의 길이는 그대로다
      const data = node.data.replace(/[０-９－　]/g, (char) =>
        char.normalize("NFKC"),
      );
      if (residents(data).length && seen(node)) return true;
      // 긴 들여쓰기에 밀리지 않게 빈칸은 한 칸으로 줄인다
      let packed = data.replace(/\s+/g, " ");
      if (packed === " ") {
        gap = node;
        continue;
      }
      // 한 글자씩 적은 칸 사이의 빈칸은 줄을 바꿔 적은 것이라 잇는 데 넣지 않는다
      if (packed.trim().length === 1) packed = packed.trim();
      if (gap && !(packed.length === 1 && before[0]?.data.length === 1))
        remember(" ", gap);
      gap = null;
      let text = packed.slice(0, 40);
      const pieces = [{ node, length: text.length }];
      for (const near of before) {
        const tail = near.data.slice(-40);
        text = tail + text;
        pieces.unshift({ node: near.node, length: tail.length });
        for (const [from, to] of spansOf(text)) {
          let at = 0;
          let shown = false;
          let split = to - from > 13;
          let spelled = !split;
          const matched = [];
          for (const piece of pieces) {
            split ||= at === from + 6;
            const within = at < to && at + piece.length > from;
            if (within && piece.length > 1) spelled = false;
            if (within) matched.push(piece);
            shown ||= within && seen(piece.node);
            at += piece.length;
          }
          if (!split || !shown) continue;
          // 10, 11처럼 두 글자인 날짜 칸이 섞인 긴 숫자는 번호가 아니다. 한 글자 칸에 붙은 순번만 다시 본다
          if (!spelled && to - from === 13 && /^\d{14,}$/.test(text.trim()))
            continue;
          if (!spelled || spelledResident(text.slice(from, to), root, matched))
            return true;
        }
        if (/[^\d\s\-\u2010-\u2015\u2212\uff0d*]/.test(near.data)) break;
      }
      remember(packed, node);
    }
    return false;
  };
  // 다섯 겹보다 깊은 shadow DOM 은 다 보지 못했으므로 찍지 않는다
  const safe = (root, depth) =>
    depth <= 5 &&
    !written(root) &&
    Array.from(root.querySelectorAll("*")).every(
      (el) =>
        (!dom.shadow(el) || safe(dom.shadow(el), depth + 1)) &&
        (!dom.matches(el, "input, textarea") || !secret(el)),
    );
  return safe(document, 0);
};

/** 읽기와 같은 실행 공간에서 돌리는 식이다. codes 는 사용자가 넣은 값인지 서비스가 견준다(typed-codes.ts). */
export const photoExpression = `((codes) => ({ url: location.href, safe: (${photoSafe.toString()})(${screenParts.toString()}, codes), codes }))([])`;

/** 끼워진 화면의 답을 상한까지만 기다린다. 넘으면 timeout 으로 던진다. */
export const within = <T>(work: Promise<T>): Promise<T> => {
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

/** 값이 아니어도 화면에 글로 그려지는 속성이다. */
const DRAWN_ATTRIBUTES = ["placeholder", "alt", "label"];

/**
 * 한 CDP 대상이 지금 그려 놓은 글이다. 칸의 값과 안내 글, 단추 이름, shadow DOM 의 글까지 본다. 글자를 가리는 칸의 값과 보이지 않는 글은
 * 뺀다. 화면의 스크립트를 거치지 않고, 한 줄을 여러 요소로 나눠 그려도 찾게 차례대로 이어 붙인다.
 */
async function drawnText(session: CDPSession) {
  const { documents, strings } = await session.send(
    "DOMSnapshot.captureSnapshot",
    { computedStyles: ["visibility", "-webkit-text-security"] },
  );
  const string = (at: number | undefined) => strings[at ?? -1] ?? "";
  return documents
    .flatMap(({ nodes, layout }) => {
      const names = nodes.nodeName ?? [];
      // 칸 안의 글은 그려진 글에 없어 칸에서 읽는다
      const values = new Map<number, string>();
      for (const { index, value } of [nodes.inputValue, nodes.textValue].filter(
        (each) => each !== undefined,
      ))
        index.forEach((node, at) => values.set(node, string(value[at])));
      const attributes = (node: number) => {
        const list = nodes.attributes?.[node] ?? [];
        return list
          .filter(
            (_, at) =>
              at % 2 === 1 && DRAWN_ATTRIBUTES.includes(string(list[at - 1])),
          )
          .map(string);
      };
      // 접힌 고르기 칸의 선택지는 따로 그려지지 않는다
      const options = new Map<number, string[]>();
      names.forEach((_, node) => {
        let up = nodes.parentIndex?.[node] ?? -1;
        while (up >= 0 && string(names[up]) !== "SELECT")
          up = nodes.parentIndex?.[up] ?? -1;
        if (up < 0) return;
        const texts = options.get(up) ?? [];
        texts.push(string(nodes.nodeValue?.[node]), ...attributes(node));
        options.set(up, texts);
      });
      return layout.nodeIndex.flatMap((node, at) => {
        const [visibility, security] = layout.styles[at].map(string);
        if (visibility !== "visible") return [];
        const masked = ["disc", "circle", "square"].includes(security);
        return [
          ...(masked ? [] : [string(layout.text[at]), values.get(node) ?? ""]),
          ...attributes(node),
          ...(options.get(node) ?? []),
        ];
      });
    })
    .join("");
}

/**
 * 사진에 담길 글에 찾는 값이 없는가. 다른 렌더러의 끼워진 화면은 그 화면의 CDP 세션으로 본다. 읽지 못하면 있다고 보고, 사진에 담기지 않는
 * 끼워진 화면만 넘어간다.
 */
export async function textAbsent(
  page: Page,
  session: CDPSession,
  shows: (text: string) => boolean,
): Promise<boolean> {
  const absent = (from: CDPSession) =>
    within(drawnText(from)).then(
      (text) => !shows(text),
      () => false,
    );
  const inner = async (frame: Frame) => {
    let own: CDPSession;
    try {
      own = await within(page.context().newCDPSession(frame));
    } catch (error) {
      // 바깥 화면과 렌더러가 같으면 바깥 화면의 글에 함께 담긴다
      if (/separate CDP session/.test(String(error))) return true;
      return !(await shown(frame));
    }
    try {
      return (await absent(own)) || !(await shown(frame));
    } finally {
      void own.detach().catch(() => {});
    }
  };
  const frames = page.frames().filter((frame) => frame !== page.mainFrame());
  const checked = await Promise.all([absent(session), ...frames.map(inner)]);
  return checked.every(Boolean);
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
