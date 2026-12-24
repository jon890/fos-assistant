import { expect, test } from "@playwright/test";
import { pageExpression } from "../../../browser-image/service/page-read.ts";

/**
 * 이미지의 「내 브라우저」 읽기 식(`browser-image/service/page-read.ts`)을 실제 Chrome 에서 돌린다.
 * 사람만 할 요소의 판정과, 요소 하나를 다루는 명령이 승인 때와 다른 요소를 건드리지 않는지 본다
 * (docs/features/browser/agent-browser/design.md 의 「PR3 화면 묶음 조작」). 서버를 부르지 않는다.
 */

const FORM = `
  <label for="name">이름</label><input id="name" type="text">
  <input type="text" placeholder="인증번호 6자리">
  <a href="#pay">결제하기</a>
  <button id="next">다음</button>
  <button disabled>제출</button>
  <div contenteditable="true" aria-label="본문">초안</div>`;

// setContent만 쓰면 조작을 허용하지 않는 about:blank에 남는다. 외부 요청 없이 일반 웹 문서를 만든다.
test.beforeEach(async ({ page }) => {
  const url = "https://example.invalid/form";
  await page.route(url, (route) =>
    route.fulfill({ contentType: "text/html", body: "<!doctype html>" }),
  );
  await page.goto(url);
});

type Row = {
  ref: string;
  kind: string;
  label: string;
  human_only?: boolean;
  reason?: string;
  delegatable?: boolean;
};

function read() {
  return pageExpression();
}

function command(ref: string, op: string, kind: string, label: string) {
  return pageExpression({ ref, op, kind, label });
}

test("인증번호 칸은 사람만 할 요소이고, 이름에 결제가 든 링크는 결제 화면이 아니면 보통 링크이며, 편집기는 편집기 요소다 @both", async ({
  page,
}) => {
  await page.setContent(FORM);
  const value = (await page.evaluate(read())) as { elements: Row[] };
  const byLabel = new Map(value.elements.map((row) => [row.label, row]));

  expect(byLabel.get("인증번호 6자리")).toMatchObject({
    human_only: true,
    reason: "secret",
  });
  // 이름의 낱말로 사람 몫을 정하지 않는다(사용자 결정 2026-12-15)
  expect(byLabel.get("결제하기")).toMatchObject({ kind: "link" });
  expect(byLabel.get("결제하기")?.human_only).toBeUndefined();
  expect(byLabel.get("본문")).toMatchObject({ kind: "editor" });
  expect(byLabel.get("이름")?.human_only).toBeUndefined();
  expect((byLabel.get("결제하기") as Row & { href?: string }).href).toMatch(
    /#pay$/,
  );
});

test("숫자 한 글자 단추와 빈 단추가 한 덩어리에 10개 이상 모이면 키패드로 보고 사람만 할 요소로 읽고, 흩어진 숫자 단추는 그대로 둔다 @both", async ({
  page,
}) => {
  const keys = ["1", "2", "3", "4", "5", "6", "7", "8", "9", "", "0", ""]
    .map((key) => `<button class="key">${key}</button>`)
    .join("");
  await page.setContent(
    `<div><div id="pad">${keys}</div></div><section><p><span><button>7</button></span></p></section><button>다음</button>`,
  );
  const value = (await page.evaluate(read())) as { elements: Row[] };
  const pad = value.elements.slice(0, 12);
  expect(pad.every((row) => row.human_only && row.reason === "secret")).toBe(
    true,
  );
  const rest = value.elements.slice(12);
  expect(rest.map((row) => row.label)).toEqual(["7", "다음"]);
  expect(rest.every((row) => row.human_only === undefined)).toBe(true);
});

// 이름의 숫자만 다르면 되풀이 묶음으로 보므로 서로 다른 한글 이름을 쓴다
const menuName = (index: number) =>
  "메뉴" + String.fromCharCode(0xac00 + index * 29, 0xb098 + index * 13);

test("요소가 상한을 넘어도 뒤쪽의 구매 준비 링크는 사람 몫이 아닌 위임 가능 요소로 남고, 일반 요소는 빠지며 명령은 앞쪽 요소를 그대로 누른다 @both", async ({
  page,
}) => {
  const menu = Array.from(
    { length: 200 },
    (_, i) => `<a href="#m${i + 1}">${menuName(i + 1)}</a>`,
  ).join("");
  await page.setContent(
    `${menu}<button type="button">장바구니</button><a href="#buy">구매하기</a>`,
  );
  await page.evaluate(() => {
    (window as unknown as { clicked: string[] }).clicked = [];
    for (const el of document.querySelectorAll("a, button"))
      el.addEventListener("click", (event) => {
        event.preventDefault();
        (window as unknown as { clicked: string[] }).clicked.push(
          el.textContent ?? "",
        );
      });
  });
  const value = (await page.evaluate(read())) as {
    elements: Row[];
    elements_truncated: boolean;
  };

  expect(value.elements_truncated).toBe(true);
  expect(value.elements).toHaveLength(151);
  expect(value.elements[149]).toMatchObject({
    ref: "e150",
    label: menuName(150),
  });
  // 구매를 맡긴 탭이 누를 수 있게 결제 단추 몫의 자리에 남긴다. 사람 몫은 아니다(사용자 결정 2026-12-15)
  expect(value.elements[150]).toMatchObject({
    ref: "e202",
    kind: "link",
    label: "구매하기",
    delegatable: true,
  });
  expect(value.elements[150].human_only).toBeUndefined();
  expect(
    value.elements.find((row) => row.label === "장바구니"),
  ).toBeUndefined();
  expect(
    await page.evaluate(command("e202", "click", "link", "구매하기")),
  ).toMatchObject({ ok: true });
  expect(
    await page.evaluate(command("e201", "click", "button", "장바구니")),
  ).toMatchObject({ ok: false });
  expect(
    await page.evaluate(command("e3", "click", "link", menuName(3))),
  ).toMatchObject({ ok: true });
  expect(
    await page.evaluate(
      () => (window as unknown as { clicked: string[] }).clicked,
    ),
  ).toEqual(["구매하기", menuName(3)]);
});

