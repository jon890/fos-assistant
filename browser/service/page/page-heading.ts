// 화면의 제목으로 이체 화면과 주문서를 알아본다.
// 여기의 headings 는 이 화면의 제목 목록이다. 칸 하나의 제목을 찾는 screen-parts.ts 의 parts.headings 와 다르다.
// 글자로 바뀌어 화면의 격리된 실행 공간에서 돈다. 바깥 모듈의 이름을 쓰지 않고 page-read.ts 가 넘긴 값만 쓴다.
export const pageHeading = ({ parts, text, traits }) => {
  const { dom, visible, baseSelector } = parts;
  const { clip } = text;
  const { keySelector, actionCandidates, actionNames, withoutHash } = traits;

  // 주소가 바뀌지 않는 주문서와 이체 확인 창도 매 조작 직전에 다시 본다.
  const HEADING =
    "h1,h2,h3,legend,[role=heading],[role=group][aria-label],fieldset[aria-label],[role=dialog][aria-label],[role=alertdialog][aria-label],dialog[aria-label]";
  const headingsOf = (selectors) =>
    Array.from(document.querySelectorAll(selectors))
      .filter(visible)
      .map((el) => ({
        name: clip(dom.attr(el, "aria-label") || dom.text(el)),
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
  // 주문서의 결제 수단이다. 돈을 바로 보내는 "즉시이체" 는 여기에 들지 않는다.
  const paymentMethod = (name) =>
    /^(?:(?:실시간)?계좌이체(?:\(.*\))?|무통장입금.*)$/.test(name);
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
    const CHOICE =
      "input[type=radio],input[type=checkbox],[role=radio],[role=checkbox],[role=option]";
    // 이체 화면이라면 확정으로 볼 요소와, 이름에 이체 낱말이 든 단추나 칸이다. 다른 화면으로 가는 링크는 이름이 메뉴 항목이면 둔다.
    // 지금 보는 화면을 가리키는 링크는 단추처럼 본다
    const confirming = actionCandidates(baseSelector + ",[onclick]").some(
      (el) => {
        if (dom.contains(el, area) || !visible(el)) return false;
        // 그림으로만 이름을 단 단추도 있어 안쪽 그림의 이름을 함께 본다
        const labels = [
          ...actionNames(el),
          ...Array.from(dom.all(el, "img[alt]"), (image) => image.alt),
        ];
        const leaves =
          /^https?:$/.test(el.protocol) &&
          withoutHash(el.href) !== withoutHash(location.href) &&
          !dom.matches(el, "[onclick],[role=button],[role=tab]");
        const item = area.contains(el)
          ? /^(?:계좌)?(?:이체|송금)(?:하기)?$/
          : /^(?:이체|송금)$/;
        const choice = dom.matches(el, CHOICE) || !!dom.one(el, CHOICE);
        return labels.some((label) => {
          const name = label.replace(/\s/g, "");
          if (choice && paymentMethod(name)) return false;
          return leaves
            ? confirmsTransfer(name, true) && !item.test(name)
            : confirmsTransfer(name, true) || mentionsTransfer(label);
        });
      },
    );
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
      ).some((el) => dom.rects(el).length > 0 && tellsTransfer(dom.text(el)))
    )
      return true;
    const roots = [document];
    for (let index = 0; index < roots.length; index++) {
      const root = roots[index];
      if (index > 0) {
        const text = root.body
          ? root.body.innerText
          : Array.from(root.children)
              .filter((child) => !dom.matches(child, "style,script"))
              .map((child) => dom.text(child))
              .join("\n");
        if (tellsTransfer(text)) return true;
      }
      for (const el of root.querySelectorAll("*")) {
        if (dom.shadow(el)) roots.push(dom.shadow(el));
        if (!dom.matches(el, "iframe,frame")) continue;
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
    if (dom.closest(el, "form")) return false;
    const list = dom.next(el);
    if (!list || !dom.matches(list, "ul,ol") || !dom.one(list, "a[href]"))
      return false;
    // 받는 사람이나 금액처럼 링크가 아닌 글이 보이면 메뉴가 아니다
    const texts = document.createTreeWalker(list, NodeFilter.SHOW_TEXT);
    while (texts.nextNode()) {
      const text = texts.currentNode;
      const holder = dom.parent(text);
      if (!text.data.trim() || dom.closest(holder, "a[href]")) continue;
      const range = document.createRange();
      range.selectNodeContents(text);
      if (
        range.getClientRects().length > 0 &&
        getComputedStyle(holder).visibility !== "hidden"
      )
        return false;
    }
    // 메뉴의 다른 칸에 있는 광고는 두고, 제목이 든 칸 안의 끼운 화면만 이체 화면의 일부로 본다
    const column = dom.parent(el);
    if (column && dom.one(column, "iframe")) return false;
    for (
      let area = column;
      area && area !== document.body;
      area = dom.parent(area)
    ) {
      if (
        dom.one(
          area,
          keySelector +
            ",input,select,textarea,form,[onclick],[role=link],[role=tab],[role=textbox],[contenteditable]",
        ) ||
        Array.from(dom.all(area, "a")).some(
          (link) =>
            !/^https?:$/.test(link.protocol) ||
            // 지금 보는 화면으로 다시 가는 메뉴 링크는 흔해서 같은 문서 안에서 움직이는 # 링크만 막는다
            (link.href.includes("#") &&
              withoutHash(link.href) === withoutHash(location.href)),
        )
      )
        return false;
      if (Array.from(dom.all(area, "h1,h2,h3")).filter(visible).length >= 3)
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

  return {
    headings,
    withoutAmount,
    confirmsTransfer,
    paymentMethod,
    transferArea,
    paymentArea,
  };
};
