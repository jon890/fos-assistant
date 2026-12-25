import { limits } from "./read-values.ts";
import { loginScreen } from "./login-screen.ts";
import { readableAddress, submittableAddress } from "./page-address.ts";
import { pageAround } from "./page-around.ts";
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
  const { dom, visible, selector, above, holds, topAt } = parts;
  // 화면을 읽을 때부터 비밀번호 칸을 기억해 둔다. 사진 검사(photo-check.ts)가 쓴다
  if (!command?.op || command.op === "read") parts.watchPasswords();
  const purchaseAssigned = command?.purchaseAssigned === true;
  // 이어 읽을 글까지 모두 달라고 했으면 나누기 전의 글을 준다(text-pages.ts)
  const maxText = command?.maxText ?? limits.MAX_TEXT;
  const text = functions.pageText();
  const { cut, clip, maskPrivate } = text;
  const traits = functions.pageElement({ parts, text });
  const {
    formAction,
    searchInput,
    textField,
    protectedValue,
    fieldContext,
    roleOf,
  } = traits;
  const keys = functions.pageKeypad({ purchaseAssigned, parts, traits });
  const { keypad, exemptLineKeys } = keys;
  const cover = functions.pageCover({ parts });
  const { coverOf, areaOf } = cover;
  const secret = functions.pageSecret({ submittableAddress, parts, traits });
  const { hasSecret, protectedTarget } = secret;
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
  // 가려져 누르지 못했을 때 알리는, 덮은 요소 위의 단추 수다
  const MAX_COVERING = 20;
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
  const { elements, nodes, incomplete, more, find } = list;
  if (reading) around.remember(elements, nodes);
  if (command && command.op !== "read") {
    let index = elements.findIndex((row) => row.ref === command.ref);
    const sameName = (row) =>
      row?.kind === command.kind && row?.label === command.label;
    const matchesClick = (row) =>
      sameName(row) && row?.click_key === command.clickKey;
    // 무엇이 덮었는지 묻는 것은 누르지 않으므로 이름이 하나뿐이면 번호가 밀려도 찾는다. 찾지 못하면 가려진 것을 화면이 바뀐 것으로 잘못
    // 알린다
    const byName = command.op === "cover" && command.seen?.same === 1;
    const requireClickKey =
      !byName &&
      command.clickKey !== undefined &&
      (command.requireClickKey || !sameName(elements[index]));
    if (requireClickKey && !matchesClick(elements[index])) {
      const matches = elements
        .map((row, i) => ({ row, i }))
        .filter(({ row }) => matchesClick(row));
      index = matches.length === 1 ? matches[0].i : -1;
    }
    // 펼치기 요소는 읽는 사이 번호가 밀려도 이름이 같은 요소 가운데 같은 차례의 것을 다룬다. 수와 펼침 값은 아래에서 다시 본다
    if (command.expander) {
      const matches = elements
        .map((each, i) => ({ each, i }))
        .filter(({ each }) => sameName(each));
      index = matches[command.expander.ordinal]?.i ?? -1;
    }
    if (byName && !sameName(elements[index]))
      index = elements.findIndex(sameName);
    const row = elements[index];
    const el = nodes[index];
    const intent = ["locate", "cover"].includes(command.op)
      ? command.intent
      : command.op;
    // 서비스의 조작은 방금 본 문서와 켜짐 상태, 종류와 이름이 같은 요소의 수(seen)를 함께 보낸다. 기다리는 사이 문서가
    // 바뀌어 번호와 이름이 같은 다른 요소가 생겨도 그 요소를 다루지 않는다
    const seen = command.seen;
    const stateOf = (each) =>
      each.toggle === true && each.kind !== "select"
        ? typeof each.checked === "boolean"
          ? each.checked
          : "unknown"
        : "";
    // 결제 묶음 전용 요청도 비밀 양식과 키패드를 건드리지 않는다. 팝업 거절로 양식을 제출하지 않는다.
    // 확정은 결제 화면 안에서 판단이 고른 단추다. 이름은 보지 않고 비밀 칸과 키패드, 다른 까닭의 사람 몫만 뺀다
    const confirm = command.effect === "payment-confirm";
    const paymentClick =
      (confirm || command.effect === "payment-dismiss") &&
      command.op === "locate" &&
      intent === "click" &&
      seen &&
      command.payment?.url === location.href &&
      location.protocol === "https:" &&
      row?.kind === "button" &&
      !row.toggle &&
      !dom.matches(el, "a[href]") &&
      command.payment.human === !!row.human_only &&
      (confirm
        ? row.reason === "payment" || (paymentScreen && !row.human_only)
        : !row.human_only &&
          (!dom.get(el, "form") || dom.get(el, "type") === "button")) &&
      !protectedTarget(el, confirm);
    const moved =
      !!seen &&
      !!row &&
      (String(performance.timeOrigin) !== seen.document ||
        stateOf(row) !== seen.state ||
        elements.filter(
          (each) => each.kind === row.kind && each.label === row.label,
        ).length !== seen.same);
    if (
      !row ||
      moved ||
      (command.expander && row.expanded !== command.expander.expanded) ||
      (command.url !== undefined &&
        (command.url !== location.href || paymentScreen || authentication)) ||
      (requireClickKey &&
        (incomplete.has(command.label) ||
          row.click_key !== command.clickKey)) ||
      row.kind !== command.kind ||
      row.label !== command.label ||
      (command.effect === "delegated"
        ? !row.delegatable
        : !paymentClick &&
          (row.human_only ||
            row.effect === "locked" ||
            (command.effect !== undefined &&
              command.effect !== "write" &&
              command.effect !== row.effect))) ||
      row.disabled ||
      // 넓힌 범위(wide)의 누르기는 free_click 이 아니어도 넓힌 누르기 종류가 그대로면 누른다
      (command.free &&
        !row.free_click &&
        !(command.wide === true && !!row.click_kind)) ||
      (intent === "focus" &&
        (row.readonly ||
          (row.kind === "editor" && !dom.get(el, "isContentEditable")))) ||
      (intent === "paragraph" && row.kind !== "editor")
    ) {
      // why 는 서비스 로그에만 쓰는 고정 낱말이다. 화면 글을 넣지 않는다
      const why = !row
        ? "missing"
        : moved
          ? "moved"
          : row.kind !== command.kind || row.label !== command.label
            ? "name"
            : requireClickKey && row.click_key !== command.clickKey
              ? "click_key"
              : row.human_only
                ? "human_only"
                : row.disabled
                  ? "disabled"
                  : "rule";
      return { ok: false, url: location.href, why };
    }
    if (command.op === "safe") {
      if (!command.effect || command.effect !== row.effect)
        return { ok: false };
      if (
        row.effect.startsWith("query:") ||
        row.effect.startsWith("quantity:")
      ) {
        if (typeof command.text !== "string" || /[\r\n]/.test(command.text))
          return { ok: false };
        el.value = command.text;
        return { ok: el.value === command.text };
      }
      if (/^details:/.test(row.effect)) {
        const details = dom.parent(el);
        details.open = !details.open;
        return { ok: true };
      }
      if (row.effect.startsWith("search:")) {
        const input = searchInput(el.form);
        if (!input || !input.value) return { ok: false };
        const url = new URL(formAction(el.form));
        url.search = new URLSearchParams([
          [input.name, input.value],
        ]).toString();
        return { ok: true, destination: url.href };
      }
      return { ok: false };
    }
    const center = () =>
      dom.scroll(el, {
        block: "center",
        inline: "center",
        behavior: "instant",
      });
    // 대상을 덮은 자기 이름표다. 꾸민 라디오와 체크 칸은 이름표가 그 위를 덮는다
    const ownLabel = () => {
      const hit = dom.matches(el, "input[type=radio],input[type=checkbox]")
        ? topAt(el)
        : null;
      const label = hit && !holds(el, hit) && parts.near(hit, "label");
      return label && label.control === el ? label : null;
    };
    if (command.op === "locate") {
      if (!command.aim) return { ok: true, el, url: location.href };
      // Playwright 는 다시 시도할 때만 화면을 옮긴다. 읽기가 느린 화면에서는 그 전에 마감이 되므로 고정 띠에 가린 요소를 먼저 옮긴다
      const top = topAt(el);
      if (!top || !holds(el, top)) center();
      const label = ownLabel();
      // 이름표 안에 약관 링크 같은 다른 조작 요소가 있으면 그것이 눌릴 수 있어 이름표를 누르지 않는다
      const safe =
        label &&
        Array.from(dom.all(label, selector + ",[onclick]")).every(
          (inner) => inner === el,
        );
      return { ok: true, el: safe ? label : el, url: location.href };
    }
    if (command.op === "cover") {
      // 가려져 누르지 못한 뒤에만 묻는다. 무엇이 덮었는지와 그 위에서 지금 누를 수 있는 단추를 돌려준다. 어느 것이 닫기인지는 정하지 않는다
      center();
      const hit = topAt(el);
      const root = coverOf(el);
      if (!root) {
        // 이름표 안의 링크는 덮은 것을 닫는 단추가 아니라 알리지 않는다
        const label = ownLabel();
        return {
          ok: true,
          cover: label && {
            role: "label",
            name: clip(dom.text(label)),
            elements: [],
          },
        };
      }
      const area = areaOf(hit, root);
      // 팝업 안에서 굴려야 보이는 단추인가
      const scrolled = (node) => {
        const box = dom.box(node);
        const y = box.top + box.height / 2;
        for (
          let outer = above(node);
          outer && holds(root, outer);
          outer = above(outer)
        ) {
          const view = dom.box(outer);
          if (
            /auto|scroll/.test(getComputedStyle(outer).overflowY) &&
            (y < view.top || y > view.bottom)
          )
            return true;
        }
        return false;
      };
      const pressable = (row, node) => {
        if (
          (row.kind !== "button" && row.kind !== "link") ||
          node === el ||
          row.human_only ||
          row.disabled ||
          dom.attr(node, "aria-disabled") === "true" ||
          row.effect === "locked"
        )
          return false;
        const inside = holds(root, node);
        const top = topAt(node);
        if (!top || !holds(node, top)) return inside && scrolled(node);
        const box = dom.box(node);
        const x = box.left + box.width / 2;
        const y = box.top + box.height / 2;
        // 어두운 배경과 팝업 상자가 형제로 나뉜 화면이 있어, 덮은 자리 위에 떠 있는 단추도 함께 본다
        return (
          inside ||
          (x >= area.left &&
            x <= area.right &&
            y >= area.top &&
            y <= area.bottom)
        );
      };
      const labelled = (dom.attr(root, "aria-labelledby") || "")
        .split(/\s+/)
        .map((id) => id && document.getElementById(id))
        .map((named) => named && dom.text(named))
        .filter(Boolean)
        .join(" ");
      return {
        ok: true,
        cover: {
          role: cut(roleOf(root) || dom.tag(root).toLowerCase(), 20),
          name: clip(
            dom.attr(root, "aria-label") ||
              labelled ||
              dom.attr(root, "title") ||
              dom.text(root),
          ),
          elements: elements
            .filter((row, i) => pressable(row, nodes[i]))
            .slice(0, MAX_COVERING),
        },
      };
    }
    if (command.op === "paragraph") {
      // 편집기에 문단 나눔 하나를 넣는다. 키 사건 없이 문단 나눔 입력 사건(insertParagraph)만 가므로 Enter 로 보내는 편집기도 보내지 않는다.
      // 앞 조각이 편집기에 남아 있지 않으면(보내기로 다룬 편집기가 글을 비웠다) 나누지 않는다
      // 나눈 직후에도 같은 확인을 해, 문단 나눔을 보내기로 다룬 편집기면 다음 조각을 넣지 않는다
      const kept = () =>
        dom.get(el, "isConnected") &&
        dom.get(el, "isContentEditable") &&
        dom.contains(el, document.activeElement) &&
        (!command.after || (dom.text(el) || "").includes(command.after));
      if (!kept() || !document.execCommand("insertParagraph") || !kept())
        return { ok: false, cleared: true, url: location.href };
      return { ok: true, url: location.href };
    }
    dom.scroll(el, { block: "center", inline: "nearest" });
    if (command.op === "select") {
      // 이름이 같은 선택지가 하나일 때만 고른다. 격리된 실행 공간에서 값을 넣으므로 화면 틀이 감싼 값 추적이 바뀐 값을 알아챈다
      const matched =
        row.kind === "select"
          ? Array.from(el.options).filter(
              (option) =>
                !option.matches(":disabled") &&
                clip(option.label || option.text) === command.option,
            )
          : [];
      if (matched.length !== 1) return { ok: false, url: location.href };
      // 값이 같은 다른 선택지가 있어도 이름으로 찾은 그 선택지를 고른다
      el.selectedIndex = matched[0].index;
      if (
        !command.effect ||
        command.effect === "write" ||
        command.effect === "delegated"
      ) {
        el.dispatchEvent(new Event("input", { bubbles: true }));
        el.dispatchEvent(new Event("change", { bubbles: true }));
      }
      return {
        ok: el.selectedIndex === matched[0].index && matched[0].selected,
        url: location.href,
      };
    }
    if (command.op === "click") {
      dom.get(el, "click").call(el);
      return { ok: true, url: location.href };
    }
    dom.get(el, "focus").call(el);
    if (row.kind === "editor") {
      const range = document.createRange();
      range.selectNodeContents(el);
      const selection = getSelection();
      selection.removeAllRanges();
      selection.addRange(range);
    } else if (typeof dom.get(el, "select") === "function") {
      el.select();
    }
    return { ok: document.activeElement === el, url: location.href };
  }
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
