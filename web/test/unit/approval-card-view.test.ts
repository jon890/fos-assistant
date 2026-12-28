import assert from "node:assert/strict";
import { join } from "node:path";
import test from "node:test";
import { createElement, type ComponentType, type ReactNode } from "react";
import { renderToStaticMarkup } from "../../node_modules/react-dom/server.js";
import {
  action,
  checkout,
  checkoutAction,
  financial,
  financialAction,
  labelAction,
  LABELS,
  MAIL_LABELS,
  MASKED_DTO,
  TOOL_NAME,
  type Action,
} from "../browser/approval-action-fixture.ts";
import { loadScreenModule } from "../node/avatar-sheet.ts";
import {
  byTag,
  byTestId,
  findAll,
  parseMarkup,
  textOf,
  textsOf,
  type Markup,
} from "./static-markup.ts";

/**
 * 읽은 승인 줄이 목록을 거쳐 어떤 카드로 그려지는지 실제 부품으로 본다(docs/features/connectors/connector-policy/flow.md 의 「화면」).
 * 누르고 보내는 것과 배치, 펼침, 승인을 막는 안전 경계는 approval-card.spec.ts 가 두 폭에서 본다.
 */

const CHAT = join(import.meta.dirname, "../../src/components/chat");
type Loose = Record<string, unknown>;
let loaded: Action[] = [];

const { ApprovalGroup } = loadScreenModule<{
  ApprovalGroup: ComponentType<Loose>;
}>(join(CHAT, "approval-group.tsx"));
const { useApprovalList } = loadScreenModule<{
  useApprovalList(props: Loose): { list: { loose: { node: ReactNode }[] } };
}>(join(CHAT, "approval-list.tsx"), {
  // 읽기만 대신한다. 거르기, 묶기, 카드에 넘기는 것은 화면의 것이다.
  "@/components/chat/use-card-read": {
    useCardRead: () => ({
      data: loaded,
      ready: true,
      revision: 0,
      reload() {},
      update() {},
    }),
  },
  "@/components/chat/use-content-draft-jobs": { useContentDraftJobs: () => [] },
  // 펼침은 눌러야 바뀌는 상태라 넘어온 값은 그대로 두고 펼친 모습만 그린다. 접힌 모습은 브라우저가 본다.
  "@/components/chat/approval-group": {
    ApprovalGroup: (props: Loose) =>
      createElement(ApprovalGroup, { ...props, open: true }),
  },
});

function List() {
  const { list } = useApprovalList({ conversationId: "c", refreshKey: 0 });
  return createElement(
    "div",
    null,
    list.loose.map(({ node }) => node),
  );
}

function listOf(...actions: Action[]): Markup {
  loaded = actions;
  return parseMarkup(renderToStaticMarkup(createElement(List)));
}

function cardOf(row: Action): Markup {
  const cards = byTestId(listOf(row), "approval-card");
  assert.equal(cards.length, 1);
  return cards[0]!;
}

const names = (node: Markup) => textsOf(byTag(node, "dt"));
const values = (node: Markup) => textsOf(byTag(node, "dd"));
const only = (node: Markup, id: string) => {
  const found = byTestId(node, id);
  assert.equal(found.length, 1, id);
  return found[0]!;
};
const absent = (node: Markup, ...ids: string[]) => {
  for (const id of ids) assert.equal(byTestId(node, id).length, 0, id);
};
const includes = (node: Markup, texts: string[]) => {
  for (const text of texts) assert.ok(textOf(node).includes(text), text);
};
/** 누를 수 있는 단추다. */
const enabled = (node: Markup, id: string) =>
  assert.ok(!("disabled" in only(node, id).attrs), id);

