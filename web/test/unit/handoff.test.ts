import assert from "node:assert/strict";
import { test } from "node:test";
import {
  HANDOFF_NEEDS,
  HANDOFF_TEXT,
  handoffCloseSends,
  handoffActions,
  opensScreen,
  handoffDoneText,
  handoffDoneHint,
  inChatHandoff,
  handoffKey,
  handoffsInOrder,
  newHandoffs,
  safeHandoff,
  safeHandoffClose,
  safeHandoffCloseSite,
  watchHandoffScreen,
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
  guide: null,
  siteName: null,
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
  const stuck = {
    ...row,
    need: "UNEXPECTED_PAGE",
    note: "구매하기 단추를 찾지 못했어요",
  };
  assert.equal(safeHandoff(stuck)?.note, "구매하기 단추를 찾지 못했어요");
  assert.equal(safeHandoff({ ...stuck, note: "  " })?.note, undefined);
  assert.equal(safeHandoff({ ...stuck, note: 3 })?.note, undefined);
  // 만료돼 새로 띄운 인증 화면 표시는 참일 때만 남고 확인 안내를 바꾸지 않는다.
  const again = safeHandoff({ ...stuck, reopened: true });
  assert.equal(again?.reopened, true);
  assert.equal(again?.note, stuck.note);
  for (const reopened of [false, "true", undefined])
    assert.equal(safeHandoff({ ...stuck, reopened })?.reopened, undefined);
});

test("비서가 결제를 이미 보냈다는 표시는 참일 때만 남고, 없으면 결제 전 안내를 그대로 쓴다", () => {
  const payment = { ...row, need: "PAYMENT" };
  assert.equal(
    safeHandoff({ ...payment, paymentSent: true })?.paymentSent,
    true,
  );
  for (const paymentSent of [false, "true", undefined])
    assert.equal(
      safeHandoff({ ...payment, paymentSent })?.paymentSent,
      undefined,
    );
});

test("앞서 보낸 인증 요청이 갔는지 모른다는 표시는 참일 때만 남고 비서의 한 줄을 바꾸지 않는다", () => {
  const stuck = { ...row, need: "UNEXPECTED_PAGE", note: "진행하지 못했어요" };
  const unsure = safeHandoff({ ...stuck, authUnconfirmed: true });
  assert.equal(unsure?.authUnconfirmed, true);
  assert.equal(unsure?.note, stuck.note);
  for (const authUnconfirmed of [false, "true", undefined])
    assert.equal(
      safeHandoff({ ...stuck, authUnconfirmed })?.authUnconfirmed,
      undefined,
    );
});

test("비서 글과 서버가 정한 사이트 이름은 글이면 받고, 비었거나 글이 아니면 null 이다", () => {
  /** 웹 서버의 넘기기 목록이 두 칸을 버리면 넘겨받은 화면에 비서 글과 사이트 이름이 닿지 않아 깨진다(handoff-screen 스펙 REQ7, REQ11). */
  const login = safeHandoff({
    ...row,
    need: "LOGIN",
    guide: " 인증 번호를 넣어 주세요 ",
    siteName: "쿠팡",
  });
  assert.equal(login?.guide, "인증 번호를 넣어 주세요");
  assert.equal(login?.siteName, "쿠팡");
  const empty = safeHandoff({ ...row, guide: null, siteName: "  " });
  assert.equal(empty?.guide, null);
  assert.equal(empty?.siteName, null);
  assert.equal(safeHandoff({ ...row, guide: 3 })?.guide, null);
  assert.equal(safeHandoff({ ...row, siteName: 3 })?.siteName, null);
  assert.equal(
    safeHandoff({ ...row, guide: "가".repeat(200) })?.guide?.length,
    80,
  );
});

test("사이트 이름은 서버처럼 코드 포인트 100개로 자르고 이모지 같은 글자를 반으로 자르지 않는다", () => {
  /** 계약 HandoffView.siteName 의 maxLength 100 과 서버 자르기가 같은 단위여야 서버가 남긴 이름을 웹이 다시 깎지 않는다. */
  const emoji = "😀".repeat(120);
  assert.equal(
    safeHandoff({ ...row, siteName: emoji })?.siteName,
    "😀".repeat(100),
  );
  assert.equal(
    safeHandoff({ ...row, siteName: "가".repeat(100) })?.siteName,
    "가".repeat(100),
  );
});