test("상한 뒤에 등록 단추가 많아도 결제 화면의 확정 단추 몫은 남고, 이름에 구매가 든 링크는 잠겨 눌리지 않으며 링크가 아닌 요소는 보지 않는다 @both", async ({
  page,
}) => {
  const menu = Array.from(
    { length: 150 },
    (_, i) => `<a href="#m${i + 1}">${menuName(i + 1)}</a>`,
  ).join("");
  const reviews = Array.from(
    { length: 40 },
    () => `<button type="button">리뷰 등록</button>`,
  ).join("");
  await page.setContent(
    `${menu}<input type="password" aria-label="비밀번호">${reviews}<a href="#buy">구매하기</a><form><button>결제하기</button></form>`,
  );
  const rows = ((await page.evaluate(read())) as { elements: Row[] }).elements;

  expect(rows.filter((row) => row.label === "리뷰 등록")).toHaveLength(0);
  // 되풀이되는 등록 단추 뒤의 링크는 목록에 남지만 결제 화면에서는 잠긴다
  expect(rows.find((row) => row.label === "구매하기")).toMatchObject({
    ref: "e192",
    effect: "locked",
  });
  expect(
    await page.evaluate(command("e192", "click", "link", "구매하기")),
  ).toMatchObject({ ok: false });
  // 양식을 제출하는 확정 단추가 있으면 결제 화면이고, 그 단추는 결제 확정 몫으로 남는다
  expect(rows.find((row) => row.label === "결제하기")).toMatchObject({
    ref: "e193",
    human_only: true,
    reason: "payment",
  });
  expect(rows.find((row) => row.label === "비밀번호")).toBeUndefined();
});

test("되풀이되는 메뉴 뒤의 링크가 목록에 남아도 결제 화면에서는 잠겨 눌리지 않는다 @both", async ({
  page,
}) => {
  const menu = Array.from(
    { length: 150 },
    (_, i) => `<a href="#m${i + 1}">메뉴 ${i + 1}</a>`,
  ).join("");
  await page.setContent(
    `${menu}<input type="password" aria-label="비밀번호"><a href="#buy">구매하기</a><a>주소 없는 링크</a><form><button>결제하기</button></form>`,
  );
  const rows = ((await page.evaluate(read())) as { elements: Judged[] })
    .elements;
  expect(rows.find((row) => row.label === "결제하기")).toMatchObject({
    human_only: true,
    reason: "payment",
  });
  for (const label of ["구매하기", "주소 없는 링크"]) {
    const row = rows.find((each) => each.label === label);
    expect(row).toMatchObject({ effect: "locked" });
    expect(
      await page.evaluate(command(row!.ref, "click", "link", label)),
    ).toMatchObject({ ok: false });
  }
});

test("금융 사이트의 공개 화면과 일반 제출은 허용하고 실제 이체 확인은 사람에게 넘긴다 @both", async ({
  page,
}) => {
  const url = "http://trade.tossinvest.com/checkout/history";
  await page.route(url, (route) =>
    route.fulfill({
      contentType: "text/html; charset=utf-8",
      body: '<h1>거래 내역</h1><details><summary>환율 보기</summary>안내</details><form action="/search"><button>확인</button></form>',
    }),
  );
  await page.goto(url);
  const publicPage = (await page.evaluate(read())) as { elements: Judged[] };
  expect(
    publicPage.elements.find((row) => row.label === "환율 보기"),
  ).toMatchObject({ free_click: true });
  expect(
    publicPage.elements.find((row) => row.label === "확인")?.human_only,
  ).toBeUndefined();

  await page.setContent(
    '<h1>최종 이체 확인</h1><form method="post" action="/transfer"><button>이체 확인</button></form>',
  );
  const transfer = (await page.evaluate(read())) as {
    payment_screen: boolean;
    elements: Row[];
  };
  expect(transfer.payment_screen).toBe(true);
  const confirmation = transfer.elements.find(
    (row) => row.label === "이체 확인",
  )!;
  expect(confirmation).toMatchObject({ human_only: true, reason: "payment" });
  expect(
    await page.evaluate(
      command(confirmation.ref, "click", "button", "이체 확인"),
    ),
  ).toMatchObject({ ok: false });
});

