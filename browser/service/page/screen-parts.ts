// 비서의 읽기(page-read.ts)와 로그인 요약(login-screen.ts)이 함께 쓰는 판정이다. 보이는지, 어떤 요소를 세는지, 이름의 재료, 지금 눌리는지를
// 한 곳에서 정해 같은 화면을 두 식이 다르게 읽지 않게 한다(docs/features/browser/assistant-login/design.md 의 "화면 읽기").
// 글자로 바뀌어 화면의 격리된 실행 공간에서 돈다. 바깥 모듈의 이름을 쓰지 않는다. 사이트 이름, 문구, 클래스 이름을 보지 않는다.
export const screenParts = () => {
  // 화면 안에서 자르거나 바꾼 글과 그 원문이다. 서비스가 넣은 값을 기억할 때만 모으고, 조각으로 남은 값을 가리는 데만 쓴다(filled-values.ts).
  const cuts = { tail: 0, found: new Map() };
  /** 글을 바꾸면 원문도 함께 알린다. 넣은 값의 일부만 바뀌면 나머지 글자가 남기 때문이다. */
  const altered = (real, given) => {
    if (cuts.tail && given && real !== given)
      cuts.found.set(JSON.stringify([real, given]), [real, given]);
    return given;
  };
  // 화면 안에서 답에 담을 글은 여기서 자른다. 이모지 같은 서로게이트 쌍이 상한에 걸리면 그 쌍 앞에서 자르고, 짝 없는
  // 서로게이트는 U+FFFD 로 바꾼다. 짝 없는 서로게이트가 도구 답 JSON 에 들어가면 Hermes 가 해석하지 못한다. 서버(PageReadScript.clip)도
  // 같은 규칙으로 자른다
  const LONE_SURROGATE =
    /[\uD800-\uDBFF](?![\uDC00-\uDFFF])|(?<![\uD800-\uDBFF])[\uDC00-\uDFFF]/g;
  const shorten = (value, max) => {
    const whole = String(value);
    // 상한 뒤는 버리므로 먼저 줄여 긴 본문 전체를 훑지 않는다. 그 자리에서 갈린 반쪽은 max 칸에 남아 함께 버려진다
    const text = whole.slice(0, max + 1).replace(LONE_SURROGATE, "\uFFFD");
    if (text.length <= max) return text;
    const code = text.charCodeAt(max - 1);
    const short = text.slice(
      0,
      code >= 0xd800 && code <= 0xdbff ? max - 1 : max,
    );
    return altered(whole.slice(0, short.length + cuts.tail), short);
  };
  // 양식(form)은 안에 든 칸의 name 과 id 를 자기 속성으로 내놓는다. 칸 이름이 parentElement 면 form.parentElement 가 부모 대신 그 칸이라
  // 부모를 따라 오르는 반복이 끝나지 않고, id 나 closest 면 글자나 함수가 아닌 칸이 나와 읽기가 오류로 끝난다. 양식일 수 있는 요소(조상, 이웃,
  // 문서의 모든 요소)는 속성을 바로 읽지 않고 이 함수로 읽는다. 원형의 접근자를 직접 불러 이름에 가려지지 않는다
  const own = (type, name) => {
    const { get, value } = Object.getOwnPropertyDescriptor(
      type.prototype,
      name,
    );
    return get
      ? (node) => get.call(node)
      : (node, argument) => value.call(node, argument);
  };
  const namespace = own(Element, "namespaceURI");
  const innerText = own(HTMLElement, "innerText");
  const dom = {
    // 양식일 수 있는 요소의 나머지 속성이다. 원형에서 읽어 이름이 value, type, form 인 칸에 가려지지 않는다. 양식에 없는 속성은 undefined 다
    get: (node, name) => Reflect.get(Object.getPrototypeOf(node), name, node),
    // 끼워진 화면에서 옮겨 온 요소는 instanceof Element 가 거짓일 수 있어 종류는 이것으로 본다
    type: own(Node, "nodeType"),
    parent: own(Node, "parentElement"),
    next: own(Element, "nextElementSibling"),
    previous: own(Element, "previousElementSibling"),
    contains: own(Node, "contains"),
    root: own(Node, "getRootNode"),
    content: own(Node, "textContent"),
    position: own(Node, "compareDocumentPosition"),
    slot: own(Element, "assignedSlot"),
    shadow: own(Element, "shadowRoot"),
    tag: own(Element, "tagName"),
    id: own(Element, "id"),
    attr: own(Element, "getAttribute"),
    attributeNames: own(Element, "getAttributeNames"),
    has: own(Element, "hasAttribute"),
    closest: own(Element, "closest"),
    matches: own(Element, "matches"),
    one: own(Element, "querySelector"),
    all: own(Element, "querySelectorAll"),
    box: own(Element, "getBoundingClientRect"),
    rects: own(Element, "getClientRects"),
    shown: own(Element, "checkVisibility"),
    scroll: own(Element, "scrollIntoView"),
    fields: own(HTMLFormElement, "elements"),
    // svg 요소에는 innerText 가 없다
    text: (el) =>
      namespace(el) === "http://www.w3.org/1999/xhtml"
        ? innerText(el)
        : undefined,
  };

  /** 주민등록번호 모양으로 붙여 쓴 열세 자리를 번호로 볼지 정한다. 글을 가리는 읽기와 사진 검사가 같은 답을 쓴다. */
  const residentDigits = (digits) => {
    const total = (weigh) =>
      Array.from(digits).reduce(
        (sum, digit, index) => sum + Number(digit) * weigh(index),
        0,
      );
    const sum = total(
      (index) => [2, 3, 4, 5, 6, 7, 8, 9, 2, 3, 4, 5, 0][index],
    );
    if ((11 - (sum % 11)) % 10 === Number(digits[12])) return true;
    // 2020년 10월부터 받은 번호는 검증 숫자가 맞지 않는다. 틀려도 번호로 보고, EAN-13 이 맞는 한국 상품 바코드만 뺀다
    const barcode = total((index) => (index % 2 ? 3 : 1)) % 10 === 0;
    return !(digits.startsWith("880") && barcode);
  };

  const visible = (el) => {
    // 닫힌 details 안의 요소도 Chromium 에서 크기가 남을 수 있다.
    const closed = dom.closest(el, "details:not([open])");
    if (
      closed &&
      closed.querySelector(":scope > summary")?.contains(el) !== true
    )
      return false;
    const box = dom.box(el);
    if (box.width <= 0 || box.height <= 0) return false;
    const style = getComputedStyle(el);
    return style.visibility !== "hidden" && style.display !== "none";
  };

  // 읽기가 번호(e<N>)를 매기는 요소다. 주소(href) 없이 스크립트로만 움직이는 <a> 도 사람은 누른다
  const selector =
    "a[href], a:not([href]), button, input:not([type=hidden]), select, textarea, summary, [role=button], [role=link], [role=checkbox], [role=radio], [role=switch], [role=tab], [role=option], [contenteditable]:not([contenteditable=false])";
  const popup =
    ':is([aria-haspopup="true" i], [aria-haspopup="menu" i], [aria-haspopup="listbox" i], [aria-haspopup="tree" i], [aria-haspopup="grid" i], [aria-haspopup="dialog" i]):is([aria-expanded="true" i], [aria-expanded="false" i])';
  const extra = `[role=combobox], [role=gridcell], ${popup}`;
  const action = `${selector}, ${extra}, [tabindex], [role=menuitem], [onclick], [onpointerdown], [onmousedown], [onkeydown]`;
  const associated = (el) =>
    (dom.attr(el, "aria-labelledby") || "")
      .split(/\s+/)
      .filter(Boolean)
      .map((id) => dom.root(el).getElementById?.(id))
      .map((label) => label && dom.content(label))
      .join(" ");
  const names = (el) => [
    dom.attr(el, "aria-label"),
    associated(el),
    dom.text(el),
    dom.attr(el, "title"),
  ];
  const customNames = (el) =>
    names(el)
      .map((name) => (name || "").trim())
      .filter(Boolean);
  const day = (el) =>
    Number(/^(\d{1,2})\s*일?$/.exec((dom.text(el) || "").trim())?.[1]);
  const calendars = new Map();
  const inCalendar = (el) => {
    const grid = dom.closest(el, "[role=grid]");
    if (!grid || !(day(el) >= 1 && day(el) <= 31)) return false;
    if (!calendars.has(grid)) {
      let last = 0;
      calendars.set(
        grid,
        Array.from(dom.all(grid, "[role=gridcell]")).some((cell) => {
          if (dom.closest(cell, "[role=grid]") !== grid || !visible(cell))
            return false;
          const next = day(cell);
          last = next === last + 1 ? next : next === 1 ? 1 : 0;
          return last >= 28;
        }),
      );
    }
    return calendars.get(grid);
  };
  const month = "(?:0?[1-9]|1[0-2])";
  const dayOfMonth = String.raw`(?:0?[1-9]|[12]\d|3[01])`;
  const yearMonth = String.raw`\d{4}(?:[./-]${month}(?:[./-]${dayOfMonth})?\.?|년\s*${month}월(?:\s*${dayOfMonth}일)?)`;
  const date = String.raw`(?:${yearMonth}|\d{4}년?|${month}월|\d{1,3}개월)`;
  const separator = String.raw`\s*[~～–—]\s*`;
  const period = new RegExp(
    String.raw`^(?:${date}(?:${separator}${date})?|${yearMonth}(?:\s+|${separator})현재)$`,
  );
  const periodName =
    /^(?=.*(?:날짜|연도|기간|년|월|일))(?:(?:시작|종료|조회|날짜|연도|기간|선택|년|월|일)\s*)+$/;
  const nearby =
    /결제|이체|송금|주문|인증|확정|삭제|해지|\b(?:payment|transfer|order|authentication|confirm|delete|unsubscribe)\b/i;
  const generated = (el, pseudo) =>
    !/^(?:normal|none|["']\s*["'])?$/.test(
      getComputedStyle(el, pseudo).content,
    );
  const opaque = (el) =>
    dom.shadow(el) || dom.has(el, "is") || dom.tag(el).includes("-");
  const decorativeSvg = (el) =>
    !dom.content(el).trim() &&
    [el, ...dom.all(el, "*")].every(
      (node) =>
        dom.matches(
          node,
          "svg,g,path,circle,rect,line,polyline,polygon,ellipse",
        ) &&
        !dom.matches(
          node,
          "[aria-label],[aria-labelledby],[aria-describedby],[title],[role],[tabindex],[focusable=true],[href],[xlink\\:href]",
        ) &&
        !dom.attributeNames(node).some((name) => /^on/i.test(name)),
    );
  const eligibleCustom = (el) => {
    const labels = customNames(el);
    if (
      !labels.length ||
      dom.closest(el, '[aria-hidden="true" i],[inert]') ||
      dom.root(el) !== document
    )
      return false;
    const isGridcell = dom.matches(el, "[role=gridcell]");
    const isPeriod = !isGridcell && !dom.matches(el, "[role=combobox]");
    if (isGridcell) {
      if (!inCalendar(el)) return false;
    } else if (isPeriod) {
      const visibleName = (dom.text(el) || "").trim();
      if (
        getComputedStyle(el).cursor !== "pointer" ||
        !period.test(visibleName) ||
        labels.some((name) => name !== visibleName && !periodName.test(name))
      )
        return false;
    }
    for (const node of [el, ...dom.all(el, "*")]) {
      if (
        opaque(node) ||
        dom.matches(node, "iframe,frame,object,embed") ||
        generated(node, "::before") ||
        generated(node, "::after")
      )
        return false;
      if (node !== el && dom.matches(node, action)) return false;
      if (isPeriod && dom.matches(node, 'svg[aria-hidden="true" i]')) {
        if (!decorativeSvg(node)) return false;
        continue;
      }
      if (
        dom.matches(node, "img,svg,[role=img]") &&
        !customNames(node).length &&
        !dom.attr(node, "alt")?.trim() &&
        !dom.one(node, "title")
      )
        return false;
    }
    for (
      let parent = dom.parent(el), depth = 0;
      parent;
      parent = dom.parent(parent), depth++
    ) {
      if (opaque(parent) || dom.matches(parent, selector)) return false;
      if (
        depth < 3 &&
        parent !== document.documentElement &&
        customNames(parent).some(
          (name) => name.length <= 80 && nearby.test(name),
        )
      )
        return false;
    }
    return true;
  };
  let custom;
  const customControls = () =>
    (custom ??= new Set(
      Array.from(document.querySelectorAll(extra)).filter(
        (el) => !dom.matches(el, selector) && visible(el) && eligibleCustom(el),
      ),
    ));
  const customControl = (el) => customControls().has(el);
  // 주소 없는 <a> 가운데 요소로 세지 않는 것이다. 글이 없거나, 다른 조작 요소를 감쌌거나, 이름표만 단 책갈피다.
  const deadAnchor = (el) => {
    if (!dom.matches(el, "a:not([href])") || el.hasAttribute("role"))
      return false;
    const name =
      el.getAttribute("aria-label") ||
      el.innerText ||
      el.getAttribute("title") ||
      el.getAttribute("alt") ||
      "";
    return (
      !name.trim() ||
      !!el.querySelector(selector) ||
      (!!el.name && getComputedStyle(el).cursor !== "pointer")
    );
  };
  /** 파일을 고르는 칸이면 그 칸, 그 칸을 여는 이름표(label)면 이어진 칸이다. */
  const fileField = (el) => {
    const field = dom.matches(el, "label") ? el.control : el;
    return field && dom.matches(field, "input[type=file i]") ? field : null;
  };
  // 파일 칸을 숨기고 이름표만 보이는 화면에서는 이름표를 눌러야 그 칸에 닿는다
  const fileLabel = (el) => {
    const field = fileField(el);
    return !!field && !visible(field);
  };
  // 번호를 매기는 차례의 요소다. N 번째가 e<N> 이다
  const listed = function* () {
    const added = customControls();
    for (const el of document.querySelectorAll(
      added.size ? `${selector}, label, ${extra}` : `${selector}, label`,
    )) {
      const base = dom.matches(el, selector);
      // 편집기 안의 편집 가능한 조각은 바깥 편집기 하나로 센다
      const parent = dom.parent(el);
      if (
        dom.get(el, "isContentEditable") &&
        parent &&
        dom.get(parent, "isContentEditable")
      )
        continue;
      if (
        added.has(el) ||
        ((base || fileLabel(el)) && visible(el) && !deadAnchor(el))
      )
        yield el;
    }
  };

  // 요소에 이어진 이름표(label)의 글이다. 끼워진 화면과 shadow DOM 의 칸은 그 문서 안에서 찾는다
  const labelText = (el) => {
    const root = dom.root(el);
    const scope = root?.querySelector ? root : document;
    const id = dom.id(el);
    const byId = id
      ? scope.querySelector(`label[for="${CSS.escape(id)}"]`)
      : null;
    return byId?.innerText || dom.closest(el, "label")?.innerText || "";
  };
  /**
   * 칸이나 끼운 화면 바로 앞의 글과 named 의 글이다. 보이는 짧은 글만 준다. 편집 칸은 사람이 넣은 값이나 처음 값이 글로 오고, 고르기 칸은
   * 선택지가 글로 와서 뺀다.
   */
  const nearTexts = (el, named = []) => {
    const editable =
      "textarea,select,[contenteditable]:not([contenteditable=false])";
    const before = dom.get(el, "previousSibling");
    const parent = dom.parent(el);
    const texts = [dom.previous(el), ...named]
      .filter(
        (each) =>
          each &&
          visible(each) &&
          !dom.get(each, "isContentEditable") &&
          !dom.matches(each, editable) &&
          !dom.one(each, editable),
      )
      .map(dom.text);
    if (
      before &&
      dom.type(before) === 3 &&
      parent &&
      visible(parent) &&
      !dom.get(parent, "isContentEditable")
    )
      texts.unshift(dom.content(before));
    return texts
      .map((each) => (each || "").trim())
      .filter((each) => each && each.length <= 80);
  };
  // 아이콘만 있는 단추나 링크와 이름 문단이 한 쌍일 때 그 문단의 글이다. 후보가 하나로 정해지지 않으면 비워 둔다
  const caption = (el) => {
    const parent = dom.parent(el);
    if (
      !parent ||
      !dom.matches(
        el,
        "button, a, [role=button], [role=radio], input[type=radio]",
      )
    )
      return "";
    const names = dom.all(parent, ":scope > p");
    return names.length === 1 &&
      visible(names[0]) &&
      dom.all(parent, selector).length === 1
      ? names[0].innerText
      : "";
  };

  // 비밀 칸을 가리는 이름과 자동 완성 값이다. type 이 text, tel 인 인증번호·카드 칸도 잡는다
  const SECRET_AUTOCOMPLETE =
    /current-password|new-password|one-time-code|cc-/i;
  const SECRET_LABEL =
    /비\s*밀\s*번\s*호|암호(?!화)|인증\s*번호|인증\s*코드|보안\s*코드|카드\s*번호|유효\s*기간|\bcvc\b|\bcvv\b|\botp\b|password|passcode|verification code/i;
  /** 이름이 비밀 칸의 이름인가. */
  const secretName = (name) => SECRET_LABEL.test(name);
  /** 비밀번호, 인증번호, 카드 칸인가. 값이 화면에 보이는지는 보지 않는다. */
  const secretField = (el, name) =>
    (el.getAttribute("type") || "").toLowerCase() === "password" ||
    SECRET_AUTOCOMPLETE.test(el.getAttribute("autocomplete") || "") ||
    secretName(name);
  /** 앱에 넣을 코드나 인증번호 칸의 이름인가. */
  const CODE_LABEL =
    /인증\s*번호|인증\s*코드|숫자\s*코드|\botp\b|verification code/i;
  const codeName = (name) => CODE_LABEL.test(name);
  // 코드가 아닌 값의 이름이다. "인증번호 받을 휴대폰" 처럼 받는 곳을 적은 이름과 보안문자의 답도 코드가 아니다
  const OTHER_LABEL =
    /비\s*밀\s*번\s*호|암호(?!화)|보안\s*(코드|문자)|자동\s*입력|카드\s*번호|유효\s*기간|주민|외국인|여권|면허|생년|생일|휴대|핸드폰|전화|연락처|아이디|이메일|계좌|(회원|고객|사업자|핀)\s*번호|받을|\b(cvc|cvv|id|pin|hp\d?|tel|birth|jumin|mobile|captcha)\b|password|passcode|card\s*number|account|resident|phone|e-?mail/i;
  /** 입력 칸의 이름이다. */
  const fieldName = (el) =>
    el.getAttribute("aria-label") ||
    labelText(el) ||
    el.getAttribute("placeholder") ||
    el.getAttribute("name") ||
    "";
  /** 서버가 저장한 본인 정보를 넣은 결제 창인가(login-screen.ts 의 markIdentity). 사이트가 칸을 바꾸거나 다시 그려도 같은 문서면 참이다. */
  const identityFilled = () =>
    document.documentElement.hasAttribute("data-fos-identity") ||
    performance.getEntriesByName("data-fos-identity").length > 0;

  // 선택을 표시하며 단추를 다시 그려도 같은 인증 문서에서 두 선택지의 원래 이름을 기억한다.
  const choiceMark = "data-fos-gender-choices";
  const validChoiceLabels = (labels) =>
    Array.isArray(labels) &&
    labels.length === 2 &&
    labels.every(
      (label) =>
        typeof label === "string" && label.length > 0 && label.length <= 80,
    );
  const choiceLabels = (() => {
    const recorded = performance.getEntriesByName(choiceMark).at(-1)?.detail;
    if (validChoiceLabels(recorded)) return recorded;
    try {
      const saved = document.documentElement.getAttribute(choiceMark);
      const labels = saved && saved.length <= 1000 ? JSON.parse(saved) : null;
      return validChoiceLabels(labels) ? labels : [];
    } catch {
      return [];
    }
  })();
  const markChoices = (labels) => {
    if (!validChoiceLabels(labels)) return;
    performance.mark(choiceMark, { detail: labels });
    document.documentElement.setAttribute(choiceMark, JSON.stringify(labels));
  };
  const choiceSelector =
    "button, input[type=button], input[type=radio], [role=button], [role=radio], [role=option], select";
  const choiceNames = (el) => {
    if (el instanceof HTMLSelectElement)
      return Array.from(el.options)
        .filter((option) => option.value !== "")
        .map((option) => option.text.trim());
    return [
      dom.text(el),
      dom.attr(el, "aria-label"),
      dom.attr(el, "title"),
      el instanceof HTMLInputElement && el.type === "button" ? el.value : "",
      ...Array.from(el.labels ?? [], (label) => dom.text(label)),
      // 아이콘만 있는 단추는 옆 문단이 이름이다
      dom.text(el)?.trim() ? "" : caption(el),
    ]
      .filter(Boolean)
      .map((name) => name.trim())
      .filter(Boolean);
  };
  const escaped = (value) =>
    Array.from(value, (char) =>
      "\\^$.*+?()[]{}|".includes(char) ? "\\" + char : char,
    ).join("");
  const choiceWord = (name) =>
    `(?<![\\p{L}\\p{N}])${escaped(name)}(?![\\p{L}\\p{N}])`;
  /**
   * 글이 두 선택지 가운데 하나인지 보는 기준을 함께 보이는 글(texts)로 정한다. 서버의 ChoiceNames 와 같게 둔다.
   *
   * 이름이 같거나 독립된 낱말로 든 글이 선택지다. "남구" 와 "여권 발급" 은 "남", "여" 가 아니다. 사이트가 선택 표시를 띄어쓰기 없이 붙이면 그
   * 이름만 찾지 못해 남은 한쪽만 달라 보인다. 그때는 찾지 못한 이름이 든 글도 선택지로 본다. 두 이름을 모두 찾지 못했을 때는 다른 낱말에 흔히
   * 드는 한 글자 이름을 넓게 찾지 않는다.
   */
  const choiceMatcher = (texts) => {
    const line = (text) => text.replace(/\s+/g, " ");
    const words = choiceLabels.map(
      (name) => new RegExp(choiceWord(name), "iu"),
    );
    const clear = words.map((word) =>
      texts.some((text) => word.test(line(text))),
    );
    const loose = choiceLabels.map((name, index) =>
      !clear[index] && (clear.includes(true) || Array.from(name).length > 1)
        ? new RegExp(escaped(name), "iu")
        : null,
    );
    return (text, index) =>
      words[index].test(line(text)) ||
      (loose[index]?.test(line(text)) === true &&
        !words.some((word) => word.test(line(text))));
  };
  let shownControls;
  // 단추와 라디오는 화면에 보이는 것끼리, 고르기 칸은 그 칸의 선택지끼리 기준을 정한다
  const matcherOf = (el) =>
    el instanceof HTMLSelectElement
      ? choiceMatcher(choiceNames(el))
      : (shownControls ??= choiceMatcher(
          Array.from(document.querySelectorAll(choiceSelector))
            .filter(
              (each) => !(each instanceof HTMLSelectElement) && visible(each),
            )
            .flatMap(choiceNames),
        ));
  const privateChoice = (el, label = "") => {
    if (!choiceLabels.length || !dom.matches(el, choiceSelector)) return false;
    const names = choiceNames(el);
    const is = matcherOf(el);
    // 고르기 칸은 두 이름이 모두 있을 때만 가린다. 지역 목록에 "남구" 나 "남" 만 있으면 그대로 준다
    return el instanceof HTMLSelectElement
      ? choiceLabels.every((_, index) => names.some((text) => is(text, index)))
      : [...names, label].some((text) =>
          choiceLabels.some((_, index) => is(text, index)),
        );
  };
  // 이름이 그대로인 두 선택지의 이름만 읽을 수 있다. 켜짐과 누를 수 있는지는 따로 가린다.
  const shownChoiceNames = (el, label) => {
    if (!privateChoice(el, label)) return [];
    if (el instanceof HTMLSelectElement) {
      const options = choiceNames(el).filter(Boolean);
      return options.length === 2 &&
        choiceLabels.every((name) => options.includes(name))
        ? options
        : [];
    }
    if (!choiceLabels.includes(label)) return [];
    const peers = Array.from(document.querySelectorAll(choiceSelector)).filter(
      (each) => !(each instanceof HTMLSelectElement) && visible(each),
    );
    // 두 선택지에서 제 이름을 뺀 나머지다. 한쪽에만 선택 표시가 붙었으면 다르고, 그때 이름을 주면 남은 쪽으로 고른 쪽을 안다
    const rests = choiceLabels.map((name) => {
      const found = peers.filter((each) => choiceNames(each)[0] === name);
      return found.length === 1
        ? JSON.stringify(
            choiceNames(found[0]).map((text) => text.split(name).join("")),
          )
        : null;
    });
    return rests[0] !== null && rests[0] === rests[1] ? [label] : [];
  };
  const choicePattern = () => {
    const names = new Set(choiceLabels);
    for (const el of document.querySelectorAll(choiceSelector)) {
      if (!privateChoice(el)) continue;
      const is = matcherOf(el);
      for (const name of choiceNames(el)) {
        if (choiceLabels.some((_, index) => is(name, index))) names.add(name);
      }
    }
    const sorted = [...names].sort((a, b) => b.length - a.length);
    const any = (list) =>
      `(?:(?:${list.map((name) => escaped(name).replace(/\s+/g, "\\s+")).join("|")})\\s*)+`;
    const long = sorted.filter((name) => Array.from(name).length > 1);
    // 선택 표시는 이름 앞뒤의 줄바꿈도 바꾼다. 이어진 이름과 그 사이의 공백을 한 덩어리로 가려야 어느 쪽에 붙었는지 남지 않는다
    const patterns = [
      `(?<![\\p{L}\\p{N}])${any(sorted)}(?![\\p{L}\\p{N}])`,
      ...(long.length ? [any(long)] : []),
    ];
    return new RegExp(`\\s*(?:${patterns.join("|")})`, "giu");
  };
  let privateText;
  const maskedChoices = (text) =>
    !choiceLabels.length
      ? text
      : text
          .replace((privateText ??= choicePattern()), " [가린 선택지] ")
          .trim();
  const insidePrivateChoice = (el) => {
    const control = dom.closest(el, choiceSelector);
    return control && privateChoice(control);
  };

  // 비밀번호 칸이던 칸을 이 문서가 열려 있는 동안 기억한다. "비밀번호 보기" 를 켜면 종류가 text 로 바뀌어 이름만으로는 모를 수 있다.
  // 실행 공간마다 따로 남고 페이지 스크립트는 보지 못한다
  const passwords = () =>
    (globalThis.__fosPasswords ||= {
      fields: new WeakSet(),
      roots: new WeakSet(),
    });
  /** 지금 있는 비밀번호 칸을 기억하고, 뒤에 생기거나 종류가 바뀌는 칸도 지켜본다. */
  const watchPasswords = () => {
    const { fields, roots } = passwords();
    const note = (root) => {
      // 문서와 shadow root 는 요소가 아니라 원형이 다르다
      for (const el of dom.type(root) === Node.ELEMENT_NODE
        ? dom.all(root, "*")
        : root.querySelectorAll("*")) {
        if (dom.shadow(el)) watch(dom.shadow(el));
        if (el.localName === "input" && el.type === "password") fields.add(el);
      }
    };
    const watch = (root) => {
      note(root);
      if (roots.has(root)) return;
      roots.add(root);
      new MutationObserver((records) => {
        for (const { type, target, oldValue, addedNodes } of records) {
          if (type === "attributes") {
            if (
              target.localName === "input" &&
              (oldValue?.toLowerCase() === "password" ||
                target.type === "password")
            )
              fields.add(target);
            continue;
          }
          for (const node of addedNodes) {
            if (dom.type(node) !== Node.ELEMENT_NODE) continue;
            if (node.localName === "input" && node.type === "password")
              fields.add(node);
            note(node);
            if (dom.shadow(node)) watch(dom.shadow(node));
          }
        }
      }).observe(root, {
        subtree: true,
        childList: true,
        attributes: true,
        attributeFilter: ["type"],
        attributeOldValue: true,
      });
    };
    watch(document);
  };
  /** 지켜보는 동안 비밀번호 칸이었던 적이 있는가. */
  const wasPassword = (el) => passwords().fields.has(el);
  /** 칸을 품은 표의 행 제목, 목록 제목, 묶음 제목이다. 칸에 이름표가 없어도 무엇을 넣는 칸인지 말한다. */
  const headings = (el) => {
    const found = [];
    for (let box = dom.parent(el); box; box = dom.parent(box)) {
      if (dom.matches(box, "tr")) found.push(...dom.all(box, ":scope > th"));
      if (dom.matches(box, "fieldset"))
        found.push(...dom.all(box, ":scope > legend"));
      if (dom.matches(box, "dd")) {
        let title = dom.previous(box);
        while (title && dom.matches(title, "dd")) title = dom.previous(title);
        if (title) found.push(title);
      }
    }
    return found.map((each) => dom.text(each) || "");
  };
  /** 단추와 링크의 글을 뺀 글이다. "인증번호 받기" 단추는 옆 칸의 이름이 아니다. */
  const plainText = (box) =>
    Array.from(dom.all(box, "button, a, [role=button]")).reduce(
      (text, each) => text.replace(dom.text(each) || "", " "),
      dom.text(box) || "",
    );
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
  /** 값이 글자로 보이는 칸인가. */
  const typed = (el) => !UNSEEN.includes(el.type) && visible(el);
  // 나눠 넣는 번호의 이름이다. 둘째 칸부터는 칸에 이름표가 없는 때가 많아 가까운 글을 본다
  const SPLIT =
    /(?:주민|외국인)\s*(?:등록)?\s*번호|카드\s*번호|card\s*number|resident/i;
  /**
   * 칸 가까이의 글이 비밀 칸이라고 말하는가. 화면 사진(photo-check.ts)과 칸의 값 읽기, 비서의 글자 넣기가 함께 쓴다.
   *
   * @param split 나눠 넣는 번호의 이름. 칸이 여럿이어도 본다
   * @param stop 이 상자부터는 보지 않는다
   * @param textOf 상자의 글을 읽는 방법
   */
  const secretNear = (
    el,
    { split = SPLIT, stop = "body, form, main", textOf = dom.text } = {},
  ) => {
    for (
      let box = dom.parent(el), depth = 0;
      box && depth < 5 && !dom.matches(box, stop);
      box = dom.parent(box), depth++
    ) {
      const inputs = Array.from(dom.all(box, "input"));
      const fields = inputs.filter(typed);
      const text = textOf(box) || "";
      // 인증번호와 주민등록번호는 한 글자씩 나눈 칸이 여럿이기도 하다
      const digits = fields.every((field) => field.maxLength === 1);
      if (fields.length > (digits ? 8 : 4) || text.length > 200) return false;
      if (split.test(text)) return true;
      if (!digits && fields.length !== 1) continue;
      // 비밀번호 칸이 따로 있으면 비밀번호라는 말은 그 칸의 이름이다
      const other = inputs.some(
        (field) => field !== el && field.type === "password" && visible(field),
      );
      if (
        /인증\s*번호|인증\s*코드|verification\s*code/i.test(text) ||
        (!other && secretName(text))
      )
        return true;
    }
    return false;
  };
  // 문서에는 host 가 없지만, 화면에 이름이 host 인 양식이나 그림이 있으면 document.host 로 그 요소가 나온다. shadow root 일 때만 읽는다
  const hostOf = (root) => (root instanceof ShadowRoot ? root.host : null);
  // 칸 바로 앞의 제목이다. 웹 컴포넌트 안에 제목이 없으면 그것을 품은 문서에서 찾는다
  const titleBefore = (el) => {
    for (let at = el; at; at = hostOf(dom.root(at))) {
      const titles = Array.from(
        dom
          .root(at)
          .querySelectorAll("h1,h2,h3,h4,h5,h6,legend,[role=heading]"),
      ).filter(
        (title) =>
          visible(title) &&
          dom.position(at, title) & Node.DOCUMENT_POSITION_PRECEDING,
      );
      if (titles.length) return dom.text(titles.at(-1)) || "";
    }
    return "";
  };
  /** 칸 바로 앞의 제목이 비밀 칸의 이름인가. */
  const secretTitled = (el) => secretName(titleBefore(el));
  /** 짧은 번호가 든 비밀 칸인가. 칸의 이름표와 상관없이 바로 앞 제목과 둘레 글을 본다. 화면 사진과 칸의 값 읽기가 함께 쓴다. */
  const secretDigits = (el) =>
    /^\d{1,8}$/.test(el.value) && (secretTitled(el) || secretNear(el));
  // "숫자 6자리" 처럼 넣는 모양만 말하고 무엇인지는 말하지 않는 이름이다. 다른 낱말이 하나라도 있으면 무엇인지 말하는 이름이다
  const SHAPE_ONLY =
    /^(?:숫자|번호|코드|글자|자리|번째|번|칸|한|두|세|네|다섯|여섯|일곱|여덟|를|을|로|만|의|입력|넣어|해|하세요|하십시오|주세요|digits?|numbers?|code|only|enter|input|please|the|[^\p{L}])+$/iu;
  /** 이름이 무엇을 넣는 칸인지 말하는가. */
  const telling = (name) => !!name?.trim() && !SHAPE_ONLY.test(name);
  /**
   * 칸에 이름표가 없어도 제목이나 둘레 글로 보아 비밀 칸인가. 비서가 글자를 넣지 못하고 값도 주지 않는다. 무엇인지 말하는 이름표가 있는 칸은 그
   * 이름을 믿고, 무엇인지 말하지 않는 이름표는 없는 것과 같게 본다.
   * 한 글자씩 나눈 칸과, 안내 글(placeholder)만 있고 여덟 글자 안으로 넣는 칸은 이름이 비밀 칸을 말하지 않을 때가 많아 함께 본다.
   * 이 판정으로 양식이나 화면을 잠그지 않는다.
   */
  const secretUnnamed = (el) => {
    if (dom.tag(el) !== "INPUT" || !typed(el)) return false;
    const label = [
      labelText(el),
      el.getAttribute("aria-label"),
      associated(el),
    ];
    const hint = [el.getAttribute("placeholder"), el.getAttribute("title")];
    const short = el.maxLength > 0 && el.maxLength <= 8;
    if (
      el.maxLength !== 1 &&
      (label.some(telling) || (hint.some(telling) && !short))
    )
      return false;
    return (
      [...headings(el), ...nearTexts(el)].some(secretName) ||
      secretTitled(el) ||
      secretNear(el, {
        split: /카드\s*번호|card\s*number/i,
        stop: "body, main",
        textOf: plainText,
      })
    );
  };
  /**
   * 사이트가 고칠 수 없는 칸에 띄운 코드나 인증번호다. 앱에 옮겨 적을 값이라 사용자에게 알려 주려고 읽는다(사용자 결정 2026-12-26).
   * 비밀번호와 카드 번호, 본인 정보 칸은 빈 글자를 준다. 칸에 이름이 없으면 가까운 글을 본다. 사용자가 넣은 값인지는 서비스가 견준다(typed-codes.ts).
   */
  const shownCode = (el) => {
    if (
      dom.tag(el) !== "INPUT" ||
      !["text", "tel", "number"].includes(el.type) ||
      !(el.readOnly || el.disabled) ||
      identityFilled() ||
      !visible(el) ||
      wasPassword(el) ||
      ["disc", "circle", "square"].includes(
        getComputedStyle(el).webkitTextSecurity,
      )
    )
      return "";
    const value = el.value.trim();
    const hint = el.getAttribute("autocomplete") || "";
    const names = [
      el.getAttribute("aria-label"),
      ...(el.getAttribute("aria-labelledby") || "")
        .split(/\s+/)
        .map((id) => id && document.getElementById(id)?.textContent),
      labelText(el),
      el.getAttribute("placeholder"),
      el.getAttribute("title"),
    ].filter((name) => name?.trim());
    if (
      /password|username|email|tel|bday|cc-/i.test(hint) ||
      [...names, ...headings(el), el.getAttribute("name") || ""].some((name) =>
        OTHER_LABEL.test(name),
      )
    )
      return "";
    if (/one-time-code/i.test(hint) || names.some(codeName))
      return /^(?=.*\d)[0-9A-Za-z]{4,10}$/.test(value.replace(/[\s-]/g, ""))
        ? value
        : "";
    if (names.length) return "";
    if (!/^\d{4,8}$/.test(value)) return "";
    // 가장 가까운 글만 이름으로 본다. 칸이 여럿이거나 안내 문장이면 어느 칸의 이름인지 알 수 없다
    for (
      let box = dom.parent(el), depth = 0;
      box && depth < 5 && !dom.matches(box, "body, form, main");
      box = dom.parent(box), depth++
    ) {
      const fields = Array.from(dom.all(box, "input")).filter(
        (field) => field.type !== "hidden" && visible(field),
      );
      if (fields.length > 1) return "";
      const text = plainText(box).trim();
      if (!text) continue;
      return text.length <= 60 &&
        codeName(text) &&
        !OTHER_LABEL.test(text) &&
        !/보내|보냈|발송|전송|받/.test(text)
        ? value
        : "";
    }
    return "";
  };

  // 누를 자리다. 여러 줄로 감긴 글은 전체 상자의 가운데가 글 밖일 수 있어 첫 줄의 가운데를 본다
  const pointOf = (el) => {
    const lines = Array.from(dom.rects(el)).filter(
      (each) => each.width > 0 && each.height > 0,
    );
    const box = lines.length > 1 ? lines[0] : dom.box(el);
    return { x: box.left + box.width / 2, y: box.top + box.height / 2 };
  };
  /** 요소를 누를 자리다. 지금 보이는 영역 밖이면 null 이다. */
  const shownPoint = (el) => {
    const point = pointOf(el);
    const inside =
      point.x >= 0 &&
      point.y >= 0 &&
      point.x < innerWidth &&
      point.y < innerHeight;
    return inside ? point : null;
  };

  // 화면에 그려지는 차례의 부모다. 웹 컴포넌트(shadow root) 안에서는 그것을 품은 요소로 올라간다
  const above = (node) =>
    dom.slot(node) || dom.parent(node) || hostOf(dom.root(node));
  /** outer 가 node 이거나 node 를 품는가. contains 와 달리 웹 컴포넌트의 경계를 넘어 본다. */
  const holds = (outer, node) => {
    for (let each = node; each; each = above(each))
      if (each === outer) return true;
    return false;
  };

  /** node 부터 바깥으로 올라가며 맞는 요소를 찾는다. closest 와 달리 웹 컴포넌트의 경계를 넘어 본다. */
  const near = (node, query) => {
    for (let each = node; each; each = above(each))
      if (dom.matches(each, query)) return each;
    return null;
  };

  /**
   * 그 자리에 겹쳐 그려진 요소를 위에서부터 모은다. el 과 다른 트리의 요소는 그것을 품은 웹 컴포넌트로 바뀌어 나오므로, 그 안에서 같은 자리를
   * 다시 물어 실제 요소로 푼다. 웹 컴포넌트가 slot 으로 받은 요소의 위아래에 자기 요소를 그리면 여러 번 나온다. 나온 차례마다 그 자리의 묶음을 쓴다.
   */
  const layersAt = (el, x, y) => {
    const around = new Set();
    for (let host = hostOf(dom.root(el)); host; host = hostOf(dom.root(host)))
      around.add(host);
    const groups = new Map();
    const open = (layer) => {
      const root = dom.shadow(layer);
      if (!root || around.has(layer)) return [layer];
      if (!groups.has(layer)) {
        const found = [];
        let group = null;
        for (const node of root.elementsFromPoint(x, y)) {
          if (node !== layer && dom.root(node) !== root) group = null;
          else if (group) group.push(node);
          else found.push((group = [node]));
        }
        groups.set(layer, found);
      }
      const group = groups.get(layer).shift() || [layer];
      return group.flatMap((node) => (node === layer ? [node] : open(node)));
    };
    return dom.root(el).elementsFromPoint(x, y).flatMap(open);
  };
  /**
   * 그 자리를 누르면 실제로 눌리는 가장 안쪽 요소다. 보이는 영역 밖이면 null 이다. 덮였는지와 무엇이 덮었는지를 보는 곳은 모두 이것으로 맨 위
   * 요소를 찾고 holds 로 품는지 본다. 한쪽만 document.elementFromPoint 나 contains 를 쓰면 서로 다른 요소를 덮개로 본다.
   */
  const topAt = (el, { x, y } = pointOf(el)) => {
    if (x < 0 || y < 0 || x >= innerWidth || y >= innerHeight) return null;
    const top = dom.root(el).elementFromPoint(x, y);
    return top && dom.shadow(top) ? layersAt(el, x, y)[0] : top;
  };

  const wide = (layer) => {
    const box = dom.box(layer);
    return (
      (Math.min(box.right, innerWidth) - Math.max(box.left, 0)) * 2 >
        innerWidth &&
      (Math.min(box.bottom, innerHeight) - Math.max(box.top, 0)) * 2 >
        innerHeight
    );
  };

  /**
   * 지금 눌리지 않는 까닭이다. 눌리면 빈 글이다. 화면을 실제로 굴리지 않는다.
   * disabled 는 꺼진 것, folded 는 접힌 상자 안이나 화면 밖이라 굴려도 보이지 않는 것, covered 는 다른 요소가 덮은 것이다.
   * 굴리면 보이는 요소는 누르기가 굴려서 누르므로 눌리는 것으로 본다.
   *
   * @param point 요소의 가운데 대신 볼 자리. 끼워진 화면 안의 요소를 바깥 문서에서 볼 때 쓴다
   * @param still 참이면 덮였는지만 본다. 꺼진 요소도 보고, 굴려서 피할 수 있는 덮개도 덮은 것으로 본다. 누르기가 실패한 뒤에 쓴다
   */
  const blockOf = (el, { point = pointOf(el), still = false } = {}) => {
    if (
      !still &&
      (dom.matches(el, ":disabled") ||
        dom.attr(el, "aria-disabled") === "true" ||
        near(el, "[inert]"))
    )
      return "disabled";
    let { x, y } = point;
    let moved = false;
    // 요소가 보일 수 있는 세로 범위와, 굴려서 위아래로 옮길 수 있는 거리다
    let [top, bottom, up, down] = [0, innerHeight, 0, 0];
    // 자리를 보이는 범위 [low, high] 로 옮길 때 굴릴 거리다. 굴릴 수 있는 범위를 넘으면 null 이다
    const shift = (at, low, high, now, [least, most]) => {
      const by = at < low ? at - low : at > high ? at - high : 0;
      return by && (now + by < least - 1 || now + by > most + 1) ? null : by;
    };
    const rangeOf = (box, style, axis) => {
      const across = axis === "x";
      if ((across ? style.overflowX : style.overflowY) === "clip")
        return [0, 0];
      const room = Math.max(
        0,
        across
          ? dom.get(box, "scrollWidth") - dom.get(box, "clientWidth")
          : dom.get(box, "scrollHeight") - dom.get(box, "clientHeight"),
      );
      const back = across
        ? style.direction === "rtl"
        : style.flexDirection === "column-reverse";
      return back ? [-room, 0] : [0, room];
    };
    let position = getComputedStyle(el).position;
    // html 의 overflow 가 visible 이면 body 의 값은 화면 전체에 쓰인다. 아니면 body 도 스스로 스크롤하는 상자다
    const root = getComputedStyle(document.documentElement);
    const last =
      root.overflowX === "visible" && root.overflowY === "visible"
        ? document.body
        : document.documentElement;
    for (
      let outer = above(el);
      outer && outer !== last && outer !== document.documentElement;
      outer = above(outer)
    ) {
      const style = getComputedStyle(outer);
      if (style.display === "contents") continue;
      const inline = style.display === "inline";
      const anchors =
        !inline &&
        [style.transform, style.perspective, style.filter].some(
          (value) => value !== "none",
        );
      // 띄운 요소는 자리의 기준이 아닌 상자에 잘리지 않는다. 변형한 상자는 고정한 요소에도 자리의 기준이다
      if (
        !anchors &&
        (position === "fixed" ||
          (position === "absolute" && style.position === "static"))
      )
        continue;
      position = style.position;
      if (inline) continue;
      const box = dom.box(outer);
      if (style.overflowX !== "visible") {
        const low = box.left + dom.get(outer, "clientLeft");
        const width = dom.get(outer, "clientWidth");
        const by = shift(
          x,
          low,
          low + width,
          dom.get(outer, "scrollLeft"),
          rangeOf(outer, style, "x"),
        );
        if (by === null || width < 2) return "folded";
        x -= by;
        moved ||= by !== 0;
      }
      if (style.overflowY !== "visible") {
        const low = box.top + dom.get(outer, "clientTop");
        const height = dom.get(outer, "clientHeight");
        const scrolled = dom.get(outer, "scrollTop");
        const range = rangeOf(outer, style, "y");
        const by = shift(y, low, low + height, scrolled, range);
        if (by === null || height < 2) return "folded";
        y -= by;
        moved ||= by !== 0;
        top = Math.max(top, low);
        bottom = Math.min(bottom, low + height);
        up += Math.max(0, range[1] - scrolled);
        down += Math.max(0, scrolled - range[0]);
      }
    }
    const page = document.scrollingElement || document.documentElement;
    const fixed = position === "fixed";
    const roomX = fixed ? 0 : Math.max(0, page.scrollWidth - innerWidth);
    const roomY = fixed ? 0 : Math.max(0, page.scrollHeight - innerHeight);
    const rtl = getComputedStyle(page).direction === "rtl";
    const byX = shift(
      x,
      0,
      innerWidth - 1,
      fixed ? 0 : page.scrollLeft,
      rtl ? [-roomX, 0] : [0, roomX],
    );
    const byY = shift(y, 0, innerHeight - 1, fixed ? 0 : page.scrollTop, [
      0,
      roomY,
    ]);
    if (byX === null || byY === null) return "folded";
    // 굴려야 보이는 요소가 그때 덮여 있을지는 굴려 보기 전에는 알 수 없다
    if (moved || byX || byY) return "";
    if (!fixed) {
      up += Math.max(0, roomY - page.scrollTop);
      down += page.scrollTop;
    }
    const hit = topAt(el, { x, y });
    if (!hit || holds(el, hit) || near(hit, "label")?.control === el) return "";
    // 눌린 요소가 대상을 품은 조상이면 덮은 것이 아니다. 대상이 누르기를 받지 않거나 조상의 꾸밈이 덮은 것이다
    const passive = getComputedStyle(el).pointerEvents === "none";
    if (holds(hit, el)) return passive ? "disabled" : "";
    // 대상까지 품은 모달은 덮개가 아니다. 그 안의 고정 머리글은 굴려서 피한다
    const modal = near(hit, "dialog:modal");
    if (still || wide(hit) || (modal && !holds(modal, el))) return "covered";
    // 누르기를 받지 않는 요소의 자리에는 그 아래 요소가 잡힐 뿐이다
    if (passive) return "disabled";
    const typed =
      dom.matches(el, "select, textarea, input") &&
      !["button", "submit", "reset", "image"].includes(el.type);
    // 전체 배경과 작은 상자가 나뉜 팝업은 맨 위의 상자만 보면 좁다. 대상에 이르기까지 그 위에 쌓인 층을 모두 본다
    for (const layer of layersAt(el, x, y)) {
      if (holds(layer, el) || holds(el, layer)) break;
      if (wide(layer)) return "covered";
      let float = null;
      for (
        let node = layer;
        node && !holds(node, el) && !float;
        node = above(node)
      )
        if (["fixed", "sticky"].includes(getComputedStyle(node).position))
          float = node;
      if (!float) {
        // 입력 칸 위에 겹친 안내 글처럼 좁은 것은 글자를 넣는 데 걸리지 않는다
        if (typed) continue;
        return "covered";
      }
      // 고정 머리글처럼 떠 있는 좁은 것은 누르기가 화면을 굴려 피한다. 굴려도 그 밖으로 나오지 못하면 덮인 것이다
      const box = dom.box(float);
      if (
        Math.max(top, y - up) >= box.top &&
        Math.min(bottom, y + down) <= box.bottom
      )
        return "covered";
    }
    return "";
  };

  // 이름표를 누르는 동안 링크나 다른 조작 요소가 대신 눌리면 안 된다.
  const safeToggleLabel = (el, label) =>
    label.control === el &&
    (() => {
      const wrapper = near(label, "a,button");
      return !wrapper || holds(wrapper, el);
    })() &&
    !dom.matches(el, ":disabled") &&
    dom.attr(el, "aria-disabled") !== "true" &&
    !near(el, "[inert]") &&
    !near(label, "[inert]") &&
    visible(label) &&
    dom.shown(label, { opacityProperty: true, visibilityProperty: true }) &&
    Array.from(dom.all(label, action)).every((inner) => inner === el);
  const checkbox = "input[type=checkbox i]";
  const tinyCheckbox = (el) => {
    if (!dom.matches(el, checkbox)) return false;
    const box = dom.box(el);
    return box.width <= 1 || box.height <= 1;
  };
  const checkboxLabel = (el) =>
    dom.matches(el, checkbox)
      ? Array.from(el.labels).find(
          (label) => safeToggleLabel(el, label) && !blockOf(label),
        )
      : undefined;

  return {
    cuts,
    altered,
    shorten,
    dom,
    residentDigits,
    visible,
    selector,
    hasCustomControls: () => customControls().size > 0,
    customControl,
    customNames,
    listed,
    fileField,
    labelText,
    nearTexts,
    caption,
    secretName,
    secretField,
    typed,
    secretNear,
    secretTitled,
    secretDigits,
    secretUnnamed,
    fieldName,
    identityFilled,
    markChoices,
    privateChoice,
    shownChoiceNames,
    insidePrivateChoice,
    maskedChoices,
    watchPasswords,
    wasPassword,
    codeName,
    headings,
    shownCode,
    above,
    holds,
    near,
    topAt,
    shownPoint,
    blockOf,
    safeToggleLabel,
    tinyCheckbox,
    checkboxLabel,
  };
};
