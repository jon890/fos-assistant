// 결제와 이체를 확정하는 단추를 찾고 화면을 잠글지 정한다.
// 글자로 바뀌어 화면의 격리된 실행 공간에서 돈다. 바깥 모듈의 이름을 쓰지 않고 page-read.ts 가 넘긴 값만 쓴다.
export const pagePayment = ({
  purchaseAssigned,
  parts,
  traits,
  cover,
  keys,
  secret,
  authSignals,
  heading,
}) => {
  const { dom, visible, baseSelector, customControl } = parts;
  const {
    keySelector,
    submitSelector,
    actionCandidates,
    actionNames,
    kindOf,
    labelOf,
    searchInput,
    roleOf,
    withoutHash,
    submitsForm,
  } = traits;
  const { coverOf } = cover;
  const { keypad } = keys;
  const { hasSecret } = secret;
  const { authenticationSignal } = authSignals;
  const {
    headings,
    withoutAmount,
    confirmsTransfer,
    paymentMethod,
    transferArea,
    paymentArea,
  } = heading;

  // 단추나 링크가 아닌데 링크나 탭으로 꾸민 요소다. 탭 묶음 안의 탭은 화면 전환이라 onclick 이 있을 때만 보고, 다른 주소로 가는 링크
  // 안의 장식은 그 링크의 이동으로 본다
  const roleSelector = "[role=link],[role=tab]";
  const actsLikeButton = (el) => {
    if (!dom.matches(el, roleSelector) || dom.matches(el, submitSelector))
      return false;
    if (dom.has(el, "onclick")) return true;
    if (roleOf(el) === "tab" && dom.closest(el, "[role=tablist]")) return false;
    const parent = dom.parent(el);
    const outer = parent && dom.closest(parent, "a[href]");
    return !(
      outer &&
      !outer.hasAttribute("onclick") &&
      /^https?:$/.test(outer.protocol) &&
      withoutHash(outer.href) !== withoutHash(location.href)
    );
  };
  const names = (el) => actionNames(el).map((name) => name.replace(/\s/g, ""));
  const option = (el) => roleOf(el) === "option";
  const expands = (el, name) =>
    dom.has(el, "aria-expanded") && withoutAmount(name) === name;
  const transfer = (el, name) =>
    !(option(el) && paymentMethod(name)) &&
    confirmsTransfer(name, transferArea);
  // 결제나 이체 화면의 확정 단추다. 이름과 단추의 구조를 함께 본다
  const submitLike = (el) => {
    if (!visible(el)) return false;
    return names(el).some((name) => {
      const payment =
        !purchaseAssigned &&
        (!option(el) || withoutAmount(name) !== "결제") &&
        /^(?:[\d,.]+원)?(?:결제하기|결제확정|주문확정|주문제출|결제|paynow|placeorder|confirmpayment)$/i.test(
          name,
        );
      return (
        (transfer(el, name) || payment) &&
        (paymentArea ||
          transferArea ||
          (dom.get(el, "form") && dom.get(el, "type") === "submit") ||
          ((dom.matches(el, keySelector) || customControl(el) || option(el)) &&
            !expands(el, name)) ||
          actsLikeButton(el) ||
          (el.tagName === "A" &&
            (!el.hasAttribute("href") ||
              el.protocol === "javascript:" ||
              el.getAttribute("href")?.trim() === "#" ||
              el.hasAttribute("onclick"))))
      );
    });
  };
  // 이체 창 밖에서 금액이 없는 빠른 메뉴만 단추 하나로 보호한다.
  const transferMenu = (el) =>
    !transferArea &&
    names(el).some(
      (name) =>
        transfer(el, name) && /^(?:계좌)?(?:이체|송금)(?:하기)?$/.test(name),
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
  const choiceShown = paymentControls.some((el) => {
    if (dom.closest(el, "nav,[role=navigation],[role=search]")) return false;
    const parent = dom.parent(el);
    return (
      visible(el) ||
      (!!parent && dom.shown(parent, { visibilityProperty: true }))
    );
  });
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
      (el) => !dom.closest(el, "nav,[role=navigation],[role=search]"),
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
    !actionCandidates(baseSelector + ",[onclick],[tabindex]", el).length &&
    labelOf(el, kindOf(el)).replace(/\s/g, "") === "결제";
  const confirmTargets = new Set(
    actionCandidates(`${submitSelector},${roleSelector},[role=option]`).filter(
      (el) =>
        submitLike(el) ||
        (transferMenu(el) &&
          (dom.matches(el, submitSelector) ||
            actsLikeButton(el) ||
            customControl(el) ||
            option(el))),
    ),
  );
  const submits = Array.from(confirmTargets).filter(
    (el) => submitLike(el) && !transferMenu(el) && !paymentMenu(el),
  );
  const transferSubmit = submits.some((el) =>
    names(el).some((name) => transfer(el, name)),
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
    const beside = (node) => (node && dom.content(node)) ?? "";
    return [
      beside(el.previousSibling) + value,
      value + beside(el.nextSibling),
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
      else for (const child of root.children) texts.push(dom.text(child));
      for (const el of root.querySelectorAll("*")) {
        if (dom.shadow(el)) roots.push(dom.shadow(el));
        if (
          dom.matches(
            el,
            "textarea,input:not([type=hidden],[type=password],[type=checkbox],[type=radio],[type=range],[type=color],[type=file])",
          ) &&
          visible(el)
        )
          texts.push(...fieldTexts(el));
        if (!dom.matches(el, "iframe,frame") || !visible(el)) continue;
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
    let area = dom.parent(el);
    while (area && !amountsIn(dom.text(area)).length) area = dom.parent(area);
    return !area || area === document.body || dom.contains(area, document.body)
      ? null
      : area;
  };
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
              () =>
                submits.some((el) =>
                  names(el).some((name) => /[1-9]/.test(name)),
                ),
            ],
            [
              "form",
              () =>
                submits.some((el) => {
                  const form = dom.get(el, "form") || dom.closest(el, "form");
                  return (
                    !!form &&
                    [
                      ...dom.fields(form),
                      ...dom.all(form, "input[type=image]"),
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
    ...(dom.get(el, "labels") ?? []),
  ]);
  // 화면 위에 뜬 층이다. 확인 창에 역할을 적지 않는 사이트가 많아 자리로 본다. 결제 단추까지 담은 층은 화면 자체로 본다
  const layered = (el) => {
    for (let node = el; node && node !== document.body; node = dom.parent(node))
      if (
        getComputedStyle(node).position === "fixed" &&
        !submits.some((submit) => dom.contains(node, submit))
      )
        return true;
    return false;
  };
  // 안쪽 요소를 눌러도 바깥 확정 단추가 함께 눌린다. 보호한 요소 안의 요소도 사람 몫이다
  const confirms = (el) => {
    for (let node = el; node; node = dom.parent(node))
      if (confirmTargets.has(node)) return true;
    if (paymentScreen) return false;
    // 화면을 잠그지 않을 때는 결제 단추를 감싼 요소와 이름표도 막는다. 가운데를 누르면 안쪽 결제 단추가 눌린다
    if (
      guarded.some(
        (target) => dom.contains(el, target) || dom.contains(target, el),
      )
    )
      return true;
    return (
      previewed &&
      (totals.some((area) => dom.contains(area, el)) ||
        (submitsForm(el) && !searchInput(dom.get(el, "form"))) ||
        // 안을 볼 수 없는 요소는 무엇을 누르는지 알 수 없다
        [el, ...dom.all(el, "*")].some(
          (node) =>
            dom.shadow(node) || dom.matches(node, "iframe,frame,object,embed"),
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

  return { orderHeading, confirms, paymentRule, paymentScreen };
};
