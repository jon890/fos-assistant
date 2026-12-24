import { limits } from "./read-values.ts";
import { loginScreen } from "./login-screen.ts";

// 일반 화면 이동과 조작은 주소에 들어 있는 낱말로 제한하지 않는다.
export function readableAddress(address: string) {
  try {
    const url = new URL(address);
    return (
      ["http:", "https:"].includes(url.protocol) &&
      !url.username &&
      !url.password
    );
  } catch {
    return false;
  }
}

// 양식 제출은 금전이 오가는 목적지로 보내지 않는다.
export function submittableAddress(address: string) {
  const sensitive =
    /%|주문하기|주문서|주문확인|주문제출|결제하기|결제수단|결제확인|구매하기|checkout|payment|(?:^|[^a-z0-9가-힣])(?:결제|order[-_.\/]?(?:(?:draw[-_]?)?sheet|form|now|submit|confirm)|(?:purchase|place|submit|confirm)[-_.\/]?order|pay(?:now|form|confirm)?|buy[-_]?now)(?:$|[^a-z0-9가-힣])/i;
  try {
    const url = new URL(address);
    const history =
      url.protocol === "https:" &&
      url.hostname.startsWith("pay.") &&
      url.pathname === "/pc/history";
    return (
      ["http:", "https:"].includes(url.protocol) &&
      !url.username &&
      !url.password &&
      !sensitive.test(history ? url.hostname.slice(4) : url.hostname) &&
      !sensitive.test(decodeURIComponent(url.pathname)) &&
      !sensitive.test(decodeURIComponent(url.hash)) &&
      !Array.from(url.searchParams.keys()).some((key) => sensitive.test(key))
    );
  } catch {
    return false;
  }
}

