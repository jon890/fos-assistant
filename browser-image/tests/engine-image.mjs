// 기존 CDP 연결(connectOverCDP, 명시적으로 붙인 창)에서 선택자 엔진이 격리된 실행 공간에서 도는지 본다.
// 페이지 스크립트가 내장 함수를 바꿔 끼워도 엔진의 사람 몫 판정과 요소 세기가 그대로여야 한다.
import assert from "node:assert/strict";
import { BrowserConnection } from "/usr/local/lib/browser-service/connection.ts";
import { cdpHttp } from "/usr/local/lib/browser-service/operations.ts";
import { elementSelector } from "/usr/local/lib/browser-service/page-read.ts";

const port = Number(process.env.PROBE_PORT);
const cdp = cdpHttp(port);
const connection = new BrowserConnection(port);
const signal = AbortSignal.timeout(15000);
const tab = await cdp.create(process.env.PROBE_SITE, signal);
const browser = await connection.get(signal);
try {
  const { page, engine } = await connection.session(tab.id, signal);
  await page.setContent(`<button onclick="window.trusted=event.isTrusted">펼치기</button><button onclick="window.paid=1">결제하기</button>
    <input type="password" aria-label="비밀번호"><input aria-label="이름">`);
  const pay = { ref: "e2", kind: "button", label: "결제하기" };
  const count = (command) =>
    page.locator(elementSelector(engine, command)).count();
  // 결제 화면에서는 일반 단추도 잠긴다. 펼침 단추인 경우와 구분해 격리된 선택자를 검사한다.
  assert.equal(
    await count({
      ref: "e1",
      kind: "button",
      label: "펼치기",
      intent: "click",
    }),
    0,
  );
  assert.equal(await count({ ...pay, intent: "click" }), 0);
  await page.evaluate(() =>
    document
      .querySelectorAll("button")[1]
      .setAttribute("aria-expanded", "false"),
  );
  const before = [
    await count({
      ref: "e1",
      kind: "button",
      label: "펼치기",
      intent: "click",
    }),
    await count({ ...pay, intent: "click" }),
    await count({ ...pay, intent: "click", allow_human: true }),
    await count({
      ref: "e1",
      kind: "button",
      label: "다른 이름",
      intent: "click",
    }),
    await count({
      ref: "e3",
      kind: "input",
      label: "비밀번호",
      intent: "focus",
      allow_human: true,
    }),
    await count({
      ref: "e1",
      kind: "button",
      label: "펼치기",
      intent: "click",
      free: true,
    }),
  ];
  assert.deepEqual(before, [1, 0, 0, 0, 0, 0]);
  // 페이지 세계의 내장 함수를 판정이 지워지는 쪽으로 바꿔 끼운다. 엔진이 페이지 세계에서 돌면 결제 단추가 사람 몫이 아니게 된다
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
      await count({ ...pay, intent: "click" }),
      await count({ ...pay, intent: "click", allow_human: true }),
      await count({
        ref: "e3",
        kind: "input",
        label: "비밀번호",
        intent: "focus",
      }),
    ],
    [0, 0, 0],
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
        ref: "e4",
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
  assert.equal(await page.evaluate(() => window.paid), undefined);
  console.log(JSON.stringify({ isolated_selector_engine: true }));
} finally {
  await cdp.close(tab.id, AbortSignal.timeout(2000));
  await browser.close();
}