test("결제와 이체는 화면을 잠그고 빠른 메뉴는 단추만 보호하며 일반 전송과 조회는 허용한다 @both", async ({
  page,
}) => {
  for (const [heading, label, expected] of [
    ["이체", "이체하기", "화면 잠금"],
    ["송금", "송금하기", "화면 잠금"],
    ["이체", "50,000원 이체", "화면 잠금"],
    ["송금", "50,000원 보내기", "화면 잠금"],
    ["송금 내용 확인", "보내기", "화면 잠금"],
    ["최종 이체 확인", "확인", "화면 잠금"],
    ["송금 확인", "예", "화면 잠금"],
    ["이체하시겠습니까?", "확인", "화면 잠금"],
    ["홍길동님에게 50,000원을 보낼까요?", "보내기", "화면 잠금"],
    ["송금할까요?", "확인", "화면 잠금"],
    ["이체", "5만원 이체", "화면 잠금"],
    ["송금", "5천원 송금하기", "화면 잠금"],
    ["이체", "이체 50,000원", "화면 잠금"],
    ["서비스", "50,000원 이체", "화면 잠금"],
    ["서비스", "5만원 이체", "화면 잠금"],
    ["서비스", "이체 50,000원", "화면 잠금"],
    ["서비스", "결제 확정", "화면 잠금"],
    ["홍길동님께 50,000원을 보낼까요?", "보내기", "화면 잠금"],
    ["50,000원을 보내시겠습니까?", "확인", "화면 잠금"],
    ["홍길동님에게 보낼까요?", "확인", "화면 잠금"],
    ["홍길동에게 보낼까요?", "예", "화면 잠금"],
    ["50,000원을 이체할까요?", "확인", "화면 잠금"],
    ["홍길동님께 송금하시겠습니까?", "확인", "화면 잠금"],
    ["송금하시겠습니까?", "확인", "화면 잠금"],
    ["이체 확인", "계좌이체", "화면 잠금"],
    ["홍길동님께 50,000원을 보낼까요?", "확인", "화면 잠금"],
    ["50,000원을 보내시겠습니까?", "보내기", "화면 잠금"],
    ["홍길동님에게 보낼까요?", "보내기", "화면 잠금"],
    ["이체하시겠습니까?", "이체하기", "화면 잠금"],
    ["서비스", "결제하기", "화면 잠금"],
    ["서비스", "주문확정", "화면 잠금"],
    ["서비스", "30,000원 결제하기", "화면 잠금"],
    ["이체를 진행하시겠습니까?", "확인", "화면 잠금"],
    ["송금을 진행할까요?", "확인", "화면 잠금"],
    ["이체를 실행하시겠습니까?", "확인", "화면 잠금"],
    ["50,000원 송금을 진행하시겠습니까?", "확인", "화면 잠금"],
    ["이체하시겠어요?", "확인", "화면 잠금"],
    ["송금 하실래요?", "확인", "화면 잠금"],
    ["홍길동님께 50,000원 이체", "확인", "화면 잠금"],
    ["5만 원을 보낼까요?", "보내기", "화면 잠금"],
    ["₩50,000을 보낼까요?", "확인", "화면 잠금"],
    ["홍길동님께 송금할까요?", "확인", "화면 잠금"],
    ["이체 하시겠습니까", "확인", "화면 잠금"],
    ["서비스", "50,000 원 이체", "화면 잠금"],
    ["서비스", "50,000원 송금하기", "화면 잠금"],
    ["서비스", "₩50,000 이체", "화면 잠금"],
    ["서비스", "이체 5만원", "화면 잠금"],
    ["홍길동님에게 돈을 보낼까요?", "확인", "화면 잠금"],
    ["홍길동님께 금액을 보내시겠습니까?", "확인", "화면 잠금"],
    ["홍길동님께 보내시겠어요?", "확인", "화면 잠금"],
    ["팀원에게 보낼까요?", "확인", "화면 잠금"],
    ["이체를 진행할까요", "확인", "화면 잠금"],
    ["송금하실래요", "확인", "화면 잠금"],
    ["해외송금을 진행하시겠습니까?", "확인", "화면 잠금"],
    ["50,000원이체", "확인", "화면 잠금"],
    ["예약이체를 진행하시겠습니까?", "확인", "화면 잠금"],
    ["즉시이체를 진행할까요?", "확인", "화면 잠금"],
    ["간편송금을 진행할까요?", "확인", "화면 잠금"],
    ["[이체] 진행하시겠습니까?", "확인", "화면 잠금"],
    ["서비스", "이체", "단추만 보호"],
    ["서비스", "송금", "단추만 보호"],
    ["서비스", "계좌이체", "단추만 보호"],
    ["서비스", "이체하기", "단추만 보호"],
    ["서비스", "송금하기", "단추만 보호"],
    ["메일을 보낼까요?", "보내기", "허용"],
    ["메일을 보낼까요?", "확인", "허용"],
    ["메시지를 보내시겠습니까?", "확인", "허용"],
    ["메시지를 보내시겠습니까?", "보내기", "허용"],
    ["이체 내역", "확인", "허용"],
    ["이체 내역을 조회하시겠습니까?", "확인", "허용"],
    ["송금 조회를 진행할까요?", "확인", "허용"],
    ["50,000원 이체 결과", "확인", "허용"],
    ["송금 한도 5만원", "확인", "허용"],
    ["이체 안내를 보시겠습니까?", "확인", "허용"],
    ["서비스", "보내기", "허용"],
    ["송금 내역 조회", "조회", "허용"],
    ["송금 내역 조회", "확인", "허용"],
    ["댓글", "보내기", "허용"],
    ["친구에게 메시지를 보낼까요?", "보내기", "허용"],
    ["친구에게 메시지를 보낼까요?", "확인", "허용"],
    ["홍길동님께 메일을 보내시겠습니까?", "확인", "허용"],
    ["3명에게 초대장을 보낼까요?", "보내기", "허용"],
    ["이체 정보를 확인해 주세요", "확인", "허용"],
    ["서비스", "확인", "허용"],
    ["홍길동님께 메일을 보내시겠어요?", "확인", "허용"],
    ["이체 수수료는 얼마인가요?", "확인", "허용"],
    ["해외송금은 어떻게 하나요?", "확인", "허용"],
    ["타행 이체 수수료 500원", "확인", "허용"],
    ["이체한도를 변경하시겠습니까?", "확인", "허용"],
    ["어린이 체험 예약을 진행할까요?", "확인", "허용"],
    ["어린이체험관 예약하시겠습니까?", "확인", "허용"],
    ["놀이 체육 수업을 신청할까요?", "확인", "허용"],
  ]) {
    await test.step(`${heading} / ${label} → ${expected}`, async () => {
      await page.setContent(
        `<div role="dialog" aria-label="${heading}"><button onclick="this.dataset.clicked = 'yes'">${label}</button></div>`,
      );
      const screen = (await page.evaluate(read())) as {
        payment_screen: boolean;
        elements: Row[];
      };
      expect(screen.payment_screen).toBe(expected === "화면 잠금");
      const target = screen.elements.find((row) => row.label === label)!;
      const allowed = expected === "허용";
      if (allowed) expect(target.human_only).toBeUndefined();
      else
        expect(target).toMatchObject({ human_only: true, reason: "payment" });
      expect(
        await page.evaluate(command(target.ref, "click", "button", label)),
      ).toMatchObject({ ok: allowed });
      expect(
        await page
          .getByRole("button", { name: label, exact: true })
          .getAttribute("data-clicked"),
      ).toBe(allowed ? "yes" : null);
    });
  }
});

