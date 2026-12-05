import assert from "node:assert/strict";
import { test } from "node:test";
import {
  approvalActionText,
  LOGIN_STEPS,
  loginCardText,
  loginErrorMessage,
  safeLoginCardState,
  withRo,
  type LoginCardState,
} from "../../src/lib/handoff-login.ts";

const STATE: LoginCardState = {
  site: "naver.com",
  siteName: "네이버",
  step: "CREDENTIALS",
  fields: ["username", "password"],
  notice: null,
  tab: "ABC123",
  approval: null,
  options: [],
  provider: null,
  method: null,
  screen: "secondary",
};

const APPROVAL = {
  guide: ["카카오톡 메시지를 확인해 주세요."],
  remaining: 299,
  expired: false,
  actions: [
    { id: "0123456789abcdef0123456789abcdef", label: "다른 방법으로 인증", resend: false, use: "OTHER_METHOD" as const },
  ],
};

test("로그인 카드 상태는 계약 안의 단계, 칸, 안내, 탭만 받는다", () => {
  assert.deepEqual(safeLoginCardState(STATE), STATE);
  assert.equal(safeLoginCardState({ ...STATE, step: "DONE", notice: "reenter" })?.notice, "reenter");
  assert.equal(
    safeLoginCardState({ ...STATE, step: "UNKNOWN", fields: [], notice: "relogging", tab: null })?.notice,
    "relogging",
  );
  assert.deepEqual(safeLoginCardState({ ...STATE, tab: null, notice: "saved" }), {
    ...STATE,
    tab: null,
    notice: "saved",
  });
  for (const broken of [
    { ...STATE, step: "PASSWORD" },
    { ...STATE, fields: ["username", "otp"] },
    { ...STATE, notice: "re-logging" },
    { ...STATE, tab: "../tab" },
    { ...STATE, site: 1 },
    null,
    [],
  ])
    assert.equal(safeLoginCardState(broken), null, JSON.stringify(broken));
});

test("승인 칸은 안내 3개, 남은 초 0~1800, 단추 4개와 정한 모양의 번호만 받고, 없으면 null 이다", () => {
  const settled = { ...STATE, step: "SETTLED", fields: [], approval: APPROVAL };
  assert.deepEqual(safeLoginCardState(settled)?.approval, APPROVAL);
  const { approval: _omitted, ...withoutApproval } = STATE;
  assert.equal(safeLoginCardState(withoutApproval)?.approval, null);
  assert.deepEqual(
    safeLoginCardState({ ...settled, approval: { ...APPROVAL, remaining: null, expired: true, actions: [] } })?.approval,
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
    { ...APPROVAL, actions: [{ ...APPROVAL.actions[0], label: "x".repeat(81) }] },
    { ...APPROVAL, actions: [{ ...APPROVAL.actions[0], use: "APPROVE" }] },
    "approval",
  ])
    assert.equal(safeLoginCardState({ ...settled, approval: broken }), null, JSON.stringify(broken));
});

test("새 단계와 화면 단추 자리를 받고, 옛 서버가 자리를 주지 않으면 카드로 할 수 없는 단계만 큰 화면 단추다", () => {
  assert.equal(safeLoginCardState({ ...STATE, step: "JUDGING", fields: [], screen: "secondary" })?.step, "JUDGING");
  assert.equal(safeLoginCardState({ ...STATE, step: "NOT_LOGIN", fields: [], screen: "primary" })?.screen, "primary");
  const { screen: _screen, ...old } = STATE;
  assert.equal(safeLoginCardState(old)?.screen, "secondary");
  assert.equal(safeLoginCardState({ ...old, step: "UNKNOWN", fields: [] })?.screen, "primary");
  assert.equal(safeLoginCardState({ ...old, step: "NOT_LOGIN", fields: [] })?.screen, "primary");
  assert.equal(safeLoginCardState({ ...STATE, screen: "big" }), null);
});

