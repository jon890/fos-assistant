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
})(__COMMAND__)