test("은행 첫 화면의 단독 이체 메뉴는 화면을 잠그지 않는다 @both", async ({
  page,
}) => {
  await page.setContent(
    "<button>이체</button><button>송금</button><p>계좌 잔액</p>",
  );
  const screen = (await page.evaluate(read())) as {
    payment_screen: boolean;
    elements: Row[];
  };
  expect(screen.payment_screen).toBe(false);
  expect(screen.elements.map((row) => row.label)).toEqual(["이체", "송금"]);
  for (const row of screen.elements) {
    expect(row).toMatchObject({ human_only: true, reason: "payment" });
  }
});

test("은행 고객센터의 이체와 송금 질문 화면은 잠그지 않는다 @both", async ({
  page,
}) => {
  for (const question of [
    "이체 수수료는 얼마인가요?",
    "해외송금은 어떻게 하나요?",
  ]) {
    await page.setContent(
      `<h1>고객센터</h1><h2>${question}</h2><p>답변</p><form><input name="q"><button type="button">확인</button></form>`,
    );
    const faq = (await page.evaluate(read())) as {
      payment_screen: boolean;
      elements: Row[];
    };
    expect(faq.payment_screen).toBe(false);
    expect(
      faq.elements.find((row) => row.label === "확인")?.human_only,
    ).toBeUndefined();
  }
});

test("이체 내역 화면의 조회 확인과 일반 메시지 보내기는 할 수 있다 @both", async ({
  page,
}) => {
  await page.setContent(`
    <h1>이체 내역</h1>
    <form action="/history"><button>확인</button></form>
    <a href="/transfer/history">이체 내역</a>
    <section aria-label="메시지"><button type="button">보내기</button></section>
  `);
  const history = (await page.evaluate(read())) as {
    payment_screen: boolean;
    elements: Row[];
  };
  expect(history.payment_screen).toBe(false);
  expect(history.elements.map((row) => row.label)).toEqual([
    "확인",
    "이체 내역",
    "보내기",
  ]);
  for (const row of history.elements) expect(row.human_only).toBeUndefined();
});

test("결제 문구가 없는 제출 단추는 일반 쓰기 요소다 @both", async ({
  page,
}) => {
  await page.setContent(
    `<form><input name="q"><button>확인</button><button type="button">다른 날짜</button></form>`,
  );
  const rows = ((await page.evaluate(read())) as { elements: Row[] }).elements;

  expect(rows.find((row) => row.label === "확인")?.human_only).toBeUndefined();
  expect(
    rows.find((row) => row.label === "다른 날짜")?.human_only,
  ).toBeUndefined();
});

test("탈퇴, 해지, 계정 설정, 매수, 매도 단추는 이름으로 사람 몫이 되지 않는다 @both", async ({
  page,
}) => {
  await page.setContent(
    `<button>계정 변경</button><button>회원 탈퇴</button><button>구독 해지</button><button>매수</button><button>매도</button><button>Sell</button><button>Submit Order</button><button>Trade</button><button>주식 매매</button>`,
  );
  const rows = ((await page.evaluate(read())) as { elements: Row[] }).elements;

  // 돈이 나가는 단추인지는 모델이 판단해 넘긴다(사용자 결정 2026-12-15)
  expect(rows.filter((row) => row.human_only)).toEqual([]);
});

test("웹 주소가 없는 빈 탭에서는 같은 이름의 단추라도 누르지 않는다 @both", async ({
  page,
}) => {
  await page.goto("about:blank");
  await page.setContent("<button>다음</button>");
  expect(
    await page.evaluate(command("e1", "click", "button", "다음")),
  ).toMatchObject({ ok: false });
});

