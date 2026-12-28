import assert from "node:assert/strict";
import { test } from "node:test";
import {
  handoffSiteName,
  objectParticle,
  stageActions,
  paymentReopened,
  stageGuide,
  stageKind,
  stageLine,
  stageText,
} from "../../src/lib/handoff-stage.ts";
import type { Handoff, HandoffNeed } from "../../src/lib/handoff.ts";

const handoff = (
  need: HandoffNeed,
  connectorTitle = "네이버 쇼핑",
): Handoff => ({
  handoffId: "0190f5b4-0000-7000-8000-000000000001",
  connectorId: "naver-shopping",
  connectorTitle,
  need,
  tab: null,
  createdAt: "2026-12-10T00:00:00Z",
  finalAmountKrw: null,
  expectedTotalKrw: null,
});

test("정해 둔 글은 넘기기 종류마다 설계 표의 글이고 사이트 이름을 앞에 붙인다", () => {
  /** 넘겨받은 화면의 한 줄이 설계 「한 줄의 글」 표와 다르면 이 테스트가 깨진다. */
  const table: [HandoffNeed, string][] = [
    ["CAPTCHA", "네이버에서 그림 글자를 넣어 주세요"],
    ["DEVICE_CHECK", "네이버에서 본인 인증을 마쳐 주세요"],
    ["BOT_CHECK", "네이버에서 사람 확인 칸을 눌러 주세요"],
    ["UNEXPECTED_PAGE", "네이버에서 비서의 설명을 보고 필요한 것을 해 주세요"],
    ["PAYMENT", "네이버에서 결제해 주세요"],
    ["PAYMENT_AUTH", "네이버에서 결제 인증을 마쳐 주세요"],
    ["TAB_CHECK", "네이버에 열린 탭을 확인해 주세요"],
    ["HUMAN_STEP", "네이버에서 마지막 단추를 직접 눌러 주세요"],
    ["HUMAN_BROWSER", "직접 쓰는 동안 비서가 멈췄어요"],
  ];
  for (const [need, text] of table)
    assert.equal(stageText(need, "네이버"), text, need);
});

test("사이트 이름이 없으면 머리 없이 글만 보인다", () => {
  /** Control Plane 이 낸 넘기기(설계 DECISION6)에서 「null 에서」 같은 글이 나오면 깨진다. */
  assert.equal(stageText("HUMAN_STEP", null), "마지막 단추를 직접 눌러 주세요");
  assert.equal(stageText("PAYMENT", null), "결제해 주세요");
  assert.equal(stageText("CAPTCHA", ""), "그림 글자를 넣어 주세요");
});

test("서버가 사이트 이름을 주지 않으면 플러그인 넘기기는 플러그인 이름을, 사람 몫 단추와 사람이 쥔 브라우저 넘기기는 이름 없이 쓴다", () => {
  /** 서버의 siteName 이 없을 때 「에이전트의 브라우저 조작 마지막 단추」 같은 글이 나오면 깨진다(설계 DECISION6). */
  assert.equal(handoffSiteName(handoff("CAPTCHA", "쿠팡")), "쿠팡");
  assert.equal(
    handoffSiteName(handoff("HUMAN_STEP", "에이전트의 브라우저 조작")),
    null,
  );
  assert.equal(
    handoffSiteName(handoff("HUMAN_BROWSER", "에이전트의 브라우저 조작")),
    null,
  );
  assert.equal(
    handoffSiteName({ ...handoff("HUMAN_STEP"), siteName: null }),
    null,
  );
  assert.equal(
    handoffSiteName({ ...handoff("HUMAN_STEP"), siteName: "  " }),
    null,
  );
});

test("서버가 넘기기 응답에 사이트 이름을 주면 정해 둔 글에 그 이름을 쓴다", () => {
  /** Control Plane 이 낸 넘기기의 siteName 을 웹이 버리면 「마지막 단추를 직접 눌러 주세요」 처럼 이름 없는 글로 남아 깨진다(스펙 REQ11). */
  const step = {
    ...handoff("HUMAN_STEP", "에이전트의 브라우저 조작"),
    siteName: "쿠팡",
  };
  assert.equal(handoffSiteName(step), "쿠팡");
  assert.equal(
    stageLine({
      need: "HUMAN_STEP",
      siteName: handoffSiteName(step),
      changed: false,
      doneLabel: "다 했어요",
    }),
    "쿠팡에서 마지막 단추를 직접 눌러 주세요",
  );
  assert.equal(
    handoffSiteName({ ...handoff("HUMAN_BROWSER"), siteName: "네이버" }),
    "네이버",
  );
});

