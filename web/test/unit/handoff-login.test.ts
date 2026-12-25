import assert from "node:assert/strict";
import { test } from "node:test";
import {
  LOGIN_STEPS,
  loginCardText,
  loginErrorMessage,
  onPhone,
  pressedWorking,
  rejectedText,
  safeLoginCardState,
  doneSavingText,
  hintText,
  refusedText,
  savingText,
  storedUnusedText,
  unpressedText,
  withRo,
  workingText,
  type LoginCardState,
} from "../../src/lib/handoff-login.ts";
import { wayName } from "../../src/lib/handoff-login-ways.ts";

const STATE: LoginCardState = {
  site: "naver.com",
  siteName: "네이버",
  step: "CREDENTIALS",
  fields: ["username", "password"],
  notice: null,
  unpressed: null,
  hint: null,
  refusedReason: null,
  refusedSite: null,
  tab: "ABC123",
  approval: null,
  providers: [],
  provider: null,
  method: null,
  screen: "secondary",
  codeRequests: [],
  question: null,
  captcha: null,
  consent: null,
  accounts: [],
  working: null,
  siteMessage: null,
  saved: null,
  valueSaving: null,
  humanMethod: null,
  humanTitle: null,
  ways: null,
  choices: [],
};

const ID = "0123456789abcdef";
const PNG = "data:image/png;base64,iVBORw0KGgo=";

const APPROVAL = {
  guide: ["카카오톡 메시지를 확인해 주세요."],
  remaining: 299,
  expired: false,
  actions: [
    {
      id: "0123456789abcdef0123456789abcdef",
      label: "다른 방법으로 인증",
      resend: false,
      use: "OTHER_METHOD" as const,
    },
  ],
  code: null,
  qr: null,
  refresh: null,
  confirm: null,
};

test("사람 할 일 카드의 화면 이름 글과 이어 가기 단추를 받고, 이어 가기 단추는 화면 글 그대로 보이며 금지 쓰임 단추가 오면 카드 상태를 버린다", () => {
  const choice = {
    id: "fedcba9876543210fedcba9876543210",
    label: "기존 계정으로 로그인",
    resend: false,
    use: "CONTINUE",
  };
  const state = safeLoginCardState({
    ...STATE,
    step: "HUMAN",
    humanTitle: "이미 가입한 계정이 있어요",
    choices: [choice],
  });

  assert.equal(state?.humanTitle, "이미 가입한 계정이 있어요");
  assert.deepEqual(state?.choices, [choice]);
  assert.equal(state?.choices[0].label, "기존 계정으로 로그인");
  assert.equal(
    safeLoginCardState({ ...STATE, choices: [{ ...choice, use: "PAYMENT" }] }),
    null,
  );
  assert.deepEqual(safeLoginCardState(STATE)?.choices, []);
});

test("「다 했어요」 를 확인하는 중과 사이트가 까닭 없이 받지 않은 카드를 받아 정해 둔 문구로 보인다", () => {
  const finishing = safeLoginCardState({
    ...STATE,
    step: "WORKING",
    fields: [],
    working: "request",
    hint: "checking",
  });
  const refused = safeLoginCardState({
    ...STATE,
    hint: "not_accepted",
    screen: "primary",
  });

  assert.equal(
    finishing && loginCardText(finishing),
    "로그인을 확인하고 있어요. 끝나면 이어서 할게요.",
  );
  assert.equal(
    refused && hintText(refused),
    "사이트가 로그인을 받지 않았어요. 화면을 열어 확인해 주세요.",
  );
});

test("「다 했어요」 의 확인이 늦게 실패한 카드는 다시 할 일을 알리고, 모르는 안내 값이 와도 카드를 버리지 않는다", () => {
  const late = safeLoginCardState({ ...STATE, hint: "not_done" });
  const unknown = safeLoginCardState({ ...STATE, hint: "later_added" });

  assert.match((late && hintText(late)) ?? "", /아직 로그인이 안 됐어요/);
  assert.deepEqual(unknown, STATE);
  assert.equal(hintText(STATE), null);
});

test("로그인 카드 상태는 계약 안의 단계, 칸, 안내, 탭만 받는다", () => {
  assert.deepEqual(safeLoginCardState(STATE), STATE);
  assert.equal(
    safeLoginCardState({ ...STATE, step: "DONE", notice: "reenter" })?.notice,
    "reenter",
  );
  assert.equal(
    safeLoginCardState({
      ...STATE,
      step: "UNKNOWN",
      fields: [],
      notice: "relogging",
      tab: null,
    })?.notice,
    "relogging",
  );
  assert.deepEqual(
    safeLoginCardState({ ...STATE, tab: null, notice: "saved" }),
    {
      ...STATE,
      tab: null,
      notice: "saved",
    },
  );
  for (const broken of [
    { ...STATE, step: "PASSWORD" },
    { ...STATE, fields: ["username", "otp"] },
    { ...STATE, notice: "re-logging" },
    { ...STATE, notice: "elsewhere" },
    { ...STATE, tab: "../tab" },
    { ...STATE, site: 1 },
    null,
    [],
  ])
    assert.equal(safeLoginCardState(broken), null, JSON.stringify(broken));
});

