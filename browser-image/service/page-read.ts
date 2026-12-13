import { limits, financialDomains } from "./read-values.ts";

// 이동 검사와 격리된 화면 읽기가 같은 기준을 쓴다. 검색어와 로그인 뒤 돌아갈 주소는 검사하지 않는다.
export function readableAddress(address: string) {
  const sensitive =
    /%|checkout|payment|password|passcode|keypad|주문하기|주문서|주문확인|결제하기|결제수단|결제확인|구매하기|인증번호|(?:^|[^a-z0-9가-힣])(?:주문|결제|인증|배송지|쿠폰|포인트|order(?:sheet|form|now|submit|confirm)?|(?:purchase|place|submit|confirm)order|pay(?:now|form|confirm)?|buy(?:now)?|purchase|submit|confirm|charge|coupon|point|shipping|address|verify)(?:$|[^a-z0-9가-힣])/i;
  try {
    const url = new URL(address);
    return (
      ["http:", "https:"].includes(url.protocol) &&
      !url.username &&
      !url.password &&
      !sensitive.test(url.hostname) &&
      !sensitive.test(decodeURIComponent(url.pathname)) &&
      !sensitive.test(decodeURIComponent(url.hash)) &&
      !Array.from(url.searchParams.keys()).some((key) => sensitive.test(key))
    );
  } catch {
    return false;
  }
}

