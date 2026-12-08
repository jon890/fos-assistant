import assert from "node:assert/strict";
import { test } from "node:test";
import {
  HANDOFF_NEEDS,
  HANDOFF_TEXT,
  handoffCloseSends,
  handoffActions,
  handoffDoneText,
  handoffBrowserHref,
  handoffDoneHint,
  giveBackSends,
  inChatHandoff,
  HUMAN_BROWSER_DONE,
  handoffKey,
  newHandoffs,
  rebaseHandoffWatch,
  safeHandoff,
  safeHandoffClose,
  safeHandoffCloseSite,
  watchHandoffTab,
  type Handoff,
} from "../../src/lib/handoff.ts";

const row = {
  handoffId: "0190f5b4-0000-7000-8000-000000000001",
  connectorId: "naver-shopping",
  connectorTitle: "네이버 쇼핑",
  need: "LOGIN",
  tab: "ABCDEF0123456789",
  createdAt: "2026-11-10T00:00:00Z",
  finalAmountKrw: null,
  expectedTotalKrw: null,
};

test("계약대로 온 줄만 카드로 읽고, 단계 밖이나 탭 모양 밖이면 버린다", () => {
  assert.deepEqual(safeHandoff(row), row);
  assert.equal(safeHandoff({ ...row, need: "payment" }), null);
  assert.equal(safeHandoff({ ...row, tab: "../json/close" }), null);
  assert.equal(safeHandoff({ ...row, connectorTitle: 3 }), null);
  assert.equal(safeHandoff(null), null);
  assert.equal(safeHandoff([row]), null);
});

test("카드에 보일 한 줄은 글이면 받고 빈 글이나 글이 아니면 버린다", () => {
  const stuck = { ...row, need: "UNEXPECTED_PAGE", note: "구매하기 단추를 찾지 못했어요" };
  assert.equal(safeHandoff(stuck)?.note, "구매하기 단추를 찾지 못했어요");
  assert.equal(safeHandoff({ ...stuck, note: "  " })?.note, undefined);
  assert.equal(safeHandoff({ ...stuck, note: 3 })?.note, undefined);
});

test("봇 탐지와 예상 밖 화면 줄도 카드로 읽고 정해 둔 제목을 쓴다", () => {
  assert.equal(safeHandoff({ ...row, need: "BOT_CHECK" })?.need, "BOT_CHECK");
  assert.equal(
    safeHandoff({ ...row, need: "UNEXPECTED_PAGE" })?.need,
    "UNEXPECTED_PAGE",
  );
  assert.equal(safeHandoff({ ...row, need: "bot_check" }), null);
  assert.equal(
    HANDOFF_TEXT.BOT_CHECK.title,
    "「내 브라우저」에서 자동 접속 확인을 풀어 주세요",
  );
  assert.equal(
    HANDOFF_TEXT.UNEXPECTED_PAGE.title,
    "「내 브라우저」에서 화면을 확인해 주세요",
  );
});

test("결제 넘기기는 두 금액을 읽고, 탭 확인만 탭 없이 오며 탭 없는 화면으로 간다", () => {
  const payment = safeHandoff({ ...row, need: "PAYMENT", finalAmountKrw: 23000, expectedTotalKrw: 23000 });
  assert.equal(payment?.finalAmountKrw, 23000);
  assert.equal(payment?.expectedTotalKrw, 23000);
  assert.equal(safeHandoff({ ...row, need: "PAYMENT", finalAmountKrw: "23000" })?.finalAmountKrw, null);
  assert.equal(HANDOFF_TEXT.PAYMENT.title, "「내 브라우저」에서 결제해 주세요");
  assert.equal(HANDOFF_TEXT.PAYMENT.done, "「내 브라우저」에서 결제를 마쳤어요. 주문을 확인해 주세요.");
  assert.equal(HANDOFF_TEXT.TAB_CHECK.title, "「내 브라우저」에 열린 탭을 확인해 주세요");
  const lost = safeHandoff({ ...row, need: "TAB_CHECK", tab: null });
  assert.equal(lost?.tab, null);
  assert.equal(handoffBrowserHref(lost!), "/browser");
  assert.equal(safeHandoff({ ...row, need: "LOGIN", tab: null }), null);
  assert.deepEqual(watchHandoffTab({ phase: "waiting" }, null, [{ id: "A", url: "https://example.com" }]), {
    state: { phase: "off" },
    changed: false,
  });
});

test("「내 브라우저 열기」 는 그 탭을 고른 채 내 브라우저 화면으로 간다", () => {
  const handoff = safeHandoff(row)!;
  assert.equal(handoffBrowserHref(handoff), "/browser?tab=ABCDEF0123456789");
});

test("단계마다 카드 제목과 「다 했어요」 글이 있고 사람 화면의 글은 이어 가 달라는 말로 끝난다", () => {
  for (const need of HANDOFF_NEEDS) {
    // 연결 카드는 「내 브라우저」 를 쓰지 않는다
    if (need !== "CONNECTION")
      assert.ok(HANDOFF_TEXT[need].title.startsWith("「내 브라우저」"));
    if (
      need === "PAYMENT" ||
      need === "PAYMENT_AUTH" ||
      need === "TAB_CHECK" ||
      need === "HUMAN_STEP"
    )
      continue;
    assert.ok(
      HANDOFF_TEXT[need].done.endsWith("멈춘 단계부터 이어서 해 주세요."),
    );
  }
});