test("제목과 위험도, 인자의 키와 값을 보이고 내부 값은 보이지 않는다", () => {
  const card = cardOf(action());
  assert.equal(card.attrs["data-status"], "PENDING");
  includes(card, [
    "메모 쓰기",
    "쓰기",
    "에이전트가 이 동작을 하려고 해요. 내용을 확인해 주세요.",
  ]);
  assert.deepEqual(names(card), ["title", "count"]);
  assert.deepEqual(values(card), ["장보기", "3"]);
  assert.ok(!textOf(card).includes(TOOL_NAME));
  assert.ok(!textOf(card).includes("0f0e0d0c"));
});

test("실제 카탈로그의 메일 인자 이름과 선언 밖 충돌 키를 구분한다", () => {
  const card = cardOf(
    action({
      argLabels: MAIL_LABELS,
      grantAllowed: false,
      argsJson: JSON.stringify({
        to: "friend@example.com",
        "받는 사람": "모델이 보낸 키",
        "받는 사람 (to)": "병기한 이름과 같은 키",
        "받는 사람 (to) [1]": "",
        subject: "합성 제목",
        cc: "",
      }),
    }),
  );
  assert.deepEqual(names(card), [
    "받는 사람 (to) [2]",
    "받는 사람 (받는 사람)",
    "받는 사람 (to) [3]",
    "제목",
  ]);
  assert.deepEqual(values(card), [
    "friend@example.com",
    "모델이 보낸 키",
    "병기한 이름과 같은 키",
    "합성 제목",
  ]);
  assert.equal(
    textOf(only(card, "approval-args-empty")),
    "비어 있는 항목: 받는 사람 (to) [1], 참조",
  );
});

test("비밀처럼 보이는 키의 값과 식별자로 선언한 긴 id 를 화면이 가리지 않는다", () => {
  assert.deepEqual(
    values(
      cardOf(
        action({
          argsJson: JSON.stringify({
            password_hint: "첫 반려동물 이름",
            api_token: "[가림]",
          }),
        }),
      ),
    ),
    ["첫 반려동물 이름", "[가림]"],
  );
  const filterId = "ANe1BmhXxP8kq3Lr0sT9vUwYzA2bC4dE6fG8hJ";
  const card = cardOf(
    action({
      grantAllowed: false,
      argsJson: JSON.stringify({ filter_id: filterId }),
    }),
  );
  includes(only(card, "approval-args"), [filterId]);
  absent(card, "approval-hidden-args");
  enabled(card, "approval-approve");
});

test("JSON 으로 읽히지 않는 인자는 원문 그대로 보인다", () => {
  const raw = '{"body":"<b>굵게</b> **잘린 글…';
  const args = only(cardOf(action({ argsJson: raw })), "approval-args");
  assert.equal(textOf(args), raw);
  assert.deepEqual(byTag(args, "b", "strong", "dt"), []);
});

test("제목을 선언하지 않은 줄은 원래 도구 이름을 제목으로 보인다", () => {
  const card = cardOf(
    action({
      title: "이름 없는 동작",
      toolName: "delete_note",
      grantAllowed: false,
    }),
  );
  assert.deepEqual(textsOf(byTag(card, "h3")), ["delete_note"]);
  assert.ok(!textOf(card).includes("이름 없는 동작"));
  only(card, "approval-approve");
});

test("제목을 선언하지 않은 도구의 묶음도 도구 이름을 제목과 단추 이름에 쓴다", () => {
  const unnamed = (index: number) =>
    labelAction(index, "업무", {
      title: "이름 없는 동작",
      toolName: "delete_note",
    });
  const [group] = byTestId(listOf(unnamed(0), unnamed(1)), "approval-group");
  assert.deepEqual(textsOf(byTag(group!, "h3")), ["delete_note"]);
  assert.equal(
    only(group!, "approval-group-toggle").attrs["aria-label"],
    "delete_note 2건 접기",
  );
});