// Chromium의 격리된 실행 공간에서 한 번 실행한다. 바깥 모듈의 값은 인자로 넘긴다.
const readPage = (command, limits, financialDomains, readableAddress) => {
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
    /current-password|new-password|one-time-code|cc-number|cc-csc|cc-exp/i;
  // 이름으로 보는 비밀 칸이다. type 이 text, tel 인 인증번호·카드 칸도 잡는다
  const SECRET_LABEL =
    /비밀번호|인증\s*번호|인증\s*코드|보안\s*코드|카드\s*번호|유효\s*기간|\bcvc\b|\bcvv\b|\botp\b|password|passcode|verification code/i;
  const PAYMENT_LABEL =
    /결제|구매|주문|송금|이체|매수|매도|주식|매매|충전|checkout|\bpay\b|buy|purchase|\border\b|\bsell\b|\btrade\b/i;
  const visible = (el) => {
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
  // 서버가 배포하는 금융 도메인 목록이다. 모델이 도구 인자로 바꿀 수 없다.
  const FINANCIAL_DOMAINS = financialDomains;
  const financialHost = (host) => {
    const normalized = host.toLowerCase().replace(/\.$/, "");
    return FINANCIAL_DOMAINS.some(
      (domain) => normalized === domain || normalized.endsWith("." + domain),
    );
  };
  const financialSubmission = (el, label) => {
    const form = el.form || el.closest("form");
    const submit =
      form &&
      (["submit", "image"].includes(el.type) ||
        el.getAttribute("role") === "button");
    const destination = form && (el.getAttribute("formaction") || form.action);
    const action =
      destination && URL.canParse(destination, el.ownerDocument.URL)
        ? new URL(destination, el.ownerDocument.URL)
        : null;
    if (
      !financialHost(el.ownerDocument.location.hostname) &&
      !(action && financialHost(action.hostname))
    )
      return false;
    // 별도 확인 창이 의미 있는 HTML 요소나 ARIA 역할을 갖지 않는 경우도 있다.
    return (
      submit ||
      /^(확인|확인하기|예|제출|완료|다음|주문하기|결제하기|confirm|yes|submit)$/i.test(
        label,
      )
    );
  };
  const reasonOf = (el, kind, label) => {
    if (kind === "input") {
      const type = (el.getAttribute("type") || "").toLowerCase();
      if (
        type === "password" ||
        SECRET_AUTOCOMPLETE.test(el.getAttribute("autocomplete") || "") ||
        SECRET_LABEL.test(label)
      )
        return "secret";
      return null;
    }
    if (
      (kind === "button" || kind === "link") &&
      financialSubmission(el, label)
    )
      return "financial_submit";
    // 결제나 주문 단추처럼 보이는 링크도 사람에게 넘긴다.
    return (kind === "button" || kind === "link") && PAYMENT_LABEL.test(label)
      ? "payment"
      : null;
  };
  const selector =
    "a[href], button, input:not([type=hidden]), select, textarea, summary, [role=button], [role=link], [role=checkbox], [role=radio], [role=switch], [role=tab], [role=option], [contenteditable]:not([contenteditable=false])";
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
        withoutHash(el.href) !== withoutHash(location.href)
      );
    }
    return (
      kind === "button" &&
      (el.hasAttribute("aria-expanded") ||
        el.tagName.toLowerCase() === "summary")
    );
  };
  // 쓰기가 아닌 누르기는 아니지만 읽으려고 누를 수 있는 요소의 종류다. 탭과 선택지 모양, aria-expanded 링크는 tab_like, 그 밖의
  // 정할 수 없는 단추와 링크(이름 없는 단추, 제자리 링크)는 undecided 다. 쓰기로 정한 요소(켜고 끄는 요소, 눌림 표시 단추, 사람 몫,
  // 꺼진 요소, 제출 단추)와 free_click 요소에는 붙이지 않는다. 서버가 읽기만 하는 범위에서 넓힌 누르기로 받을지 정한다
  const clickKindOf = (el, kind, row) => {
    if (row.free_click || (kind !== "button" && kind !== "link")) return "";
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
  let optionCount = 0;
  const elements = [];
  const nodes = [];
  let more = false;
  let seen = 0;
  let payments = 0;
  let others = 0;
  // 메일 제목이나 상품 설명에 나온 낱말로는 다른 조작을 막지 않는다.
  const paymentScreen =
    /주문|결제|구매|배송지|쿠폰\s*적용|포인트\s*사용|checkout|payment|purchase|\border\b|\bpay\b/i;
  const authentication =
    /비밀번호|인증\s*(번호|코드)|보안\s*키패드|password|passcode|keypad/i;
  const sensitiveField =
    /쿠폰|포인트|결제|카드사|배송|전액\s*사용|coupon|\bpoints?\b|payment|shipping/i;
  const sensitiveTitle = (text) =>
    paymentScreen.test(text) || authentication.test(text);
  const locked = !readableAddress(location.href);
  // 키패드는 비밀 칸의 양식 밖에도 뜬다. 이때는 일반 카드 권한으로도 화면을 바꾸지 못한다.
  const readOnly =
    sensitiveTitle(document.title) ||
    Array.from(
      document.querySelectorAll("h1,[role=heading][aria-level='1']"),
    ).some(
      (heading) => visible(heading) && sensitiveTitle(heading.innerText),
    ) ||
    Array.from(document.querySelectorAll("input,select,textarea")).some(
      (field) =>
        kindOf(field) !== "button" &&
        visible(field) &&
        (field.type === "password" ||
          SECRET_AUTOCOMPLETE.test(field.autocomplete) ||
          field.autocomplete.includes("cc-") ||
          SECRET_LABEL.test(labelOf(field, kindOf(field)))),
    ) ||
    Array.from(document.querySelectorAll("h2,h3,legend,[role=heading]")).some(
      (heading) =>
        visible(heading) && /보안\s*키패드|keypad/i.test(heading.innerText),
    );
  const groupSelector =
    "form,fieldset,dialog,[role=dialog],[role=form],[role=group]";
  // 양식과 묶음의 머리글은 안쪽을 한 번 더 감싼 칸과 단추에도 적용한다.
  const protectedGroups = new Set();
  const protectedName = (value) =>
    sensitiveTitle(value) || sensitiveField.test(value);
  for (const area of document.querySelectorAll(groupSelector)) {
    if (protectedName(area.getAttribute("aria-label") ?? ""))
      protectedGroups.add(area);
  }
  for (const heading of document.querySelectorAll(
    "legend,h2,h3,[role=heading]",
  )) {
    const area = heading.parentElement;
    if (!area || area === document.body || !visible(heading)) continue;
    const name = heading.innerText.trim();
    if (
      (area.matches(groupSelector) && protectedName(name)) ||
      /^(보안\s*키패드|인증\s*번호|비밀번호|주문서|결제\s*수단|배송지|쿠폰\s*적용|포인트\s*사용)$/.test(
        name,
      )
    )
      protectedGroups.add(area);
  }
  const protectedTarget = (el, row) => {
    if (
      el.form &&
      (!readableAddress(el.form.action) || protectedGroups.has(el.form))
    )
      return true;
    if (row.kind === "button" && sensitiveField.test(row.label)) return true;
    const field = ["input", "select", "textarea", "editor"].includes(row.kind);
    if (
      field &&
      (sensitiveField.test(row.label) ||
        Array.from(el.labels ?? []).some((label) =>
          sensitiveField.test(label.innerText),
        ) ||
        (el.previousSibling?.nodeType === Node.TEXT_NODE &&
          sensitiveField.test(el.previousSibling.textContent)))
    )
      return true;
    for (
      let area = el.parentElement;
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
      new URL(form.action).origin !== location.origin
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
  const effectOf = (el, row) => {
    if (locked || protectedTarget(el, row)) return "locked";
    const blocked = readOnly ? "locked" : "blocked";
    if (
      row.human_only ||
      row.disabled ||
      row.readonly ||
      row.toggle ||
      el.hasAttribute("formaction") ||
      el.hasAttribute("formmethod") ||
      el.hasAttribute("formtarget")
    )
      return blocked;
    const form = el.form;
    const tag = el.tagName.toLowerCase();
    const search = searchInput(form);
    // 읽기 전용 누르기의 범위는 서버가 정한다. 승인한 양식은 이 분류로 권한을 넓히지 않는다.
    const kindOfEffect = () => {
      if (row.click_kind && !form) return "wide";
      if (
        row.free_click &&
        !form &&
        tag === "button" &&
        el.hasAttribute("aria-expanded")
      )
        return "expand";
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
    if (type === "blocked") return blocked;
    if (
      readOnly &&
      !(
        type === "query" ||
        type === "search" ||
        (type === "link" && readableAddress(el.href))
      )
    )
      return "locked";
    const proof = JSON.stringify([
      tag,
      roleOf(el),
      el.type,
      el.name,
      el.id,
      el.href,
      form?.method,
      form?.action,
      form?.target,
      search?.name,
    ]);
    // 제한 화면의 검색과 이동은 확인한 값만 쓰며 승인 카드의 일반 클릭으로 전환하지 않는다.
    return proof.length > 2048
      ? blocked
      : type + (readOnly ? ":readonly:" : ":") + proof;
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
    if (seen >= MAX_REF || payments + others >= MAX_HUMAN_EXTRA) {
      more = true;
      break;
    }
    seen++;
    const kind = kindOf(el);
    const past = seen > MAX_ELEMENTS;
    // 상한 뒤에는 누를 단추와 링크만 본다. 이름 계산을 줄인다
    if (past && kind !== "button" && kind !== "link") {
      more = true;
      continue;
    }
    const label = labelOf(el, kind);
    const reason = reasonOf(el, kind, label);
    if (past) {
      more = true;
      if (!reason) continue;
      const financial = reason === "payment" || reason === "financial_submit";
      if (
        financial
          ? payments >= MAX_PAYMENT_EXTRA &&
            others >= MAX_HUMAN_EXTRA - MAX_PAYMENT_EXTRA
          : others >= MAX_HUMAN_EXTRA - MAX_PAYMENT_EXTRA
      )
        continue;
      if (financial && payments < MAX_PAYMENT_EXTRA) payments++;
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
    // 링크의 목적지다. 서버가 막는 사이트인지 보고 모델에는 주지 않는다
    if (kind === "link" && el.href) row.href = String(el.href);
    if (reason) {
      row.human_only = true;
      row.reason = reason;
    }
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
    if (clickKind) row.click_kind = clickKind;
    row.effect = effectOf(el, row);
    elements.push(row);
    nodes.push(el);
  }
  if (command) {
    const index = elements.findIndex((row) => row.ref === command.ref);
    const row = elements[index];
    const el = nodes[index];
    const intent = command.op === "locate" ? command.intent : command.op;
    // 서비스의 조작은 방금 본 문서와 켜짐 상태, 종류와 이름이 같은 요소의 수(seen)를 함께 보낸다. 기다리는 사이 문서가
    // 바뀌어 번호와 이름이 같은 다른 요소가 생겨도 그 요소를 다루지 않는다
    const seen = command.seen;
    const stateOf = (each) =>
      each.toggle === true && each.kind !== "select"
        ? typeof each.checked === "boolean"
          ? each.checked
          : "unknown"
        : "";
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
      row.kind !== command.kind ||
      row.label !== command.label ||
      row.human_only ||
      row.effect === "locked" ||
      (readOnly && command.op !== "safe") ||
      (command.effect !== undefined && command.effect !== row.effect) ||
      row.disabled ||
      // 넓힌 범위(wide)의 누르기는 free_click 이 아니어도 넓힌 누르기 종류가 그대로면 누른다
      (command.free &&
        !row.free_click &&
        !(command.wide === true && !!row.click_kind)) ||
      (intent === "focus" &&
        (row.readonly || (row.kind === "editor" && !el.isContentEditable))) ||
      (intent === "paragraph" && row.kind !== "editor")
    ) {
      return { ok: false, url: location.href };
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
      if (row.effect.startsWith("details:")) {
        el.parentElement.open = !el.parentElement.open;
        return { ok: true };
      }
      if (row.effect.startsWith("search:")) {
        const input = searchInput(el.form);
        if (!input || !input.value) return { ok: false };
        const url = new URL(el.form.action);
        url.search = new URLSearchParams([
          [input.name, input.value],
        ]).toString();
        return { ok: true, destination: url.href };
      }
      return { ok: false };
    }
    if (command.op === "locate") return { ok: true, el, url: location.href };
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
      if (!command.effect) {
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
  let secretFilled = false;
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
  return {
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
  };
};

/**
 * Playwright 에 등록하는 선택자 엔진의 소스다. 선택자 본문은 요소 명령(JSON)의 base64url 이다.
 * 읽기 식과 같은 함수로 요소를 같은 차례로 세고, 그 번호의 요소가 종류, 이름, 사람 몫 여부, free 조건까지 맞을 때만 돌려준다.
 * 격리된 실행 공간에서 돌므로 페이지 스크립트가 바꿔 끼운 내장 함수가 판정에 닿지 못한다.
 */
export function selectorEngine(): string {
  const engine = (read, limits, financialDomains, readableAddress) => {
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
        financialDomains,
        readableAddress,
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
  return `(${engine.toString()})(${readPage.toString()},${JSON.stringify(limits)},${JSON.stringify(financialDomains)},${readableAddress.toString()})`;
}

/** 선택자 엔진에 넘길 선택자다. engine 은 그 연결에 등록한 엔진 이름이다. 본문에 선택자 문법의 글자가 남지 않게 base64url 로 싼다. */
export function elementSelector(engine: string, command: object): string {
  return (
    engine + "=" + Buffer.from(JSON.stringify(command)).toString("base64url")
  );
}

export function pageExpression(command: object | null = null): string {
  return `(${readPage.toString()})(${JSON.stringify(command)},${JSON.stringify(limits)},${JSON.stringify(financialDomains)},${readableAddress.toString()})`;
}