const TAB = "ABCDEF0123456789";
const tabs = (url: string) => [
  { id: "OTHER", url: "https://example.com/other" },
  { id: TAB, url },
];

test("첫 탭 목록에 넘긴 탭이 있으면 그 주소를 기준으로 삼고, 없으면 더 묻지 않는다", () => {
  assert.deepEqual(watchHandoffTab({ phase: "waiting" }, TAB, tabs("https://nid.example/login#top")), {
    state: { phase: "watching", base: "https://nid.example/login" },
    changed: false,
  });
  assert.deepEqual(watchHandoffTab({ phase: "waiting" }, TAB, [{ id: "OTHER", url: "https://example.com" }]), {
    state: { phase: "off" },
    changed: false,
  });
});

test("넘긴 탭의 주소가 기준과 다르거나 탭이 닫히면 묻고, # 뒤만 다르면 묻지 않는다", () => {
  const watching = { phase: "watching", base: "https://nid.example/login" } as const;
  assert.equal(watchHandoffTab(watching, TAB, tabs("https://nid.example/login")).changed, false);
  assert.equal(watchHandoffTab(watching, TAB, tabs("https://nid.example/login#step2")).changed, false);
  assert.equal(watchHandoffTab(watching, TAB, tabs("https://shop.example/list")).changed, true);
  assert.equal(watchHandoffTab(watching, TAB, [{ id: "OTHER", url: "https://nid.example/login" }]).changed, true);
  assert.deepEqual(watchHandoffTab(watching, TAB, tabs("https://shop.example/list")).state, watching);
});

test("묻지 않기로 한 상태는 무엇을 받아도 그대로다", () => {
  assert.deepEqual(watchHandoffTab({ phase: "off" }, TAB, tabs("https://shop.example")), {
    state: { phase: "off" },
    changed: false,
  });
});

test("「아직이에요」 는 지금 주소를 새 기준으로 삼고, 넘긴 탭이 없으면 더 묻지 않는다", () => {
  assert.deepEqual(rebaseHandoffWatch(TAB, tabs("https://nid.example/otp#a")), {
    phase: "watching",
    base: "https://nid.example/otp",
  });
  assert.deepEqual(rebaseHandoffWatch(TAB, []), { phase: "off" });
});

test("처음 읽은 번호에 없는 넘기기만 새 넘기기로 보고 받은 순서를 지킨다", () => {
  const first = { ...row, handoffId: "a" } as Handoff;
  const second = { ...row, handoffId: "b" } as Handoff;
  const third = { ...row, handoffId: "c" } as Handoff;
  assert.deepEqual(newHandoffs(new Set([handoffKey(second)]), [third, second, first]), [third, first]);
  assert.deepEqual(newHandoffs(new Set([handoffKey(first)]), [first]), []);
});

test("같은 카드라도 넘긴 시각이 새로 적히면 다시 펼칠 새 넘기기로 본다", () => {
  const card = { ...row, handoffId: "a", createdAt: "2026-12-03T00:00:00Z" } as Handoff;
  const again = { ...card, createdAt: "2026-12-03T00:05:00Z" } as Handoff;
  assert.deepEqual(newHandoffs(new Set([handoffKey(card)]), [again]), [again]);
});

test("결제 카드는 「결제했어요」 와 「사지 않을래요」, 결제 인증 카드는 「인증을 마쳤어요」 와 「인증하지 않을래요」, 다른 카드는 「다 했어요」 와 「그만할래요」 이고 단추마다 닫는 뜻이 있다", () => {
  assert.deepEqual(handoffActions("PAYMENT"), [
    { label: "결제했어요", outcome: "DONE" },
    { label: "사지 않을래요", outcome: "STOP" },
  ]);
  assert.deepEqual(handoffActions("PAYMENT_AUTH"), [
    { label: "인증을 마쳤어요", outcome: "DONE" },
    { label: "인증하지 않을래요", outcome: "STOP" },
  ]);
  assert.ok(handoffDoneHint("PAYMENT_AUTH").includes("「인증하지 않을래요」"));
  for (const need of HANDOFF_NEEDS.filter(
    (value) => value !== "PAYMENT" && value !== "PAYMENT_AUTH",
  )) {
    assert.deepEqual(handoffActions(need), [
      { label: "다 했어요", outcome: "DONE" },
      { label: "그만할래요", outcome: "STOP" },
    ]);
    assert.equal(handoffDoneHint(need), "마친 뒤 「다 했어요」를, 그만둘 거면 「그만할래요」를 눌러 주세요.");
  }
  assert.ok(handoffDoneHint("PAYMENT").includes("「사지 않을래요」"));
});