test("묶음의 모든 줄이 브라우저 차례를 기다리면 확인을 부탁하지 않는다", () => {
  const queued = { state: "QUEUED", ahead: 1 };
  const groupText = (...rows: Action[]) =>
    textOf(only(listOf(...rows), "approval-group"));
  assert.ok(
    !groupText(
      labelAction(0, "업무", { browserQueue: queued }),
      labelAction(1, "가족", { browserQueue: queued }),
    ).includes("내용을 확인해 주세요"),
  );
  assert.ok(
    groupText(
      labelAction(0, "업무", { browserQueue: queued }),
      labelAction(1, "가족"),
    ).includes("내용을 확인해 주세요"),
  );
});

test("상시 허락을 닫은 줄은 빈 인자를 빼고 접지 않고, 줄 수 있는 줄은 짧은 인자 둘만 위에 둔다", () => {
  const empty = "비어 있는 항목: background_color, text_color";
  const closed = cardOf(labelAction(0, "업무", { grantAllowed: false }));
  assert.deepEqual(names(only(closed, "approval-args")), [
    "name",
    "label_list_visibility",
    "message_list_visibility",
  ]);
  absent(closed, "approval-args-more");
  assert.equal(textOf(only(closed, "approval-args-empty")), empty);

  const open = cardOf(labelAction(0, "업무"));
  const args = only(open, "approval-args");
  assert.deepEqual(names(args), ["name", "label_list_visibility"]);
  assert.deepEqual(values(args), ["업무", "labelShow"]);
  const more = only(open, "approval-args-more");
  assert.ok(!("open" in more.attrs));
  assert.deepEqual(textsOf(byTag(more, "summary")), ["자세히 (3개)"]);
  assert.deepEqual(names(only(more, "approval-args-folded")), [
    "message_list_visibility",
  ]);
  assert.equal(textOf(only(more, "approval-args-empty")), empty);
});

test("가려진 내용이 있는 줄은 카드에 보이는 이름으로 가려진 칸과 할 일을 안내한다", () => {
  const hidden = (overrides: Loose) =>
    cardOf(action({ hiddenArgs: true, ...overrides }));
  const reason = (card: Markup) =>
    textOf(only(card, "approval-hidden-args-reason"));
  const rejectOnly = (card: Markup) => {
    absent(card, "approval-approve");
    enabled(card, "approval-reject");
  };

  const plain = hidden({
    argsJson: JSON.stringify({
      filter_id: "[가림]",
      body: "회의록입니다 [가림]",
      to: "friend@example.com",
    }),
  });
  assert.equal(
    reason(plain),
    "가려진 칸(filter_id, body)이 있어 승인할 수 없어요. 비밀값처럼 보이는 글은 [가림] 으로 바뀌고, 사람이 다 읽지 못한 요청은 실행하지 않아요.",
  );
  assert.equal(
    textOf(only(plain, "approval-hidden-args-next")),
    "그만둔 뒤 에이전트에게 그 부분을 빼거나 풀어 쓰게 해 주세요. 가려진 것이 지우거나 바꿀 대상의 id 라면 플러그인이 그 칸을 식별자로 선언해야 하니 관리자에게 알려 주세요.",
  );
  rejectOnly(plain);

  const mail = hidden({
    argLabels: MAIL_LABELS,
    grantAllowed: false,
    argsJson: JSON.stringify({
      subject: "합성 제목",
      body: "[가림]",
      "[가림]": "[가림]",
      bcc: [],
    }),
  });
  assert.deepEqual(names(mail), ["제목", "본문", "[가림]"]);
  assert.ok(reason(mail).includes("가려진 칸(본문, [가림])"));
  assert.equal(
    textOf(only(mail, "approval-args-empty")),
    "비어 있는 항목: 숨은 참조",
  );
  rejectOnly(mail);

  // 서버의 가림이 실제로 낸 줄이다. 원래 키가 없다.
  const masked = cardOf(MASKED_DTO);
  assert.deepEqual(names(masked), ["범위", "[가림]"]);
  assert.ok(reason(masked).includes("가려진 칸([가림])"));
  rejectOnly(masked);

  const collided = hidden({
    argLabels: MAIL_LABELS,
    grantAllowed: false,
    argsJson: JSON.stringify({
      to: "[가림]",
      "받는 사람": "값",
      "받는 사람 (to)": "",
    }),
  });
  assert.deepEqual(names(collided), [
    "받는 사람 (to) [1]",
    "받는 사람 (받는 사람)",
  ]);
  assert.ok(reason(collided).includes("가려진 칸(받는 사람 (to) [1])"));
  assert.equal(
    textOf(only(collided, "approval-args-empty")),
    "비어 있는 항목: 받는 사람 (to) [2]",
  );
});