test("명령은 이름이 같은 요소만 누르고, 사람만 할 요소와 꺼진 단추는 건드리지 않으며, 이름에 결제가 든 보통 링크는 누른다 @both", async ({
  page,
}) => {
  await page.setContent(FORM);
  await page.evaluate(() => {
    (window as unknown as { clicked: string[] }).clicked = [];
    for (const el of document.querySelectorAll("a, button"))
      el.addEventListener("click", (event) => {
        event.preventDefault();
        (window as unknown as { clicked: string[] }).clicked.push(
          el.textContent ?? "",
        );
      });
  });
  const rows = ((await page.evaluate(read())) as { elements: Row[] }).elements;
  const ref = (label: string) => rows.find((row) => row.label === label)!.ref;

  expect(
    await page.evaluate(command(ref("다음"), "click", "button", "다른 이름")),
  ).toMatchObject({ ok: false });
  expect(
    await page.evaluate(
      command(ref("인증번호 6자리"), "focus", "input", "인증번호 6자리"),
    ),
  ).toMatchObject({ ok: false });
  expect(
    await page.evaluate(command(ref("결제하기"), "click", "link", "결제하기")),
  ).toMatchObject({ ok: true });
  expect(
    await page.evaluate(command(ref("제출"), "click", "button", "제출")),
  ).toMatchObject({ ok: false });
  expect(
    await page.evaluate(command(ref("다음"), "click", "button", "다음")),
  ).toMatchObject({ ok: true });
  expect(
    await page.evaluate(
      () => (window as unknown as { clicked: string[] }).clicked,
    ),
  ).toEqual(["결제하기", "다음"]);
});

test("글자 넣기 명령은 그 칸에 초점을 옮기고, 넣은 글은 화면의 요소 목록을 바꾸지 않는다 @both", async ({
  page,
}) => {
  await page.setContent(FORM);
  const before = (await page.evaluate(read())) as { elements: Row[] };
  const name = before.elements.find((row) => row.label === "이름")!;

  expect(
    await page.evaluate(command(name.ref, "focus", "input", "이름")),
  ).toMatchObject({ ok: true });
  await page.keyboard.insertText("홍길동");

  expect(await page.inputValue("#name")).toBe("홍길동");
  const after = (await page.evaluate(read())) as { elements: Row[] };
  expect(after.elements).toEqual(before.elements);
});

test("읽기 전용 칸에는 초점을 옮기지 않아 글자 넣기가 성공으로 세지 않는다 @both", async ({
  page,
}) => {
  await page.setContent(
    `<label for="addr">주소</label><input id="addr" type="text" readonly value="서울">`,
  );
  const row = (
    (await page.evaluate(read())) as {
      elements: (Row & { readonly?: boolean })[];
    }
  ).elements[0];

  expect(row.readonly).toBe(true);
  expect(
    await page.evaluate(command(row.ref, "focus", "input", "주소")),
  ).toMatchObject({ ok: false });
});

test("인증번호·카드 칸에 값이 있으면 secret_filled 가 참이고 값은 돌려주지 않으며, 비밀번호 칸의 값은 보지 않는다 @both", async ({
  page,
}) => {
  await page.setContent(
    `<label for="pw">비밀번호</label><input id="pw" type="password"><label for="code">인증번호</label><input id="code" type="text">`,
  );
  await page.fill("#pw", "secret-pw");
  expect(await page.evaluate(read())).toMatchObject({ secret_filled: false });
  await page.fill("#code", "123456");
  const value = await page.evaluate(read());
  expect(value).toMatchObject({ secret_filled: true });
  expect(JSON.stringify(value)).not.toContain("123456");
});

test("같은 출처의 끼워진 화면과 shadow DOM 안의 비밀 칸도 보고, 안을 볼 수 없는 끼워진 화면은 주소를 돌려준다 @both", async ({
  page,
}) => {
  await page.setContent(
    `<div id="host"></div><iframe id="same" srcdoc="<label for='c'>카드 번호</label><input id='c'>" style="width:200px;height:80px"></iframe>`,
  );
  await page.evaluate(() => {
    const root = document
      .getElementById("host")!
      .attachShadow({ mode: "open" });
    root.innerHTML = `<label for="otp">인증번호</label><input id="otp" type="text">`;
  });
  const frame = page.frameLocator("#same");
  await frame.locator("#c").waitFor();
  expect(await page.evaluate(read())).toMatchObject({
    secret_filled: false,
    frames: [],
    frames_truncated: false,
  });
  await frame.locator("#c").fill("4111111111111111");
  expect(await page.evaluate(read())).toMatchObject({ secret_filled: true });
  await page.setContent(`<div id="host"></div>`);
  await page.evaluate(() => {
    const root = document
      .getElementById("host")!
      .attachShadow({ mode: "open" });
    root.innerHTML = `<input aria-label="인증번호" value="123456">`;
  });
  const shadow = await page.evaluate(read());
  expect(shadow).toMatchObject({ secret_filled: true });
  expect(JSON.stringify(shadow)).not.toContain("123456");

  // 가로채지 않으면 바깥 요청이 매달릴 때 setContent 가 load 를 기다리다 시간 제한을 넘긴다
  await page.route("https://widget.invalid/card", (route) =>
    route.fulfill({ contentType: "text/html", body: "<!doctype html>" }),
  );
  await page.setContent(
    `<iframe src="https://widget.invalid/card" style="width:200px;height:80px"></iframe><input type="checkbox" aria-label="비밀번호 표시" checked>`,
  );
  expect(await page.evaluate(read())).toMatchObject({
    secret_filled: false,
    frames: ["https://widget.invalid/card"],
  });
});

test("달·날짜 종류의 카드 유효기간 칸도 값이 있으면 secret_filled 가 참이다 @both", async ({
  page,
}) => {
  await page.setContent(
    `<input id="exp" type="month" autocomplete="cc-exp" aria-label="유효기간">`,
  );
  expect(await page.evaluate(read())).toMatchObject({ secret_filled: false });
  await page.fill("#exp", "2030-12");
  expect(await page.evaluate(read())).toMatchObject({ secret_filled: true });
});

