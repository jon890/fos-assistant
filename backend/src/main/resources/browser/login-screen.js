// 휴대폰 앱 승인을 기다리는 로그인 탭의 승인 화면을 읽는다(docs/features/browser/in-chat-login/design.md 의 「PR6 승인 화면 읽기」, 설계 DECISION23).
// CDP Runtime.evaluate 의 식으로 격리된 실행 공간(Page.createIsolatedWorld)에서 돈다. 칸의 값과 화면 전체 글은 돌려주지 않는다.
// 돌려주는 것은 승인 안내 문장 3개(100자까지), 남은 초, 시간 지남, 승인 패널 안 단추 4개(글 30자까지), 화면 조건의 재료(누를 수 있는 요소 수,
// 글쓰기 칸과 글자 칸의 유무)다. 낱말은 사이트 이름 없이 일반 낱말뿐이다. 단추 번호(n)는 보이는지와 상관없이 누를 수 있는 요소 전체의 문서 차례라
// 같은 문서에서 다른 요소가 숨거나 나타나도 바뀌지 않는다.
// press 는 같은 읽기를 다시 한 뒤 같은 번호와 글의 패널 단추를 화면 안으로 옮기고, 그 가운데 좌표의 맨 위 요소가 그 단추일 때만 좌표를 돌려준다.
// 누르기는 서버가 CDP 로 한다.
((command) => {
  const CLICKABLE = "button, a[href], input[type=button], input[type=submit], [role=button], [role=link]";
  const TEXT_TYPES = ["", "text", "email", "tel", "number", "password", "search", "url"];
  const APPROVE = /승인|인증|확인|approve|verif|confirm/i;
  const DEVICE = /휴대폰|휴대전화|스마트폰|앱|알림|메시지|기기|phone|\bapp\b|device|notification/i;
  const EXPIRED = /시간이\s*지났|시간이\s*초과|만료되었|요청이\s*만료|expired|timed\s*out/i;
  const REMAINING_LABEL = /남은\s*시간|유효\s*시간|remaining/i;
  const RESEND = /다시|재전송|재발송|재요청|resend|send\s*again|try\s*again/i;
  const MAX_SECONDS = 1800;
  const visible = (el) => {
    const box = el.getBoundingClientRect();
    if (box.width <= 0 || box.height <= 0) return false;
    const style = getComputedStyle(el);
    return style.visibility !== "hidden" && style.display !== "none" && !el.disabled;
  };
  const clean = (text) => (text || "").replace(/\s+/g, " ").trim();
  if (command && ["digest", "locate", "focus", "clear"].includes(command.op)) return page(command);
  if (command && (command.op === "providers" || command.op === "provider")) return providers(command);
  const chrome = (el) => Boolean(el.closest("header, nav, footer"));
  const all = Array.from(document.querySelectorAll(CLICKABLE));
  const clickables = all.filter(visible);
  const labelOf = (el) => clean(el.innerText || el.getAttribute("aria-label") || el.value || "").slice(0, 30);
  // 직접 글 노드를 가진 보이는 요소가 글 덩어리다. 누를 수 있는 요소 안의 글은 단추 글이라 안내로 보지 않는다
  const blocks = Array.from(document.body ? document.body.querySelectorAll("*") : [])
    .filter((el) => !["SCRIPT", "STYLE", "NOSCRIPT", "TEMPLATE"].includes(el.tagName))
    .filter((el) => Array.from(el.childNodes).some((node) => node.nodeType === Node.TEXT_NODE && node.textContent.trim()))
    .filter((el) => !el.closest(CLICKABLE) && visible(el))
    .map((el) => ({ el, text: clean(el.innerText).slice(0, 300) }))
    .filter((block) => block.text);
  const seconds = (text) => {
    const clock = /(\d{1,2}):([0-5]\d)/.exec(text);
    if (clock) return Number(clock[1]) * 60 + Number(clock[2]);
    const minutes = /(\d+)\s*분/.exec(text);
    const rest = /(\d+)\s*초/.exec(text);
    if (!minutes && !rest) return null;
    return (minutes ? Number(minutes[1]) * 60 : 0) + (rest ? Number(rest[1]) : 0);
  };
  let remaining = null;
  let timer = null;
  for (const block of blocks) {
    let value = null;
    if (/^\d{1,2}:[0-5]\d$/.test(block.text)) value = seconds(block.text);
    else if (REMAINING_LABEL.test(block.text)) value = seconds(block.text.replace(/^.*?(남은\s*시간|유효\s*시간|remaining)/i, ""));
    else {
      const parent = block.el.parentElement;
      if (parent && REMAINING_LABEL.test(clean(parent.innerText).slice(0, 300)) && /\d/.test(block.text)) value = seconds(block.text);
    }
    if (value !== null && value <= MAX_SECONDS) {
      remaining = value;
      timer = block.el;
      break;
    }
  }
  const guide = [];
  let anchor = null;
  let expired = false;
  for (const block of blocks) {
    for (const sentence of block.text.split(/(?<=[.!?。])\s+|\n/)) {
      const text = clean(sentence);
      if (EXPIRED.test(text)) expired = true;
      if (guide.length < 3 && APPROVE.test(text) && DEVICE.test(text)) {
        const cut = text.slice(0, 100);
        if (!guide.includes(cut)) guide.push(cut);
        anchor = anchor || block.el;
      }
    }
  }
  // 승인 패널은 안내나 남은 시간에서 위로 올라가며 누를 수 있는 요소를 하나 이상 품은 가장 가까운 조상이다. 8개를 넘으면 패널이 없다
  const inPanel = (panel) => clickables.filter((el) => panel.contains(el) && !chrome(el));
  let panel = null;
  for (let el = (anchor || timer || {}).parentElement || null; el && el !== document.documentElement; el = el.parentElement) {
    const found = inPanel(el);
    if (found.length > 0) {
      panel = found.length <= 8 ? el : null;
      break;
    }
  }
  const buttons = [];
  for (const el of panel ? inPanel(panel) : []) {
    const label = labelOf(el);
    if (!label || buttons.length >= 4) continue;
    if (el.tagName === "A" && new URL(el.href, location.href).host !== location.host) continue;
    buttons.push({ n: all.indexOf(el), label, resend: RESEND.test(label) });
  }
  const inputs = Array.from(document.querySelectorAll("input")).filter(
    (el) => TEXT_TYPES.includes((el.getAttribute("type") || "").toLowerCase()) && !el.readOnly && visible(el),
  );
  const writing = Array.from(document.querySelectorAll("textarea, [contenteditable], input[type=file]")).some(
    (el) => (el.getAttribute("contenteditable") || "").toLowerCase() !== "false" && visible(el),
  );
  const state = {
    top: window === window.top,
    timeOrigin: performance.timeOrigin,
    guide,
    remaining,
    expired,
    buttons,
    clickables: clickables.length,
    writing,
    textInput: inputs.length > 0,
  };
  if (!command || command.op !== "press") return state;
  const button = buttons.find((each) => each.n === command.n && each.label === command.label);
  const el = button ? all[button.n] : null;
  if (!el) return { ...state, ok: false };
  // 사이트의 부드러운 스크롤을 따르면 옮기기 전 좌표를 누르게 되어 바로 옮긴다
  el.scrollIntoView({ block: "center", behavior: "instant" });
  const box = el.getBoundingClientRect();
  const x = box.left + box.width / 2;
  const y = box.top + box.height / 2;
  const top = document.elementFromPoint(x, y);
  return { ...state, ok: Boolean(top) && (top === el || el.contains(top)), x, y };

  // 판단 호출에 보일 화면 요약(digest)과 그 요약의 요소 번호로 하는 일이다(설계 「PR8 화면 요약」, 「PR8 값 넣기와 제출의 경계」).
  // 요소 번호(n)는 보이는지와 상관없이 ELEMENTS 에 맞는 요소 전체의 문서 차례라 같은 문서에서 다른 요소가 숨거나 나타나도 바뀌지 않는다.
  // 번호를 DOM 에 적지 않는다. locate 는 요소를 화면 안으로 옮기고 그 가운데의 맨 위 요소가 그 요소나 그 안일 때 좌표를 돌려주고, focus 는
  // 쓸 수 있는 입력 칸에 우리가 넣은 표시(data-fos-login)를 남기고 초점을 준다. 셋 모두 같은 문서(origin)이고 같은 번호의 요소가 같은 태그와
  // 이름표일 때만 다룬다. clear 는 번호 목록의 입력 칸을 비운다. 칸의 값, 선택 상태, 글쓰기 칸의 안 글은 돌려주지 않는다.
  function page(order) {
    const ELEMENTS = "a[href], button, input, select, textarea, [role=button], [role=link], [role=checkbox], [role=radio], [role=tab], [role=option]";
    const all = Array.from(document.querySelectorAll(ELEMENTS));
    const shown = (el) => visible(el) && !el.closest("[aria-hidden=true]") && (el.tagName !== "INPUT" || el.type !== "hidden");
    const fileName = (src) => decodeURIComponent((src || "").split(/[?#]/)[0].split("/").pop() || "");
    const labelOf = (el) => {
      const byId = el.id ? document.querySelector(`label[for="${CSS.escape(el.id)}"]`) : null;
      const image = el.querySelector && el.querySelector("img");
      const typed = el.tagName === "INPUT" && ["submit", "button"].includes(el.type) ? el.value : "";
      const text = ["INPUT", "SELECT", "TEXTAREA"].includes(el.tagName) ? typed : el.innerText;
      return clean(
        el.getAttribute("aria-label") || (byId && byId.innerText) || (el.closest("label") && el.closest("label").innerText) ||
          el.getAttribute("placeholder") || text || el.getAttribute("title") || el.getAttribute("alt") ||
          (image && (image.getAttribute("alt") || fileName(image.getAttribute("src")))) || "",
      ).slice(0, 80).trim();
    };
    const host = (href) => {
      try {
        return new URL(href, location.href).host;
      } catch {
        return "";
      }
    };
    const forms = Array.from(document.forms);
    if (order.op === "clear") {
      const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value").set;
      for (const n of order.ns || []) {
        const el = all[n];
        if (el instanceof HTMLInputElement && el.value !== "") {
          setter.call(el, "");
          el.dispatchEvent(new Event("input", { bubbles: true }));
        }
      }
      return { top: window === window.top, ok: true };
    }
    if (order.op === "locate" || order.op === "focus") {
      const el = all[order.n];
      const same = el && performance.timeOrigin === order.origin && el.tagName.toLowerCase() === order.tag && labelOf(el) === order.label && shown(el);
      if (!same) return { top: window === window.top, ok: false };
      el.scrollIntoView({ block: "center", behavior: "instant" });
      if (order.op === "focus") {
        if (!(el instanceof HTMLInputElement) || el.readOnly) return { top: window === window.top, ok: false };
        document.documentElement.setAttribute("data-fos-login", "");
        el.focus();
        el.select();
        return { top: window === window.top, ok: document.activeElement === el };
      }
      const box = el.getBoundingClientRect();
      const x = box.left + box.width / 2;
      const y = box.top + box.height / 2;
      const top = document.elementFromPoint(x, y);
      return { top: window === window.top, ok: Boolean(top) && (top === el || el.contains(top)), x, y };
    }
    const elements = [];
    for (const [n, el] of all.entries()) {
      if (elements.length >= 200 || !shown(el)) continue;
      elements.push({
        n,
        tag: el.tagName.toLowerCase(),
        type: (el.getAttribute("type") || "").toLowerCase(),
        role: el.getAttribute("role") || "",
        label: labelOf(el),
        autocomplete: (el.getAttribute("autocomplete") || "").slice(0, 40),
        name: (el.getAttribute("name") || "").slice(0, 40),
        id: (el.id || "").slice(0, 40),
        form: el.form ? forms.indexOf(el.form) : -1,
        href: el.tagName === "A" ? host(el.getAttribute("href")) : "",
        disabled: Boolean(el.disabled) || el.getAttribute("aria-disabled") === "true",
      });
    }
    // 직접 글 노드를 가진 보이는 요소가 글 덩어리다. 누를 수 있는 요소 안의 글은 그 요소 번호(within)를 함께 둔다
    const texts = [];
    for (const el of document.body ? document.body.querySelectorAll("*") : []) {
      if (texts.length >= 150) break;
      if (["SCRIPT", "STYLE", "NOSCRIPT", "TEMPLATE", "TEXTAREA", "OPTION"].includes(el.tagName) || el.isContentEditable) continue;
      if (!Array.from(el.childNodes).some((node) => node.nodeType === Node.TEXT_NODE && node.textContent.trim())) continue;
      if (!visible(el) || el.closest("[aria-hidden=true]")) continue;
      const text = clean(Array.from(el.childNodes).filter((node) => node.nodeType === Node.TEXT_NODE).map((node) => node.textContent).join(" ")).slice(0, 200).trim();
      const holder = el.closest(ELEMENTS);
      if (text) texts.push({ n: texts.length, text, within: holder ? all.indexOf(holder) : -1 });
    }
    const frames = Array.from(document.querySelectorAll("iframe"))
      .filter((frame) => visible(frame) && host(frame.src) && host(frame.src) !== location.host)
      .slice(0, 10)
      .map((frame) => ({ host: host(frame.src), width: Math.round(frame.getBoundingClientRect().width), height: Math.round(frame.getBoundingClientRect().height) }));
    return {
      top: window === window.top,
      url: location.origin + location.pathname,
      title: clean(document.title).slice(0, 200).trim(),
      timeOrigin: performance.timeOrigin,
      texts,
      elements,
      frames,
    };
  }

  // 로그인 화면의 간편 로그인 단추를 글 모양으로 찾는다(설계 「PR7 간편 로그인 단추 알아보기」, DECISION26). 서비스 이름 목록은 두지 않는다.
  // 글은 aria-label, 보이는 글, title, 안 그림의 alt 차례로 처음 있는 것이다. 이름이 비었거나 일반 낱말로 시작하면 빼고, 비밀번호 칸 양식의
  // 제출 단추(login-form.js 의 submit 이 고르는 단추)는 글과 상관없이 뺀다. 최상위 문서만 보고 끼워진 화면 안은 보지 않는다.
  // provider 는 같은 글의 단추를 화면 안으로 옮기고, 그 가운데 좌표의 맨 위 요소가 그 단추일 때만 좌표를 돌려준다.
  function providers(order) {
    const PROVIDER_CLICKABLE = "button, a, [role=button], input[type=button], input[type=submit], input[type=image]";
    const SHAPES = [
      /^(.+?)\s*(?:아이디|계정)\s*(?:으로|로)\s*로그인$/,
      /^(.+?)\s*(?:으로|로)\s*(?:로그인|시작하기|계속하기)$/,
      /^(.+?)\s+로그인$/,
      /^(?:sign\s*in|log\s*in|login|continue|sign\s*up)\s+(?:with|using)\s+(.+)$/i,
      /^(.+?)\s+(?:log\s*in|login|sign\s*in)$/i,
    ];
    const GENERAL = /^(?:아이디|이메일|휴대폰|전화번호|비밀번호|간편|일반|다른\s*방법|다른\s*계정|sns|소셜|qr|일회용\s*번호|회원|비회원|기업|사업자|id\b|e-?mail|phone|password|other)/i;
    const all = Array.from(document.querySelectorAll(PROVIDER_CLICKABLE));
    const submits = new Set();
    for (const input of document.querySelectorAll("input[type=password]")) {
      const scope = input.form || input.closest("form");
      const button = scope
        ? Array.from(scope.querySelectorAll("button, input[type=submit], input[type=image]")).find(
            (each) => visible(each) && (each.tagName !== "BUTTON" || (each.getAttribute("type") || "submit").toLowerCase() === "submit"),
          )
        : null;
      if (button) submits.add(button);
    }
    const textOf = (el) => {
      const image = el.querySelector("img[alt]");
      return clean(el.getAttribute("aria-label") || el.innerText || el.value || el.getAttribute("title") || (image && image.getAttribute("alt")) || (el.tagName === "INPUT" && el.getAttribute("alt")) || "").slice(0, 40);
    };
    const found = [];
    for (const el of all) {
      if (found.length >= 5 || !visible(el) || submits.has(el)) continue;
      const label = textOf(el);
      const shape = SHAPES.map((each) => each.exec(label)).find(Boolean);
      const name = shape ? clean(shape[1]) : "";
      if (!name || GENERAL.test(name) || found.some((each) => each.name === name)) continue;
      found.push({ n: all.indexOf(el), label, name });
    }
    const state = { top: window === window.top, timeOrigin: performance.timeOrigin, providers: found };
    if (order.op !== "provider") return state;
    const chosen = found.find((each) => each.label === order.label);
    if (!chosen) return { ...state, ok: false };
    const el = all[chosen.n];
    el.scrollIntoView({ block: "center", behavior: "instant" });
    const box = el.getBoundingClientRect();
    const x = box.left + box.width / 2;
    const y = box.top + box.height / 2;
    const top = document.elementFromPoint(x, y);
    return { ...state, ok: Boolean(top) && (top === el || el.contains(top)), x, y };
  }
})(__COMMAND__)