test("실제 도메인을 보이라는 표시는 참일 때만 카드에 넘긴다", () => {
  const provider = {
    site: "example.org",
    siteName: "example.org",
    name: "모모",
  };
  const confirm = (confirmSite: unknown) =>
    safeLoginCardState({ ...STATE, provider: { ...provider, confirmSite } })
      ?.provider?.confirmSite;
  assert.equal(confirm(true), true);
  assert.equal(confirm("yes"), undefined);
});

test("로그인 카드와 계정 제공자의 파비콘은 제한 안의 PNG 주소만 받는다", () => {
  const provider = {
    site: "example.com",
    siteName: "계정 사이트",
    name: "계정",
  };
  const accepted = safeLoginCardState({
    ...STATE,
    faviconDataUri: PNG,
    provider: { ...provider, faviconDataUri: PNG },
  });
  assert.equal(accepted?.faviconDataUri, PNG);
  assert.equal(accepted?.provider?.faviconDataUri, PNG);
  for (const faviconDataUri of [
    "https://example.com/icon.png",
    "data:image/svg+xml;base64,PHN2Zz4=",
    "data:image/png;base64," + "A".repeat(32_769),
  ]) {
    const kept = safeLoginCardState({
      ...STATE,
      faviconDataUri,
      provider: { ...provider, faviconDataUri },
    });
    assert.equal(kept?.faviconDataUri, undefined);
    assert.deepEqual(kept?.provider, provider);
  }
});

test("공개 이름은 카드와 제공자에서 글일 때만 읽고, 모양이 다르면 카드를 버리지 않고 그 이름만 뺀다", () => {
  const provider = { site: "kakao.com", siteName: "카카오", name: "카카오" };
  const read = safeLoginCardState({
    ...STATE,
    publicSiteName: "NAVER",
    provider: { ...provider, publicSiteName: "Kakao" },
  });
  assert.equal(read?.publicSiteName, "NAVER");
  assert.equal(read?.provider?.publicSiteName, "Kakao");
  for (const publicSiteName of [1, "", null, "가".repeat(254)]) {
    const kept = safeLoginCardState({
      ...STATE,
      publicSiteName,
      provider: { ...provider, publicSiteName },
    });
    assert.equal(kept?.publicSiteName, undefined);
    assert.deepEqual(kept?.provider, provider);
  }
});

test("승인 칸은 안내 3개, 남은 초 0~1800, 단추 4개와 정한 모양의 번호만 받고, 없으면 null 이다", () => {
  const settled = { ...STATE, step: "HUMAN", fields: [], approval: APPROVAL };
  assert.deepEqual(safeLoginCardState(settled)?.approval, APPROVAL);
  const { approval: _omitted, ...withoutApproval } = STATE;
  assert.equal(safeLoginCardState(withoutApproval)?.approval, null);
  assert.deepEqual(
    safeLoginCardState({
      ...settled,
      approval: { ...APPROVAL, remaining: null, expired: true, actions: [] },
    })?.approval,
    { ...APPROVAL, remaining: null, expired: true, actions: [] },
  );
  for (const broken of [
    { ...APPROVAL, guide: ["a", "b", "c", "d"] },
    { ...APPROVAL, guide: ["x".repeat(101)] },
    { ...APPROVAL, remaining: 1801 },
    { ...APPROVAL, remaining: 1.5 },
    { ...APPROVAL, expired: "no" },
    { ...APPROVAL, actions: [{ ...APPROVAL.actions[0], id: "ABCDEF0123" }] },
    { ...APPROVAL, actions: [{ ...APPROVAL.actions[0], id: "abc" }] },
    {
      ...APPROVAL,
      actions: [{ ...APPROVAL.actions[0], label: "x".repeat(81) }],
    },
    { ...APPROVAL, actions: [{ ...APPROVAL.actions[0], use: "APPROVE" }] },
    "approval",
  ])
    assert.equal(
      safeLoginCardState({ ...settled, approval: broken }),
      null,
      JSON.stringify(broken),
    );
});

test("새 단계와 화면 단추 자리를 받고, 자리가 없는 대역 응답이면 카드로 할 수 없는 단계만 큰 화면 단추다", () => {
  assert.equal(
    safeLoginCardState({
      ...STATE,
      step: "JUDGING",
      fields: [],
      screen: "secondary",
    })?.step,
    "JUDGING",
  );
  assert.equal(
    safeLoginCardState({
      ...STATE,
      step: "NOT_LOGIN",
      fields: [],
      screen: "primary",
    })?.screen,
    "primary",
  );
  const { screen: _screen, ...old } = STATE;
  assert.equal(safeLoginCardState(old)?.screen, "secondary");
  assert.equal(
    safeLoginCardState({ ...old, step: "UNKNOWN", fields: [] })?.screen,
    "primary",
  );
  assert.equal(
    safeLoginCardState({ ...old, step: "NOT_LOGIN", fields: [] })?.screen,
    "primary",
  );
  assert.equal(safeLoginCardState({ ...STATE, screen: "big" }), null);
});