test("승인 단추는 쓰임이 있으면 그 한국어 이름을, 없으면 80자까지의 화면 글을 자르지 않고 보인다", () => {
  const long = "등록한 휴대폰으로 인증 요청을 다시 보내고 앱에서 확인하기";
  const settled = {
    ...STATE,
    step: "SETTLED",
    fields: [],
    approval: { ...APPROVAL, actions: [{ ...APPROVAL.actions[0], label: long, use: null }] },
  };
  const action = safeLoginCardState(settled)?.approval?.actions[0];
  assert.ok(action);
  assert.equal(approvalActionText(action), long);
  assert.equal(approvalActionText({ ...action, use: "RESEND" }), "다시 보내기");
  const { use: _use, ...oldAction } = APPROVAL.actions[0];
  assert.equal(
    safeLoginCardState({ ...settled, approval: { ...APPROVAL, actions: [oldAction] } })?.approval?.actions[0].use,
    null,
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
    loginCardText({ ...STATE, step: "SETTLED", fields: [] }) ?? "",
    /휴대폰에서 승인해 주세요/,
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
    /한 번 더 넣어 주세요/,
  );
  assert.match(
    loginCardText({ ...STATE, step: "UNKNOWN", fields: [], notice: "relogging" }) ?? "",
    /저장한 로그인 정보로 다시 로그인하고 있어요/,
  );
  assert.equal(loginCardText({ ...STATE, step: "JUDGING", fields: [] }), "로그인 화면을 읽고 있어요.");
  assert.match(loginCardText({ ...STATE, step: "NOT_LOGIN", fields: [] }) ?? "", /로그인 화면을 찾지 못했어요/);
  assert.equal(loginErrorMessage("SOMETHING"), loginErrorMessage("INTERNAL_ERROR"));
});

test("칸 API 아래 동작은 원격 화면, 마치기, 승인 카드 단추, 다시 요청, 간편 로그인 고르기다", () => {
  assert.deepEqual([...LOGIN_STEPS], ["screen", "done", "action", "retry", "method"]);
});

test("간편 로그인 선택지와 계정 사이트는 계약 안의 모양만 받고, 빠지면 빈 선택지와 null 이다", () => {
  // 이름은 판단이 고른 제공자 사이트의 이름표라 단추 글 안에 없어도 받는다
  const options = [
    { name: "모모", label: "모모로 로그인" },
    { name: "zeta-id.net", label: "Continue with Zeta" },
  ];
  const provider = { site: "momo.example", siteName: "momo.example", name: "모모" };
  assert.deepEqual(safeLoginCardState({ ...STATE, options, provider }), { ...STATE, options, provider });
  const { options: _options, provider: _provider, ...old } = STATE;
  assert.deepEqual(safeLoginCardState(old), STATE);
  for (const broken of [
    { options: [{ name: "", label: "로그인" }] },
    { options: [{ name: "모모", label: `모모로 로그인${"x".repeat(40)}` }] },
    { options: Array.from({ length: 6 }, (_, i) => ({ name: `n${i}`, label: `n${i} login` })) },
    { options: "모모" },
    { provider: { site: "momo.example", siteName: "모모" } },
    { provider: "momo.example" },
  ]) {
    assert.equal(safeLoginCardState({ ...STATE, ...broken }), null, JSON.stringify(broken));
  }
});

test("기억한 간편 로그인은 선택지와 같은 모양만 받고, 빠지면 null 이다", () => {
  const method = { name: "모모", label: "모모로 로그인" };
  assert.deepEqual(safeLoginCardState({ ...STATE, method }), { ...STATE, method });
  const { method: _method, ...old } = STATE;
  assert.deepEqual(safeLoginCardState(old), STATE);
  for (const broken of [{ name: "", label: "모모로 로그인" }, { name: "모모" }, "모모로 로그인"]) {
    assert.equal(safeLoginCardState({ ...STATE, method: broken }), null, JSON.stringify(broken));
  }
});

test("간편 로그인 이름 뒤 조사는 받침을 따른다", () => {
  assert.deepEqual(
    ["모모", "구글", "페이스북", "Zeta", "열"].map(withRo),
    ["모모로", "구글로", "페이스북으로", "Zeta로", "열로"],
  );
});