test("실행 중이거나 기다리는 줄은 단추 없이 지금 상태를 보이고, 너무 오래 기다린 줄은 다시 승인하게 한다", () => {
  const status = (card: Markup) =>
    textsOf(findAll(card, ({ attrs }) => attrs.role === "status"));
  const executing = cardOf(action({ status: "EXECUTING" }));
  assert.deepEqual(status(executing), ["실행하는 중이에요"]);
  assert.deepEqual(byTag(executing, "button"), []);

  const waiting = cardOf(action({ status: "WAITING" }));
  assert.equal(status(waiting).length, 1);
  assert.ok(
    status(waiting)[0]!.includes("사람이 할 화면(로그인 같은)에서 멈췄어요"),
  );
  absent(waiting, "approval-approve", "approval-reject");
  // 고를 것이 없는 줄은 확인을 부탁하지 않는다.
  for (const card of [executing, waiting])
    assert.ok(!textOf(card).includes("내용을 확인해 주세요"));

  const queued = cardOf(
    action({ browserQueue: { state: "QUEUED", ahead: 1 } }),
  );
  assert.equal(
    textOf(only(queued, "approval-browser-queue")),
    "다른 작업이 브라우저를 쓰는 중이에요. 끝나면 바로 실행해요",
  );
  assert.ok(
    textsOf(byTag(queued, "button")).every((name) => !name.includes("승인")),
  );
  absent(queued, "approval-approve");
  assert.ok(!textOf(queued).includes("내용을 확인해 주세요"));

  const gaveUp = cardOf(
    action({ browserQueue: { state: "GAVE_UP", ahead: 0 } }),
  );
  assert.equal(
    textOf(only(gaveUp, "approval-browser-queue")),
    "브라우저를 쓸 수 없어 실행하지 못했어요. 다시 승인해 주세요",
  );
  only(gaveUp, "approval-approve");
  includes(gaveUp, ["내용을 확인해 주세요"]);
});

test("결과를 모르는 줄은 안내와 「확인했어요」 만 보이고, 확인한 줄은 다시 그리지 않는다", () => {
  const card = cardOf(action({ status: "UNKNOWN" }));
  assert.ok(!textOf(card).includes("내용을 확인해 주세요"));
  assert.deepEqual(
    textsOf(findAll(card, ({ attrs }) => attrs.role === "status")),
    [
      "실행했는지 알 수 없어요. 그 서비스에서 확인한 뒤 「확인했어요」를 눌러 주세요. 다시 실행하지 않아요.",
    ],
  );
  assert.deepEqual(textsOf(byTag(card, "button")), ["확인했어요"]);
  absent(
    listOf(
      action({ status: "UNKNOWN", acknowledgedAt: "2026-12-01T00:00:00Z" }),
    ),
    "approval-list",
  );
});

