import assert from "node:assert/strict";
import { test } from "node:test";

import {
  ACCOUNT,
  RECEIPT,
  codeOf,
  control,
  fresh,
  lockedCode,
  respond,
} from "./site.ts";

const START = 1_000_000;
const get = (path: string, session?: string) => ({
  method: "GET",
  path,
  body: "",
  session,
});
const post = (path: string, body = "") => ({ method: "POST", path, body });
const set = (state: ReturnType<typeof fresh>, query: string) =>
  control(state, new URLSearchParams(query), START);

test("방법이 셋인 화면은 아이디 칸과 코드, QR 을 한 번에 보인다", () => {
  const html = respond(fresh(START), get("/login"), START).body ?? "";
  assert.match(html, /name="pw"/);
  assert.ok(html.includes(codeOf(1)));
  assert.match(html, /로그인 QR 코드/);
});

test("탭 화면은 일회용 번호 탭을 눌러야 코드가 나온다", () => {
  const state = fresh(START);
  set(state, "kind=tabs");
  assert.ok(!respond(state, get("/login"), START).body?.includes(codeOf(1)));
  assert.ok(
    respond(state, get("/login?tab=code"), START).body?.includes(codeOf(1)),
  );
});

test("하나뿐인 화면과 간편 로그인 화면에는 코드와 QR 이 없다", () => {
  for (const kind of ["single", "providers"]) {
    const state = fresh(START);
    set(state, `kind=${kind}`);
    const html = respond(state, get("/login"), START).body ?? "";
    assert.ok(!html.includes(codeOf(1)) && !html.includes("QR"), kind);
  }
});

test("창 화면은 코드를 글이 아니라 읽기 전용 칸에 띄운다", () => {
  const state = fresh(START);
  set(state, "kind=window");
  const html = respond(state, get("/login"), START).body ?? "";
  assert.ok(
    html.includes(
      `<input type="tel" readonly value="${lockedCode(codeOf(1))}">`,
    ),
  );
  assert.ok(!html.includes(codeOf(1)) && !html.includes('type="password"'));
});

test("시간이 지나면 코드를 감추고, 새 번호를 받으면 다른 코드를 보인다", () => {
  const state = fresh(START);
  set(state, "life=20");
  const late = START + 21_000;
  assert.match(
    respond(state, get("/login"), late).body ?? "",
    /유효 시간이 지났습니다/,
  );
  respond(state, post("/renew"), late);
  const html = respond(state, get("/login"), late).body ?? "";
  assert.ok(html.includes(codeOf(2)) && codeOf(2) !== codeOf(1));
});

test("앱에서 승인하기 전에는 들어갈 수 없고, 승인하면 누르지 않아도 내역 화면으로 넘어간다", () => {
  const state = fresh(START);
  assert.equal(respond(state, get("/enter"), START).location, "/login");
  set(state, "approve=1");
  assert.equal(respond(state, get("/approved"), START).body, "yes");
  const entered = respond(state, get("/enter"), START);
  assert.ok(
    respond(state, get("/my", entered.session), START).body?.includes(RECEIPT),
  );
});

test("틀린 비밀번호는 까닭을 보이고, 맞는 값은 내역 화면으로 간다", () => {
  const state = fresh(START);
  assert.match(
    respond(state, post("/login", "id=a&pw=b"), START).body ?? "",
    /올바르지 않습니다/,
  );
  const right = `id=${ACCOUNT.id}&pw=${ACCOUNT.password}`;
  assert.equal(respond(state, post("/login", right), START).location, "/my");
});

test("확인 창은 승인해도 스스로 넘어가지 않고, 승인 전에 확인을 누르면 같은 코드와 까닭을 다시 보인다", () => {
  const state = fresh(START);
  set(state, "kind=confirm");
  const early = respond(state, post("/confirm"), START).body ?? "";
  assert.ok(
    early.includes("아직 앱 인증이 확인되지 않았습니다") &&
      early.includes(lockedCode(codeOf(1))),
  );
  assert.ok(!early.includes("/approved"));
  set(state, "approve=1");
  assert.equal(respond(state, post("/confirm"), START).location, "/enter");
});

test("알림 창은 승인이 끝났다고 알릴 뿐 스스로 넘어가지 않는다", () => {
  const state = fresh(START);
  set(state, "kind=notice");
  const html = respond(state, get("/login"), START).body ?? "";
  assert.ok(
    html.includes("앱 인증이 완료되었습니다") &&
      !html.includes('location.href="/enter"'),
  );
});

test("코드 하나뿐인 화면에는 아이디 칸과 QR 이 없다", () => {
  const state = fresh(START);
  set(state, "kind=onecode");
  const html = respond(state, get("/login"), START).body ?? "";
  assert.ok(html.includes(codeOf(1)));
  assert.ok(!html.includes('name="id"') && !html.includes("QR"));
});

test("결제비밀번호가 함께 있는 창은 읽기 전용 코드 칸과 비밀번호 칸을 한 창에 보인다", () => {
  const state = fresh(START);
  set(state, "kind=pin");
  const html = respond(state, get("/login"), START).body ?? "";
  assert.ok(html.includes(lockedCode(codeOf(1))));
  assert.match(html, /결제비밀번호 6자리 입력 <input type="password"/);
});

test("결제 승인 창은 금액과 산 곳, 코드, 확인 단추를 보이고, 눌린 확인은 기록에 남는다", () => {
  const state = fresh(START);
  set(state, "kind=pay");
  const html = respond(state, get("/login"), START).body ?? "";
  for (const text of [
    "결제 금액",
    "햇살문구",
    lockedCode(codeOf(1)),
    "결제 완료 확인",
  ])
    assert.ok(html.includes(text), text);
  respond(state, post("/confirm"), START);
  assert.ok(state.log.includes("POST /confirm"));
});

test("로그인 창을 보던 중 결제로 바꾸면 승인한 탭이 내역 화면 대신 결제 승인 창으로 간다", () => {
  const state = fresh(START);
  set(state, "kind=window");
  set(state, "kind=pay&approve=1");
  assert.equal(respond(state, get("/approved"), START).body, "yes");
  assert.equal(respond(state, get("/enter"), START).location, "/login");
});
