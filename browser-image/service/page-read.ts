import { limits } from "./read-values.ts";
import { loginScreen } from "./login-screen.ts";
import { readableAddress, submittableAddress } from "./page-address.ts";
import { pageAround } from "./page-around.ts";
import { pageCommand } from "./page-command.ts";
import { pageCover } from "./page-cover.ts";
import { pageElement } from "./page-element.ts";
import { pageHeading } from "./page-heading.ts";
import { pageKeypad } from "./page-keypad.ts";
import { pageList } from "./page-list.ts";
import { pagePayment } from "./page-payment.ts";
import { pagePress } from "./page-press.ts";
import { pageAuthentication, pageSecret } from "./page-secret.ts";
import { pageText } from "./page-text.ts";
import { photoSafe } from "./photo-check.ts";
import { screenParts } from "./screen-parts.ts";

// Chromium의 격리된 실행 공간에서 한 번 실행한다. 바깥 모듈의 함수와 값은 functions(아래의 pageFunctions)로 받는다.
// 역할마다 나눈 함수를 정해 둔 차례로 부르고 결과를 응답으로 묶는다. 뒤의 판정이 앞의 결과를 쓰므로 차례를 바꾸지 않는다.
const readPage = (command, functions) => {
  const { limits, readableAddress, submittableAddress } = functions;
  const parts = functions.screenParts();
  const { dom, visible } = parts;
  // 화면을 읽을 때부터 비밀번호 칸을 기억해 둔다. 사진 검사(photo-check.ts)가 쓴다
  if (!command?.op || command.op === "read") parts.watchPasswords();
  const purchaseAssigned = command?.purchaseAssigned === true;
  // 이어 읽을 글까지 모두 달라고 했으면 나누기 전의 글을 준다(text-pages.ts)
  const maxText = command?.maxText ?? limits.MAX_TEXT;
  const text = functions.pageText();
  const { cut, maskPrivate } = text;
  const traits = functions.pageElement({ parts, text });
  const { textField, protectedValue, fieldContext } = traits;
  const keys = functions.pageKeypad({ purchaseAssigned, parts, traits });
  const { keypad, exemptLineKeys } = keys;
  const cover = functions.pageCover({ parts });

  const secret = functions.pageSecret({ submittableAddress, parts, traits });
  const { hasSecret } = secret;
  const heading = functions.pageHeading({ parts, text, traits });
  const { transferArea, paymentArea } = heading;
  const authSignals = functions.pageAuthentication({ parts, traits });
  const { authenticationRules, authenticationSignal } = authSignals;
  if (!hasSecret && !authenticationSignal && !paymentArea && !transferArea)
    exemptLineKeys();
  const payment = functions.pagePayment({
    purchaseAssigned,
    parts,
    traits,
    cover,
    keys,
    secret,
    authSignals,
    heading,
  });
  const { paymentRule, paymentScreen } = payment;
  const locked = paymentScreen || !readableAddress(location.href);
  // 주문 준비에서는 사이트나 이동 주소를 판정하지 않는다. 비밀 입력과 추가 인증은 매 단계에서 다시 확인한다.
  if (keypad.size > 0) authenticationRules.add("keypad");
  const authentication = authenticationRules.size > 0;
  const press = functions.pagePress({
    authentication,
    locked,
    readableAddress,
    parts,
    traits,
    secret,
    heading,
    payment,
  });
  const { orderScreen } = press;
  // 같은 문서의 격리 공간에 직전 읽기의 단추 이름만 둔다. 선택자 엔진은 별도 공간이라 명령에서 받는다.
  const reading = !command || command.op === "read";
  const around = functions.pageAround({ command, parts, text, traits });

  const list = functions.pageList({
    command,
    limits,
    purchaseAssigned,
    reading,
    authentication,
    locked,
    parts,
    text,
    traits,
    cover,
    keys,
    secret,
    payment,
    press,
    around,
  });
  const { elements, nodes, more, find } = list;
  if (reading) around.remember(elements, nodes);
  if (command && command.op !== "read")
    return functions.pageCommand({
      command,
      authentication,
      parts,
      text,
      traits,
      cover,
      secret,
      payment,
      list,
    });
  const loginFields = [];
  // 끼워진 화면의 읽기다. 칸의 값은 주지 않고 값이 있는지만 알린다
  const inner = command?.inner === true;
  if (command?.fieldValues === true || inner) {
    // 요약이 보지 못하는 끼워진 문서나 shadow DOM 에 입력 칸이 있으면 값은 주지 않는다.
    const uninspected = (root, depth) =>
      Array.from(root.querySelectorAll("*")).some(
        (el) =>
          (dom.matches(el, "iframe,frame") && visible(el)) ||
          (dom.shadow(el) &&
            (depth >= 5 ||
              dom
                .shadow(el)
                .querySelector("input,textarea,select,[contenteditable]") ||
              uninspected(dom.shadow(el), depth + 1))),
      );
    const hardBlocked =
      inner ||
      authentication ||
      orderScreen() ||
      !submittableAddress(location.href) ||
      Array.from(
        document.querySelectorAll(
          "input[type=password],input[autocomplete~='current-password' i]",
        ),
      ).some(visible) ||
      uninspected(document, 0);
    let remaining = limits.MAX_FIELD_VALUES;
    // 라디오는 묶음에서 하나라도 골랐는지 본다
    const answered = (el) => {
      if (el.localName !== "input") {
        const group = dom.closest(el, "[role=radiogroup]");
        return !!group && !!dom.one(group, "[role=radio][aria-checked=true]");
      }
      return (
        el.checked ||
        (el.name !== "" &&
          Array.from(document.getElementsByName(el.name)).some(
            (each) =>
              each.type === "radio" && each.form === el.form && each.checked,
          ))
      );
    };
    for (const [index, row] of elements.entries()) {
      const el = nodes[index];
      const code = el && row.kind === "input" ? parts.shownCode(el) : "";
      if (code) {
        // 로그인 화면이어도 준다. 사용자가 앱에 넣거나 확인할 번호다
        row.shown_code = code;
        continue;
      }
      // 고른 값은 통신사나 성별처럼 본인 정보일 수 있다. 고른 이름과 라디오의 checked 는 frames.ts 가 응답에서 뺀다
      if (inner && el && (row.kind === "select" || row.radio)) {
        row.value_withheld = true;
        if (row.radio ? answered(el) : el.value !== "")
          row.value_present = true;
        continue;
      }
      if (!el || !["input", "textarea", "select"].includes(row.kind)) continue;
      const secretValue = protectedValue(el, row);
      if (!hardBlocked) loginFields.push(fieldContext(el, row));
      if (secretValue || (hardBlocked && textField(el))) {
        row.value_withheld = true;
        if (el.value !== "") row.value_present = true;
      } else if (textField(el)) {
        const value = el.value;
        if (!value) {
          row.value_empty = true;
        } else {
          const masked = maskPrivate(value);
          row.value = cut(masked, Math.min(limits.MAX_FIELD_VALUE, remaining));
          remaining -= row.value.length;
          if (masked !== value) row.value_redacted = true;
          if (row.value.length < masked.length) row.value_truncated = true;
        }
      }
    }
  }
  const raw = ((document.body && document.body.innerText) || "")
    .replace(/\n{3,}/g, "\n\n")
    .trim();
  // SPA 에서 주소가 그대로인 채 로그인 창이 바뀔 수 있다. 값과 같은 실행에서 값 없는 로그인 판단 입력도 얻는다.
  // 요약을 만들지 못하면 빼고 돌려준다. 서버가 값만 가리고 본문과 요소는 그대로 준다
  const judged = () => {
    if (!elements.some((row) => Object.hasOwn(row, "value"))) return {};
    try {
      return {
        login_context: {
          ...functions.loginScreen(null, parts),
          fields: loginFields,
        },
      };
    } catch {
      return {};
    }
  };
  return {
    payment_screen: paymentScreen,
    ...(paymentRule ? { payment_rule: paymentRule } : {}),
    // 끼워진 화면과 합쳐 읽어도 되는가. frames.ts 만 보고 응답에는 넣지 않는다
    mergeable: !purchaseAssigned && !authentication && !orderScreen(),
    authentication_required: authentication,
    // 어느 규칙이 막았는지 정해 둔 코드로만 알린다. 화면 글은 넣지 않는다
    ...(authentication
      ? { authentication_rule: [...authenticationRules].join(",") }
      : {}),
    url: location.href,
    // 이 문서가 열린 시각이다. 새로 고치거나 다른 페이지로 가면 바뀌고, 같은 문서 안에서 글이 바뀌는 것으로는 바뀌지 않는다(「PR3 화면 묶음 조작」)
    document: String(performance.timeOrigin),
    title: cut(document.title || "", 300),
    text: cut(raw, maxText),
    text_truncated: raw.length > maxText,
    elements,
    elements_truncated: more,
    ...(find ? { find } : {}),
    ...judged(),
  };
};