test("동의와 계정 고르기 단계를 받고, 서버가 큰 화면 단추로 보내면 그대로 큰 화면 단추다", () => {
  for (const step of ["CONSENT", "ACCOUNT"]) {
    const state = safeLoginCardState({
      ...STATE,
      step,
      fields: [],
      screen: "primary",
    });
    assert.equal(state?.step, step);
    assert.equal(state?.screen, "primary");
  }
});

test("동의 안내와 계정 항목을 계약 모양대로 받고, 빠지면 null 과 빈 목록이며, 번호나 글이 계약 밖이면 카드 상태를 버린다", () => {
  const consent = { items: ["이름", "이메일 주소"], allow: "0123456789abcdef" };
  const accounts = [
    { id: "fedcba9876543210", texts: ["홍길동", "a@example.com"] },
  ];
  const read = safeLoginCardState({
    ...STATE,
    step: "CONSENT",
    fields: [],
    screen: "primary",
    consent,
    accounts,
  });
  assert.deepEqual(read?.consent, consent);
  assert.deepEqual(read?.accounts, accounts);
  assert.equal(safeLoginCardState(STATE)?.consent, null);
  assert.deepEqual(safeLoginCardState(STATE)?.accounts, []);
  assert.equal(
    safeLoginCardState({ ...STATE, consent: { items: ["이름"], allow: null } })
      ?.consent?.allow,
    null,
  );
  for (const broken of [
    { consent: { items: ["이름"], allow: "not-an-id" } },
    { consent: { items: "이름", allow: null } },
    { consent: { items: ["x".repeat(201)], allow: null } },
    { accounts: [{ id: "fedcba9876543210", texts: [] }] },
    { accounts: [{ id: "fedcba9876543210", texts: ["a", "b", "c", "d"] }] },
    { accounts: [{ id: "x", texts: ["a"] }] },
    { accounts: "a" },
  ])
    assert.equal(
      safeLoginCardState({ ...STATE, ...broken }),
      null,
      JSON.stringify(broken),
    );
});

test("승인 단추는 쓰임이 있어도 없어도 80자까지의 화면 글을 자르지 않고 받는다", () => {
  const long = "등록한 휴대폰으로 인증 요청을 다시 보내고 앱에서 확인하기";
  const settled = {
    ...STATE,
    step: "HUMAN",
    fields: [],
    approval: {
      ...APPROVAL,
      actions: [{ ...APPROVAL.actions[0], label: long, use: null }],
    },
  };
  const action = safeLoginCardState(settled)?.approval?.actions[0];
  assert.ok(action);
  assert.equal(action.label, long);
  const { use: _use, ...oldAction } = APPROVAL.actions[0];
  assert.equal(
    safeLoginCardState({
      ...settled,
      approval: { ...APPROVAL, actions: [oldAction] },
    })?.approval?.actions[0].use,
    null,
  );
});

test("접힌 줄(WORKING), 사이트 거부(REJECTED)와 새 칸을 받고, 옛 서버가 칸을 주지 않으면 null 이며 계약 밖 값이면 카드 상태를 버린다", () => {
  const { working, siteMessage, saved, ...old } = STATE;
  assert.deepEqual(
    [working, siteMessage, saved],
    [null, null, null],
    "고정 상태는 새 칸이 비어 있다",
  );
  assert.deepEqual(safeLoginCardState(old), STATE, "옛 서버 응답");
  const collapsed = { ...STATE, step: "WORKING", fields: [], working: "code" };
  assert.deepEqual(safeLoginCardState(collapsed), collapsed);
  const rejected = {
    ...STATE,
    step: "REJECTED",
    fields: [],
    screen: "primary",
    siteMessage: "데이터 요청에 실패 하였습니다",
    saved: "unverified",
  };
  assert.deepEqual(safeLoginCardState(rejected), rejected);
  assert.equal(
    safeLoginCardState({ ...rejected, step: "RETURNED", saved: null }),
    null,
    "없앤 단계는 받지 않는다",
  );
  for (const broken of [
    { ...collapsed, working: "password" },
    { ...rejected, siteMessage: 3 },
    { ...rejected, siteMessage: "가".repeat(101) },
    { ...rejected, saved: "ready" },
  ])
    assert.equal(safeLoginCardState(broken), null, JSON.stringify(broken));
});