test("봇 탐지와 예상 밖 화면 줄도 카드로 읽고 정해 둔 제목을 쓴다", () => {
  assert.equal(safeHandoff({ ...row, need: "BOT_CHECK" })?.need, "BOT_CHECK");
  assert.equal(
    safeHandoff({ ...row, need: "UNEXPECTED_PAGE" })?.need,
    "UNEXPECTED_PAGE",
  );
  assert.equal(safeHandoff({ ...row, need: "bot_check" }), null);
  assert.equal(HANDOFF_TEXT.BOT_CHECK.title, "사람 확인이 떴어요");
  assert.equal(HANDOFF_TEXT.UNEXPECTED_PAGE.title, "화면을 넘겼어요");
});

test("결제 넘기기는 두 금액을 읽고, 탭 번호가 비어 온 줄도 카드로 읽는다", () => {
  const payment = safeHandoff({
    ...row,
    need: "PAYMENT",
    finalAmountKrw: 23000,
    expectedTotalKrw: 23000,
  });
  assert.equal(payment?.finalAmountKrw, 23000);
  assert.equal(payment?.expectedTotalKrw, 23000);
  assert.equal(
    safeHandoff({ ...row, need: "PAYMENT", finalAmountKrw: "23000" })
      ?.finalAmountKrw,
    null,
  );
  const lost = safeHandoff({ ...row, need: "TAB_CHECK", tab: null });
  assert.equal(lost?.tab, null);
  assert.equal(
    safeHandoff({ ...row, need: "LOGIN", tab: null })?.need,
    "LOGIN",
  );
});

test("단계마다 카드 제목과 「다 했어요」 글이 있고 사람 화면의 글은 이어 가 달라는 말로 끝난다", () => {
  for (const need of HANDOFF_NEEDS) {
    // 카드는 갈 곳(「내 브라우저」)이 아니라 무엇이 떴는지를 말한다(사용자 결정 2026-12-16)
    assert.ok(!HANDOFF_TEXT[need].title.includes("내 브라우저"));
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

const view = (url: string, attached = false) => ({ url, attached });

test("딸린 창이 아닌 첫 화면의 주소를 기준으로 삼고, 딸린 창이 먼저 오면 기준을 잡지 않고 기다린다", () => {
  assert.deepEqual(
    watchHandoffScreen(
      { phase: "waiting" },
      view("https://nid.example/login#top"),
    ),
    {
      state: { phase: "watching", base: "https://nid.example/login" },
      changed: false,
    },
  );
  assert.deepEqual(
    watchHandoffScreen(
      { phase: "waiting" },
      view("https://sso.example/popup", true),
    ),
    {
      state: { phase: "waiting" },
      changed: false,
    },
  );
});

test("넘긴 화면의 주소가 기준과 다르면 바뀐 것이고, # 뒤만 다르거나 딸린 창이 뜬 것이면 바뀐 것이 아니다", () => {
  const watching = {
    phase: "watching",
    base: "https://nid.example/login",
  } as const;
  assert.equal(
    watchHandoffScreen(watching, view("https://nid.example/login")).changed,
    false,
  );
  assert.equal(
    watchHandoffScreen(watching, view("https://nid.example/login#step2"))
      .changed,
    false,
  );
  assert.equal(
    watchHandoffScreen(watching, view("https://shop.example/list")).changed,
    true,
  );
  assert.equal(
    watchHandoffScreen(watching, view("https://sso.example/popup", true))
      .changed,
    false,
  );
  assert.deepEqual(
    watchHandoffScreen(watching, view("https://shop.example/list")).state,
    watching,
  );
});

test("처음 읽은 번호에 없는 넘기기만 새 넘기기로 보고 받은 순서를 지킨다", () => {
  const first = { ...row, handoffId: "a" } as Handoff;
  const second = { ...row, handoffId: "b" } as Handoff;
  const third = { ...row, handoffId: "c" } as Handoff;
  assert.deepEqual(
    newHandoffs(new Set([handoffKey(second)]), [third, second, first]),
    [third, first],
  );
  assert.deepEqual(newHandoffs(new Set([handoffKey(first)]), [first]), []);
});

test("같은 카드라도 넘긴 시각이 새로 적히면 다시 펼칠 새 넘기기로 본다", () => {
  const card = {
    ...row,
    handoffId: "a",
    createdAt: "2026-12-03T00:00:00Z",
  } as Handoff;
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
    (value) =>
      value !== "PAYMENT" &&
      value !== "PAYMENT_AUTH" &&
      value !== "HUMAN_BROWSER",
  )) {
    assert.deepEqual(handoffActions(need), [
      { label: "다 했어요", outcome: "DONE" },
      { label: "그만할래요", outcome: "STOP" },
    ]);
    assert.ok(handoffDoneHint(need).includes("「다 했어요」"));
    assert.ok(handoffDoneHint(need).includes("「그만할래요」"));
  }
  assert.ok(handoffDoneHint("PAYMENT").includes("「사지 않을래요」"));
});

test("비서가 결제를 이미 보낸 결제 카드는 결제 인증 카드와 같은 단추를 쓰고, 사지 않겠다는 안내 대신 결과를 내역으로 확인한다고 알린다", () => {
  assert.deepEqual(
    handoffActions("PAYMENT", true),
    handoffActions("PAYMENT_AUTH"),
  );
  assert.equal(
    handoffDoneHint("PAYMENT", true),
    "결제 결과는 주문 내역으로 확인해 알려 드려요.",
  );
});

test("다른 카드를 사람이 처리하는 동안 멈춘 일의 카드는 화면을 열지 않고 「다 했어요」 와 「그만할래요」 만 둔다", () => {
  assert.deepEqual(handoffActions("HUMAN_BROWSER"), [
    { label: "다 했어요", outcome: "DONE" },
    { label: "그만할래요", outcome: "STOP" },
  ]);
  assert.equal(opensScreen("HUMAN_BROWSER"), false);
  assert.equal(opensScreen("LOGIN"), true);
});

test("이어 가는 글은 그 카드의 사이트 이름을 앞에 두고 다른 일은 그대로 두라고 끝낸다", () => {
  const naver = {
    ...row,
    connectorTitle: "네이버 쇼핑",
    need: "LOGIN",
  } as Handoff;
  for (const need of ["LOGIN", "PAYMENT"] as const) {
    const text = handoffDoneText({ ...naver, need });
    assert.ok(text.startsWith("[네이버 쇼핑] "), text);
    assert.ok(text.endsWith("다른 일은 그대로 두세요."), text);
  }
  for (const need of HANDOFF_NEEDS)
    assert.ok(
      handoffDoneText({ ...naver, need }).includes(HANDOFF_TEXT[need].done),
    );
  // Control Plane 이 낸 로그인 카드는 플러그인 이름이 같아 서버가 준 사이트 이름을 쓴다.
  assert.ok(handoffDoneText(naver, "네이버").startsWith("[네이버] "));
  assert.equal(
    safeHandoffCloseSite({ result: "CONTINUE", siteName: " 네이버 " }),
    "네이버",
  );
  assert.equal(
    safeHandoffCloseSite({ result: "CONTINUE", siteName: " " }),
    null,
  );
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
    (["CONTINUE", "STOPPED", "UNAVAILABLE", "ALREADY_CLOSED"] as const).map(
      handoffCloseSends,
    ),
    [true, false, false, false],
  );
});