test("비서가 결제를 이미 보낸 화면의 한 줄은 결제하라고 하지 않고, 결제를 보내지 않은 주문서는 그대로 결제하라고 한다", () => {
  const line = (paymentSent: boolean, siteName: string | null = "무신사") =>
    stageLine({
      need: "PAYMENT",
      siteName,
      changed: false,
      doneLabel: "결제했어요",
      paymentSent,
    });
  assert.equal(line(true), "무신사에서 인증 같은 남은 단계를 마쳐 주세요");
  assert.equal(line(true, null), "인증 같은 남은 단계를 마쳐 주세요");
  assert.equal(line(false), "무신사에서 결제해 주세요");
});

test("넘기기 종류의 짧은 이름은 설계 표의 이름이다", () => {
  /** 비서 글 아래 작은 글의 넘기기 종류가 설계 「웹의 비서 글(4번)」 표와 다르면 깨진다. */
  const table: [HandoffNeed, string][] = [
    ["LOGIN", "로그인"],
    ["SIMPLE_AUTH", "간편인증"],
    ["CAPTCHA", "보안 확인"],
    ["DEVICE_CHECK", "본인 인증"],
    ["BOT_CHECK", "사람 확인"],
    ["UNEXPECTED_PAGE", "화면 확인"],
    ["PAYMENT", "결제"],
    ["PAYMENT_AUTH", "결제 인증"],
    ["TAB_CHECK", "탭 확인"],
    ["HUMAN_STEP", "마지막 단추"],
  ];
  for (const [need, kind] of table) assert.equal(stageKind(need), kind, need);
});

test("비서 글은 비었거나 넘긴 화면이 바뀌었으면 보이지 않는다", () => {
  /** 비서 글이 「화면이 바뀌었어요」 글을 가리거나 빈 「비서의 안내」 가 붙으면 깨진다(스펙 REQ6, REQ7). */
  assert.equal(
    stageGuide("인증 번호 6자리를 넣어 주세요", false),
    "인증 번호 6자리를 넣어 주세요",
  );
  assert.equal(stageGuide("  안내  ", false), "안내");
  assert.equal(stageGuide("인증 번호 6자리를 넣어 주세요", true), null);
  assert.equal(stageGuide(null, false), null);
  assert.equal(stageGuide(undefined, false), null);
  assert.equal(stageGuide("   ", false), null);
});

test("넘긴 화면이 바뀌면 왼쪽 단추 이름을 넣은 글로 바뀌고 받침에 맞는 조사를 고른다", () => {
  /** 스펙 REQ6, DECISION33 의 「화면이 바뀌었어요」 글이 단추 이름과 맞지 않으면 깨진다. */
  const changed = (doneLabel: string) =>
    stageLine({
      need: "CAPTCHA",
      siteName: "네이버",
      changed: true,
      doneLabel,
    });
  for (const [label, particle] of [
    ["다 했어요", "를"],
    ["결제했어요", "를"],
    ["인증을 마쳤어요", "를"],
    ["다시 하기", "를"],
    ["확인", "을"],
  ]) {
    const line = changed(label);
    assert.ok(line.endsWith(`${label}${particle} 눌러 주세요`), line);
  }
  assert.equal(objectParticle("OK"), "를");
  assert.equal(
    stageLine({
      need: "CAPTCHA",
      siteName: "네이버",
      changed: false,
      doneLabel: "다 했어요",
    }),
    "네이버에서 그림 글자를 넣어 주세요",
  );
});