test("접힌 줄은 누른 종류의 글을, 거부 카드는 사이트 문구를 붙인 정해 둔 문장을, 응답 없는 사이트의 카드는 다시 해 보라는 문장을 보인다", () => {
  assert.equal(
    loginCardText({ ...STATE, step: "WORKING", working: "credentials" }),
    "네이버 로그인 정보를 확인했어요. 로그인해 볼게요.",
  );
  assert.equal(
    loginCardText({ ...STATE, step: "WORKING", working: "request" }),
    "요청을 확인했어요. 계속해 볼게요.",
  );
  assert.equal(
    loginCardText({ ...STATE, step: "REJECTED", siteMessage: "점검 중" }),
    "네이버 (naver.com) 사이트가 로그인을 받지 않았어요: 점검 중",
  );
  assert.equal(
    loginCardText({ ...STATE, step: "REJECTED" }),
    "네이버 (naver.com) 사이트가 로그인을 받지 않았어요.",
  );
  assert.equal(
    loginCardText({ ...STATE, step: "REJECTED", hint: "no_response" }),
    "네이버 (naver.com) 사이트가 응답하지 않아요. 잠시 뒤 다시 해 보기를 눌러 주세요.",
  );
  assert.equal(
    loginCardText({ ...STATE, step: "REJECTED", hint: "no_response_blocked" }),
    "네이버 (naver.com) 사이트가 응답하지 않아요. 화면에서 직접 확인해 주세요.",
    "사이트가 로그인을 막은 카드는 다시 해 보기를 권하지 않는다",
  );
  assert.equal(
    loginCardText({ ...STATE, step: "HUMAN", siteMessage: "승인해 주세요" }),
    null,
    "사람 할 일은 머리 띠가 판단의 한 줄을 보이고 단계 문구를 짓지 않는다",
  );
  assert.equal(
    loginCardText({
      ...STATE,
      step: "NOT_LOGIN",
      siteMessage: "화면에서 확인해 주세요",
    }),
    null,
    "판단이 쓴 한 줄이 있으면 정해 둔 문구를 보이지 않는다",
  );
  assert.match(
    loginCardText({ ...STATE, step: "NOT_LOGIN" }) ?? "",
    /로그인 화면을 찾지 못했어요/,
  );
});

test("누르는 칸으로 접힌 줄의 종류를 정하고, 간편 로그인은 누르기 전 고른 제공자 이름으로, 칸 위 거부 문장은 사이트 문구를 그대로 붙인다", () => {
  assert.equal(pressedWorking(["username", "password"]), "credentials");
  assert.equal(pressedWorking(["password"]), "credentials");
  assert.equal(pressedWorking(["code"]), "code");
  assert.equal(pressedWorking(["answer"]), "answer");
  assert.equal(pressedWorking(["captcha"]), "answer");
  assert.equal(
    workingText(STATE, "provider", "카카오"),
    "카카오 로그인을 확인했어요. 로그인해 볼게요.",
  );
  assert.equal(
    workingText({ ...STATE, site: "", siteName: "" }, "credentials"),
    "사이트 로그인 정보를 확인했어요. 로그인해 볼게요.",
  );
  assert.equal(
    rejectedText(
      { ...STATE, site: "coupang.com", siteName: "coupang.com" },
      "데이터 요청에 실패 하였습니다",
    ),
    "coupang.com 사이트가 로그인을 받지 않았어요: 데이터 요청에 실패 하였습니다",
  );
});

test("누르지 못한 간편 로그인의 이름은 안내에 넣고, 칸이 없거나 모양이 달라도 카드는 안내 없이 그린다", () => {
  const refused = safeLoginCardState({ ...STATE, unpressed: "네이버" });
  assert.ok(refused);
  assert.equal(
    unpressedText(refused),
    "네이버 단추를 누르지 못했어요. 화면을 열어 직접 로그인해 주세요.",
  );
  assert.equal(unpressedText(STATE), null);
  assert.equal(
    loginCardText({ ...refused, step: "CODE", fields: ["code"] }),
    "문자로 받은 인증번호를 넣어 주세요.",
    "누르지 못한 안내가 있어도 단계 안내는 그대로다",
  );
  const { unpressed: _omitted, ...oldServer } = STATE;
  assert.equal(safeLoginCardState(oldServer)?.unpressed, null);
  for (const broken of [1, "", "가".repeat(41)])
    assert.equal(
      safeLoginCardState({ ...STATE, unpressed: broken })?.unpressed,
      null,
    );
});

test("값을 넣지 않은 까닭은 아는 값만 받고, 없거나 모르는 값이면 까닭 없이 카드를 그린다", () => {
  assert.equal(
    safeLoginCardState({ ...STATE, refusedReason: "site_changed" })
      ?.refusedReason,
    "site_changed",
  );
  const { refusedReason: _omitted, ...oldServer } = STATE;
  assert.equal(safeLoginCardState(oldServer)?.refusedReason, null);
  for (const unknown of ["new_reason", 1, ""])
    assert.equal(
      safeLoginCardState({ ...STATE, refusedReason: unknown })?.refusedReason,
      null,
    );
});