test("사람이 브라우저를 쓰는 중 넘기기는 탭 없이도 카드로 읽는다", () => {
  const held = safeHandoff({ ...row, need: "HUMAN_BROWSER", tab: null });
  assert.equal(held?.tab, null);
  assert.equal(held?.need, "HUMAN_BROWSER");
});

test("화면 조작이 멈춘 카드의 「다 했어요」 는 사람이 마지막 단추를 눌렀다고 알려 다시 누르지 않게 한다", () => {
  assert.equal(HANDOFF_TEXT.HUMAN_STEP.title, "마지막 단추 앞에서 멈췄어요");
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
  assert.equal(inChatHandoff("SIMPLE_AUTH"), true);
  assert.equal(inChatHandoff("CAPTCHA"), false);
  assert.equal(
    HANDOFF_TEXT.CONNECTION.done,
    "연결을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.",
  );
});

test("닫힌 로그인 카드의 이유와 새 카드 번호를 보존한다", () => {
  const closed = {
    ...row,
    closedReason: "REPLACED",
    replacementId: row.handoffId,
  };
  assert.deepEqual(safeHandoff(closed), closed);
  for (const closedReason of ["DONE", "STOPPED"])
    assert.equal(
      safeHandoff({ ...closed, closedReason })?.closedReason,
      closedReason,
    );
  // 모르는 까닭으로 닫힌 카드는 열린 카드로 되살리지 않고 버린다
  assert.equal(safeHandoff({ ...closed, closedReason: "OTHER" }), null);
  assert.equal(
    safeHandoff({ ...closed, closedReason: null })?.closedReason,
    null,
  );
});

test("서버가 최신 것부터 준 넘기기를 만든 차례로 놓고, 시각이 같으면 먼저 만든 것이 위다", () => {
  const rows = [
    { id: "지금", createdAt: "2026-12-24T03:00:00Z" },
    { id: "같은 시각 뒤", createdAt: "2026-12-24T01:00:00Z" },
    { id: "같은 시각 앞", createdAt: "2026-12-24T01:00:00Z" },
    { id: "소수 초", createdAt: "2026-12-24T00:59:59.900Z" },
  ];
  assert.deepEqual(
    handoffsInOrder(rows).map((row) => row.id),
    ["소수 초", "같은 시각 앞", "같은 시각 뒤", "지금"],
  );
});