test("넘기기 카드에서 연 화면의 두 단추는 카드 단추와 같은 이름이고 왼쪽은 마침, 오른쪽은 그만둠이다", () => {
  /** 스펙 REQ4 와 DECISION13, DECISION24 의 단추 이름과 뜻이 어긋나면 깨진다. */
  assert.deepEqual(stageActions({ kind: "handoff", need: "CAPTCHA" }), [
    { label: "다 했어요", kind: "done" },
    { label: "그만할래요", kind: "stop" },
  ]);
  assert.deepEqual(stageActions({ kind: "handoff", need: "PAYMENT" }), [
    { label: "결제했어요", kind: "done" },
    { label: "사지 않을래요", kind: "stop" },
  ]);
  assert.deepEqual(stageActions({ kind: "handoff", need: "PAYMENT_AUTH" }), [
    { label: "인증을 마쳤어요", kind: "done" },
    { label: "인증하지 않을래요", kind: "stop" },
  ]);
  // 비서가 결제를 이미 보낸 결제 화면도 결제 인증 화면과 같은 단추다
  assert.deepEqual(
    stageActions({ kind: "handoff", need: "PAYMENT", paymentSent: true }),
    stageActions({ kind: "handoff", need: "PAYMENT_AUTH" }),
  );
  assert.deepEqual(stageActions({ kind: "handoff", need: "HUMAN_BROWSER" }), [
    { label: "다 했어요", kind: "done" },
    { label: "그만할래요", kind: "stop" },
  ]);
});

test("로그인 카드에서 연 화면의 왼쪽은 카드의 완료이고 「그만할래요」 는 화면만 접는다", () => {
  /** 스펙 DECISION35 에서 로그인 포기가 넘겨받은 화면으로 새면 깨진다. */
  assert.deepEqual(stageActions({ kind: "login", doneLabel: "다 했어요" }), [
    { label: "다 했어요", kind: "done" },
    { label: "그만할래요", kind: "fold" },
  ]);
});

test("결제 화면을 새로 띄운 넘기기는 그 까닭이 정해 둔 글과 비서 글보다 앞서고, 주소가 바뀌면 「화면이 바뀌었어요」 가 앞선다", () => {
  /** payment-handoff 스펙 DECISION25 의 한 줄 우선순위가 바뀌면 깨진다. */
  const reopened = "결제 화면이 만료돼 새로 띄웠어요";
  assert.equal(paymentReopened({ need: "PAYMENT", note: reopened }), true);
  assert.equal(
    paymentReopened({ need: "PAYMENT_AUTH", note: ` ${reopened} ` }),
    true,
  );
  // 다른 넘기기의 같은 글이나 결제 넘기기의 다른 글은 한 줄에 쓰지 않는다.
  assert.equal(paymentReopened({ need: "CAPTCHA", note: reopened }), false);
  assert.equal(
    paymentReopened({ need: "PAYMENT", note: "인증 뒤에 주문이 확인되면" }),
    false,
  );
  assert.equal(paymentReopened({ need: "PAYMENT" }), false);
  // 다시 누른 인증 화면은 확인 안내가 note 를 써서 따로 온 표시로 안다.
  const confirm = "인증 뒤에 주문이 확인되면 결제 완료로 표시해요.";
  assert.equal(
    paymentReopened({ need: "PAYMENT_AUTH", note: confirm, reopened: true }),
    true,
  );
  assert.equal(paymentReopened({ need: "PAYMENT_AUTH", note: confirm }), false);
  // 다시 연 주문서의 note 는 앞서 닫은 결제의 글이 쓸 수 있다.
  const closed =
    "앞서 「두유」 결제를 마쳤다고 하셨어요. 같은 주문이 아닌지 확인해 주세요.";
  assert.equal(
    paymentReopened({ need: "PAYMENT", note: closed, reopened: true }),
    true,
  );
  assert.equal(paymentReopened({ need: "PAYMENT", note: closed }), false);
  // 비서의 화면 조작이 멈춰 넘긴 주문서도 다시 열면 알린다. 이 넘기기의 글로는 알지 않는다.
  assert.equal(
    paymentReopened({ need: "HUMAN_STEP", note: closed, reopened: true }),
    true,
  );
  assert.equal(paymentReopened({ need: "HUMAN_STEP", note: reopened }), false);
  assert.equal(paymentReopened({ need: "CAPTCHA", reopened: true }), false);
  const line = (changed: boolean) =>
    stageLine({
      need: "PAYMENT",
      siteName: "쿠팡",
      changed,
      doneLabel: "결제했어요",
      reopened: true,
    });
  assert.equal(line(false), reopened);
  assert.equal(
    line(true),
    "화면이 바뀌었어요. 다 마치셨으면 결제했어요를 눌러 주세요",
  );
  assert.equal(stageGuide("결제 단추를 눌러 주세요", false, true), null);
});
