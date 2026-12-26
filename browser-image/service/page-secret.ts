// 비밀 칸이 든 양식과 그 옆의 키패드를 묶어 잠그고, 인증 화면을 알아본다.
// 글자로 바뀌어 화면의 격리된 실행 공간에서 돈다. 바깥 모듈의 이름을 쓰지 않고 page-read.ts 가 넘긴 값만 쓴다.
export const pageSecret = ({ submittableAddress, parts, traits }) => {
  const { dom, visible } = parts;
  const {
    keySelector,
    kindOf,
    labelOf,
    formAction,
    reasonOf,
    lockReasonOf,
    fieldContext,
    toggleOf,
    submitsForm,
  } = traits;

  // 로그인 양식이 있어도 그 옆의 본문은 그대로 쓴다. form 속성으로 연결된 바깥 단추도 같은 양식으로 본다.
  const protectedGroups = new Set();
  // 키패드의 키가 될 수 있는 단추다. 입력 요소로 만든 단추는 종류와 상관없이 센다
  const keypadSelector = `${keySelector},input[type=image],input[type=reset]`;
  const linkedKeys = "a,area,[role=link],[onclick],[tabindex]";
  // 비밀번호 칸 하나에 혼자 붙은 단추인가. 칸마다 있는 보기 아이콘이다. 여럿이 모인 이름 없는 단추는 키패드일 수 있어 여기에 들지 않는다
  const besideField = (key) => {
    for (
      let wrap = dom.parent(key);
      wrap && !dom.matches(wrap, "form,fieldset,[role=form],body");
      wrap = dom.parent(wrap)
    ) {
      const fields = Array.from(dom.all(wrap, "input")).filter(visible);
      if (!fields.length) continue;
      const keys = Array.from(
        dom.all(wrap, `${keypadSelector},${linkedKeys}`),
      ).filter((each) => !dom.matches(each, "input") && visible(each));
      return (
        fields.length === 1 &&
        (fields[0].type === "password" || parts.wasPassword(fields[0])) &&
        keys.every((each) => each === key || dom.contains(key, each))
      );
    }
    return false;
  };
  // 숫자 단추가 있거나 이름 없는 단추가 둘 이상이면 키패드로 본다
  const keypadKeys = (keys) => {
    const names = keys.map((key) => labelOf(key, "button"));
    return (
      names.some((name) => /^[0-9]$/.test(name)) ||
      keys.filter((key, at) => !names[at] && !besideField(key)).length > 1
    );
  };
  // 비밀 칸이나 양식 옆에 별도로 뜬 키패드는 숫자와 확인 단추를 한 묶음으로 잠근다.
  const protectKeypad = (area) => {
    if (!area || dom.matches(area, "main,nav,article,aside,[role=navigation]"))
      return;
    const keys = dom.matches(area, keypadSelector)
      ? [area]
      : Array.from(dom.all(area, keypadSelector)).filter(
          (key) => !dom.closest(key, "nav,[role=navigation]") && visible(key),
        );
    if (keypadKeys(keys)) for (const key of keys) protectedGroups.add(key);
  };
  // 비밀 칸이 모두 보통 비밀번호 칸인 양식만 참이다. 뜻이 분명하지 않은 칸이 하나라도 있으면 돈이나 본인 확인으로 이어질 수 있어 열지 않는다
  const passwordOnly = new Map();
  // 보통 비밀번호라는 말뿐인가. 앞뒤에 다른 말이 붙으면 거짓이다. 위험한 이름을 늘어놓지 않고 분명한 것만 받는다
  const plainText = (text) => {
    const words = text
      .toLowerCase()
      .replace(/[^\p{L}\p{N}]/gu, "")
      .replace(/^(?:필수|required)|(?:필수|required)$/g, "");
    return (
      /^(?:새|현재|기존)?(?:비밀번호|패스워드)(?:재?확인|재입력)?[을를]?(?:다시|한번더)?(?:입력)?(?:해주세요|하세요|해주십시오|하십시오)?$/.test(
        words,
      ) ||
      /^(?:enter|your|new|current|old|confirm|reenter|repeat|retype)*password(?:confirm|confirmation|again)?$/.test(
        words,
      )
    );
  };
  // 가입과 게시판에서 늘 쓰는 말만 앞뒤에 붙을 수 있다
  const plainKey = (key) =>
    /^(?:user|member|login|signup|register|wr|new|current|old|confirm|check|re|\d)*(?:password|passwd|pwd|pw)(?:user|member|login|signup|register|wr|new|confirmation|confirm|check|re|\d)*$/i.test(
      key.replace(/[-_[\].]/g, ""),
    );
  const written = (texts) =>
    texts.map((text) => (text || "").trim()).filter(Boolean);
  const headings = written(
    Array.from(
      document.querySelectorAll("h1,h2,h3,h4,h5,h6,legend,[role=heading]"),
    )
      .filter(visible)
      .map((heading) => dom.text(heading)),
  );
  const plainPassword = (field) => {
    const { context, name, autocomplete } = fieldContext(field, {});
    const own = written([
      ...Array.from(field.labels || [], (label) => dom.text(label)),
      dom.attr(field, "aria-label"),
      dom.attr(field, "placeholder"),
      dom.attr(field, "title"),
    ]);
    const before = dom.get(field, "previousSibling");
    const beside = dom.parent(field) && dom.previous(dom.parent(field));
    const around = written([
      before && dom.content(before),
      beside && !dom.one(beside, "input,select,textarea") && dom.text(beside),
      ...context,
    ]);
    // 이름표가 없으면 바로 앞의 글과 표 제목이 이름표다. 그것도 없으면 뜻을 알 수 없다
    const named = own.length ? own : around;
    return (
      field.type === "password" &&
      named.length > 0 &&
      named.every(plainText) &&
      // 칸에는 "비밀번호" 라고만 적고 무슨 비밀번호인지는 제목이 말하는 화면이 있다
      [...around, ...headings].every(
        (text) =>
          !/비밀\s*번호|패스워드|핀\s*번호|password|passcode|\bpin\b/i.test(
            text,
          ) || plainText(text),
      ) &&
      (!name || plainKey(name)) &&
      /^(?:|on|off|new-password|current-password)$/i.test(autocomplete)
    );
  };
  // 링크나 누르기를 받는 다른 요소로 만든 키패드가 양식 안에 있는가. 단추로 만든 것은 protectKeypad 가 잠근다
  const linkedKeypad = (form) =>
    keypadKeys(
      Array.from(dom.all(form, linkedKeys)).filter(
        (key) =>
          !dom.matches(key, "input,select,textarea") &&
          !dom.closest(key, "nav,[role=navigation]") &&
          visible(key),
      ),
    );
  // 비슷한 크기의 단추가 이만큼 모이면 이름과 상관없이 키패드로 본다. 보기 아이콘, 중복 확인, 제출 단추는 이보다 적다
  const MIN_KEYS = 9;
  const withShadow = (elements) =>
    Array.from(elements).flatMap((el) => {
      const inner = dom.shadow(el);
      return inner ? [el, ...withShadow(inner.querySelectorAll("*"))] : [el];
    });
  // 비밀번호 양식에 키가 여럿 모여 있는가. 키를 무엇으로 만들었고 무엇이라 부르는지는 보지 않는다
  const crowded = (form) => {
    const marked = `${keypadSelector},${linkedKeys},[role=tab]`;
    const outside = Array.from(
      document.querySelectorAll(keypadSelector),
    ).filter((el) => dom.get(el, "form") === form && !dom.contains(form, el));
    // 양식을 감싼 모달 같은 바깥 요소는 보지 않는다
    const wrapperOf = (el, selector) => {
      const found = el && dom.closest(el, selector);
      return found && !dom.contains(found, form) ? found : null;
    };
    // 글이나 그림만 든 맨 안쪽 요소인가
    const innermost = (el) =>
      !dom.one(el, ":scope > :not(img,svg)") &&
      !dom.matches(el, "img,svg,svg *,br,hr");
    // 이미 센 단추의 글인가. 누르기를 받는 상자가 키 여럿을 감쌌으면 그 상자는 단추가 아니다
    const insideKey = (el) => {
      const key = wrapperOf(dom.parent(el), marked);
      return (
        !!key &&
        (dom.matches(key, `${keypadSelector},a,[role=link],[role=tab]`) ||
          Array.from(dom.all(key, "*")).filter(innermost).length < 3)
      );
    };
    // 제목 칸이 있는 표의 칸은 시간표나 요금표의 글이다
    const tableText = (el) => {
      const cell = dom.matches(el, "td") ? el : dom.parent(el);
      if (!cell || !dom.matches(cell, "td")) return false;
      if (cell !== el && cell.childElementCount !== 1) return false;
      const table = dom.closest(cell, "table");
      return Array.from(dom.all(table, "th")).some(
        (head) => dom.closest(head, "table") === table,
      );
    };
    const pressed = [];
    const plain = [];
    const digits = new Set();
    for (const el of [...withShadow(dom.all(form, "*")), ...outside]) {
      // 고르는 칸과 이름표, 선택지, 메뉴, 표 제목은 키가 아니다
      if (
        wrapperOf(
          el,
          "nav,[role=navigation],label,th,option,[role=listbox],[role=option],[role=radio],[role=checkbox],[role=switch]",
        ) ||
        (dom.matches(el, "input,select,textarea,fieldset,legend") &&
          !dom.matches(el, keypadSelector))
      )
        continue;
      if (dom.matches(el, "area")) {
        pressed.push({ width: 0, height: 0 });
        continue;
      }
      if (!visible(el)) continue;
      const box = dom.box(el);
      if (dom.matches(el, marked)) {
        // 겹친 것은 맨 안쪽 하나만 센다
        if (!dom.one(el, marked)) pressed.push(box);
        continue;
      }
      // 누르는 표시를 스크립트로만 단 키는 글이나 그림만 든 맨 안쪽 요소다
      if (!innermost(el) || insideKey(el)) continue;
      const words = (dom.text(el) || "").trim();
      if (getComputedStyle(el).cursor === "pointer") {
        pressed.push(box);
        continue;
      }
      if (tableText(el)) continue;
      if (/^[0-9]$/.test(words)) digits.add(words);
      if (
        words.length <= 8 &&
        [box.width, box.height].every((side) => side >= 12 && side <= 120)
      )
        plain.push(box);
    }
    const near = (a, b) => Math.abs(a - b) <= Math.max(8, a / 4);
    const alike = (boxes, enough) => {
      const tried = new Set();
      return boxes.some((box) => {
        const size = `${Math.round(box.width)},${Math.round(box.height)}`;
        if (tried.has(size)) return false;
        tried.add(size);
        const group = boxes.filter(
          (each) =>
            near(box.width, each.width) && near(box.height, each.height),
        );
        return group.length >= MIN_KEYS && enough(group);
      });
    };
    return (
      alike(pressed, () => true) ||
      // 0 부터 9 까지 모두 따로 놓였으면 크기와 자리를 보지 않는다. 줄 번호에는 0 이 없다
      digits.size === 10 ||
      // 누르는 표시가 없으면 세로로 늘어놓은 항목 이름과 구분되게 세 칸 이상 나란히 놓였을 때만 키로 본다
      alike(
        plain,
        (group) =>
          new Set(group.map((box) => Math.round(box.left / 12))).size >= 3,
      )
    );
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
    if (!lockReasonOf(field, kind, labelOf(field, kind))) continue;
    const form = field.form || field.closest("[role=form],fieldset");
    protectedGroups.add(field);
    if (form) {
      protectedGroups.add(form);
      passwordOnly.set(
        form,
        passwordOnly.get(form) !== false &&
          plainPassword(field) &&
          !linkedKeypad(form) &&
          !crowded(form),
      );
      // 양식 안의 키패드는 양식의 단추를 열어도 따로 잠근다
      protectKeypad(form);
    }
    // 비밀 칸이나 양식 하나를 감싼 껍데기를 지나 이웃한 묶음까지만 본다.
    let anchor = form || field;
    for (
      let wrap = dom.parent(anchor);
      wrap &&
      dom.matches(wrap, "label,div,span,section") &&
      wrap.childElementCount === 1;
      wrap = dom.parent(wrap)
    )
      anchor = wrap;
    // form 없이 비밀 칸과 단추를 나란히 놓은 로그인 상자도 있다.
    const next = dom.next(anchor);
    if (!form && next && dom.matches(next, keypadSelector))
      protectedGroups.add(next);
    protectKeypad(dom.previous(anchor));
    protectKeypad(next);
  }
  // 양식에서 멀리 떨어진 본문 끝은 별도로 뜬 레이어만 본다. 게시판의 쪽 번호는 키패드가 아니다.
  const overlay = document.body?.lastElementChild;
  if (
    hasSecret &&
    overlay &&
    (dom.matches(overlay, "dialog,[role=dialog],[aria-modal=true],[popover]") ||
      getComputedStyle(overlay).position === "fixed") &&
    !dom.one(
      overlay,
      "main,article,form,input:not([type=button],[type=submit],[type=image],[type=reset]),textarea,select",
    )
  ) {
    protectKeypad(overlay);
  }
  // 스크립트로 처리하는 양식에는 웹 목적지가 없다. 실제로 이동할 때에는 서비스가 다시 검사한다.
  const protectedAction = (address) =>
    /^https?:/i.test(address) && !submittableAddress(address);
  const protectedTarget = (el, confirming = false) => {
    const form = dom.get(el, "form");
    if (
      form &&
      ((!confirming &&
        (protectedAction(formAction(form)) ||
          (dom.has(el, "formaction") && protectedAction(el.formAction)))) ||
        protectedGroups.has(form))
    )
      return true;
    for (
      let area = el;
      area && area !== document.body;
      area = dom.parent(area)
    ) {
      if (protectedGroups.has(area)) return true;
    }
    return false;
  };

  // 보낼 곳이 막힌 양식이나 키패드의 단추에 든 요소인가. role 로 만든 요소에는 form 이 없어 조상에서 찾는다
  const formOf = (el) => dom.get(el, "form") || dom.closest(el, "form");
  const submitterOf = (el) => {
    for (let area = el; area; area = dom.parent(area))
      if (submitsForm(area)) return area;
    return null;
  };
  const sealed = (el) => {
    const form = formOf(el);
    if (form && protectedAction(formAction(form))) return true;
    for (let area = el; area && area !== form; area = dom.parent(area))
      if (dom.matches(area, keypadSelector) && protectedGroups.has(area))
        return true;
    return protectedGroups.has(el);
  };
  // 비밀 칸과 한 양식이라는 까닭만으로 잠긴 라디오나 체크 칸인가. 비서가 고를 수 있다(사용자 결정 2026-12-26).
  // 비밀 칸, 키패드의 단추, 제출 단추와 그 안의 요소, 보낼 곳이 막힌 양식은 여기에 들지 않는다
  const choosable = (el) =>
    toggleOf(el, kindOf(el)) && !submitterOf(el) && !sealed(el);
  // 비밀번호 칸과 한 양식이라는 까닭만으로 잠긴 단추나 이름, 연락처 같은 칸인가. 비서가 칸을 채우고 제출 단추도 누를 수 있다(사용자 결정 2026-12-26).
  // 결제와 주문서, 인증 화면인지는 부르는 쪽(page-press.ts)이 본다
  const usable = (el) => {
    const kind = kindOf(el);
    const submitter = submitterOf(el);
    return (
      (kind === "button" ||
        (["input", "select", "textarea"].includes(kind) &&
          reasonOf(el, kind, labelOf(el, kind)) !== "secret" &&
          !parts.wasPassword(el))) &&
      // 켜고 끄는 칸처럼 꾸민 제출 단추는 고르려다 제출하게 되므로 열지 않는다
      !toggleOf(el, kind) &&
      passwordOnly.get(
        formOf(el) || dom.closest(el, "[role=form],fieldset"),
      ) === true &&
      !sealed(el) &&
      !(
        submitter &&
        dom.has(submitter, "formaction") &&
        protectedAction(submitter.formAction)
      )
    );
  };

  return { hasSecret, protectedTarget, choosable, usable };
};

export const pageAuthentication = ({ parts, traits }) => {
  const { dom, visible } = parts;
  const { kindOf, labelOf } = traits;

  const AUTHENTICATION =
    /결제\s*(비밀\s*번호|암호)|인증\s*(번호|코드)|일회용\s*비밀\s*번호|\bOTP\b|(?:앱|간편\s*인증).{0,16}승인|verification code/i;
  // 인증 화면으로 본 규칙의 이름이다. 막은 까닭을 알릴 때도 쓴다
  const authenticationRules = new Set();
  for (const element of document.querySelectorAll(
    "input,textarea,h1,h2,h3,legend,[role=heading],[role=dialog]",
  )) {
    if (!visible(element)) continue;
    if (element.autocomplete === "one-time-code") {
      authenticationRules.add("one_time_code");
      continue;
    }
    if (!AUTHENTICATION.test(labelOf(element, kindOf(element)))) continue;
    if (dom.matches(element, "input,textarea"))
      authenticationRules.add("field");
    else if (dom.matches(element, "[role=dialog]"))
      authenticationRules.add("dialog");
    else authenticationRules.add("heading");
  }
  const authenticationSignal = authenticationRules.size > 0;

  return { authenticationRules, authenticationSignal };
};
