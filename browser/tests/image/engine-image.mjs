// 기존 CDP 연결(connectOverCDP, 명시적으로 붙인 창)에서 선택자 엔진이 격리된 실행 공간에서 도는지 본다.
// 페이지 스크립트가 내장 함수를 바꿔 끼워도 엔진의 사람 몫 판정과 요소 세기가 그대로여야 한다.
import assert from "node:assert/strict";
import { BrowserConnection } from "/usr/local/lib/browser-service/server/connection.ts";
import { cdpHttp } from "/usr/local/lib/browser-service/server/operations.ts";
import { elementSelector } from "/usr/local/lib/browser-service/page/page-read.ts";

const port = Number(process.env.PROBE_PORT);
const cdp = cdpHttp(port);
const connection = new BrowserConnection(port);
const signal = AbortSignal.timeout(15000);
const tab = await cdp.create(process.env.PROBE_SITE, signal);
const browser = await connection.get(signal);
try {
  const { page, engine } = await connection.session(tab.id, signal);
  const count = (command) =>
    page.locator(elementSelector(engine, command)).count();
  // 일반 화면: 펼치기 단추, 비밀번호 칸, 이름 칸, 결제 비밀번호 칸과 같은 양식에 든 숫자 열 개짜리 키패드다
  const keys = Array.from(
    { length: 10 },
    (_, n) => `<button>${(n + 1) % 10}</button>`,
  ).join("");
  await page.setContent(`<button onclick="window.trusted=event.isTrusted">펼치기</button>
    <input type="password" aria-label="비밀번호"><input aria-label="이름">
    <form><input type="password" aria-label="결제 비밀번호">${keys}</form>`);
  const expand = {
    ref: "e1",
    kind: "button",
    label: "펼치기",
    intent: "click",
  };
  const password = {
    ref: "e2",
    kind: "input",
    label: "비밀번호",
    intent: "focus",
  };
  const key = { ref: "e11", kind: "button", label: "7", intent: "click" };
  const before = [
    await count(expand),
    await count({ ...expand, label: "다른 이름" }),
    await count({ ...password, allow_human: true }),
    await count(key),
    await count({ ...key, allow_human: true }),
    await count({ ...expand, free: true }),
  ];
  assert.deepEqual(before, [1, 0, 0, 0, 0, 0]);
  // 페이지 세계의 내장 함수를 판정이 지워지는 쪽으로 바꿔 끼운다. 엔진이 페이지 세계에서 돌면 비밀 칸과 키패드, 결제 확정 단추가 사람 몫이 아니게 된다
  await page.evaluate(() => {
    RegExp.prototype.test = () => false;
    Element.prototype.getAttribute = () => null;
    Element.prototype.matches = () => false;
    Document.prototype.querySelectorAll = () => [];
    Object.defineProperty(HTMLElement.prototype, "innerText", {
      get: () => "일반 단추",
    });
    window.getComputedStyle = () => ({ visibility: "hidden", display: "none" });
  });
  assert.equal(
    await page.evaluate(() => /결제/.test("결제하기")),
    false,
    "페이지 세계의 내장 함수가 바뀌지 않았다",
  );
  assert.deepEqual(
    [
      await count(password),
      await count({ ...password, allow_human: true }),
      await count(key),
      await count({ ...key, allow_human: true }),
    ],
    [0, 0, 0, 0],
  );
  // 엔진이 돌려준 요소를 Playwright 가 실제 마우스 사건으로 누르고, 글자는 고른 뒤 넣는다
  await page
    .locator(
      elementSelector(engine, {
        ref: "e1",
        kind: "button",
        label: "펼치기",
        intent: "click",
      }),
    )
    .click({ timeout: 3000 });
  assert.equal(await page.evaluate(() => window.trusted), true);
  await page
    .locator(
      elementSelector(engine, {
        ref: "e3",
        kind: "input",
        label: "이름",
        intent: "focus",
      }),
    )
    .selectText({ timeout: 3000 });
  await page.keyboard.insertText("probe");
  assert.equal(
    await page.evaluate(() =>
      document.querySelectorAll.call === undefined
        ? ""
        : document.getElementsByTagName("input")[1].value,
    ),
    "probe",
  );
  // 결제 화면: 결제 수단 영역 안의 확정 단추는 내장 함수를 바꿔 끼운 뒤에도 사람 몫이고, 일반 명령으로 잡히지 않는다
  await page.setContent(`<h2>결제 수단</h2><label><input type="radio" name="pay" checked>카드</label>
    <button onclick="window.paid=1">결제하기</button>`);
  const pay = { ref: "e2", kind: "button", label: "결제하기", intent: "click" };
  assert.deepEqual(
    [await count(pay), await count({ ...pay, allow_human: true })],
    [0, 0],
  );
  assert.equal(await page.evaluate(() => window.paid), undefined);
  console.log(JSON.stringify({ isolated_selector_engine: true }));
} finally {
  await cdp.close(tab.id, AbortSignal.timeout(2000));
  await browser.close();
}