test("금융 줄은 주문 요약을 보이고 원래 인자를 보이지 않는다", () => {
  const order = cardOf(
    financialAction(0, {
      financial: financial({
        normalization: [
          { field: "orderType", before: null, after: "MARKET" },
          { field: "symbol", before: "testco", after: "TESTCO" },
        ],
      }),
    }),
  );
  const summary = only(order, "approval-financial");
  includes(summary, [
    "계좌 순번",
    "7",
    "TESTCO (US)",
    "매수",
    "시장가",
    "12.5 USD",
    "입력을 이렇게 바꿨어요",
    "orderType: 없음 → MARKET",
    "symbol: testco → TESTCO",
  ]);
  assert.ok(!textOf(summary).includes("주문 번호"));
  absent(order, "approval-args", "approval-financial-unavailable");
  enabled(order, "approval-approve");

  const cancel = cardOf(
    financialAction(0, {
      toolName: "cancel_order",
      financial: financial({
        operation: "CANCEL",
        orderId: "ORDER-1",
        orderAmount: null,
        quantity: "3",
        price: "9.75",
        orderType: "LIMIT",
        side: "SELL",
      }),
    }),
  );
  includes(only(cancel, "approval-financial"), [
    "주문 취소",
    "ORDER-1",
    "매도",
    "지정가",
    "3주",
    "9.75 USD",
  ]);

  const conditional = cardOf(
    financialAction(0, {
      toolName: "cancel_conditional_order",
      financial: null,
      display: {
        available: true,
        title: "조건주문 취소",
        scope: [{ label: "계좌", value: "7" }],
        rows: [{ label: "목표 수익률 (%)", value: "3.5" }],
        notices: [
          {
            tone: "warning",
            text: "취소하면 토스가 이 조건을 더 감시하지 않아요",
          },
        ],
      },
    }),
  );
  includes(only(conditional, "approval-prepared-display"), [
    "조건주문 취소",
    "계좌",
    "7",
    "3.5",
    "더 감시하지 않아요",
  ]);
  only(conditional, "approval-approve");
  only(conditional, "approval-reject");
});

test("요약을 열지 못한 금융과 주문서 줄은 거절만 남기고, 실행 중이면 상태만 보인다", () => {
  for (const [row, what] of [
    [
      financialAction(0, {
        toolName: "cancel_conditional_order",
        financial: null,
        display: { available: false },
      }),
      "주문 내용을",
    ],
    [
      financialAction(0, { financial: financial({ available: false }) }),
      "주문 내용을",
    ],
    [financialAction(0, { financial: null }), "주문 내용을"],
    [
      checkoutAction({ checkout: checkout({ available: false }) }),
      "주문서 내용을",
    ],
  ] as const) {
    const card = cardOf(row);
    assert.equal(
      textOf(only(card, "approval-financial-unavailable")),
      `${what} 열지 못해 승인할 수 없어요. 그만두기만 할 수 있어요.`,
    );
    absent(
      card,
      "approval-financial",
      "approval-checkout",
      "approval-args",
      "approval-approve",
    );
    enabled(card, "approval-reject");
  }
  const executing = cardOf(
    financialAction(0, {
      status: "EXECUTING",
      financial: financial({ available: false }),
    }),
  );
  includes(executing, ["실행하는 중이에요"]);
  absent(
    executing,
    "approval-financial",
    "approval-financial-unavailable",
    "approval-args",
  );
});

test("주문서 줄은 상품과 금액, 지역 추가 배송비 별도를 보이고 배송지와 결제 수단 칸이 없다", () => {
  const card = cardOf(checkoutAction());
  const summary = only(card, "approval-checkout");
  includes(summary, [
    "합성 상품",
    "합성몰",
    "옵션 · 색",
    "검정",
    "2개",
    "22,000원",
  ]);
  includes(only(card, "approval-checkout-shipping"), [
    "3,000원 (지역 추가 배송비 별도)",
  ]);
  assert.equal(textOf(only(card, "approval-checkout-total")), "25,000원");
  assert.equal(textOf(only(card, "approval-checkout-title")), "합성 상품");
  assert.ok(!textOf(summary).includes("배송지"));
  assert.ok(!textOf(summary).includes("결제 수단"));
  includes(only(card, "approval-checkout-band"), ["결제는 직접 해 주세요"]);
  absent(card, "approval-args");
  enabled(card, "approval-approve");
});