test("상한에 이모지가 걸리면 그 앞에서 자르고, 짝 없는 서로게이트는 U+FFFD 로 바꾸며, 자른 이름으로도 그 요소를 누른다 @both", async ({
  page,
}) => {
  await page.setContent(`<p id="body"></p><button id="go"></button>`);
  await page.evaluate(() => {
    document.getElementById("body")!.textContent = "가".repeat(19999) + "😀끝";
    document.getElementById("go")!.textContent = "다".repeat(79) + "😀";
    document.title = "제목 \uDE00 " + "나".repeat(300);
  });
  const value = (await page.evaluate(read())) as {
    text: string;
    text_truncated: boolean;
    title: string;
    elements: Row[];
  };
  const lone =
    /[\uD800-\uDBFF](?![\uDC00-\uDFFF])|(?<![\uD800-\uDBFF])[\uDC00-\uDFFF]/;

  expect(value.text).toHaveLength(19999);
  expect(value.text_truncated).toBe(true);
  expect(value.title.startsWith("제목 � ")).toBe(true);
  const button = value.elements.find((row) => row.kind === "button")!;
  expect(button.label).toBe("다".repeat(79));
  for (const each of [value.text, value.title, button.label])
    expect(lone.test(each)).toBe(false);
  expect(
    await page.evaluate(command(button.ref, "click", "button", button.label)),
  ).toMatchObject({ ok: true });
});

test("움직이는 영역의 글이 바뀌어도 문서와 검색창은 같고, 새로 고치면 문서가 바뀐다 @both", async ({
  page,
}) => {
  // 네이버 첫 화면처럼 뉴스·광고 링크가 수시로 바뀌는 화면이다(「PR3 화면 묶음 조작」 의 화면 지문)
  await page.goto("about:blank");
  await page.setContent(`
    <input type="search" placeholder="검색어를 입력해 주세요.">
    <button type="button">검색</button>
    <ul id="news"><li><a href="#n1">첫 소식</a></li></ul>`);
  type Read = { url: string; document: string; elements: Row[] };
  const first = (await page.evaluate(read())) as Read;
  // 첫 읽기 뒤에 사이트 스크립트가 소식 영역을 갈아 끼운 것처럼 바꾼다. 시간 간격에 기대지 않는다
  await page.evaluate(() => {
    document.getElementById("news")!.innerHTML =
      "<li><a href='#n2'>둘째 소식</a></li><li><a href='#n3'>셋째 소식</a></li>";
  });
  const later = (await page.evaluate(read())) as Read;
  const search = (value: Read) =>
    value.elements.find((row) => row.kind === "input");

  // 움직이는 영역의 요소 목록은 달라졌지만, 승인 지문이 보는 문서와 검색창은 그대로다
  expect(later.elements).not.toEqual(first.elements);
  expect(later.document).toBe(first.document);
  expect(later.url).toBe(first.url);
  expect(search(later)).toEqual(search(first));
  expect(search(first)).toMatchObject({
    ref: "e1",
    label: "검색어를 입력해 주세요.",
  });

  await page.reload();
  const reloaded = (await page.evaluate(read())) as Read;
  expect(reloaded.document).not.toBe(first.document);
});

type Judged = Row & {
  free_click?: boolean;
  radio?: boolean;
  toggle?: boolean;
  checked?: boolean;
  selected?: string;
  options?: string[];
  options_truncated?: boolean;
};

test("쓰기가 아닌 누르기는 다른 문서 링크와 펼치기 단추, summary 뿐이다 @both", async ({
  page,
}) => {
  // 판정은 요소의 성질로만 한다(profile-browser-sync 설계의 「두 번째 PR 쓰기 판정과 승인 없는 동작」)
  await page.setContent(`
    <a href="https://example.invalid/projects">모든 프로젝트 보기</a>
    <a href="#top">위로</a>
    <a href="javascript:void(0)">자바스크립트</a>
    <a href="https://example.invalid/menu" aria-expanded="false">링크 메뉴</a>
    <button type="button" aria-expanded="false">더 보기</button>
    <details><summary>접힌 글</summary><p>안</p></details>
    <button type="button" aria-pressed="false">좋아요</button>
    <button type="button">이름 없는 단추</button>
    <div role="tab" tabindex="0">탭 하나</div>
    <div role="option" tabindex="0">선택지 하나</div>
    <div role="switch" aria-checked="true" tabindex="0">알림</div>
    <label><input type="checkbox">동의</label>
    <form><button aria-expanded="false">펼치며 제출</button></form>
    <button type="button" aria-expanded="false" disabled>꺼진 펼치기</button>
    <a href="https://example.invalid/pay/history">결제 내역</a>`);
  const rows = ((await page.evaluate(read())) as { elements: Judged[] })
    .elements;
  const free = rows.filter((row) => row.free_click).map((row) => row.label);

  expect(free).toEqual([
    "모든 프로젝트 보기",
    "더 보기",
    "접힌 글",
    "결제 내역",
  ]);
});