/**
 * 화면의 격리된 실행 공간에 글자로 넘기는 함수다. 그 안에서는 바깥 모듈의 이름을 쓸 수 없어 읽기 식과 선택자 엔진이 모두 이 목록을 받는다.
 * 역할을 새 파일로 나누면 여기에만 더한다.
 */
const pageFunctions = {
  readableAddress,
  submittableAddress,
  screenParts,
  pageText,
  pageElement,
  pageCover,
  pageKeypad,
  pageSecret,
  pageAuthentication,
  pageHeading,
  pagePayment,
  pagePress,
  pageAround,
  pageList,
  pageCommand,
  loginScreen,
  photoSafe,
};

const functionsSource = `{limits:${JSON.stringify(limits)},${Object.entries(
  pageFunctions,
)
  .map(([name, each]) => `${name}:${each.toString()}`)
  .join(",")}}`;

/**
 * Playwright 에 등록하는 선택자 엔진의 소스다. 선택자 본문은 요소 명령(JSON)의 base64url 이다.
 * 읽기 식과 같은 함수로 요소를 같은 차례로 세고, 그 번호의 요소가 종류, 이름, 사람 몫 여부, free 조건까지 맞을 때만 돌려준다.
 * 격리된 실행 공간에서 돌므로 페이지 스크립트가 바꿔 끼운 내장 함수가 판정에 닿지 못한다.
 */