// Chromium의 격리된 실행 공간에서 한 번 실행한다. 바깥 모듈의 값은 인자로 넘긴다.
const readPage = (
  command,
  limits,
  readableAddress,
  submittableAddress,
  loginScreen,
) => {
  const purchaseAssigned = command?.purchaseAssigned === true;
  const MAX_TEXT = limits.MAX_TEXT;
  const MAX_ELEMENTS = limits.MAX_ELEMENTS;
  const MAX_HUMAN_EXTRA = limits.MAX_HUMAN_EXTRA;
  const MAX_PAYMENT_EXTRA = limits.MAX_PAYMENT_EXTRA;
  // 서버가 받는 번호의 끝이다
  const MAX_REF = limits.MAX_REF;
  const MAX_LABEL = 80;
  // 고르기 칸 하나와 한 화면에서 돌려줄 선택지 이름 수의 상한이다
  const MAX_OPTIONS = limits.MAX_OPTIONS;
  const MAX_ALL_OPTIONS = limits.MAX_ALL_OPTIONS;
  const SECRET_AUTOCOMPLETE =
    /current-password|new-password|one-time-code|cc-/i;
  // 이름으로 보는 비밀 칸이다. type 이 text, tel 인 인증번호·카드 칸도 잡는다
  // 요소 수 상한 뒤에 구매 준비 단추의 자리를 남길 때만 보는 이름이다. 사람 몫은 정하지 않는다(사용자 결정 2026-12-15)
  const PURCHASE_HINT = /구매|주문|buy|purchase|checkout/i;
  const SECRET_LABEL =
    /비밀번호|인증\s*번호|인증\s*코드|보안\s*코드|카드\s*번호|유효\s*기간|\bcvc\b|\bcvv\b|\botp\b|password|passcode|verification code/i;
  const visible = (el) => {
    // 닫힌 details 안의 요소도 Chromium 에서 크기가 남을 수 있다.
    const closed = el.closest("details:not([open])");
    if (
      closed &&
      closed.querySelector(":scope > summary")?.contains(el) !== true
    )
      return false;
    const box = el.getBoundingClientRect();
    if (box.width <= 0 || box.height <= 0) return false;
    const style = getComputedStyle(el);
    return style.visibility !== "hidden" && style.display !== "none";
  };
  // 글을 max 자(UTF-16 단위)까지 자른다. 이모지 같은 서로게이트 쌍이 상한에 걸리면 그 쌍 앞에서 자르고, 짝 없는 서로게이트는 U+FFFD 로
  // 바꾼다. 짝 없는 서로게이트가 도구 답 JSON 에 들어가면 Hermes 가 해석하지 못한다. 서버(PageReadScript.clip)도 같은 규칙으로 자른다
  const LONE_SURROGATE =
    /[\uD800-\uDBFF](?![\uDC00-\uDFFF])|(?<![\uD800-\uDBFF])[\uDC00-\uDFFF]/g;
  const cut = (value, max) => {
    // 상한 뒤는 버리므로 먼저 줄여 긴 본문 전체를 훑지 않는다. 그 자리에서 갈린 반쪽은 max 칸에 남아 함께 버려진다
    const text = String(value)
      .slice(0, max + 1)
      .replace(LONE_SURROGATE, "\uFFFD");
    if (text.length <= max) return text;
    const code = text.charCodeAt(max - 1);
    return text.slice(0, code >= 0xd800 && code <= 0xdbff ? max - 1 : max);
  };
  const clip = (value) =>
    cut((value || "").replace(/\s+/g, " ").trim(), MAX_LABEL);
  const kindOf = (el) => {
    const tag = el.tagName.toLowerCase();
    if (el.isContentEditable && !["input", "textarea", "select"].includes(tag))
      return "editor";
    if (tag === "a") return "link";
    if (tag === "input") {
      const type = (el.getAttribute("type") || "text").toLowerCase();
      return ["button", "submit", "reset", "image"].includes(type)
        ? "button"
        : "input";
    }
    if (tag === "select" || tag === "textarea") return tag;
    return "button";
  };
  const labelOf = (el, kind) => {
    const aria = el.getAttribute("aria-label");
    if (aria) return clip(aria);
    if (kind === "input" || kind === "select" || kind === "textarea") {
      // 끼워진 화면과 shadow DOM 의 칸은 그 문서 안에서 이름표를 찾는다
      const scope =
        typeof el.getRootNode === "function" && el.getRootNode().querySelector
          ? el.getRootNode()
          : document;
      const byId = el.id
        ? scope.querySelector(`label[for="${CSS.escape(el.id)}"]`)
        : null;
      const wrap = el.closest("label");
      return clip(
        (byId && byId.innerText) ||
          (wrap && wrap.innerText) ||
          el.getAttribute("placeholder") ||
          el.getAttribute("name"),
      );
    }
    if (el.tagName.toLowerCase() === "input")
      return clip(el.value || el.getAttribute("alt"));
    if (kind === "editor")
      return clip(
        el.getAttribute("aria-placeholder") ||
          el.getAttribute("data-placeholder") ||
          el.getAttribute("title"),
      );
    return clip(
      el.innerText || el.getAttribute("title") || el.getAttribute("alt"),
    );
  };
  // name="action"인 칸이 form.action을 가려도 브라우저가 해석한 실제 제출 주소를 읽는다.
  const formAction = (form) =>
    Object.getOwnPropertyDescriptor(
      HTMLFormElement.prototype,
      "action",
    ).get.call(form);
  const reasonOf = (el, kind, label) => {
    if (kind === "input" || kind === "select" || kind === "textarea") {
      const type = (el.getAttribute("type") || "").toLowerCase();
      if (
        type === "password" ||
        SECRET_AUTOCOMPLETE.test(el.getAttribute("autocomplete") || "") ||
        SECRET_LABEL.test(label)
      )
        return "secret";
      return null;
    }
    return null;
  };
  const textField = (el) =>
    el.tagName === "TEXTAREA" ||
    (el.tagName === "INPUT" && ["text", "search", "url"].includes(el.type));
  // 서버가 저장한 본인 정보를 넣은 결제 창이다(login-screen.ts 의 markIdentity). 사이트가 칸을 바꾸거나 다시 그려도 같은 문서면 참이다
  const identityFilled =
    document.documentElement.hasAttribute("data-fos-identity") ||
    performance.getEntriesByName("data-fos-identity").length > 0;
  const protectedValue = (el, row) =>
    identityFilled ||
    row.reason === "secret" ||
    ["password", "email", "tel"].includes(el.type) ||
    ["email", "tel"].includes(el.inputMode) ||
    /^(?:disc|circle|square)$/.test(getComputedStyle(el).webkitTextSecurity) ||
    /(?:^|\s)(?:username|email|tel(?:-[a-z]+)?)(?=\s|$)/i.test(
      el.autocomplete || "",
    );
  // 연락처와 번호 모양은 자르기 전에 가린다. 자른 뒤에는 앞부분만 남아 서버의 PersonalDataPatterns 가 찾지 못한다.
  // 이메일을 먼저 찾아 번호로 시작하는 주소도 통째로 가린다. 이메일과 전화번호의 식은 PersonalDataPatterns 와 같다.
  const privateText =
    /(?<![A-Za-z0-9._%+-])[A-Za-z0-9._%+-]+@[A-Za-z0-9-]{1,63}(?:\.[A-Za-z0-9-]{1,63}){0,10}\.[A-Za-z]{2,63}|(?<!\d)\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\d|3[01])[- ]?[1-8]\d{6}(?!\d)|(?<!\d)(?:\d{15,16}|\d{4}(?:[- ]\d{4}){3}|\d{4}[- ]\d{6}[- ]\d{5})(?!\d)|(?<!\d)(?:\+82[- ]?1[016789]|01[016789])[- ]?\d{3,4}[- ]?\d{4}(?!\d)|(?<![\d-])0(?:2|[3-6][1-5]|70)[- )]\d{3,4}[- ]\d{4}(?![\d-])/g;
  // 번호 모양이 우연히 겹친 기간과 바코드만 그대로 읽는다. 기준은 PersonalDataPatterns.maskFieldText 와 같다.
  const confirmed = (text) => {
    if (text.includes("@")) return true;
    const digits = text.replace(/\D/g, "");
    if (/^\d{13}$/.test(text)) {
      const sum = [2, 3, 4, 5, 6, 7, 8, 9, 2, 3, 4, 5].reduce(
        (total, weight, index) => total + weight * Number(digits[index]),
        0,
      );
      if ((11 - (sum % 11)) % 10 === Number(digits[12])) return true;
      // 2020년 10월부터 받은 번호는 검증 숫자가 맞지 않는다. 틀려도 가리고, EAN-13 이 맞는 한국 상품 바코드만 남긴다
      const ean = Array.from(digits).reduce(
        (total, digit, index) => total + Number(digit) * (index % 2 ? 3 : 1),
        0,
      );
      return !(text.startsWith("880") && ean % 10 === 0);
    }
    if (digits.length < 15) return true;
    // 연도 넷은 카드의 검증 숫자가 맞기도 한다. 카드 번호는 19 나 20 으로 시작하지 않는다
    if (/^(?:19|20)\d\d(?:[- ](?:19|20)\d\d){3}$/.test(text)) return false;
    const sum = Array.from(digits)
      .reverse()
      .reduce((total, digit, index) => {
        const value = Number(digit) * (index % 2 ? 2 : 1);
        return total + (value > 9 ? value - 9 : value);
      }, 0);
    return sum % 10 === 0;
  };
  const maskPrivate = (value) => {
    // 판정할 때만 전각 숫자를 바꾼다. 가림에 걸리지 않은 글은 그대로 읽는다.
    const scan = value.replace(/[０-９－　]/g, (char) =>
      char.normalize("NFKC"),
    );
    let previous = 0;
    let masked = "";
    privateText.lastIndex = 0;
    for (let match; (match = privateText.exec(scan));) {
      if (!confirmed(match[0])) {
        // 연도 뒤에 붙은 카드 번호처럼 겹친 자리에서 시작하는 번호를 놓치지 않는다
        privateText.lastIndex = match.index + 1;
        continue;
      }
      masked += value.slice(previous, match.index) + "[가림]";
      previous = match.index + match[0].length;
    }
    return masked + value.slice(previous);
  };
  const once = (compute) => {
    const known = new WeakMap();
    return (key) => {
      if (!known.has(key)) known.set(key, compute(key));
      return known.get(key);
    };
  };
  // 합친 칸(rowspan, colspan)을 펼쳐 칸마다 차지하는 행과 열을 구한다. 큰 표를 칸마다 다시 훑지 않게 한 번만 구한다
  const layoutOf = once((table) => {
    const rows = Array.from(table.rows);
    const places = new Map();
    let section = null;
    let filled = [];
    for (const [y, row] of rows.entries()) {
      if (row.parentElement !== section) {
        section = row.parentElement;
        filled = [];
      }
      let x = 0;
      for (const cell of row.cells) {
        while (filled[x] > y) x += 1;
        const right = x + cell.colSpan;
        const bottom = y + (cell.rowSpan || Infinity);
        places.set(cell, { x, right, y, bottom, section });
        for (; x < right; x += 1) filled[x] = bottom;
      }
    }
    const rowHeaders = Array.from(places).filter(
      ([cell]) =>
        cell.tagName === "TH" && !["col", "colgroup"].includes(cell.scope),
    );
    return { rows, places, rowHeaders };
  });
  const headerText = once((cell) => cell.innerText);
  const headerRow = once(
    (row) =>
      row.parentElement.tagName === "THEAD" ||
      (row.querySelector(":scope > th") &&
        Array.from(row.cells).every(
          (cell, index) =>
            cell.tagName === "TH" ||
            (index === 0 &&
              !cell.innerText.trim() &&
              !cell.querySelector("input,textarea,select")),
        )),
  );
  // 칸의 행 제목과 열 제목이다. 하나만 고르면 "1" 같은 행 번호만 남아 열의 용도가 빠진다
  const tableHeaders = (el) => {
    const cell = el.closest("td,th");
    const table = cell?.closest("table");
    if (!table) return [];
    const { rows, places, rowHeaders } = layoutOf(table);
    const at = places.get(cell);
    if (!at) return [];
    const named = (cell.headers || "")
      .split(/\s+/)
      .map((id) => cell.getRootNode().getElementById?.(id))
      .filter(
        (header) =>
          header?.tagName === "TH" && header.closest("table") === table,
      );
    if (named.length) return named.map((header) => header.innerText);
    let rowHeader = null;
    for (const [header, place] of rowHeaders) {
      if (
        place.section === at.section &&
        place.y <= at.y &&
        at.y < place.bottom &&
        place.right <= at.x &&
        (!rowHeader || place.x > rowHeader.x)
      )
        rowHeader = { x: place.x, text: headerText(header) };
    }
    // 표 머리와, 이 칸 위로 가장 가까운 제목 행의 묶음을 본다
    const above = rows.slice(0, at.y);
    const near = new Set();
    for (const row of above.toReversed()) {
      if (headerRow(row)) near.add(row);
      else if (near.size) break;
    }
    const columns = above
      .filter((row) => near.has(row) || row.parentElement.tagName === "THEAD")
      .flatMap((row) => Array.from(row.cells))
      .filter((header) => {
        const place = places.get(header);
        return place.x < at.right && at.x < place.right;
      })
      .map(headerText);
    return [rowHeader?.text, ...columns];
  };
  const fieldContext = (el, row) => {
    const description = el.closest("dd")?.previousElementSibling;
    const context = [
      ...Array.from(el.labels || [], (label) => label.innerText),
      ...(el.getAttribute("aria-labelledby") || "")
        .split(/\s+/)
        .map((id) => el.getRootNode().getElementById?.(id)?.innerText),
      ...tableHeaders(el),
      description?.tagName === "DT" ? description.innerText : "",
      el.closest("fieldset")?.querySelector(":scope > legend")?.innerText,
    ]
      .map(clip)
      .filter(Boolean);
    return {
      ref: row.ref,
      kind: row.kind,
      label: row.label,
      context: [...new Set(context)].slice(0, 8),
      type: clip(el.type),
      name: clip(el.name),
      id: clip(el.id),
      autocomplete: clip(el.autocomplete),
      inputmode: clip(el.inputMode),
    };
  };
  // 주소(href) 없는 <a> 가운데 요소로 세지 않는 것이다. 글이 없거나, 다른 조작 요소를 감쌌거나, 이름표만 단 책갈피다.
  // 번호가 어긋나지 않게 로그인 요약 식(login-screen.ts)과 같은 글로 두고 서버 테스트가 대조한다
  const deadAnchor = (el, controls) => {
    if (!el.matches("a:not([href])") || el.hasAttribute("role")) return false;
    const name =
      el.getAttribute("aria-label") ||
      el.innerText ||
      el.getAttribute("title") ||
      el.getAttribute("alt") ||
      "";
    return (
      !name.trim() ||
      !!el.querySelector(controls) ||
      (!!el.name && getComputedStyle(el).cursor !== "pointer")
    );
  };
  // 주소(href) 없이 스크립트로만 움직이는 <a> 도 사람은 누른다
  const selector =
    "a[href], a:not([href]), button, input:not([type=hidden]), select, textarea, summary, [role=button], [role=link], [role=checkbox], [role=radio], [role=switch], [role=tab], [role=option], [contenteditable]:not([contenteditable=false])";
  const roleOf = (el) => (el.getAttribute("role") || "").toLowerCase();
  // 켜고 끄는 요소다. 누르면 상태가 뒤집히므로 늘 쓰기다
  const toggleOf = (el, kind) =>
    (kind === "input" && ["checkbox", "radio"].includes(el.type)) ||
    ["checkbox", "radio", "switch"].includes(roleOf(el));
  // 켜짐 상태다. 정할 수 없으면(mixed, 속성 없음) null 이다
  const checkedOf = (el) => {
    if (el.tagName.toLowerCase() === "input") return el.checked;
    const aria = el.getAttribute("aria-checked");
    return aria === "true" ? true : aria === "false" ? false : null;
  };
  const withoutHash = (url) => String(url).split("#")[0];
  // 쓰기가 아닌 누르기인가. 켜고 끄는 요소, 눌림 표시 단추, 선택지·탭 모양, aria-expanded 링크, 사람 몫, 꺼진 요소, 제출 단추는 늘 쓰기다
  const freeOf = (el, kind, row) => {
    const role = roleOf(el);
    if (
      row.human_only ||
      row.disabled ||
      row.toggle ||
      el.hasAttribute("aria-pressed") ||
      role === "option" ||
      role === "tab"
    )
      return false;
    if (el.form && (el.type === "submit" || el.type === "image")) return false;
    if (kind === "link") {
      return (
        !el.hasAttribute("aria-expanded") &&
        /^https?:$/.test(el.protocol || "") &&
        withoutHash(el.href) !== withoutHash(location.href) &&
        readableAddress(el.href)
      );
    }
    // 결제 화면의 펼치기 단추도 쓰기로 본다. 읽기만 하는 범위가 돈이 나가는 단추를 누르지 않게 하는 구조 경계다
    return (
      kind === "button" &&
      !paymentScreen &&
      (el.hasAttribute("aria-expanded") ||
        el.tagName.toLowerCase() === "summary")
    );
  };
  // 쓰기가 아닌 누르기는 아니지만 읽으려고 누를 수 있는 요소의 종류다. 탭과 선택지 모양, aria-expanded 링크는 tab_like, 그 밖의
  // 정할 수 없는 단추와 링크(이름 없는 단추, 제자리 링크)는 undecided 다. 쓰기로 정한 요소(켜고 끄는 요소, 눌림 표시 단추, 사람 몫,
  // 꺼진 요소, 제출 단추)와 free_click 요소에는 붙이지 않는다. 서버가 읽기만 하는 범위에서 넓힌 누르기로 받을지 정한다
  const clickKindOf = (el, kind, row) => {
    if (row.free_click || (kind !== "button" && kind !== "link")) return "";
    // 결제 화면에서는 읽으려고 누르는 요소를 두지 않는다. 읽기만 하는 범위가 돈이 나가는 단추를 누르지 않게 하는 구조 경계다
    if (paymentScreen) return "";
    if (
      row.human_only ||
      row.disabled ||
      row.toggle ||
      el.hasAttribute("aria-pressed") ||
      (el.form && (el.type === "submit" || el.type === "image"))
    )
      return "";
    const role = roleOf(el);
    if (
      role === "option" ||
      role === "tab" ||
      (kind === "link" && el.hasAttribute("aria-expanded"))
    )
      return "tab_like";
    return "undecided";
  };
  // 이름이 숫자 한 글자이거나 빈 단추가 한 덩어리에 10개 이상 모이면 키패드로 보고 사람 몫(secret)으로 둔다. 달력은 뺀다. 사이트를 보지 않는다
  const keypad = new Set();
  // 키패드로 잡은 덩어리와 그 안의 키다. 상품 그림 목록인지는 아래에서 다시 본다
  const keyGroups = new Map();
  const KEYS = "button, [role=button], input[type=button]";
  const keyName = (el) =>
    (el.innerText || el.value || el.getAttribute("aria-label") || "").trim();
  const keys = [...document.querySelectorAll(KEYS)].filter(
    (el) => visible(el) && /^\d?$/.test(keyName(el)),
  );
  // 날짜 단추가 이어지는 달력인가. 숫자 단추 전체가 1일부터 말일까지 빠짐없이 이어진 달과 그 앞뒤 달의 날짜뿐이고 한 줄에 일곱 칸으로
  // 놓였을 때만 달력이다. 하나라도 어긋나면 키패드로 둔다. 비밀번호 키패드를 놓치는 것보다 달력을 막는 편이 안전하다
  const isCalendar = (area, group) => {
    // 이전 달과 다음 달 화살표처럼 이름 없는 단추는 두 개까지만 둔다. 그보다 많으면 이름 없는 키패드가 섞였을 수 있다
    if (group.filter((key) => !keyName(key)).length > 2) return false;
    const runs = [];
    for (const el of area.querySelectorAll(KEYS)) {
      // "24 오늘" 처럼 날짜 뒤에 붙은 표시는 뺀다
      const digits = /^\d{1,2}(?=\s|$)/.exec(keyName(el));
      if (!digits || !visible(el)) continue;
      const date = { day: Number(digits[0]), box: el.getBoundingClientRect() };
      const run = runs.at(-1);
      if (run && run.at(-1).day + 1 === date.day) run.push(date);
      else runs.push([date]);
    }
    const toMonthEnd = (run) => run.at(-1).day >= 28 && run.at(-1).day <= 31;
    const whole = (run) => !!run && run[0].day === 1 && toMonthEnd(run);
    // 앞달의 끝은 뒤에, 다음 달의 첫머리는 앞에 온전한 달이 있어야 한다. 0 이나 섞인 숫자는 어느 쪽도 아니다
    const before = (i) =>
      runs[i] && !whole(runs[i]) && toMonthEnd(runs[i]) ? runs[i] : [];
    const after = (i) =>
      runs[i] && !whole(runs[i]) && runs[i][0].day === 1 ? runs[i] : [];
    const placed = new Set();
    for (let i = 0; i < runs.length; i++) {
      if (!whole(runs[i])) continue;
      const parts = [before(i - 1), runs[i], after(i + 1)];
      for (const part of parts) placed.add(part);
      const dates = parts.flat();
      const center = ({ box }) => box.left + box.width / 2;
      const weekly = dates.every((date, at) => {
        const next = dates[at + 7];
        return (
          !next ||
          (Math.abs(center(next) - center(date)) < date.box.width / 2 &&
            next.box.top > date.box.top)
        );
      });
      if (!weekly) return false;
    }
    return runs.length > 0 && runs.every((run) => placed.has(run));
  };
  {
    const counts = new Map();
    const lift = (key, visit) => {
      let node = key.parentElement;
      for (let depth = 0; node && depth < 3; depth++) {
        if (visit(node)) return;
        node = node.parentElement;
      }
    };
    for (const key of keys)
      lift(key, (node) => {
        if (!counts.has(node)) counts.set(node, []);
        counts.get(node).push(key);
        return false;
      });
    const calendars = new Map();
    for (const key of keys)
      lift(key, (node) => {
        const group = counts.get(node);
        if (group.length < 10) return false;
        if (!calendars.has(node)) calendars.set(node, isCalendar(node, group));
        if (calendars.get(node)) return true;
        keypad.add(key);
        keyGroups.set(node, group);
        return true;
      });
  }
  // 그 요소의 가운데를 누르면 실제로 눌리는 요소다. 가운데가 보이는 영역 밖이면 null 이다
  const topAt = (el) => {
    const box = el.getBoundingClientRect();
    const x = box.left + box.width / 2;
    const y = box.top + box.height / 2;
    return x < 0 || y < 0 || x >= innerWidth || y >= innerHeight
      ? null
      : document.elementFromPoint(x, y);
  };
  // 넘침을 자르는 상자 밖으로 밀려 가운데가 보이지 않는가. 그 자리에는 상자 밖의 다른 요소가 있을 뿐 덮인 것이 아니고, 누르기가 굴려서 보이게 한다
  const clipped = (el) => {
    const box = el.getBoundingClientRect();
    const x = box.left + box.width / 2;
    const y = box.top + box.height / 2;
    let position = getComputedStyle(el).position;
    for (
      let outer = el.parentElement;
      outer && outer !== document.body;
      outer = outer.parentElement
    ) {
      const style = getComputedStyle(outer);
      if (style.display === "contents") continue;
      const inline = style.display === "inline";
      const moved =
        !inline &&
        [style.transform, style.perspective, style.filter].some(
          (value) => value !== "none",
        );
      // 띄운 요소는 자리의 기준이 아닌 상자에 잘리지 않는다. 변형한 상자는 고정한 요소에도 자리의 기준이다
      if (
        !moved &&
        (position === "fixed" ||
          (position === "absolute" && style.position === "static"))
      )
        continue;
      const view = outer.getBoundingClientRect();
      if (
        !inline &&
        ((style.overflowX !== "visible" && (x < view.left || x > view.right)) ||
          (style.overflowY !== "visible" && (y < view.top || y > view.bottom)))
      )
        return true;
      position = style.position;
    }
    return false;
  };
  // 요소를 덮은 요소다. 대상을 품지 않는 가장 바깥 조상까지 올라가 팝업 하나를 통째로 잡는다. 덮이지 않았으면 null 이다.
  // 눌린 요소가 대상을 품은 조상이면 대상이 누르기를 받지 않을 뿐이거나 조상의 꾸밈이 덮은 것이라 닫을 팝업이 없다
  const coverOf = (el, hit = topAt(el)) => {
    if (
      !hit ||
      el.contains(hit) ||
      hit.contains(el) ||
      hit.closest("label")?.control === el ||
      clipped(el)
    )
      return null;
    let root = hit;
    while (root.parentElement && !root.parentElement.contains(el))
      root = root.parentElement;
    return root;
  };
  // 덮은 요소가 차지하는 자리다. 크기가 없는 껍데기 안에 고정된 팝업이 있어 눌린 요소부터 바깥까지 합친다
  const areaOf = (hit, root) => {
    const area = { left: Infinity, top: Infinity, right: 0, bottom: 0 };
    for (let node = hit; node; node = node.parentElement) {
      const box = node.getBoundingClientRect();
      if (box.width > 0 && box.height > 0) {
        area.left = Math.min(area.left, box.left);
        area.top = Math.min(area.top, box.top);
        area.right = Math.max(area.right, box.right);
        area.bottom = Math.max(area.bottom, box.bottom);
      }
      if (node === root) break;
    }
    return area;
  };
  // 화면 위에 떠서 지금 바로 누를 수 있는 요소인가. 문서 끝에 붙인 팝업의 단추를 요소 수 상한 뒤에서도 남길 때 본다
  const floating = (el) => {
    if (!el.contains(topAt(el))) return false;
    for (let node = el; node; node = node.parentElement)
      if (
        getComputedStyle(node).position === "fixed" ||
        node.matches("dialog[open]")
      )
        return true;
    return false;
  };
  let optionCount = 0;
  const elements = [];
  const nodes = [];
  let more = false;
  let seen = 0;
  let payments = 0;
  let others = 0;

  // 로그인 양식이 있어도 그 옆의 본문은 그대로 쓴다. form 속성으로 연결된 바깥 단추도 같은 양식으로 본다.
  const protectedGroups = new Set();
  const keySelector =
    "button,input[type=button],input[type=submit],[role=button]";
  // 비밀 칸이나 양식 옆에 별도로 뜬 키패드는 숫자와 확인 단추를 한 묶음으로 잠근다.
  const protectKeypad = (area) => {
    if (!area || area.matches("main,nav,article,aside,[role=navigation]"))
      return;
    const keys = area.matches(keySelector)
      ? [area]
      : Array.from(area.querySelectorAll(keySelector)).filter(
          (key) => !key.closest("nav,[role=navigation]") && visible(key),
        );
    // 이름 없는 단추 하나만으로는 키패드로 보지 않는다.
    const names = keys.map((key) => labelOf(key, "button"));
    if (
      names.some((name) => /^[0-9]$/.test(name)) ||
      names.filter((name) => !name).length > 1
    ) {
      for (const key of keys) protectedGroups.add(key);
    }
  };
  let hasSecret = false;
  for (const field of document.querySelectorAll("input,select,textarea")) {
    const kind = kindOf(field);
    if (
      kind === "button" ||
      !visible(field) ||
      reasonOf(field, kind, labelOf(field, kind)) !== "secret"
    )
      continue;
    hasSecret = true;
    const form = field.form || field.closest("[role=form],fieldset");
    protectedGroups.add(field);
    if (form) protectedGroups.add(form);
    // 비밀 칸이나 양식 하나를 감싼 껍데기를 지나 이웃한 묶음까지만 본다.
    let anchor = form || field;
    while (
      anchor.parentElement?.matches("label,div,span,section") &&
      anchor.parentElement.childElementCount === 1
    ) {
      anchor = anchor.parentElement;
    }
    // form 없이 비밀 칸과 단추를 나란히 놓은 로그인 상자도 있다.
    if (!form && anchor.nextElementSibling?.matches(keySelector))
      protectedGroups.add(anchor.nextElementSibling);
    protectKeypad(anchor.previousElementSibling);
    protectKeypad(anchor.nextElementSibling);
  }
  // 양식에서 멀리 떨어진 본문 끝은 별도로 뜬 레이어만 본다. 게시판의 쪽 번호는 키패드가 아니다.
  const overlay = document.body?.lastElementChild;
  if (
    hasSecret &&
    overlay &&
    (overlay.matches("dialog,[role=dialog],[aria-modal=true],[popover]") ||
      getComputedStyle(overlay).position === "fixed") &&
    !overlay.querySelector(
      "main,article,form,input:not([type=button],[type=submit]),textarea,select",
    )
  ) {
    protectKeypad(overlay);
  }
  // 주소가 바뀌지 않는 주문서와 이체 확인 창도 매 조작 직전에 다시 본다.
  const HEADING =
    "h1,h2,h3,legend,[role=heading],[role=group][aria-label],fieldset[aria-label],[role=dialog][aria-label],[role=alertdialog][aria-label],dialog[aria-label]";
  const headingsOf = (selectors) =>
    Array.from(document.querySelectorAll(selectors))
      .filter(visible)
      .map((el) => ({
        name: clip(el.getAttribute("aria-label") || el.innerText),
        el,
      }));
  const headingRows = headingsOf(HEADING);
  const headings = headingRows.map((row) => row.name);
  // 확정 단추의 이름에서 앞뒤에 붙은 금액을 뺀다
  const withoutAmount = (name) =>
    name
      .replace(/^(?:[₩￦][\d,.]+|[\d,.]+(?:원|KRW|만원|천원))/i, "")
      .replace(/(?:[₩￦][\d,.]+|[\d,.]+(?:원|KRW|만원|천원))$/i, "");
  // 이체를 확정하는 이름인가. 이체 화면에서는 "확인" 처럼 짧은 이름도 확정으로 본다
  const confirmsTransfer = (name, onTransferScreen) => {
    const action = withoutAmount(name);
    return (
      /^(?:(?:계좌)?(?:이체|송금)(?:하기|확정|확인)?|confirmtransfer)$/i.test(
        action,
      ) ||
      (action !== name && action === "보내기") ||
      (onTransferScreen &&
        /^(?:보내기|확인|확인하기|예|confirm)$/i.test(action))
    );
  };
  // 이체와 글자만 겹치는 말이다. 여기 없는 말은 이체로 보고 잠근다. "당발송금" 이나 "환전송금" 은 실제 송금이라 "발송금" 과 "전송금" 은
  // 낱말의 시작일 때만 빼고, "이체인증" 과 "이체중계좌" 는 실제 이체라 빼지 않는다
  const NOT_TRANSFER =
    /(?<![선후])배송금|(?<![가-힣])(?:총|생|재)?[운방발전수]송금|(?:어린이|아이|놀이)체험|(?:어린이|아이)체육|종이체인(?![증출])|아이체중계(?!좌)/g;
  // 이체를 뜻하는 낱말이 있는가. 글자만 겹치는 말을 뺀 나머지에서 찾는다
  const mentionsTransfer = (text) =>
    /이체|송금|transfer/i.test((text || "").replace(NOT_TRANSFER, " "));
  // 메뉴 말고 화면에 보이는 이체 신호다. 하나라도 있으면 메뉴 제목도 이체 화면의 신호로 남긴다
  const transferOutside = (area) => {
    // 제목이 이체 화면이라고 알리면 단추 이름이 "다음" 이나 "승인" 이어도 신호다. 내역이나 안내 화면의 제목은 뺀다
    const titled = headingsOf(HEADING + ",h4,h5,h6").some(
      ({ el, name }) =>
        !area.contains(el) &&
        mentionsTransfer(name) &&
        !/(?:내역|조회|안내)$/.test(name),
    );
    if (titled) return true;
    // 주문서의 결제 수단을 고르는 칸이다. "즉시이체" 처럼 돈을 바로 보내는 이름은 넣지 않는다
    const PAY_METHOD = /^(?:(?:실시간)?계좌이체(?:\(.*\))?|무통장입금.*)$/;
    const CHOICE =
      "input[type=radio],input[type=checkbox],[role=radio],[role=checkbox]";
    // 이체 화면이라면 확정으로 볼 요소와, 이름에 이체 낱말이 든 단추나 칸이다. 다른 화면으로 가는 링크는 이름이 메뉴 항목이면 둔다.
    // 지금 보는 화면을 가리키는 링크는 단추처럼 본다
    const confirming = Array.from(
      document.querySelectorAll(selector + ",[onclick]"),
    ).some((el) => {
      if (el.contains(area) || !visible(el)) return false;
      // 그림으로만 이름을 단 단추도 있어 안쪽 그림의 이름을 함께 본다
      const labels = [
        labelOf(el, kindOf(el)),
        ...Array.from(el.querySelectorAll("img[alt]"), (image) => image.alt),
      ];
      const leaves =
        /^https?:$/.test(el.protocol) &&
        withoutHash(el.href) !== withoutHash(location.href) &&
        !el.matches("[onclick],[role=button],[role=tab]");
      const item = area.contains(el)
        ? /^(?:계좌)?(?:이체|송금)(?:하기)?$/
        : /^(?:이체|송금)$/;
      const choice = el.matches(CHOICE) || !!el.querySelector(CHOICE);
      return labels.some((label) => {
        const name = label.replace(/\s/g, "");
        if (choice && PAY_METHOD.test(name)) return false;
        return leaves
          ? confirmsTransfer(name, true) && !item.test(name)
          : confirmsTransfer(name, true) || mentionsTransfer(label);
      });
    });
    if (confirming || /보낼까요|보내시겠/.test(document.body.innerText))
      return true;
    // 제목 목록은 이름 없는 대화 상자, shadow DOM, 끼운 화면 안을 보지 않는다. 그 안의 이체 문구를 찾는다
    const tellsTransfer = (text) =>
      mentionsTransfer(text) || /보낼까요|보내시겠/.test(text || "");
    if (
      Array.from(
        document.querySelectorAll(
          "dialog,[role=dialog],[role=alertdialog],[aria-modal=true]",
        ),
      ).some(
        (el) => el.getClientRects().length > 0 && tellsTransfer(el.innerText),
      )
    )
      return true;
    const roots = [document];
    for (let index = 0; index < roots.length; index++) {
      const root = roots[index];
      if (index > 0) {
        const text = root.body
          ? root.body.innerText
          : Array.from(root.children)
              .filter((child) => !child.matches("style,script"))
              .map((child) => child.innerText)
              .join("\n");
        if (tellsTransfer(text)) return true;
      }
      for (const el of root.querySelectorAll("*")) {
        if (el.shadowRoot) roots.push(el.shadowRoot);
        if (!el.matches("iframe,frame")) continue;
        try {
          if (el.contentDocument) roots.push(el.contentDocument);
        } catch {
          // 다른 출처의 화면은 읽을 수 없다. 그 안의 요소는 읽기 목록에도 나오지 않는다
        }
      }
    }
    return false;
  };
  // 사이트 메뉴의 분류 제목이다. 제목 바로 아래가 링크만 든 목록이고, 보이는 제목이 셋 이상 모인 가장 작은 덩어리에 다른 화면으로 가는
  // 링크만 있으며, 화면 어디에도 다른 이체 신호가 없어야 한다. 하나라도 어긋나면 이체 화면의 제목으로 본다
  const siteMenuHeading = ({ el, name }) => {
    if (!/^(?:이체|송금)$/.test(name.replace(/\s/g, ""))) return false;
    if (el.closest("form")) return false;
    const list = el.nextElementSibling;
    if (!list?.matches("ul,ol") || !list.querySelector("a[href]")) return false;
    // 받는 사람이나 금액처럼 링크가 아닌 글이 보이면 메뉴가 아니다
    const texts = document.createTreeWalker(list, NodeFilter.SHOW_TEXT);
    while (texts.nextNode()) {
      const text = texts.currentNode;
      if (!text.data.trim() || text.parentElement.closest("a[href]")) continue;
      const range = document.createRange();
      range.selectNodeContents(text);
      if (
        range.getClientRects().length > 0 &&
        getComputedStyle(text.parentElement).visibility !== "hidden"
      )
        return false;
    }
    // 메뉴의 다른 칸에 있는 광고는 두고, 제목이 든 칸 안의 끼운 화면만 이체 화면의 일부로 본다
    if (el.parentElement?.querySelector("iframe")) return false;
    for (
      let area = el.parentElement;
      area && area !== document.body;
      area = area.parentElement
    ) {
      if (
        area.querySelector(
          keySelector +
            ",input,select,textarea,form,[onclick],[role=link],[role=tab],[role=textbox],[contenteditable]",
        ) ||
        Array.from(area.querySelectorAll("a")).some(
          (link) =>
            !/^https?:$/.test(link.protocol) ||
            // 지금 보는 화면으로 다시 가는 메뉴 링크는 흔해서 같은 문서 안에서 움직이는 # 링크만 막는다
            (link.href.includes("#") &&
              withoutHash(link.href) === withoutHash(location.href)),
        )
      )
        return false;
      if (
        Array.from(area.querySelectorAll("h1,h2,h3")).filter(visible).length >=
        3
      )
        return !transferOutside(area);
    }
    return false;
  };
  const transferArea = headingRows.some((row) => {
    if (siteMenuHeading(row)) return false;
    const heading = row.name;
    const name = heading.replace(/\s/g, "").replace(/\?$/, "");
    if (
      /^(?:최종)?(?:계좌)?(?:이체|송금)(?:하기|확인|확정|내용확인|정보확인|금액확인)?$/.test(
        name,
      )
    )
      return true;
    const hasAmount = /(?:[₩￦]\d|\d[\d,.]*(?:[만천]?원|KRW))/i.test(name);
    // "어린이 체험" 처럼 낱말 가운데의 글자는 이체가 아니다. 공백을 지우기 전 원문에서 낱말 시작만 본다.
    const transferWord =
      /(?<=^|[\s[(【]|계좌|해외|즉시|예약|간편|자동|타행|당행|\d|\d[만천]?원|KRW)(?:이체|송금)(?!\s*(?:내역|조회|결과|한도|안내|수수료))/i.test(
        heading,
      );
    // 물음표만으로는 잠그지 않는다. 은행 FAQ 의 "이체 수수료는 얼마인가요?" 는 묻는 글이다.
    if (
      transferWord &&
      (hasAmount || /(?:까요|습니까|래요|하시겠어요|진행|실행)$/.test(name))
    )
      return true;
    // 금액이 없으면 받는 사람과 동사 사이에 메일이나 메시지 같은 목적어가 없어야 한다.
    const send = /(?:보낼까요|보내시겠습니까|보내시겠어요)$/;
    const recipient = name.match(/(?:님께|님에게|에게)(.*)$/);
    const moneyWord =
      recipient && /^(?:돈을|금액을|이금액을|[₩￦\d])/.test(recipient[1]);
    return (
      send.test(name) &&
      (hasAmount || moneyWord || /(?:님께|에게)$/.test(name.replace(send, "")))
    );
  });
  const paymentArea = headings.some((name) =>
    /^(주문서|주문\s*결제|결제\s*(수단|방법|정보|금액)|최종\s*결제|payment\s*(method|details)|checkout)/i.test(
      name,
    ),
  );
  const authenticationSignal = Array.from(
    document.querySelectorAll(
      "input,textarea,h1,h2,h3,legend,[role=heading],[role=dialog]",
    ),
  ).some((element) => {
    if (!visible(element)) return false;
    if (element.autocomplete === "one-time-code") return true;
    const name = labelOf(element, kindOf(element));
    return /결제\s*(비밀\s*번호|암호)|인증\s*(번호|코드)|일회용\s*비밀\s*번호|\bOTP\b|(?:앱|간편\s*인증).{0,16}승인|verification code/i.test(
      name,
    );
  });
  const submitSelector = keySelector + ",a";
  // 상품 그림 목록처럼 이름 없는 단추가 한 줄뿐인 덩어리는 키패드에서 뺀다. 확실하지 않으면 빼지 않는다.
  // 여기서 보는 신호는 예외를 거둘 때만 쓰고 authentication_required 의 기준은 넓히지 않는다
  const MAX_LINE_KEYS = 200;
  const exemptLineKeys = () => {
    // 짧은 이름에 숫자가 있으면 숫자 키로 본다. 상품 이름처럼 긴 글의 숫자는 보지 않는다
    const numbered = (key) =>
      [
        key.innerText,
        key.value,
        key.getAttribute("aria-label"),
        key.getAttribute("title"),
        ...(key.getAttribute("aria-labelledby") || "")
          .split(/\s+/)
          .map((id) => document.getElementById(id)?.textContent),
        ...Array.from(key.querySelectorAll("img[alt]"), (image) => image.alt),
        ...Array.from(key.querySelectorAll("[aria-label]"), (child) =>
          child.getAttribute("aria-label"),
        ),
        ...Array.from(
          key.querySelectorAll("title"),
          (title) => title.textContent,
        ),
      ].some((value) => {
        const name = (value || "").normalize("NFKC").replace(/\s/g, "");
        return name.length <= 8 && /\d/.test(name);
      });
    const boxes = new Map(
      keys.map((key) => [key, key.getBoundingClientRect()]),
    );
    const similar = (a, b) =>
      a.height >= b.height * 0.7 &&
      a.height <= b.height / 0.7 &&
      a.width >= b.width / 2 &&
      a.width <= b.width * 2;
    const middle = (box) => box.top + box.height / 2;
    // 덩어리의 같은 크기 키가 10개 이상 겹치지 않고 한 줄에 있고, 바로 위아래에 비슷한 키가 없어야 목록이다
    const lineOf = (group) => {
      if (group.some(numbered)) return null;
      let main = [];
      for (const key of group) {
        const same = group.filter((other) =>
          similar(boxes.get(other), boxes.get(key)),
        );
        if (same.length > main.length) main = same;
      }
      // 화살표나 배지처럼 크기가 다른 단추는 두 개까지 함께 뺀다
      if (main.length < 10 || group.length - main.length > 2) return null;
      const line = main
        .map((key) => boxes.get(key))
        .sort((a, b) => a.left - b.left);
      const height = Math.min(...line.map((box) => box.height));
      const centers = line.map(middle);
      if (Math.max(...centers) - Math.min(...centers) >= height / 2)
        return null;
      if (line.some((box, i) => i > 0 && box.left < line[i - 1].right - 1))
        return null;
      const area = {
        left: line[0].left,
        right: line[line.length - 1].right,
        top: Math.min(...line.map((box) => box.top)),
        bottom: Math.max(...line.map((box) => box.bottom)),
      };
      // 줄마다 감싼 여러 줄 키패드다. 조상 깊이와 상관없이 화면의 자리로 본다
      const stacked = keys.some((other) => {
        const box = boxes.get(other);
        const gap = Math.abs(middle(box) - centers[0]);
        return (
          !main.includes(other) &&
          similar(box, line[0]) &&
          gap >= height / 2 &&
          gap <= height * 2.5 &&
          box.right > area.left - box.width &&
          box.left < area.right + box.width
        );
      });
      return stacked ? null : { main, area };
    };
    const lines = [];
    for (const group of keyGroups.values()) {
      // 자리 비교는 묶음 크기의 제곱으로 늘어난다. 큰 묶음은 보지 않고 막는다
      if (group.length > MAX_LINE_KEYS) continue;
      const line = lineOf(group);
      if (line) lines.push({ group, ...line });
    }
    if (!lines.length) return;
    // 구매를 맡긴 탭에 결제 단추가 보이면 그 화면의 키는 결제 인증일 수 있다. 다른 주소로 가는 링크는 단추가 아니다
    const amount = "(?:[₩￦]?[\\d,.]+(?:원|KRW)?)?";
    const payName = new RegExp(
      `^${amount}(?:결제하기|결제완료하기|결제확정|주문확정|주문제출|결제|paynow|placeorder|confirmpayment)${amount}$`,
      "i",
    );
    if (
      purchaseAssigned &&
      Array.from(document.querySelectorAll(submitSelector)).some(
        (el) =>
          visible(el) &&
          !(
            el.tagName === "A" &&
            /^https?:$/.test(el.protocol) &&
            withoutHash(el.href) !== withoutHash(location.href)
          ) &&
          payName.test(labelOf(el, kindOf(el)).replace(/\s/g, "")),
      )
    )
      return;
    // 화면 글 전체에서는 비밀번호나 인증번호를 넣으라는 안내만 본다. 결제라는 낱말만으로는 막지 않는다
    const GUIDE =
      /(?:결제|간편|거래|계좌|이체|보안|금융)\s*(?:비밀\s*번호|암호)|(?:비밀\s*번호|핀\s*번호|인증\s*(?:번호|코드)|\bPIN\b|\bOTP\b|password|passcode|verification code).{0,20}(?:입력|눌러)|enter.{0,20}(?:\bPIN\b|password|passcode)|(?:앱|간편\s*인증).{0,16}승인/i;
    // 안내가 줄에서 끊긴 것이다. 두 낱말 사이에 조사와 자리 수만 있을 때만 잇는다
    const WRAPPED =
      /(?:비밀\s*번호|핀\s*번호|인증\s*(?:번호|코드)|\bPIN(?:\s*번호)?)(?:를|을|은|는)?(?:\s*\d{1,2}\s*자리(?:를|을)?)?[ \t]*\n\s*(?:입력|눌러)/i;
    // 자리 수 안내는 그 줄에 다른 낱말이 없을 때만 본다
    const DIGITS_LINE =
      /^[ \t]*(?:비밀\s*번호|핀\s*번호|PIN(?:\s*번호)?)[ \t]*\d{1,2}[ \t]*자리[ \t]*$/im;
    // 안내 낱말만 따로 한 줄에 있는 것이다. 문장 속의 낱말은 보지 않는다
    const TITLE_LINE = /^\s*(?:인증\s*번호|인증\s*코드|핀\s*번호)\s*[:*]?\s*$/m;
    // 키 바로 둘레의 짧은 글에서는 낱말만 있어도 막는다
    const NEAR =
      /비밀\s*번호|핀\s*번호|암호|인증\s*(?:번호|코드)|\bPIN\b|\bOTP\b|password|passcode|verification code/i;
    const nameOf = (el) =>
      [
        el.getAttribute("aria-label"),
        ...(el.getAttribute("aria-labelledby") || "")
          .split(/\s+/)
          .map((id) => el.getRootNode().getElementById?.(id)?.textContent),
      ].join(" ");
    // shadow DOM 과 끼워진 화면 안의 비밀 칸과 안내를 본다. 숨긴 비밀 칸도 신호다
    const foreign = [];
    const roots = [{ root: document, frame: null }];
    for (let index = 0; index < roots.length; index++) {
      const { root, frame } = roots[index];
      const texts = root.body
        ? [root.body.innerText]
        : Array.from(root.children)
            .filter((child) => !child.matches("style,script"))
            .map((child) => child.innerText);
      for (const el of root.querySelectorAll("*")) {
        if (el.shadowRoot) roots.push({ root: el.shadowRoot, frame });
        const tag = el.tagName.toLowerCase();
        if (
          ["input", "select", "textarea"].includes(tag) &&
          el.type !== "hidden" &&
          reasonOf(el, kindOf(el), labelOf(el, kindOf(el))) === "secret"
        )
          return;
        if (el.matches("dialog,[role=dialog],[role=alertdialog]"))
          texts.push(nameOf(el));
        if (el.matches("[role=textbox]") && NEAR.test(nameOf(el))) return;
        if ((tag === "iframe" || tag === "frame") && visible(el)) {
          const outer = frame || el.getBoundingClientRect();
          let inner = null;
          try {
            inner = el.contentDocument;
          } catch {
            inner = null;
          }
          if (inner) roots.push({ root: inner, frame: outer });
          else foreign.push(outer);
        }
      }
      if (
        texts.some((text) =>
          [GUIDE, WRAPPED, DIGITS_LINE, TITLE_LINE].some((pattern) =>
            pattern.test(text || ""),
          ),
        )
      )
        return;
    }
    const near = new Map();
    const guides = (node) => {
      if (!near.has(node)) {
        const text = node.innerText || "";
        near.set(
          node,
          NEAR.test(nameOf(node) + " " + (text.length <= 200 ? text : "")),
        );
      }
      return near.get(node);
    };
    for (const { group, main, area } of lines) {
      // 안을 볼 수 없는 다른 출처의 화면이 키 근처에 있으면 빼지 않는다
      const framed = foreign.some(
        (box) =>
          box.left <= area.right + 100 &&
          box.right >= area.left - 100 &&
          box.top <= area.bottom + 100 &&
          box.bottom >= area.top - 100,
      );
      const guided = main.some((key) => {
        for (
          let node = key, depth = 0;
          node && node !== document.body && depth < 6;
          node = node.parentElement, depth++
        )
          if (guides(node)) return true;
        return false;
      });
      if (!framed && !guided) for (const key of group) keypad.delete(key);
    }
  };
  if (!hasSecret && !authenticationSignal && !paymentArea && !transferArea)
    exemptLineKeys();
  // 단추나 링크가 아닌데 링크나 탭으로 꾸민 요소다. 탭 묶음 안의 탭은 화면 전환이라 onclick 이 있을 때만 보고, 다른 주소로 가는 링크
  // 안의 장식은 그 링크의 이동으로 본다
  const roleSelector = "[role=link],[role=tab]";
  const actsLikeButton = (el) => {
    if (!el.matches(roleSelector) || el.matches(submitSelector)) return false;
    if (el.hasAttribute("onclick")) return true;
    if (roleOf(el) === "tab" && el.closest("[role=tablist]")) return false;
    const outer = el.parentElement?.closest("a[href]");
    return !(
      outer &&
      !outer.hasAttribute("onclick") &&
      /^https?:$/.test(outer.protocol) &&
      withoutHash(outer.href) !== withoutHash(location.href)
    );
  };
  // 결제나 이체 화면의 확정 단추다. 이름과 단추의 구조를 함께 본다
  const submitLike = (el) => {
    if (!visible(el)) return false;
    const name = labelOf(el, kindOf(el)).replace(/\s/g, "");
    const transfer = confirmsTransfer(name, transferArea);
    const payment =
      !purchaseAssigned &&
      /^(?:[\d,.]+원)?(?:결제하기|결제확정|주문확정|주문제출|결제|paynow|placeorder|confirmpayment)$/i.test(
        name,
      );
    return (
      (transfer || payment) &&
      (paymentArea ||
        transferArea ||
        (el.form && el.type === "submit") ||
        (el.matches(keySelector) &&
          (withoutAmount(name) !== name ||
            !el.hasAttribute("aria-expanded"))) ||
        actsLikeButton(el) ||
        (el.tagName === "A" &&
          (!el.hasAttribute("href") ||
            el.protocol === "javascript:" ||
            el.getAttribute("href")?.trim() === "#" ||
            el.hasAttribute("onclick"))))
    );
  };
  // 이체 창 밖에서 금액이 없는 빠른 메뉴만 단추 하나로 보호한다.
  const transferMenu = (el) =>
    !transferArea &&
    /^(?:계좌)?(?:이체|송금)(?:하기)?$/.test(
      labelOf(el, kindOf(el)).replace(/\s/g, ""),
    );
  const paymentControls = Array.from(
    document.querySelectorAll(
      "input[type=radio], [role=radio], select, [autocomplete^='cc-']",
    ),
  );
  const orderHeading = headings.some((name) =>
    /^주문\/결제/.test(name.replace(/\s/g, "")),
  );
  // 주문서일 수 있는 신호다. 하나라도 있으면 결제 링크를 메뉴로 보지 않는다. 결제수단 이름은 사이트마다 달라 고르기 칸은 이름과 보이는지를
  // 따지지 않고 센다
  const orderSignal = [document.title, ...headings].some((name) =>
    /주문\/?결제(?!내역|목록|조회)|(?:주문|구매|결제)(?:하기|확인|진행)(?!내역)|주문서|주문(?:정보|상품|고객|자)|배송(?:지|정보|요청|방법)|결제(?:수단|방법|정보|금액)|최종결제|checkout|payment(?:method|details|option)|placeorder/i.test(
      name.replace(/\s/g, ""),
    ),
  );
  // 고르기 칸 자체는 숨기고 꾸민 글만 보이는 사이트가 있어 감싼 요소가 그려졌는지 본다. 아직 열지 않은 단계의 칸은 세지 않는다
  const choiceShown = paymentControls.some(
    (el) =>
      !el.closest("nav,[role=navigation],[role=search]") &&
      (visible(el) ||
        el.parentElement?.checkVisibility({ visibilityProperty: true })),
  );
  // 주문서나 결제 화면이라는 신호의 이름이다. 이름은 막은 까닭을 알릴 때도 쓴다
  const contextRules = [
    ["payment_area", paymentArea],
    ["order_signal", orderSignal],
    ["transfer_area", transferArea],
    ["secret", hasSecret],
    ["authentication", authenticationSignal],
    ["keypad", keypad.size > 0],
    ["choice", choiceShown],
  ]
    .filter(([, found]) => found)
    .map(([name]) => name);
  // 결제 링크를 메뉴로 볼지는 숨은 고르기 칸까지 센다. 아래에서 잠금을 좁힐 때만 그려진 칸을 본다
  const paymentContext =
    contextRules.length > 0 ||
    paymentControls.some(
      (el) => !el.closest("nav,[role=navigation],[role=search]"),
    );
  const historyHeading = headings.some((name) =>
    /^(?:주문|결제|구매|이용|거래|예매|예약)+(?:내역|목록)/.test(
      name.replace(/\s/g, ""),
    ),
  );
  // 메뉴로 확실히 보이는 결제 링크는 그 링크 하나만 사람 몫으로 보호한다. 내비게이션 안이거나 내역 화면이고, 안에 따로 누를 요소가 없어야
  // 한다. 확실하지 않으면 화면 전체를 잠근다
  const paymentMenu = (el) =>
    !paymentContext &&
    el.tagName === "A" &&
    !el.matches(keySelector) &&
    (historyHeading || !!el.closest("nav,[role=navigation]")) &&
    !el.querySelector(selector + ",[onclick],[tabindex]") &&
    labelOf(el, kindOf(el)).replace(/\s/g, "") === "결제";
  const confirmTargets = new Set(
    Array.from(
      document.querySelectorAll(submitSelector + "," + roleSelector),
    ).filter(
      (el) =>
        submitLike(el) ||
        (transferMenu(el) &&
          (el.matches(submitSelector) || actsLikeButton(el))),
    ),
  );
  const submits = Array.from(confirmTargets).filter(
    (el) => submitLike(el) && !transferMenu(el) && !paymentMenu(el),
  );
  const transferSubmit = submits.some((el) =>
    confirmsTransfer(labelOf(el, kindOf(el)).replace(/\s/g, ""), transferArea),
  );
  const LAYERS =
    "dialog[open],[role=dialog],[role=alertdialog],[aria-modal=true]";
  // 글에 보이는 금액마다 0 이 아닌지다. 자리마다 나눠 그린 숫자는 이어서 보고, 단위가 없어도 천 단위 쉼표가 있으면 금액으로 본다.
  // 엔과 유로는 "4 엔드게임" 같은 제목과 섞이지 않게 숫자에 붙었거나 뒤에 글자가 없을 때만 본다
  const amountsIn = (text) =>
    Array.from(
      (text || "")
        .normalize("NFKC")
        .matchAll(
          /(?<![\d,.\s])[\d,.\s]*\d[\d,.\s]*(?=[백천만]*\s*(?:원|달러|円|\p{Sc}|(?:KRW|USD|EUR|JPY)(?![a-z])|(?:엔|유로)(?!\p{L})|(?<=\d)(?:엔|유로)))|(?:\p{Sc}|KRW|USD|EUR|JPY)\s*\d[\d,.]*|\d{1,3}(?:,\d{3})+/giu,
        ),
      ([amount]) => /[1-9]/.test(amount),
    );
  // 합계를 입력 칸의 값으로 보여 주는 화면이 있다. 단위는 칸 밖에 있을 수 있어 바로 옆 글을 붙이고, 단위가 없어도 세 자리가 넘는 수면 금액으로 본다
  const fieldTexts = (el) => {
    const value = el.value.trim();
    return [
      (el.previousSibling?.textContent ?? "") + value,
      value + (el.nextSibling?.textContent ?? ""),
      /^\d{3,}(?:\.\d+)?$/.test(value) ? value + "원" : "",
    ];
  };
  // 끼운 화면과 shadow DOM 까지 화면에 보이는 글과 입력 칸의 값이다
  const shownTexts = () => {
    const texts = [];
    const roots = [document];
    for (let index = 0; index < roots.length; index++) {
      const root = roots[index];
      if (root.body) texts.push(root.body.innerText);
      else for (const child of root.children) texts.push(child.innerText);
      for (const el of root.querySelectorAll("*")) {
        if (el.shadowRoot) roots.push(el.shadowRoot);
        if (
          el.matches(
            "textarea,input:not([type=hidden],[type=password],[type=checkbox],[type=radio],[type=range],[type=color],[type=file])",
          ) &&
          visible(el)
        )
          texts.push(...fieldTexts(el));
        if (!el.matches("iframe,frame") || !visible(el)) continue;
        try {
          if (el.contentDocument) roots.push(el.contentDocument);
        } catch {
          // 다른 출처의 화면은 읽을 수 없다. 그 안의 요소는 읽기 목록에도 나오지 않는다
        }
      }
    }
    return texts;
  };
  // 결제 단추와 함께 금액을 보이는 가장 가까운 덩어리다. 화면 전체뿐이면 합계 줄이 없는 것으로 본다
  const totalOf = (el) => {
    let area = el.parentElement;
    while (area && !amountsIn(area.innerText).length) area = area.parentElement;
    return !area || area === document.body || area.contains(document.body)
      ? null
      : area;
  };
  const submitsForm = (el) =>
    !!el.form && (el.type === "submit" || el.type === "image");
  const totals = submits.map(totalOf);
  // 예매처럼 고르기 전부터 결제 단추를 미리 보여 주는 화면이 있다. 낼 금액이 아직 0원인 것이 보일 때만 결제 단추와 그 둘레를 막고 나머지는
  // 고르게 한다. 금액이 생기거나 확인 창이 뜨는 것처럼 아래 하나라도 맞으면, 0원인지 확인할 수 없을 때와 같이 화면 전체를 잠근다
  const dueRules =
    submits.length === 0
      ? []
      : [
          ...contextRules,
          ...[
            [
              "amount",
              () => submits.some((el) => /[1-9]/.test(labelOf(el, kindOf(el)))),
            ],
            [
              "form",
              () =>
                submits.some((el) => {
                  const form = el.form || el.closest("form");
                  return (
                    !!form &&
                    [
                      ...form.elements,
                      ...form.querySelectorAll("input[type=image]"),
                    ].some((field) => submitsForm(field) && visible(field))
                  );
                }),
            ],
            [
              "dialog",
              () =>
                Array.from(document.querySelectorAll(LAYERS)).some(visible) ||
                submits.some((el) => coverOf(el)),
            ],
            ["no_total", () => totals.some((area) => !area)],
            [
              "due",
              () => shownTexts().some((text) => amountsIn(text).includes(true)),
            ],
          ]
            .filter(([, matches]) => matches())
            .map(([name]) => name),
        ];
  const paymentSubmit = dueRules.length > 0;
  const previewed = submits.length > 0 && !paymentSubmit;
  // 결제 단추에 연결된 이름표를 눌러도 그 단추가 눌린다
  const guarded = Array.from(confirmTargets).flatMap((el) => [
    el,
    ...(el.labels ?? []),
  ]);
  // 화면 위에 뜬 층이다. 확인 창에 역할을 적지 않는 사이트가 많아 자리로 본다. 결제 단추까지 담은 층은 화면 자체로 본다
  const layered = (el) => {
    for (
      let node = el;
      node && node !== document.body;
      node = node.parentElement
    )
      if (
        getComputedStyle(node).position === "fixed" &&
        !submits.some((submit) => node.contains(submit))
      )
        return true;
    return false;
  };
  // 안쪽 요소를 눌러도 바깥 확정 단추가 함께 눌린다. 보호한 요소 안의 요소도 사람 몫이다
  const confirms = (el) => {
    for (let node = el; node; node = node.parentElement)
      if (confirmTargets.has(node)) return true;
    if (paymentScreen) return false;
    // 화면을 잠그지 않을 때는 결제 단추를 감싼 요소와 이름표도 막는다. 가운데를 누르면 안쪽 결제 단추가 눌린다
    if (guarded.some((target) => el.contains(target) || target.contains(el)))
      return true;
    return (
      previewed &&
      (totals.some((area) => area.contains(el)) ||
        (submitsForm(el) && !searchInput(el.form)) ||
        // 안을 볼 수 없는 요소는 무엇을 누르는지 알 수 없다
        [el, ...el.querySelectorAll("*")].some(
          (node) =>
            node.shadowRoot || node.matches("iframe,frame,object,embed"),
        ) ||
        layered(el))
    );
  };
  const paymentParts =
    !purchaseAssigned && paymentArea
      ? [
          ["secret", hasSecret],
          ["keypad", keypad.size > 0],
          ["choice", paymentControls.some(visible)],
        ]
          .filter(([, found]) => found)
          .map(([name]) => name)
      : [];
  // 어느 규칙이 화면을 잠갔는지 정해 둔 코드로만 알린다. 화면 글과 값은 넣지 않는다
  const paymentRule = transferSubmit
    ? "transfer_submit"
    : paymentSubmit
      ? "payment_submit:" + dueRules.join(",")
      : paymentParts.length > 0
        ? "payment_area:" + paymentParts.join(",")
        : "";
  const paymentScreen = paymentRule !== "";
  const locked = paymentScreen || !readableAddress(location.href);
  // 스크립트로 처리하는 양식에는 웹 목적지가 없다. 실제로 이동할 때에는 서비스가 다시 검사한다.
  const protectedAction = (address) =>
    /^https?:/i.test(address) && !submittableAddress(address);
  const protectedTarget = (el, confirming = false) => {
    if (
      el.form &&
      ((!confirming &&
        (protectedAction(formAction(el.form)) ||
          (el.hasAttribute("formaction") && protectedAction(el.formAction)))) ||
        protectedGroups.has(el.form))
    )
      return true;
    for (
      let area = el;
      area && area !== document.body;
      area = area.parentElement
    ) {
      if (protectedGroups.has(area)) return true;
    }
    return false;
  };
  const searchInput = (form) => {
    if (
      !form ||
      form.method !== "get" ||
      form.target ||
      new URL(formAction(form)).origin !== location.origin
    )
      return null;
    const fields = Array.from(form.elements).filter(
      (field) => field.name && !field.disabled,
    );
    const input = fields[0];
    return fields.length === 1 &&
      input.type === "search" &&
      !input.readOnly &&
      /^(q|query|keyword|search)$/i.test(input.name)
      ? input
      : null;
  };
  // 주문 준비에서는 사이트나 이동 주소를 판정하지 않는다. 비밀 입력과 추가 인증은 매 단계에서 다시 확인한다.
  const authentication = keypad.size > 0 || authenticationSignal;
  // 기존 결제 확정과 금융 거래는 일반 주문 준비로 열지 않는다.
  const reserved =
    /결제|송금|이체|매수|매도|주식|매매|충전|주문\s*(확정|제출)|\bpay(?:ment|now)?\b|place\s*order|\bsell\b|\btrade\b/i;
  const effectOf = (el, row) => {
    if (locked || protectedTarget(el)) return "locked";
    if (
      row.human_only ||
      row.disabled ||
      row.readonly ||
      row.toggle ||
      el.hasAttribute("formaction") ||
      el.hasAttribute("formmethod") ||
      el.hasAttribute("formtarget")
    )
      return "blocked";
    const form = el.form;
    const tag = el.tagName.toLowerCase();
    const search = searchInput(form);
    // 읽기 전용 누르기의 범위는 서버가 정한다. 승인한 양식은 이 분류로 권한을 넓히지 않는다.
    const kindOfEffect = () => {
      if (row.click_kind && !form) return "wide";
      if (row.free_click && !form && tag === "button") return "expand";
      if (el.hasAttribute("onclick")) return "blocked";
      if (tag === "a" && row.free_click && !el.hasAttribute("download"))
        return "link";
      if (tag === "summary" && el.parentElement?.tagName === "DETAILS")
        return "details";
      if (search && search === el) return "query";
      if (search && el.type === "submit") return "search";
      if (tag === "select" && !el.multiple) return "option";
      if (tag === "input" && el.type === "number") return "quantity";
      return "blocked";
    };
    const type = kindOfEffect();
    if (type === "blocked") return type;
    const proof = JSON.stringify([
      tag,
      roleOf(el),
      el.type,
      el.name,
      el.id,
      el.href,
      form?.method,
      form && formAction(form),
      form?.target,
      search?.name,
    ]);
    return proof.length > 2048 ? "blocked" : type + ":" + proof;
  };
  // 선택 목록을 여닫기만 하는 펼치기 요소인가. 맞으면 지금 aria-expanded 값이다. 이 값이 붙은 요소만 서비스가 번호가 밀린 뒤에도
  // 이름이 같은 요소 가운데 몇 번째인지로 다시 찾는다. 아래 조건을 모두 갖춘 것만 완화한다. 속성은 사이트가 마음대로 붙이므로 이름,
  // 둘러싼 구조, 화면도 함께 본다
  const IRREVERSIBLE =
    /삭제|제거|해지|탈퇴|취소|담기|신청|제출|전송|보내기|환불|반품|예약|승인|동의|등록|발송|로그아웃|delete|remove|cancel|submit|send|confirm|order|unsubscribe|log\s*out/i;
  // 구매를 맡긴 탭에서는 paymentScreen 이 주문서와 결제 화면을 치지 않으므로, 맡긴 여부와 상관없이 다시 본다
  // 펼침 후보가 있는 화면에서 처음 한 번만 계산한다
  let ordering;
  const orderScreen = () =>
    (ordering ??=
      paymentScreen ||
      paymentArea ||
      transferArea ||
      orderHeading ||
      Array.from(document.querySelectorAll(submitSelector)).some(
        (el) =>
          visible(el) &&
          /(?:결제하기|결제확정|주문확정|주문제출|주문하기|paynow|placeorder|confirmpayment)$|^결제$/i.test(
            labelOf(el, kindOf(el))
              .replace(/\s/g, "")
              .replace(
                /(?:총|합계)?(?:[₩￦][\d,.]+|[\d,.]+(?:원|KRW|만원|천원))/gi,
                "",
              ),
          ),
      ));
  // 보이는 글 말고도 사람과 보조 기술이 읽는 이름을 모두 모은다. 이어 붙이면 경계에서 없던 낱말이 생겨 하나씩 둔다
  const namesOf = (el) =>
    [
      el,
      ...el.querySelectorAll("[alt],[aria-label],[title],svg title"),
      ...(el.getAttribute("aria-labelledby") || "")
        .split(/\s+/)
        .map((id) => id && document.getElementById(id))
        .filter(Boolean),
    ].flatMap((node) => [
      node.textContent || "",
      node.getAttribute("alt") || "",
      node.getAttribute("aria-label") || "",
      node.getAttribute("title") || "",
    ]);
  const CONTROLS =
    "a,button,label,summary,input,select,textarea,form,[role=button],[role=link]";
  const expanderOf = (el, kind, row) => {
    const value = el.getAttribute("aria-expanded");
    if (value !== "true" && value !== "false") return null;
    if (el.getAttribute("aria-haspopup") !== "listbox") return null;
    if ((kind !== "button" && kind !== "link") || !row.label) return null;
    if (orderScreen() || authentication) return null;
    if (
      row.disabled ||
      row.toggle ||
      el.getAttribute("aria-disabled") === "true" ||
      el.hasAttribute("aria-pressed") ||
      ["option", "tab"].includes(roleOf(el)) ||
      protectedTarget(el)
    )
      return null;
    // 폼 안이거나 다른 조작 요소와 겹쳐 있으면 누르기가 제출이나 이동이 될 수 있다
    if (
      el.form ||
      el.parentElement?.closest(CONTROLS) ||
      el.querySelector(CONTROLS)
    )
      return null;
    if (
      [row.label, ...namesOf(el)]
        .flatMap((name) => [name, name.replace(/\s/g, "")])
        .some(
          (name) =>
            reserved.test(name) ||
            PURCHASE_HINT.test(name) ||
            IRREVERSIBLE.test(name),
        )
    )
      return null;
    if (
      el.tagName === "A" &&
      el.hasAttribute("href") &&
      (!/^https?:$/.test(el.protocol || "") ||
        withoutHash(el.href) !== withoutHash(location.href))
    )
      return null;
    return value;
  };
  // 기본 목록을 보존하면서 입력칸과 단추 세 쌍까지 다시 보여 준다.
  const MAX_RETAINED = 6;
  // 요소 수 상한 뒤에서 남길 떠 있는 단추의 수다
  const MAX_FLOATING = 10;
  // 이름의 숫자와 자리 글자만 다른 단추가 이보다 많으면 되풀이 묶음으로 본다. 좌석, 날짜, 회차가 해당한다
  const MAX_ALIKE = 30;
  // 되풀이 묶음의 자리를 내어 상한 뒤에서 담는, 묶음 밖 단추와 링크의 수다
  const MAX_SPARE = 30;
  // 묶음이 목록 끝에 조금만 걸쳤을 때도 묶음 밖 단추에 남기는 자리다
  const MIN_SPARE = 10;
  const MAX_SPARE_SEEN = 300;
  const floats = [];
  // 가려져 누르지 못했을 때 알리는, 덮은 요소 위의 단추 수다
  const MAX_COVERING = 20;
  // 같은 문서의 격리 공간에 직전 읽기의 단추 이름만 둔다. 선택자 엔진은 별도 공간이라 명령에서 받는다.
  const reading = !command || command.op === "read";
  const ordinary = !purchaseAssigned && !paymentScreen && !authentication;
  // 비서가 찾는 이름이다. 뒤의 읽기와 조작에서도 같은 요소가 목록에 남게 문서마다 기억한다. 글자 그대로 비교만 한다
  const find = clip(command?.find ?? globalThis.fosFind);
  if (reading) globalThis.fosFind = find;
  const MAX_FOUND = 30;
  const foundRows = [[], []];
  // 이름이 꼭 같으면 0, 이름에 들어 있으면 1 이다
  const matchOf = (label) => {
    if (!find) return -1;
    const [name, wanted] = [label.toLowerCase(), find.toLowerCase()];
    return name === wanted ? 0 : name.includes(wanted) ? 1 : -1;
  };
  const remembered = new Set(
    ordinary && reading ? globalThis.fosClickNames : [],
  );
  // 서비스가 이름이 같은 요소를 여럿 보고 보낸 조작은 그 이름을 상한 뒤에서도 찾아야 수가 맞는다
  if (ordinary && (command?.clickKey || command?.seen?.same > 1))
    remembered.add(command.label);
  const sides = ["previousElementSibling", "nextElementSibling"];
  const beside = (node, side) => {
    let sibling = node[side];
    while (sibling && !visible(sibling)) sibling = sibling[side];
    return sibling;
  };
  // 첫 읽기 전에 목록이 길어질 수 있다. 이름표가 있는 읽기 전용 칸과 나란히 보이는 단추도 대조한다.
  const fields = new Map();
  if (ordinary && reading) {
    for (const field of document.querySelectorAll("input[readonly]")) {
      if (field.form || kindOf(field) !== "input" || !visible(field)) continue;
      const name = labelOf(field, "input");
      if (!name || reasonOf(field, "input", name)) continue;
      for (const side of sides) {
        const button = beside(field, side);
        if (!button?.matches("button,[role=button]") || button.form) continue;
        const label = labelOf(button, "button");
        if (!label || label.length >= MAX_LABEL - 1) continue;
        fields.set(field, label);
        remembered.add(label);
        break;
      }
    }
  }
  const incomplete = new Set();
  const ordinaryRows = [];
  const groups = new Map();
  const alike = new Map();
  const spares = [];
  // 상한 뒤에서 되풀이 묶음을 지났는가와, 그 뒤로 모은 수다
  let passed = false;
  let gathered = 0;
  // "12" 와 "7", "H11" 과 "A3" 을 같은 꼴로 센다. 이름의 뜻은 보지 않는다
  const shapeOf = (kind, label) =>
    kind +
    " " +
    label.replace(
      /(?<![A-Za-z\d])[A-Za-z]?\d+|(?<![A-Za-z])[A-Za-z](?![A-Za-z])/g,
      "0",
    );
  const repeated = (row) =>
    (alike.get(shapeOf(row.kind, row.label)) ?? 0) > MAX_ALIKE;
  const aroundOf = (el) => {
    // 바로 앞뒤의 글과 부모의 직접 텍스트만 쓴다. 상품 목록이나 페이지 본문의 갱신은 대상과 묶지 않는다.
    const neighbor = (node) =>
      clip(
        node?.nodeType === Node.TEXT_NODE
          ? node.textContent
          : node?.nodeType === Node.ELEMENT_NODE && visible(node)
            ? node.innerText
            : "",
      );
    const parentText = Array.from(el.parentElement?.childNodes ?? [])
      .filter((node) => node.nodeType === Node.TEXT_NODE)
      .map((node) => node.textContent)
      .join(" ");
    const nearby = [
      clip(parentText),
      neighbor(el.previousSibling),
      neighbor(el.nextSibling),
    ];
    // 펼침 단추 옆의 입력칸은 값 대신 이름표만 본다.
    if (!nearby.some(Boolean)) {
      for (const side of sides) {
        const field = beside(el, side);
        if (!field?.matches("input,select,textarea")) continue;
        const fieldKind = kindOf(field);
        if (fieldKind === "button") continue;
        const name = labelOf(field, fieldKind);
        if (name && !reasonOf(field, fieldKind, name))
          nearby.push(["field", side, name]);
      }
    }
    if (!nearby.some(Boolean))
      nearby.push(neighbor(el.parentElement?.previousElementSibling));
    if (!nearby.some(Boolean)) return null;
    // 본문과 화면 하단에 같은 이름·주변 글의 단추가 반복될 수 있다. 동작을 담은 영역의 구조로 구별한다.
    const ancestors = [];
    for (
      let parent = el.parentElement;
      parent && ancestors.length < 5;
      parent = parent.parentElement
    ) {
      ancestors.push([
        parent.tagName.toLowerCase(),
        clip(parent.id),
        clip(roleOf(parent)),
        clip(
          Array.from(parent.classList)
            .filter(
              (name) =>
                !/(^|[-_])(active|inactive|visible|hidden|open|closed|selected|disabled|focused|expanded|collapsed|hover|loading)([-_]|$)/i.test(
                  name,
                ),
            )
            .sort()
            .join(" "),
        ),
      ]);
    }
    return { nearby, ancestors };
  };
  for (const el of document.querySelectorAll(selector)) {
    // 편집기 안의 편집 가능한 조각은 바깥 편집기 하나로 센다
    if (
      el.isContentEditable &&
      el.parentElement &&
      el.parentElement.isContentEditable
    )
      continue;
    if (!visible(el)) continue;
    if (deadAnchor(el, selector)) continue;
    if (
      seen >= MAX_REF ||
      (!remembered.size && !find && payments + others >= MAX_HUMAN_EXTRA)
    ) {
      more = true;
      if (seen >= MAX_REF)
        for (const name of groups.keys()) incomplete.add(name);
      break;
    }
    seen++;
    const kind = kindOf(el);
    const past = seen > MAX_ELEMENTS;
    // 상한 뒤에는 단추와 링크, 짝을 찾은 입력칸만 본다.
    if (past) more = true;
    if (
      past &&
      kind !== "button" &&
      kind !== "link" &&
      !fields.has(el) &&
      !find
    )
      continue;
    const label = labelOf(el, kind);
    if (kind === "button" || kind === "link") {
      const shape = shapeOf(kind, label);
      alike.set(shape, (alike.get(shape) ?? 0) + 1);
    }
    // 결제 화면의 확정 단추와 보호하는 메뉴에 까닭 payment 를 붙인다. 값 이름은 앞 버전의 Control Plane 과 맞춘다
    const reason = keypad.has(el)
      ? "secret"
      : reasonOf(el, kind, label) || (confirms(el) ? "payment" : null);
    const candidate = kind === "button" && remembered.has(label);
    const match = past ? matchOf(label) : -1;
    const sought = match >= 0 && foundRows[match].length < MAX_FOUND;
    // 다 담지 못한 같은 이름을 유일한 후보로 보지 않게 한다
    if (match >= 0 && !sought) incomplete.add(label);
    if (
      past &&
      !sought &&
      kind !== "button" &&
      kind !== "link" &&
      !fields.has(el)
    )
      continue;
    const purchase =
      !reason &&
      !paymentScreen &&
      (kind === "button" || kind === "link") &&
      PURCHASE_HINT.test(label);
    const groupName = candidate ? label : fields.get(el);
    const afloat =
      past &&
      !sought &&
      !reason &&
      !purchase &&
      (kind === "button" || kind === "link") &&
      floats.length < MAX_FLOATING &&
      !repeated({ kind, label }) &&
      floating(el);
    const retain =
      past && !sought && groupName && !reason && !purchase && !afloat;
    // 되풀이 묶음인지는 끝까지 세어야 안다. 묶음 하나가 자리를 다 쓰지 않게 넉넉히 모은 뒤 고른다
    const spare =
      past &&
      !sought &&
      !retain &&
      !afloat &&
      !reason &&
      !purchase &&
      !repeated({ kind, label }) &&
      gathered < MAX_SPARE + MAX_ALIKE &&
      spares.length < MAX_SPARE_SEEN;
    if (past && repeated({ kind, label })) {
      passed = true;
      gathered = 0;
    }
    if (retain) {
      if (!groups.has(groupName)) groups.set(groupName, []);
      if (groups.get(groupName).length >= MAX_RETAINED)
        incomplete.add(groupName);
      if (incomplete.has(groupName)) continue;
    }
    if (past && !sought && !retain && !afloat && !spare) {
      // 구매를 맡긴 탭이 긴 목록 뒤의 구매하기, 바로구매를 누를 수 있게 결제 단추 몫에서 자리를 나눠 쓴다
      if (!reason && !purchase) continue;
      const paymentCandidate = purchase || reason === "payment";
      if (
        paymentCandidate
          ? payments >= MAX_PAYMENT_EXTRA &&
            others >= MAX_HUMAN_EXTRA - MAX_PAYMENT_EXTRA
          : others >= MAX_HUMAN_EXTRA - MAX_PAYMENT_EXTRA
      ) {
        if (candidate) incomplete.add(label);
        continue;
      }
      if (paymentCandidate && payments < MAX_PAYMENT_EXTRA) payments++;
      else others++;
    }
    const row = { ref: "e" + seen, kind, label };
    if (kind === "input")
      row.input_type = cut(
        (el.getAttribute("type") || "text").toLowerCase(),
        20,
      );
    if (el.disabled) row.disabled = true;
    if (el.readOnly) row.readonly = true;
    // 스크립트 링크는 쓰기 전용 단추로 다룬다. 실행할 코드를 이동 주소로 보내지 않는다.
    const scriptLink = kind === "link" && el.protocol === "javascript:";
    if (kind === "link" && el.href && !scriptLink) row.href = String(el.href);
    if (reason) {
      row.human_only = true;
      row.reason = reason;
    }
    if (
      (purchaseAssigned ? !locked : !paymentScreen) &&
      !authentication &&
      !protectedTarget(el, true) &&
      !row.disabled &&
      !row.readonly &&
      el.getAttribute("aria-disabled") !== "true" &&
      !reason &&
      (purchaseAssigned ||
        (!reserved.test(label) && !reserved.test(clip(el.innerText)))) &&
      !(kind === "editor" && SECRET_LABEL.test(label))
    )
      row.delegatable = true;
    if (toggleOf(el, kind)) {
      row.toggle = true;
      // 라디오 단추는 다시 눌러도 꺼지지 않는다. 고르기로 다룬다
      if ((kind === "input" && el.type === "radio") || roleOf(el) === "radio")
        row.radio = true;
      const checked = checkedOf(el);
      if (checked !== null) row.checked = checked;
    }
    if (kind === "select") {
      const chosen =
        el.selectedIndex >= 0 ? el.options[el.selectedIndex] : null;
      if (chosen) row.selected = clip(chosen.label || chosen.text);
      const names = [];
      for (const option of el.options) {
        // 꺼진 선택지와 꺼진 묶음(optgroup) 안의 선택지는 사람이 고를 수 없어 돌려주지 않는다
        if (option.matches(":disabled")) continue;
        if (names.length >= MAX_OPTIONS || optionCount >= MAX_ALL_OPTIONS) {
          row.options_truncated = true;
          break;
        }
        names.push(clip(option.label || option.text));
        optionCount++;
      }
      row.options = names;
    }
    if (freeOf(el, kind, row)) row.free_click = true;
    const clickKind = clickKindOf(el, kind, row);
    if (clickKind && !scriptLink) row.click_kind = clickKind;
    row.effect = effectOf(el, row);
    const expanded = expanderOf(el, kind, row);
    if (expanded !== null) row.expanded = expanded;
    if (
      kind === "button" &&
      label &&
      label.length < MAX_LABEL - 1 &&
      !reason &&
      !row.disabled &&
      el.getAttribute("aria-disabled") !== "true" &&
      !row.toggle &&
      !el.form &&
      !purchaseAssigned &&
      !authentication &&
      !paymentScreen
    ) {
      const around = aroundOf(el);
      if (around) {
        row.click_key = JSON.stringify([
          clip(roleOf(el)) || kind,
          el.tagName.toLowerCase(),
          el.type ?? "",
          around.nearby,
          around.ancestors,
          row.effect,
        ]);
      }
    }
    if (sought) {
      foundRows[match].push({ row, el });
      continue;
    }
    if (afloat) {
      floats.push({ row, el });
      continue;
    }
    if (spare) {
      spares.push({ row, el, passed });
      gathered++;
      continue;
    }
    if (retain) {
      if (candidate && !row.click_key) incomplete.add(groupName);
      groups.get(groupName).push({ row, el });
      continue;
    }
    if (!past && !fields.has(el) && !reason && !purchase)
      ordinaryRows.push(elements.length);
    elements.push(row);
    nodes.push(el);
  }
  // 이름이 같은 후보는 한꺼번에 담는다. 일부만 남으면 다른 단추를 유일한 후보로 오인한다.
  const replaceable = ordinaryRows.filter((index) => {
    const { kind, label } = elements[index];
    // 상한 안에 이미 있는 팝업 단추를 상한 뒤의 팝업 단추에 내주지 않는다. 팝업 안의 좌석처럼 되풀이되는 묶음은 자리를 낸다
    if (floats.length && !repeated(elements[index]) && floating(nodes[index]))
      return false;
    if (matchOf(label) >= 0) return false;
    return (
      kind !== "button" ||
      !remembered.has(label) ||
      incomplete.has(label) ||
      repeated(elements[index])
    );
  });
  // 되풀이 묶음이 있으면 그 뒤쪽부터 자리를 낸다
  const crowd = replaceable.filter((index) => repeated(elements[index]));
  const removable = [
    ...replaceable.filter((index) => !repeated(elements[index])),
    ...crowd,
  ];
  // 찾은 요소를 먼저 담는다. 사람 몫과 결제, 비밀 칸의 표시는 다른 요소와 같다
  const sought = foundRows
    .flat()
    .slice(0, Math.min(MAX_FOUND, replaceable.length));
  for (const { row } of foundRows.flat().slice(sought.length))
    incomplete.add(row.label);
  const free = replaceable.length - sought.length;
  const retained = [];
  const paired = new Set(fields.values());
  // 먼저 보였던 메뉴가 한도를 다 쓰기 전에 입력칸과 그 단추부터 담는다.
  for (const name of new Set([...paired, ...groups.keys()])) {
    const group = groups.get(name);
    if (!group) continue;
    // 되풀이 묶음의 단추가 앞에서 본 이름이라는 까닭으로 묶음 밖 단추의 자리를 쓰지 않게 한다
    if (!paired.has(name) && group.some(({ row }) => repeated(row)))
      incomplete.add(name);
    if (retained.length + group.length > Math.min(MAX_RETAINED, free))
      incomplete.add(name);
    if (!incomplete.has(name)) retained.push(...group);
  }
  retained.push(...floats.slice(0, Math.max(0, free - retained.length)));
  // 묶음도 절반은 남긴다. 되풀이 묶음이 없으면 상한 뒤의 일반 단추에 자리를 내지 않는다
  if (crowd.length || passed) {
    const room = Math.max(
      Math.floor(crowd.length / 2) - retained.length - sought.length,
      Math.min(MIN_SPARE, free - retained.length),
      0,
    );
    // 묶음 바로 뒤의 단추가 그 묶음에서 고른 것을 이어 가는 단추인 일이 많아 먼저 담는다
    const outside = spares.filter(({ row }) => !repeated(row));
    retained.push(
      ...[
        ...outside.filter((each) => each.passed),
        ...outside.filter((each) => !each.passed),
      ].slice(0, Math.min(MAX_SPARE, room)),
    );
  }
  retained.push(...sought);
  // 사람 몫과 구매 준비 요소를 그대로 두고 일반 목록의 뒤쪽부터 자리를 낸다.
  retained.sort(
    (a, b) => Number(a.row.ref.slice(1)) - Number(b.row.ref.slice(1)),
  );
  if (retained.length) {
    const removed = new Set(removable.slice(-retained.length));
    for (const index of removed) {
      const row = elements[index];
      // 같은 이름의 단추 일부를 뺐으면 남은 것을 유일한 후보로 보지 않게 한다
      if (row.kind === "button" && remembered.has(row.label))
        incomplete.add(row.label);
    }
    const listed = elements.map((row, index) => ({ row, el: nodes[index] }));
    const next = [
      ...listed
        .slice(0, MAX_ELEMENTS)
        .filter((_, index) => !removed.has(index)),
      ...retained,
      ...listed.slice(MAX_ELEMENTS),
    ];
    elements.splice(0, elements.length, ...next.map(({ row }) => row));
    nodes.splice(0, nodes.length, ...next.map(({ el }) => el));
  }
  if (reading) {
    // 대조할 수 없어 키를 빼더라도 다음 읽기에서 같은 이름의 범위 밖 후보를 계속 센다.
    globalThis.fosClickNames = elements
      .filter((row) => row.click_key)
      .map((row) => row.label);
  }
  for (const row of elements) {
    if (row.kind === "button" && incomplete.has(row.label))
      delete row.click_key;
  }
  if (reading) {
    // 보이는 영역의 절반 넘게 덮은 요소 아래의 것만 표시한다. 고정 머리글처럼 좁은 것은 누르기가 화면을 굴려 피한다.
    // 목적지로 바로 가는 링크는 덮여 있어도 열 수 있어 표시하지 않는다
    const known = new Map();
    const wide = (layer) => {
      if (!known.has(layer)) {
        const box = layer.getBoundingClientRect();
        known.set(
          layer,
          (Math.min(box.right, innerWidth) - Math.max(box.left, 0)) * 2 >
            innerWidth &&
            (Math.min(box.bottom, innerHeight) - Math.max(box.top, 0)) * 2 >
              innerHeight,
        );
      }
      return known.get(layer);
    };
    elements.forEach((row, index) => {
      if (row.kind !== "button" && (row.kind !== "link" || row.free_click))
        return;
      const el = nodes[index];
      const hit = topAt(el);
      if (!coverOf(el, hit)) return;
      if (wide(hit)) {
        row.covered = true;
        return;
      }
      // 전체 배경과 작은 상자가 나뉜 팝업은 맨 위의 상자만 보면 좁다. 대상에 이르기까지 그 위에 쌓인 층을 모두 본다.
      // 층을 모두 묻는 것은 느려서 맨 위의 요소가 좁을 때만 묻는다
      const box = el.getBoundingClientRect();
      for (const layer of document.elementsFromPoint(
        box.left + box.width / 2,
        box.top + box.height / 2,
      )) {
        if (layer.contains(el) || el.contains(layer)) break;
        if (wide(layer)) {
          row.covered = true;
          break;
        }
      }
    });
  }
  // 결제 단추와 확인 단추의 이름을 견줄 꼴이다. 빈칸과 기호만 뺀다. 이름표와 보이는 글이 다를 수 있어 모두 준다
  const pressNames = (el, label = "") =>
    [
      label,
      el.getAttribute("aria-label"),
      el.getAttribute("title"),
      el.innerText,
      el.localName === "input" ? el.value : "",
      // 그림 단추는 안의 alt 나 svg 제목에만 "다시 결제" 를 적기도 한다
      ...[...el.querySelectorAll("[alt], [aria-label], [title], title")].map(
        (part) =>
          part.localName === "title"
            ? part.textContent
            : [
                part.getAttribute("alt"),
                part.getAttribute("aria-label"),
                part.getAttribute("title"),
              ]
                .filter(Boolean)
                .join(" "),
      ),
      ...(el.getAttribute("aria-labelledby") ?? "")
        .split(/\s+/)
        .filter(Boolean)
        .map((id) => document.getElementById(id)?.textContent),
    ]
      .map((name) =>
        String(name ?? "")
          .normalize("NFKC")
          .toLowerCase()
          .replace(/[^\p{L}\p{N}]/gu, ""),
      )
      .filter(Boolean);
  if (reading && purchaseAssigned && globalThis.__fosSubmitted) {
    // 제출한 뒤 새로 뜬 대화 상자의 확인에만 표시한다. 놓치면 사람이 누르지만 잘못 표시하면 두 번 결제되므로 확실한 것만 받는다.
    // 제출한 단추의 노드가 그대로 남아 있고 그때 없던 것이 그 단추를 덮었어야 한다. 화면을 다시 그리거나 새로 고쳤으면 표시하지 않는다
    const { button, names, shown } = globalThis.__fosSubmitted;
    const hit = button.isConnected && visible(button) ? topAt(button) : null;
    const covered = hit && !shown.has(hit) && !button.contains(hit);
    // 하단 고정 막대와 주문서를 다시 그린 층은 대화 상자로 보지 않는다. 화면 가장자리에 붙었거나 화면을 거의 채우면 구별할 수 없다
    const floating = (dialog) => {
      const box = dialog.getBoundingClientRect();
      const middle = (box.top + box.height / 2) / innerHeight;
      return (
        box.top > 2 &&
        box.bottom < innerHeight - 2 &&
        middle > 0.25 &&
        middle < 0.75 &&
        (box.width < innerWidth * 0.9 || box.height < innerHeight * 0.6)
      );
    };
    // 결제나 주문, 재시도를 뜻하는 이름은 끝이 없어 막을 이름을 세지 않고, 뜻이 확인뿐인 이름만 받는다
    const plain = ["확인", "예", "네", "동의", "계속", "ok", "yes"];
    elements.forEach((row, index) => {
      const el = nodes[index];
      if (!covered || shown.has(el) || el.getRootNode() !== document) return;
      const dialog = el.closest("dialog, [role=dialog], [role=alertdialog]");
      if (
        !dialog ||
        shown.has(dialog) ||
        !(
          dialog.matches("dialog:modal") ||
          (dialog.matches("[role=dialog], [role=alertdialog]") &&
            dialog.getAttribute("aria-modal") === "true")
        ) ||
        !floating(dialog)
      )
        return;
      const outer = dialog.getBoundingClientRect();
      const box = el.getBoundingClientRect();
      if (
        box.left < outer.left ||
        box.right > outer.right ||
        box.top < outer.top ||
        box.bottom > outer.bottom ||
        !el.contains(topAt(el))
      )
        return;
      // 제출한 단추의 이름도 "확인" 이었으면 다시 그린 그 단추일 수 있다
      const own = pressNames(el, row.label);
      if (
        !own.length ||
        own.some((name) => !plain.includes(name) || names.includes(name))
      )
        return;
      row.follows_submit = true;
    });
  }
  if (command && command.op !== "read") {
    let index = elements.findIndex((row) => row.ref === command.ref);
    const sameName = (row) =>
      row?.kind === command.kind && row?.label === command.label;
    const matchesClick = (row) =>
      sameName(row) && row?.click_key === command.clickKey;
    const requireClickKey =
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
      !el.matches("a[href]") &&
      command.payment.human === !!row.human_only &&
      (confirm
        ? row.reason === "payment" || (paymentScreen && !row.human_only)
        : !row.human_only && (!el.form || el.type === "button")) &&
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
        (row.readonly || (row.kind === "editor" && !el.isContentEditable))) ||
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
        el.parentElement.open = !el.parentElement.open;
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
    if (command.op === "locate") return { ok: true, el, url: location.href };
    if (command.op === "submitted") {
      // 제출하는 순간 보이던 것을 노드로 기억한다. 격리된 공간의 값이라 사이트가 보거나 바꾸지 못하고 문서가 바뀌면 사라진다
      const shown = new WeakSet();
      const keep = () => {
        for (const node of document.querySelectorAll("*"))
          if (visible(node)) shown.add(node);
      };
      keep();
      // 단추가 누를 수 있게 되기를 기다리는 사이 나타난 것도 더한다. 사이트의 처리보다 먼저 돈다
      addEventListener("pointerdown", keep, { capture: true, once: true });
      globalThis.__fosSubmitted = {
        button: el,
        names: pressNames(el, command.label),
        shown,
      };
      return { ok: true };
    }
    if (command.op === "cover") {
      // 가려져 누르지 못한 뒤에만 묻는다. 무엇이 덮었는지와 그 위에서 지금 누를 수 있는 단추를 돌려준다. 어느 것이 닫기인지는 정하지 않는다
      el.scrollIntoView({
        block: "center",
        inline: "center",
        behavior: "instant",
      });
      const hit = topAt(el);
      const root = coverOf(el, hit);
      if (!root) return { ok: true, cover: null };
      const area = areaOf(hit, root);
      // 팝업 안에서 굴려야 보이는 단추인가
      const scrolled = (node) => {
        const box = node.getBoundingClientRect();
        const y = box.top + box.height / 2;
        for (
          let outer = node.parentElement;
          outer && root.contains(outer);
          outer = outer.parentElement
        ) {
          const view = outer.getBoundingClientRect();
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
          node.getAttribute("aria-disabled") === "true" ||
          row.effect === "locked"
        )
          return false;
        const inside = root.contains(node);
        const top = topAt(node);
        if (!top || !node.contains(top)) return inside && scrolled(node);
        const box = node.getBoundingClientRect();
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
      const labelled = (root.getAttribute("aria-labelledby") || "")
        .split(/\s+/)
        .map((id) => id && document.getElementById(id)?.innerText)
        .filter(Boolean)
        .join(" ");
      return {
        ok: true,
        cover: {
          role: cut(roleOf(root) || root.tagName.toLowerCase(), 20),
          name: clip(
            root.getAttribute("aria-label") ||
              labelled ||
              root.getAttribute("title") ||
              root.innerText,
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
        el.isConnected &&
        el.isContentEditable &&
        el.contains(document.activeElement) &&
        (!command.after || (el.innerText || "").includes(command.after));
      if (!kept() || !document.execCommand("insertParagraph") || !kept())
        return { ok: false, cleared: true, url: location.href };
      return { ok: true, url: location.href };
    }
    el.scrollIntoView({ block: "center", inline: "nearest" });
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
      el.click();
      return { ok: true, url: location.href };
    }
    el.focus();
    if (row.kind === "editor") {
      const range = document.createRange();
      range.selectNodeContents(el);
      const selection = getSelection();
      selection.removeAllRanges();
      selection.addRange(range);
    } else if (typeof el.select === "function") {
      el.select();
    }
    return { ok: document.activeElement === el, url: location.href };
  }
  const loginFields = [];
  if (command?.fieldValues === true) {
    // 요약이 보지 못하는 끼워진 문서나 shadow DOM 에 입력 칸이 있으면 값은 주지 않는다.
    const uninspected = (root, depth) =>
      Array.from(root.querySelectorAll("*")).some(
        (el) =>
          (el.matches("iframe,frame") && visible(el)) ||
          (el.shadowRoot &&
            (depth >= 5 ||
              el.shadowRoot.querySelector(
                "input,textarea,select,[contenteditable]",
              ) ||
              uninspected(el.shadowRoot, depth + 1))),
      );
    const hardBlocked =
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
    for (const [index, row] of elements.entries()) {
      const el = nodes[index];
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
  // 사진을 찍어도 되는지 본다(「PR4 화면 사진」). 사진은 끼워진 화면(iframe)과 shadow DOM 까지 담으므로 그 안도 본다.
  // 비밀번호 칸이 아닌 비밀 칸(인증번호·카드 칸)에 값이 있는지만 보고 값은 돌려주지 않는다. 안을 볼 수 없는 다른 출처의 끼워진 화면은
  // 주소(frames)를 돌려주어 서버가 탭 주소와 같은 판정을 한다
  // 브라우저가 정리한 종류(el.type)로 본다. 모르는 type 값은 text 로 바뀐다. 값이 가려지거나 글로 보이지 않는 종류만 빼고
  // 나머지(글자, 숫자, 날짜·달 같은)는 값이 화면에 보이므로 모두 본다
  const HIDDEN_VALUE_TYPES = [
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
  const frames = [];
  // 본인 정보를 넣은 결제 창은 칸이 글로 바뀌어도 값이 보일 수 있어 그 문서를 벗어날 때까지 찍지 않는다
  let secretFilled = identityFilled;
  let framesTruncated = false;
  const inspect = (root, depth) => {
    for (const el of root.querySelectorAll("*")) {
      if (el.shadowRoot && depth < 5) inspect(el.shadowRoot, depth + 1);
      else if (el.shadowRoot) framesTruncated = true;
      const tag = el.tagName.toLowerCase();
      if (
        tag === "input" &&
        !HIDDEN_VALUE_TYPES.includes(el.type) &&
        el.value !== "" &&
        visible(el) &&
        reasonOf(el, "input", labelOf(el, "input")) === "secret"
      )
        secretFilled = true;
      if ((tag === "iframe" || tag === "frame") && visible(el)) {
        let inner = null;
        try {
          inner = el.contentDocument;
        } catch (ignored) {
          inner = null;
        }
        // 다섯 겹보다 깊거나 50개를 넘으면 다 보지 못했으므로 잘렸다고 알려 찍지 않게 한다
        if (inner && depth < 5) inspect(inner, depth + 1);
        else if (!inner && frames.length < 50)
          frames.push(String(el.src || ""));
        else framesTruncated = true;
      }
    }
  };
  inspect(document, 0);
  // SPA 에서 주소가 그대로인 채 로그인 창이 바뀔 수 있다. 값과 같은 실행에서 값 없는 로그인 판단 입력도 얻는다.
  // 요약을 만들지 못하면 빼고 돌려준다. 서버가 값만 가리고 본문과 요소는 그대로 준다
  const judged = () => {
    if (!elements.some((row) => Object.hasOwn(row, "value"))) return {};
    try {
      return { login_context: { ...loginScreen(null), fields: loginFields } };
    } catch {
      return {};
    }
  };
  return {
    payment_screen: paymentScreen,
    ...(paymentRule ? { payment_rule: paymentRule } : {}),
    authentication_required: authentication,
    secret_filled: secretFilled,
    frames,
    frames_truncated: framesTruncated,
    url: location.href,
    // 이 문서가 열린 시각이다. 새로 고치거나 다른 페이지로 가면 바뀌고, 같은 문서 안에서 글이 바뀌는 것으로는 바뀌지 않는다(「PR3 화면 묶음 조작」)
    document: String(performance.timeOrigin),
    title: cut(document.title || "", 300),
    text: cut(raw, MAX_TEXT),
    text_truncated: raw.length > MAX_TEXT,
    elements,
    elements_truncated: more,
    ...(find ? { find } : {}),
    ...judged(),
  };
};

/**
 * Playwright 에 등록하는 선택자 엔진의 소스다. 선택자 본문은 요소 명령(JSON)의 base64url 이다.
 * 읽기 식과 같은 함수로 요소를 같은 차례로 세고, 그 번호의 요소가 종류, 이름, 사람 몫 여부, free 조건까지 맞을 때만 돌려준다.
 * 격리된 실행 공간에서 돌므로 페이지 스크립트가 바꿔 끼운 내장 함수가 판정에 닿지 못한다.
 */
export function selectorEngine(): string {
  const engine = (read, limits, readableAddress, submittableAddress) => {
    const find = (root, selector) => {
      const binary = atob(selector.replace(/-/g, "+").replace(/_/g, "/"));
      const command = JSON.parse(
        new TextDecoder().decode(
          Uint8Array.from(binary, (c) => c.charCodeAt(0)),
        ),
      );
      const found = read(
        { ...command, op: "locate" },
        limits,
        readableAddress,
        submittableAddress,
      );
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
  return `(${engine.toString()})(${readPage.toString()},${JSON.stringify(limits)},${readableAddress.toString()},${submittableAddress.toString()})`;
}

/** 선택자 엔진에 넘길 선택자다. engine 은 그 연결에 등록한 엔진 이름이다. 본문에 선택자 문법의 글자가 남지 않게 base64url 로 싼다. */
export function elementSelector(engine: string, command: object): string {
  return (
    engine + "=" + Buffer.from(JSON.stringify(command)).toString("base64url")
  );
}

export function pageExpression(command: object | null = null): string {
  const context =
    command && "fieldValues" in command && command.fieldValues === true
      ? `,${loginScreen.toString()}`
      : "";
  return `(${readPage.toString()})(${JSON.stringify(command)},${JSON.stringify(limits)},${readableAddress.toString()},${submittableAddress.toString()}${context})`;
}