test("체크 칸과 스위치는 켜짐 상태를, 고르기 칸은 고른 이름과 선택지 이름을 돌려준다 @both", async ({
  page,
}) => {
  await page.setContent(`
    <label><input type="checkbox" checked>현재 이 프로젝트 작업 중</label>
    <label><input type="radio" name="r">하나</label>
    <div role="switch" aria-checked="true" aria-label="인맥에게 알리기" tabindex="0" style="width:20px;height:10px"></div>
    <div role="checkbox" aria-checked="mixed" aria-label="일부 선택" tabindex="0" style="width:20px;height:10px"></div>
    <label for="y">시작 연도</label>
    <select id="y"><option value="">연도</option><option>2024</option><option selected>2025</option><option disabled>2026</option></select>
    <label for="many">많은 칸</label>
    <select id="many">${Array.from({ length: 120 }, (_, i) => `<option>${i}</option>`).join("")}</select>`);
  const rows = ((await page.evaluate(read())) as { elements: Judged[] })
    .elements;
  const by = (label: string) => rows.find((row) => row.label === label)!;

  expect(by("현재 이 프로젝트 작업 중")).toMatchObject({
    toggle: true,
    checked: true,
  });
  expect(by("하나")).toMatchObject({
    toggle: true,
    radio: true,
    checked: false,
  });
  expect(by("인맥에게 알리기")).toMatchObject({
    kind: "button",
    toggle: true,
    checked: true,
  });
  // 정할 수 없는 상태는 칸이 없다. 모르는 것이다
  expect(by("일부 선택")).toMatchObject({ toggle: true });
  expect(by("일부 선택").checked).toBeUndefined();
  expect(by("시작 연도")).toMatchObject({
    kind: "select",
    selected: "2025",
    options: ["연도", "2024", "2025"],
  });
  expect(by("많은 칸").options).toHaveLength(100);
  expect(by("많은 칸").options_truncated).toBe(true);
});

test("펼치기 명령은 free_click 이 그대로일 때만 누른다 @both", async ({
  page,
}) => {
  await page.setContent(
    `<button type="button" id="more" aria-expanded="false">더 보기</button>`,
  );
  await page.evaluate(() => {
    (window as unknown as { clicked: number }).clicked = 0;
    document
      .getElementById("more")!
      .addEventListener(
        "click",
        () => (window as unknown as { clicked: number }).clicked++,
      );
  });
  const free = (ref: string, kind: string, label: string) =>
    pageExpression({ ref, op: "click", kind, label, free: true });

  expect(await page.evaluate(free("e1", "button", "더 보기"))).toMatchObject({
    ok: true,
  });
  // 읽은 뒤 사이트가 펼치기 표시를 뗐으면 누르지 않는다
  await page.evaluate(() =>
    document.getElementById("more")!.removeAttribute("aria-expanded"),
  );
  expect(await page.evaluate(free("e1", "button", "더 보기"))).toMatchObject({
    ok: false,
  });
  expect(
    await page.evaluate(
      () => (window as unknown as { clicked: number }).clicked,
    ),
  ).toBe(1);
});

test("읽으려고 누를 수 있는 요소에는 넓힌 누르기 종류가 붙고, 쓰기로 정한 요소에는 붙지 않는다 @both", async ({
  page,
}) => {
  await page.setContent(`
    <a href="https://example.invalid/projects">모든 프로젝트 보기</a>
    <a href="#top">위로</a>
    <a href="https://example.invalid/menu" aria-expanded="false">링크 메뉴</a>
    <button type="button" aria-expanded="false">더 보기</button>
    <button type="button" aria-pressed="false">좋아요</button>
    <button type="button">다음 달</button>
    <div role="tab" tabindex="0">탭 하나</div>
    <div role="option" tabindex="0">선택지 하나</div>
    <div role="switch" aria-checked="true" tabindex="0">알림</div>
    <label><input type="checkbox">동의</label>
    <form><button>제출 단추</button></form>
    <button type="button" disabled>꺼진 단추</button>`);
  const rows = (
    (await page.evaluate(read())) as {
      elements: (Judged & { click_kind?: string })[];
    }
  ).elements;
  const kinds = Object.fromEntries(
    rows
      .filter((row) => row.click_kind)
      .map((row) => [row.label, row.click_kind]),
  );

  expect(kinds).toEqual({
    위로: "undecided",
    "링크 메뉴": "tab_like",
    "다음 달": "undecided",
    "탭 하나": "tab_like",
    "선택지 하나": "tab_like",
  });
});

test("결제 화면에서는 읽기만 하는 범위가 누를 수 있는 넓힌 누르기 종류와 펼치기 표시를 붙이지 않는다 @both", async ({
  page,
}) => {
  const kindsOf = async () =>
    (
      (await page.evaluate(read())) as {
        elements: (Row & { click_kind?: string; free_click?: boolean })[];
      }
    ).elements
      .filter((row) => row.click_kind || row.free_click)
      .map((row) => row.label);
  const buttons = `<button type="button">다음 달</button><button type="button">매수</button><button type="button">포인트 충전</button><button type="button" aria-expanded="false">충전하기</button>`;
  // 일반 사이트에서는 이름과 상관없이 정할 수 없는 단추다. 읽기만 하는 범위는 서버의 쓰기 이름 목록이 다시 본다
  await page.setContent(buttons);
  expect(await kindsOf()).toEqual([
    "다음 달",
    "매수",
    "포인트 충전",
    "충전하기",
  ]);
  // 결제 화면이면 붙이지 않는다
  await page.setContent(
    `<h2>결제 수단</h2><label><input type="radio" checked>카드</label>${buttons}`,
  );
  expect(await kindsOf()).toEqual([]);
});