export function selectorEngine(): string {
  const engine = (read, functions) => {
    const find = (root, selector) => {
      const binary = atob(selector.replace(/-/g, "+").replace(/_/g, "/"));
      const command = JSON.parse(
        new TextDecoder().decode(
          Uint8Array.from(binary, (c) => c.charCodeAt(0)),
        ),
      );
      // 사진을 찍어도 되는 문서면 그 뿌리를 돌려준다
      if (command.op === "photo")
        return functions.photoSafe(functions.screenParts)
          ? document.documentElement
          : null;
      const found = read({ ...command, op: "locate" }, functions);
      return found.ok && root.contains(found.el) ? found.el : null;
    };
    return {
      query: (root, selector) => find(root, selector),
      queryAll: (root, selector) => {
        const el = find(root, selector);
        return el ? [el] : [];
      },
    };
  };
  return `(${engine.toString()})(${readPage.toString()},${functionsSource})`;
}

/** 선택자 엔진에 넘길 선택자다. engine 은 그 연결에 등록한 엔진 이름이다. 본문에 선택자 문법의 글자가 남지 않게 base64url 로 싼다. */
export function elementSelector(engine: string, command: object): string {
  return (
    engine + "=" + Buffer.from(JSON.stringify(command)).toString("base64url")
  );
}

export function pageExpression(command: object | null = null): string {
  return `(${readPage.toString()})(${JSON.stringify(command)},${functionsSource})`;
}