test("다른 사이트라 값을 넣지 않았으면 지금 사이트의 도메인과 다음에 할 일을 알린다", () => {
  const moved: LoginCardState = {
    ...STATE,
    site: "example.net",
    siteName: "사이트 이름표",
    refusedReason: "site_changed",
    refusedSite: "example.net",
  };
  const again =
    "로그인 화면이 다른 사이트(example.net)로 바뀌어 값을 넣지 않았어요. example.net 이 맞을 때만 다시 넣어 주세요.";
  assert.equal(refusedText(STATE), null, "까닭이 없으면 안내도 없다");
  assert.equal(refusedText(moved), again);
  assert.equal(
    refusedText({ ...moved, step: "JUDGING", fields: [] }),
    again,
    "화면을 읽는 동안에도 문장이 바뀌지 않는다",
  );
  assert.equal(
    refusedText({ ...moved, step: "UNKNOWN", fields: [] }),
    "로그인 화면이 다른 사이트(example.net)로 바뀌어 값을 넣지 않았어요. example.net 이 맞는지 화면을 열어 확인해 주세요.",
    "넣을 칸이 없으면 다시 넣으라고 하지 않는다",
  );
  assert.equal(
    refusedText({ ...moved, site: "", refusedSite: null }),
    "로그인 화면이 다른 사이트로 바뀌어 값을 넣지 않았어요. 지금 어느 사이트인지 화면을 열어 확인해 주세요.",
    "사이트를 읽지 못했으면 도메인을 짐작하지 않는다",
  );
  assert.equal(
    refusedText({
      ...moved,
      site: "naver.com",
      provider: { site: "example.net", siteName: "example.net", name: "모모" },
    }),
    again,
    "간편 로그인의 계정 화면이면 계정 사이트의 도메인을 쓴다",
  );
  const back: LoginCardState = {
    ...moved,
    site: "naver.com",
    siteName: "네이버",
  };
  assert.equal(
    refusedText(back),
    "로그인 화면이 다른 사이트(example.net)로 바뀌어 값을 넣지 않았어요. 지금은 naver.com 화면이에요. 로그인하려던 곳이 naver.com 일 때만 다시 넣어 주세요.",
    "원래 사이트로 돌아오면 옮겨 갔던 도메인과 지금 도메인을 말하고, 맞는 곳일 때만 넣게 한다",
  );
  assert.equal(
    refusedText({
      ...back,
      provider: { site: "momo-id.net", siteName: "momo-id.net", name: "모모" },
    }),
    "로그인 화면이 다른 사이트(example.net)로 바뀌어 값을 넣지 않았어요. 지금은 momo-id.net 화면이에요. 로그인하려던 곳이 momo-id.net 일 때만 다시 넣어 주세요.",
    "제3의 사이트로 또 옮겨 갔으면 맞는 곳인지 확인하고 넣게 한다",
  );
  assert.equal(
    refusedText({ ...back, step: "UNKNOWN", fields: [] }),
    "로그인 화면이 다른 사이트(example.net)로 바뀌어 값을 넣지 않았어요. 지금 어느 사이트인지 화면을 열어 확인해 주세요.",
    "확인 창이 떠 지금 사이트를 모르면 원래 사이트가 맞다고 하지 않는다",
  );
  assert.equal(
    refusedText({ ...back, step: "JUDGING", fields: [] }),
    "로그인 화면이 다른 사이트(example.net)로 바뀌어 값을 넣지 않았어요.",
    "화면을 읽는 중이면 다음에 할 일을 아직 말하지 않는다",
  );
  const method = {
    id: "0123456789abcdef",
    name: "모모",
    label: "모모로 로그인",
  };
  assert.equal(
    refusedText({ ...moved, method }),
    "로그인 화면이 다른 사이트(example.net)로 바뀌어 값을 넣지 않았어요. example.net 이 맞을 때만 아래 단추로 로그인해 주세요.",
    "기억한 간편 로그인만 보이는 카드면 단추를 말한다",
  );
  assert.equal(
    refusedText({ ...back, method }),
    "로그인 화면이 다른 사이트(example.net)로 바뀌어 값을 넣지 않았어요. 지금은 naver.com 화면이에요. 로그인하려던 곳이 naver.com 일 때만 아래 단추로 로그인해 주세요.",
  );
  assert.match(
    refusedText({ ...moved, step: "DONE", notice: "reenter" }) ?? "",
    /값을 저장하지 않았어요/,
    "저장만 하는 칸이면 저장하지 않았다고 한다",
  );
});

test("카드 안내는 단계와 직전 결과로 정해 둔 문구다", () => {
  assert.equal(loginCardText(STATE), null);
  assert.equal(
    loginCardText({ ...STATE, step: "WRONG", notice: "wrong" }),
    "아이디나 비밀번호가 맞지 않아요.",
  );
  assert.equal(
    loginCardText({ ...STATE, step: "CODE", fields: ["code"] }),
    "문자로 받은 인증번호를 넣어 주세요.",
  );
  assert.match(
    loginCardText({ ...STATE, step: "DONE", notice: "saved" }) ?? "",
    /로그인 정보를 저장했어요/,
  );
  assert.equal(
    loginCardText({ ...STATE, step: "DONE", notice: "save_unavailable" }),
    "지금은 로그인 정보를 저장할 수 없어요.",
  );
  assert.match(
    loginCardText({ ...STATE, step: "DONE", notice: "reenter" }) ?? "",
    /다음에 자동으로 로그인하도록 아이디와 비밀번호를 저장할까요/,
  );
  assert.match(
    loginCardText({
      ...STATE,
      step: "UNKNOWN",
      fields: [],
      notice: "relogging",
    }) ?? "",
    /저장한 로그인 정보로 다시 로그인하고 있어요/,
  );
  assert.equal(
    loginCardText({ ...STATE, step: "JUDGING", fields: [] }),
    "로그인 화면을 읽고 있어요.",
  );
  assert.match(
    loginCardText({ ...STATE, step: "NOT_LOGIN", fields: [] }) ?? "",
    /로그인 화면을 찾지 못했어요/,
  );
  assert.equal(
    loginErrorMessage("SOMETHING"),
    loginErrorMessage("INTERNAL_ERROR"),
  );
  assert.match(
    loginErrorMessage("BROWSER_LOGIN_NOT_DONE"),
    /아직 로그인이 안 됐어요/,
    "끝나지 않았다는 거절은 일반 오류 문구로 바꾸지 않는다",
  );
});