test("금융 줄과 주문서 줄은 값이 없는 칸을 이름표까지 빼고 대상과 금액은 남긴다", () => {
  const order = cardOf(
    financialAction(0, {
      financial: financial({ accountSeq: null, orderType: null }),
    }),
  );
  const summary = only(order, "approval-financial");
  assert.deepEqual(names(summary), ["동작", "종목", "방향", "금액"]);
  assert.deepEqual(values(summary), [
    "주문",
    "TESTCO (US)",
    "매수",
    "12.5 USD",
  ]);
  enabled(order, "approval-approve");

  const purchase = cardOf(
    checkoutAction({ checkout: checkout({ store: null, quantity: null }) }),
  );
  const body = only(purchase, "approval-checkout");
  assert.deepEqual(names(body), ["옵션 · 색", "상품 금액", "배송비"]);
  assert.deepEqual(values(body), [
    "검정",
    "22,000원",
    "3,000원 (지역 추가 배송비 별도)",
  ]);
  assert.equal(textOf(only(body, "approval-checkout-title")), "합성 상품");
  assert.equal(textOf(only(body, "approval-checkout-total")), "25,000원");
});

test("승인 단추의 글은 줄의 종류를 따르고, 허락 값이 켜진 옛 줄에도 단추는 둘뿐이다", () => {
  const purchase = cardOf(checkoutAction());
  assert.deepEqual(textsOf(byTag(purchase, "button")), [
    "그만두기",
    "주문서까지 채우기",
  ]);
  const order = cardOf(financialAction(0));
  assert.equal(textOf(only(order, "approval-approve")), "매수 주문 넣기");
  enabled(order, "approval-approve");
  absent(order, "approval-checkout-band");
  assert.ok(!textOf(order).includes("결제는 직접"));
  assert.deepEqual(
    textsOf(
      byTag(
        cardOf(action({ grantAllowed: true, conversationGrantAllowed: true })),
        "button",
      ),
    ),
    ["그만두기", "승인"],
  );
});

test("같은 도구로 기다리는 줄만 묶고 실행 중이거나 도구 이름이 없는 줄은 한 장씩 둔다", () => {
  const list = only(
    listOf(
      ...LABELS.map((name, index) => labelAction(index, name)),
      action({ title: "메모 쓰기" }),
      labelAction(5, "영수증", { status: "EXECUTING" }),
      labelAction(6, "뉴스레터", { toolName: null }),
      labelAction(7, "학교", { toolName: null }),
    ),
    "approval-list",
  );
  const group = only(list, "approval-group");
  assert.equal(group.attrs["data-count"], "4");
  includes(group, ["라벨 만들기", "4건"]);
  assert.equal(
    list.children.filter(
      (child) =>
        typeof child !== "string" &&
        child.attrs["data-testid"] === "approval-card",
    ).length,
    4,
  );
  assert.deepEqual(
    byTestId(group, "approval-card").map((card) => values(card)[0]),
    LABELS,
  );
});

test("모두 승인하면 안 되는 줄이 섞인 묶음에는 펼쳐도 모두 승인이 없다", () => {
  const group = (overrides: Loose) =>
    only(
      listOf(labelAction(0, "업무"), labelAction(1, "가족", overrides)),
      "approval-group",
    );
  assert.equal(
    textOf(only(group({}), "approval-approve-all")),
    "2건 모두 승인",
  );
  for (const overrides of [
    { grantAllowed: false },
    { risk: "DESTRUCTIVE" },
    { risk: null },
    { hiddenArgs: true },
  ]) {
    const mixed = group(overrides);
    assert.equal(byTestId(mixed, "approval-card").length, 2);
    absent(mixed, "approval-approve-all");
  }
});
