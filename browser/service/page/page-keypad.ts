// 비밀번호 키패드를 알아보고 달력과 상품 그림 목록을 구분한다.
// 글자로 바뀌어 화면의 격리된 실행 공간에서 돈다. 바깥 모듈의 이름을 쓰지 않고 page-read.ts 가 넘긴 값만 쓴다.
export const pageKeypad = ({ purchaseAssigned, parts, traits }) => {
  const { dom, visible } = parts;
  const {
    submitSelector,
    actionCandidates,
    actionNames,
    kindOf,
    labelOf,
    reasonOf,
    roleOf,
    withoutHash,
  } = traits;

  // 이름이 숫자 한 글자이거나 빈 단추가 한 덩어리에 10개 이상 모이면 키패드로 보고 사람 몫(secret)으로 둔다. 달력은 뺀다. 사이트를 보지 않는다
  const keypad = new Set();
  // 키패드로 잡은 덩어리와 그 안의 키다. 상품 그림 목록인지는 아래에서 다시 본다
  const keyGroups = new Map();
  const KEYS = "button, [role=button], input[type=button], [role=option]";
  const keyName = (el) =>
    (parts.customControl(el) || dom.matches(el, "[role=option]")
      ? actionNames(el).find((name) => /^\d{1,2}(?=\s|$)/.test(name)) ||
        actionNames(el)[0]
      : null) ??
    (
      dom.text(el) ||
      dom.get(el, "value") ||
      dom.attr(el, "aria-label") ||
      ""
    ).trim();
  const keys = actionCandidates(KEYS).filter(
    (el) => visible(el) && /^\d?$/.test(keyName(el)),
  );
  // 날짜 단추가 이어지는 달력인가. 숫자 단추 전체가 1일부터 말일까지 빠짐없이 이어진 달과 그 앞뒤 달의 날짜뿐이고 한 줄에 일곱 칸으로
  // 놓였을 때만 달력이다. 하나라도 어긋나면 키패드로 둔다. 비밀번호 키패드를 놓치는 것보다 달력을 막는 편이 안전하다
  const isCalendar = (area, group) => {
    // 이전 달과 다음 달 화살표처럼 이름 없는 단추는 두 개까지만 둔다. 그보다 많으면 이름 없는 키패드가 섞였을 수 있다
    if (group.filter((key) => !keyName(key)).length > 2) return false;
    const runs = [];
    for (const el of actionCandidates(KEYS, area)) {
      // "24 오늘" 처럼 날짜 뒤에 붙은 표시는 뺀다
      const digits = /^\d{1,2}(?=\s|$)/.exec(keyName(el));
      if (!digits || !visible(el)) continue;
      const date = { day: Number(digits[0]), box: dom.box(el) };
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
      let node = dom.parent(key);
      for (let depth = 0; node && depth < 3; depth++) {
        if (visit(node)) return;
        node = dom.parent(node);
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
  // 상품 그림 목록처럼 이름 없는 단추가 한 줄뿐인 덩어리는 키패드에서 뺀다. 확실하지 않으면 빼지 않는다.
  // 여기서 보는 신호는 예외를 거둘 때만 쓰고 authentication_required 의 기준은 넓히지 않는다
  const MAX_LINE_KEYS = 200;
  const exemptLineKeys = () => {
    // 짧은 이름에 숫자가 있으면 숫자 키로 본다. 상품 이름처럼 긴 글의 숫자는 보지 않는다
    const numbered = (key) =>
      [
        dom.text(key),
        dom.get(key, "value"),
        dom.attr(key, "aria-label"),
        dom.attr(key, "title"),
        ...(dom.attr(key, "aria-labelledby") || "")
          .split(/\s+/)
          .map((id) => document.getElementById(id))
          .map((named) => named && dom.content(named)),
        ...Array.from(dom.all(key, "img[alt]"), (image) => image.alt),
        ...Array.from(dom.all(key, "[aria-label]"), (child) =>
          dom.attr(child, "aria-label"),
        ),
        ...Array.from(dom.all(key, "title"), (title) => title.textContent),
      ].some((value) => {
        const name = (value || "").normalize("NFKC").replace(/\s/g, "");
        return name.length <= 8 && /\d/.test(name);
      });
    const boxes = new Map(keys.map((key) => [key, dom.box(key)]));
    const similar = (a, b) =>
      a.height >= b.height * 0.7 &&
      a.height <= b.height / 0.7 &&
      a.width >= b.width / 2 &&
      a.width <= b.width * 2;
    const middle = (box) => box.top + box.height / 2;
    // 줄마다 감싼 여러 줄 키패드다. 조상 깊이와 상관없이 화면의 자리로 본다
    const stackedKeys = (main, line, area) => {
      const height = Math.min(...line.map((box) => box.height));
      return keys.some((other) => {
        const box = boxes.get(other);
        const gap = Math.abs(middle(box) - middle(line[0]));
        return (
          !main.includes(other) &&
          similar(box, line[0]) &&
          gap >= height / 2 &&
          gap <= height * 2.5 &&
          box.right > area.left - box.width &&
          box.left < area.right + box.width
        );
      });
    };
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
      return stackedKeys(main, line, area) ? null : { main, area };
    };
    // 슬라이드의 쪽 번호와 그 옆의 화살표, 멈춤 단추다. 번호가 1부터 빠짐없이 한 줄로 이어지고, 탭으로 밝혔거나 10 이상까지 있어야 한다.
    // 키패드의 키는 탭이 아니고 두 자리 수가 없다. 0 이 있거나 1~9 뿐이면 키패드일 수 있어 빼지 않는다.
    // 이름 없는 단추가 탭 묶음 안에 있거나 번호와 다른 줄에 있으면 이름을 숨긴 0 과 지움 단추일 수 있어 빼지 않는다
    const pagerOf = (node, group) => {
      const unnamed = group.filter((key) => !keyName(key));
      if (
        unnamed.length > 3 ||
        unnamed.some(
          (key) => numbered(key) || dom.closest(key, "[role=tablist]"),
        )
      )
        return null;
      const pages = actionCandidates(KEYS, node).filter(
        (el) => visible(el) && /^\d+$/.test(keyName(el)),
      );
      if (
        !pages.length ||
        pages.some((el, index) => keyName(el) !== String(index + 1))
      )
        return null;
      const tabs = pages.every(
        (el) => roleOf(el) === "tab" && dom.closest(el, "[role=tablist]"),
      );
      if (!tabs && pages.length < 10) return null;
      const line = pages.map((el) => dom.box(el));
      const centers = [...line, ...unnamed.map((key) => boxes.get(key))].map(
        middle,
      );
      if (
        Math.max(...centers) - Math.min(...centers) >=
          Math.min(...line.map((box) => box.height)) / 2 ||
        line.some((box, i) => i > 0 && box.left < line[i - 1].right - 1)
      )
        return null;
      const area = {
        left: line[0].left,
        right: line[line.length - 1].right,
        top: Math.min(...line.map((box) => box.top)),
        bottom: Math.max(...line.map((box) => box.bottom)),
      };
      return stackedKeys(pages, line, area) ? null : { main: pages, area };
    };
    const lines = [];
    for (const [node, group] of keyGroups) {
      // 자리 비교는 묶음 크기의 제곱으로 늘어난다. 큰 묶음은 보지 않고 막는다
      if (group.length > MAX_LINE_KEYS) continue;
      const line = lineOf(group) ?? pagerOf(node, group);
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
      actionCandidates(`${submitSelector},[role=option]`).some(
        (el) =>
          visible(el) &&
          !(
            el.tagName === "A" &&
            /^https?:$/.test(el.protocol) &&
            withoutHash(el.href) !== withoutHash(location.href)
          ) &&
          actionNames(el).some((name) => payName.test(name.replace(/\s/g, ""))),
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
        dom.attr(el, "aria-label"),
        ...(dom.attr(el, "aria-labelledby") || "")
          .split(/\s+/)
          .map((id) => dom.root(el).getElementById?.(id))
          .map((named) => named && dom.content(named)),
      ].join(" ");
    // shadow DOM 과 끼워진 화면 안의 비밀 칸과 안내를 본다. 숨긴 비밀 칸도 신호다
    const foreign = [];
    const roots = [{ root: document, frame: null }];
    for (let index = 0; index < roots.length; index++) {
      const { root, frame } = roots[index];
      const texts = root.body
        ? [root.body.innerText]
        : Array.from(root.children)
            .filter((child) => !dom.matches(child, "style,script"))
            .map((child) => dom.text(child));
      for (const el of root.querySelectorAll("*")) {
        if (dom.shadow(el)) roots.push({ root: dom.shadow(el), frame });
        const tag = dom.tag(el).toLowerCase();
        if (
          ["input", "select", "textarea"].includes(tag) &&
          el.type !== "hidden" &&
          reasonOf(el, kindOf(el), labelOf(el, kindOf(el))) === "secret"
        )
          return;
        if (dom.matches(el, "dialog,[role=dialog],[role=alertdialog]"))
          texts.push(nameOf(el));
        if (dom.matches(el, "[role=textbox]") && NEAR.test(nameOf(el))) return;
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
        const text = dom.text(node) || "";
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
          node = dom.parent(node), depth++
        )
          if (guides(node)) return true;
        return false;
      });
      if (!framed && !guided) for (const key of group) keypad.delete(key);
    }
  };

  return { keypad, exemptLineKeys };
};