test("넓힌 누르기 명령은 넓힌 누르기 종류가 그대로인 요소만 누르고, 넓히지 않은 명령은 지금처럼 거절한다 @both", async ({
  page,
}) => {
  await page.setContent(
    `<button type="button" id="next">다음 달</button>
     <button type="button" id="like" aria-pressed="false">좋아요</button>`,
  );
  await page.evaluate(() => {
    (window as unknown as { clicked: string[] }).clicked = [];
    for (const id of ["next", "like"])
      document
        .getElementById(id)!
        .addEventListener("click", () =>
          (window as unknown as { clicked: string[] }).clicked.push(id),
        );
  });
  const free = (ref: string, label: string, wide: boolean) =>
    pageExpression({
      ref,
      op: "click",
      kind: "button",
      label,
      free: true,
      wide,
    });

  expect(await page.evaluate(free("e1", "다음 달", false))).toMatchObject({
    ok: false,
  });
  expect(await page.evaluate(free("e1", "다음 달", true))).toMatchObject({
    ok: true,
  });
  // 눌림 표시 단추는 쓰기라 넓혀도 누르지 않는다
  expect(await page.evaluate(free("e2", "좋아요", true))).toMatchObject({
    ok: false,
  });
  expect(
    await page.evaluate(
      () => (window as unknown as { clicked: string[] }).clicked,
    ),
  ).toEqual(["next"]);
});

test("문단 나눔 명령은 Enter 로 보내는 편집기에서도 보내지 않고 문단을 나누며, 글이 비면 나누지 않는다 @both", async ({
  page,
}) => {
  // Enter 키를 받으면 글을 비우고 「보냄」 을 적는 메신저 모양의 편집기다
  await page.setContent(
    `<div id="chat" contenteditable="true" aria-label="메시지"></div><p id="log"></p>`,
  );
  await page.evaluate(() => {
    const chat = document.getElementById("chat")!;
    chat.addEventListener("keydown", (event) => {
      if (event.key === "Enter") {
        event.preventDefault();
        chat.textContent = "";
        document.getElementById("log")!.textContent = "보냄";
      }
    });
  });
  const run = (op: string, extra: Record<string, string> = {}) =>
    page.evaluate(
      pageExpression({
        ref: "e1",
        op,
        kind: "editor",
        label: "메시지",
        ...extra,
      }),
    );

  expect(await run("focus")).toMatchObject({ ok: true });
  await page.keyboard.insertText("첫 문단");
  expect(await run("paragraph", { after: "첫 문단" })).toMatchObject({
    ok: true,
  });
  await page.keyboard.insertText("둘째 문단");

  const text = await page.evaluate(
    () => document.getElementById("chat")!.innerText,
  );
  expect(text.split("\n").filter((line) => line.trim() !== "")).toEqual([
    "첫 문단",
    "둘째 문단",
  ]);
  expect(await page.textContent("#log")).toBe("");

  // 보내기로 다룬 편집기가 글을 비웠으면 다음 문단 나눔은 하지 않는다
  await page.evaluate(
    () => (document.getElementById("chat")!.textContent = ""),
  );
  expect(await run("paragraph", { after: "둘째 문단" })).toMatchObject({
    ok: false,
    cleared: true,
  });
});

test("고르기 명령은 이름이 같은 선택지 하나를 고르고 input, change 사건을 낸다 @both", async ({
  page,
}) => {
  await page.setContent(
    `<label for="y">시작 연도</label><select id="y"><option value="">연도</option><option value="a">2024</option><option value="b">2025</option><option value="">해당 없음</option><option value="c" disabled>2026</option><optgroup label="지난" disabled><option value="d">2020</option></optgroup></select>`,
  );
  await page.evaluate(() => {
    (window as unknown as { events: string[] }).events = [];
    for (const type of ["input", "change"])
      document
        .getElementById("y")!
        .addEventListener(type, () =>
          (window as unknown as { events: string[] }).events.push(type),
        );
  });
  const choose = (option: string) =>
    page.evaluate(
      pageExpression({
        ref: "e1",
        op: "select",
        kind: "select",
        label: "시작 연도",
        option,
      }),
    );

  expect(await choose("2023")).toMatchObject({ ok: false });
  // 꺼진 선택지와 꺼진 묶음 안의 선택지는 고르지 않는다
  expect(await choose("2026")).toMatchObject({ ok: false });
  expect(await choose("2020")).toMatchObject({ ok: false });
  expect(await choose("2025")).toMatchObject({ ok: true });
  expect(await page.inputValue("#y")).toBe("b");
  // 값이 같은 선택지(연도, 해당 없음)가 있어도 이름으로 찾은 그 선택지를 고른다
  expect(await choose("해당 없음")).toMatchObject({ ok: true });
  expect(
    await page.evaluate(
      () => (document.getElementById("y") as HTMLSelectElement).selectedIndex,
    ),
  ).toBe(3);
  expect(
    await page.evaluate(
      () => (window as unknown as { events: string[] }).events,
    ),
  ).toEqual(["input", "change", "input", "change"]);
});

test("문단 나눔을 보내기로 다뤄 글을 비우는 편집기는 나눈 직후 알아채고 다음 조각을 넣지 않게 한다 @both", async ({
  page,
}) => {
  // 문단 나눔 입력 사건을 보내기로 다뤄 글을 비우는 편집기다. execCommand 는 input 사건(insertParagraph)을 낸다
  await page.setContent(
    `<div id="chat" contenteditable="true" aria-label="메시지"></div>`,
  );
  await page.evaluate(() => {
    const chat = document.getElementById("chat")!;
    chat.addEventListener("input", (event) => {
      if ((event as InputEvent).inputType === "insertParagraph")
        chat.textContent = "";
    });
  });
  const run = (op: string, extra: Record<string, string> = {}) =>
    page.evaluate(
      pageExpression({
        ref: "e1",
        op,
        kind: "editor",
        label: "메시지",
        ...extra,
      }),
    );

  expect(await run("focus")).toMatchObject({ ok: true });
  await page.keyboard.insertText("첫 문단");
  expect(await run("paragraph", { after: "첫 문단" })).toMatchObject({
    ok: false,
    cleared: true,
  });
});