test("칸 API 아래 동작은 원격 화면, 마치기, 승인 카드 단추, 다시 요청, 간편 로그인 고르기다", () => {
  assert.deepEqual(
    [...LOGIN_STEPS],
    ["screen", "done", "action", "retry", "method"],
  );
});

test("간편 로그인 선택지와 계정 사이트는 계약 안의 모양만 받고, 빠지면 빈 선택지와 null 이다", () => {
  // 이름은 판단이 고른 제공자 사이트의 이름표라 단추 글 안에 없어도 받는다
  // 제공자 도메인(site)은 서버가 정했으면 그 값, 옛 응답처럼 빠졌으면 null 로 읽는다
  const providers = [
    { id: ID, name: "모모", label: "모모로 로그인", site: "momo.example" },
    {
      id: "fedcba9876543210",
      name: "zeta-id.net",
      label: "Continue with Zeta",
      site: null,
    },
  ];
  const provider = {
    site: "momo.example",
    siteName: "momo.example",
    name: "모모",
  };
  assert.deepEqual(safeLoginCardState({ ...STATE, providers, provider }), {
    ...STATE,
    providers,
    provider,
  });
  const { providers: _providers, provider: _provider, ...old } = STATE;
  assert.deepEqual(safeLoginCardState(old), STATE);
  for (const broken of [
    { providers: [{ id: ID, name: "", label: "로그인" }] },
    { providers: [{ name: "모모", label: "모모로 로그인" }] },
    { providers: [{ id: "MOMO", name: "모모", label: "모모로 로그인" }] },
    { providers: [{ id: ID, name: "모모", label: "모모로 로그인", site: 3 }] },
    {
      providers: [
        { id: ID, name: "모모", label: `모모로 로그인${"x".repeat(40)}` },
      ],
    },
    {
      providers: Array.from({ length: 6 }, (_, i) => ({
        id: ID,
        name: `n${i}`,
        label: `n${i} login`,
      })),
    },
    { providers: "모모" },
    { provider: { site: "momo.example", siteName: "모모" } },
    { provider: "momo.example" },
  ]) {
    assert.equal(
      safeLoginCardState({ ...STATE, ...broken }),
      null,
      JSON.stringify(broken),
    );
  }
});

test("기억한 간편 로그인은 선택지와 같은 모양만 받고, 빠지면 null 이다", () => {
  const method = { id: ID, name: "모모", label: "모모로 로그인" };
  assert.deepEqual(safeLoginCardState({ ...STATE, method }), {
    ...STATE,
    method: { ...method, site: null },
  });
  assert.deepEqual(
    safeLoginCardState({ ...STATE, method: { ...method, site: "apple.com" } }),
    { ...STATE, method: { ...method, site: "apple.com" } },
  );
  const { method: _method, ...old } = STATE;
  assert.deepEqual(safeLoginCardState(old), STATE);
  for (const broken of [
    { id: ID, name: "", label: "모모로 로그인" },
    { name: "모모", label: "모모로 로그인" },
    { id: ID, name: "모모" },
    "모모로 로그인",
  ]) {
    assert.equal(
      safeLoginCardState({ ...STATE, method: broken }),
      null,
      JSON.stringify(broken),
    );
  }
});

test("간편 로그인 이름 뒤 조사는 받침을 따른다", () => {
  assert.deepEqual(["모모", "구글", "페이스북", "Zeta", "열"].map(withRo), [
    "모모로",
    "구글로",
    "페이스북으로",
    "Zeta로",
    "열로",
  ]);
});