test("이어 가는 글은 그 카드의 사이트 이름을 앞에 두고 다른 일은 그대로 두라고 끝낸다", () => {
  const naver = { ...row, connectorTitle: "네이버 쇼핑", need: "LOGIN" } as Handoff;
  assert.equal(
    handoffDoneText(naver),
    "[네이버 쇼핑] 「내 브라우저」에서 로그인을 마쳤어요. 멈춘 단계부터 이어서 해 주세요. 다른 일은 그대로 두세요.",
  );
  assert.equal(
    handoffDoneText({ ...naver, need: "PAYMENT" }),
    "[네이버 쇼핑] 「내 브라우저」에서 결제를 마쳤어요. 주문을 확인해 주세요. 다른 일은 그대로 두세요.",
  );
  for (const need of HANDOFF_NEEDS)
    assert.ok(handoffDoneText({ ...naver, need }).includes(HANDOFF_TEXT[need].done));
  // Control Plane 이 낸 로그인 카드는 플러그인 이름이 같아 서버가 준 사이트 이름을 쓴다.
  assert.ok(handoffDoneText(naver, "네이버").startsWith("[네이버] "));
  assert.equal(safeHandoffCloseSite({ result: "CONTINUE", siteName: " 네이버 " }), "네이버");
  assert.equal(safeHandoffCloseSite({ result: "CONTINUE", siteName: " " }), null);
  assert.equal(safeHandoffCloseSite({ result: "CONTINUE" }), null);
});


test("닫기 답은 계약 안의 값만 읽고, 처음 닫은 이어 가기만 글을 보낸다. 그만두기는 서버의 알림 줄만 남는다", () => {
  assert.equal(safeHandoffClose({ result: "CONTINUE" }), "CONTINUE");
  assert.equal(safeHandoffClose({ result: "RESUMED" }), "RESUMED");
  assert.equal(handoffCloseSends("RESUMED"), false);
  assert.equal(safeHandoffClose({ result: "CONNECTED" }), "CONNECTED");
  assert.equal(handoffCloseSends("CONNECTED"), false);
  assert.equal(safeHandoffClose({ result: "DONE" }), null);
  assert.equal(safeHandoffClose(null), null);
  assert.equal(safeHandoffClose([]), null);
  assert.deepEqual(
    (["CONTINUE", "STOPPED", "UNAVAILABLE", "ALREADY_CLOSED"] as const).map(handoffCloseSends),
    [true, false, false, false],
  );
});


test("사람이 브라우저를 쓰는 중 넘기기는 탭 없이도 카드로 읽고, 다른 사람 화면은 탭 없이 오면 버린다", () => {
  const held = safeHandoff({ ...row, need: "HUMAN_BROWSER", tab: null });
  assert.equal(held?.tab, null);
  assert.equal(held?.need, "HUMAN_BROWSER");
  assert.equal(safeHandoff({ ...row, need: "LOGIN", tab: null }), null);
  assert.equal(HANDOFF_TEXT.HUMAN_BROWSER.done, HUMAN_BROWSER_DONE);
  assert.equal(handoffBrowserHref(held!), "/browser");
});

test("돌려주기는 결제 밖의 열린 넘기기가 있을 때만 글을 보낸다", () => {
  const card = (need: string) => safeHandoff({ ...row, need })!;
  assert.equal(giveBackSends([]), false);
  assert.equal(giveBackSends([card("PAYMENT")]), false);
  assert.equal(giveBackSends([card("PAYMENT_AUTH")]), false);
  assert.equal(giveBackSends([card("PAYMENT"), card("HUMAN_BROWSER")]), true);
  assert.equal(giveBackSends([card("LOGIN")]), true);
});

test("화면 조작이 멈춘 카드의 「다 했어요」 는 사람이 마지막 단추를 눌렀다고 알려 다시 누르지 않게 한다", () => {
  assert.equal(
    HANDOFF_TEXT.HUMAN_STEP.title,
    "「내 브라우저」에서 마지막 단계를 직접 해 주세요",
  );
  assert.ok(HANDOFF_TEXT.HUMAN_STEP.done.includes("직접 눌렀어요"));
  assert.ok(safeHandoff({ ...row, need: "HUMAN_STEP" }));
});


test("연결 넘기기는 탭 없이 받고 로그인과 함께 답 아래 카드로 그린다", () => {
  const row = {
    handoffId: "0190f5b4-0000-7000-8000-0000000000c1",
    connectorId: "career",
    connectorTitle: "커리어",
    need: "CONNECTION",
    tab: null,
    createdAt: "2026-12-03T00:00:00Z",
  };
  const connection = safeHandoff(row);
  assert.equal(connection?.need, "CONNECTION");
  assert.equal(connection?.tab, null);
  // 연결 넘기기는 탭을 남기지 않는다. 탭이 오면 다른 단계처럼 모양을 본다
  assert.equal(safeHandoff({ ...row, tab: "../x" }), null);
  assert.equal(inChatHandoff("CONNECTION"), true);
  assert.equal(inChatHandoff("LOGIN"), true);
  assert.equal(inChatHandoff("CAPTCHA"), false);
  assert.equal(
    HANDOFF_TEXT.CONNECTION.done,
    "연결을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.",
  );
});