test("2단계 인증 요청 단추, 보안 질문, 그림 글자는 계약 안의 모양만 받고, 빠지면 빈 목록과 null 이다", () => {
  const codeRequests = [
    { id: ID, label: "문자로 받기", resend: true },
    { id: "fedcba9876543210", label: "메일로 받기", resend: false },
  ];
  const question = "가장 기억에 남는 선생님 이름은?";
  const captcha = { image: PNG, refresh: ID };
  assert.deepEqual(
    safeLoginCardState({
      ...STATE,
      step: "CODE",
      fields: ["code"],
      codeRequests,
    }),
    { ...STATE, step: "CODE", fields: ["code"], codeRequests },
  );
  assert.deepEqual(
    safeLoginCardState({
      ...STATE,
      step: "QUESTION",
      fields: ["answer"],
      question,
    }),
    { ...STATE, step: "QUESTION", fields: ["answer"], question },
  );
  assert.deepEqual(
    safeLoginCardState({
      ...STATE,
      step: "CAPTCHA",
      fields: ["captcha"],
      captcha: { image: PNG },
    }),
    {
      ...STATE,
      step: "CAPTCHA",
      fields: ["captcha"],
      captcha: { image: PNG, refresh: null },
    },
  );
  assert.deepEqual(safeLoginCardState({ ...STATE, captcha })?.captcha, captcha);
  const {
    codeRequests: _requests,
    question: _question,
    captcha: _captcha,
    ...old
  } = STATE;
  assert.deepEqual(safeLoginCardState(old), STATE);
  for (const broken of [
    { codeRequests: [{ id: ID, label: "문자로 받기" }] },
    { codeRequests: [{ id: "x", label: "문자로 받기", resend: false }] },
    {
      codeRequests: Array.from({ length: 4 }, () => ({
        id: ID,
        label: "받기",
        resend: false,
      })),
    },
    { question: "" },
    { question: "질".repeat(201) },
    { captcha: { image: "https://evil.example/c.png" } },
    { captcha: { image: "data:image/svg+xml;base64,PHN2Zz4=" } },
    { captcha: { image: `${PNG}"onerror=` } },
    { captcha: { image: `data:image/png;base64,${"A".repeat(200_001)}` } },
    { captcha: { image: PNG, refresh: "다른 그림" } },
    { captcha: PNG },
  ]) {
    assert.equal(
      safeLoginCardState({ ...STATE, ...broken }),
      null,
      JSON.stringify(broken).slice(0, 80),
    );
  }
});

test("보안 질문, 그림 글자, 2단계 인증의 안내는 단계와 칸으로 정한다", () => {
  assert.equal(
    loginCardText({ ...STATE, step: "QUESTION", fields: ["answer"] }),
    "화면의 질문에 답해 주세요.",
  );
  // 그림 확인의 안내는 있고 보안 질문의 안내와 다르다. 문구 원문은 고정하지 않는다
  const captchaText = loginCardText({
    ...STATE,
    step: "CAPTCHA",
    fields: ["captcha"],
  });
  assert.ok(captchaText);
  assert.notEqual(
    captchaText,
    loginCardText({ ...STATE, step: "QUESTION", fields: ["answer"] }),
  );
  assert.equal(
    loginCardText({ ...STATE, step: "CODE", fields: ["code"] }),
    "문자로 받은 인증번호를 넣어 주세요.",
  );
  const codeRequests = [{ id: ID, label: "메일로 받기", resend: false }];
  assert.equal(
    loginCardText({ ...STATE, step: "CODE", fields: ["code"], codeRequests }),
    "받은 인증번호를 넣어 주세요.",
  );
  assert.equal(
    loginCardText({ ...STATE, step: "CODE", fields: [], codeRequests }),
    "인증번호를 받을 곳을 골라 주세요.",
  );
});

test("동의 카드와 계정 고르기 카드는 사람이 할 일을 해요체 안내로 알리고, 카드로 누를 것이 없으면 화면에서 직접 하라고 알린다", () => {
  const consent = { items: ["이름"], allow: "a1a1a1a1a1a1a1a1" };
  const accounts = [{ id: "b1b1b1b1b1b1b1b1", texts: ["홍길동"] }];
  assert.equal(
    loginCardText({ ...STATE, step: "CONSENT", fields: [], consent }),
    "알려 줄 정보를 확인해 주세요.",
  );
  assert.equal(
    loginCardText({ ...STATE, step: "ACCOUNT", fields: [], accounts }),
    "로그인할 계정을 골라 주세요.",
  );
  assert.equal(
    loginCardText({
      ...STATE,
      step: "CONSENT",
      fields: [],
      consent: { ...consent, allow: null },
    }),
    "화면에서 직접 동의해 주세요.",
  );
  assert.equal(
    loginCardText({ ...STATE, step: "ACCOUNT", fields: [] }),
    "화면에서 직접 계정을 골라 주세요.",
  );
});

test("저장하는지의 칸은 계약의 값만 받고, 모양이 다르면 카드를 버리지 않고 저장 안내 없이 그린다", () => {
  const read = (valueSaving: unknown) =>
    safeLoginCardState({ ...STATE, valueSaving })?.valueSaving;
  assert.deepEqual(
    read({ state: "not_saved", reason: "financial", storedUnused: true }),
    { state: "not_saved", reason: "financial", storedUnused: true },
  );
  assert.deepEqual(read({ state: "saved", storedUnused: false }), {
    state: "saved",
    reason: null,
    storedUnused: false,
  });
  for (const wrong of [
    undefined,
    null,
    "saved",
    { state: "maybe", storedUnused: false },
    { state: "saved" },
  ])
    assert.equal(read(wrong), null);
});

test("저장한다는 안내는 저장하는 로그인에만 보이고, 판단 전이면 금융 사이트가 아닐 때만 저장한다고 하며, 저장하지 않으면 안내가 없다", () => {
  const card = (
    state: "saved" | "not_saved" | "unknown",
    reason: "financial" | "unjudged" | null = null,
    storedUnused = false,
  ): LoginCardState => ({
    ...STATE,
    valueSaving: { state, reason, storedUnused },
  });
  assert.equal(
    savingText(card("saved")),
    "로그인 정보를 저장해 다음부터 자동으로 로그인해요.",
  );
  assert.equal(
    savingText(card("unknown")),
    "금융 사이트가 아니면 다음에 다시 쓰게 저장해요.",
  );
  assert.equal(
    savingText(card("not_saved", "financial")),
    "금융 사이트라 저장하지 않고 이번 로그인에만 써요.",
  );
  assert.equal(
    savingText(card("not_saved")),
    null,
    "사용자가 저장을 껐으면 안내하지 않는다",
  );
  assert.equal(savingText(STATE), null);

  assert.equal(
    storedUnusedText(card("not_saved", "financial", true)),
    "금융 사이트라 저장한 값을 넣지 않았어요.",
  );
  assert.equal(
    storedUnusedText(card("unknown", null, true)),
    "저장한 값을 넣지 않았어요.",
    "금융 사이트로 판단하지 않았으면 그렇게 말하지 않는다",
  );
  assert.equal(storedUnusedText(card("not_saved", "financial")), null);
});

test("끝난 카드는 실제 저장 결과를 알리고, 까닭이 없으면 안내하지 않는다", () => {
  const done = (
    notice: LoginCardState["notice"],
    valueSaving: LoginCardState["valueSaving"],
  ) => doneSavingText({ ...STATE, step: "DONE", notice, valueSaving });
  const not = (reason: "financial" | "unjudged" | null) => ({
    state: "not_saved" as const,
    reason,
    storedUnused: false,
  });
  assert.match(
    done("saved", { state: "saved", reason: null, storedUnused: false }) ?? "",
    /저장했어요/,
  );
  assert.equal(
    done(null, not("financial")),
    "금융 사이트라 저장하지 않았어요.",
  );
  assert.equal(done(null, not("unjudged")), "로그인 정보를 저장하지 않았어요.");
  assert.equal(done(null, not(null)), null);
  assert.equal(done(null, null), null);
  assert.match(done("save_unavailable", not(null)) ?? "", /저장할 수 없어요/);
});

test("한쪽만 금융 사이트라 저장하지 않았으면, 금융 사이트가 원래 사이트든 간편 로그인 계정이든 어느 쪽인지 단정하지 않는다", () => {
  for (const [site, account] of [
    ["example-bank.com", "momo-id.net"],
    ["example-shop.com", "example-pay.com"],
  ] as const)
    for (const notice of ["saved", null] as const)
      assert.equal(
        doneSavingText({
          ...STATE,
          site,
          provider: { site: account, siteName: account, name: account },
          step: "DONE",
          notice,
          valueSaving: {
            state: "saved",
            reason: "financial",
            storedUnused: false,
          },
        }),
        "금융 사이트의 로그인 정보는 저장하지 않고, 다른 로그인 정보만 저장했어요.",
      );
});

test("방법 고르기는 쉬운 차례 그대로 받고, 이름이 없는 방법은 종류의 기본 이름을 보인다. 모르는 종류나 번호면 카드 상태를 버린다", () => {
  const options = [
    { id: ID, kind: "code", name: "앱으로 로그인" },
    { id: "fedcba9876543210", kind: "id" },
  ];
  const state = safeLoginCardState({
    ...STATE,
    step: "METHOD",
    fields: [],
    ways: { options, why: "숫자만 넣으면 돼요" },
  });

  assert.deepEqual(state?.ways?.options.map(wayName), [
    "앱으로 로그인",
    "아이디로 로그인",
  ]);
  assert.equal(state?.ways?.why, "숫자만 넣으면 돼요");
  assert.equal(state?.ways?.back, null);
  for (const broken of [
    { options: [{ id: ID, kind: "sms" }] },
    { options: [{ id: "../x", kind: "id" }] },
    { options: [], back: "나쁜 번호" },
    { options: "x" },
  ])
    assert.equal(
      safeLoginCardState({ ...STATE, ways: broken }),
      null,
      JSON.stringify(broken),
    );
});

test("앱에 넣을 코드와 QR, 새 코드 번호를 받고, 너무 긴 코드나 PNG 가 아닌 QR 이면 카드 상태를 버린다", () => {
  const phone = (part: object) =>
    safeLoginCardState({
      ...STATE,
      step: "HUMAN",
      fields: [],
      approval: { ...APPROVAL, ...part },
    });

  const shown = phone({ code: "482 913", qr: PNG, refresh: ID })?.approval;
  assert.equal(shown?.code, "482 913");
  assert.equal(shown?.qr, PNG);
  assert.equal(onPhone(shown ?? null), true);
  assert.equal(onPhone(phone({})?.approval ?? null), false);
  assert.equal(phone({ code: "1".repeat(41) }), null);
  assert.equal(phone({ qr: "https://example.com/qr.png" }), null);
  assert.equal(phone({ refresh: "x" }), null);
  assert.equal(phone({ confirm: ID })?.approval?.confirm, ID);
  assert.equal(phone({ confirm: "x" }), null);
});
