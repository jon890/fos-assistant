// 비서가 로그인과 인증 화면을 읽고 직접 누를 수 있는지 연습용 화면과 실제 Chromium 으로 확인한다.
// 누를지 고르는 것은 비서의 몫이라 여기서는 화면이 보이고 눌리는지만 본다. TEST_CHROMIUM 이 없으면 건너뛴다.

import assert from "node:assert/strict";
import { test } from "node:test";
import { chromium, selectors } from "playwright-core";
import {
  playwrightDriver,
  runAct,
  STEP_MARGIN_MS,
  STEP_TIMEOUT_MS,
} from "../../service/act/acts.ts";
import {
  pageExpression,
  selectorEngine,
} from "../../service/page/page-read.ts";
import { screenRows } from "../../service/act/targets.ts";

const executablePath = process.env.TEST_CHROMIUM;
const LOGIN = `<form onsubmit="event.preventDefault()"><label>아이디<input autocomplete="username"></label>
  <label>비밀번호<input type="password"></label><button>로그인</button></form>`;

test(
  "비서는 로그인과 인증 화면에서 읽은 것을 직접 누른다",
  { skip: !executablePath },
  async (t) => {
    const browser = await chromium.launch({
      executablePath,
      args: ["--no-sandbox", "--disable-dev-shm-usage"],
    });
    t.after(() => browser.close());
    await selectors.register(
      "foslogin",
      { content: selectorEngine() },
      { contentScript: true },
    );
    const context = await browser.newContext();
    let body = "";
    await context.route("**/*", (route) =>
      route.fulfill({
        contentType: "text/html; charset=utf-8",
        body: `<!doctype html><meta charset="utf-8">${body}`,
      }),
    );
    const page = await context.newPage();
    const remaining = () => STEP_TIMEOUT_MS + STEP_MARGIN_MS;
    const driver = playwrightDriver(
      page,
      await context.newCDPSession(page),
      "foslogin",
      false,
      remaining,
    );
    const open = async (html: string) => {
      body = html;
      await page.goto("https://id.example.test/login");
    };
    const read = async () => {
      const value = await driver.read();
      return { value, rows: screenRows(value, () => true) };
    };
    const press = async (label: string) => {
      const { value, rows } = await read();
      const idx = rows.findIndex((each) => each.label === label);
      assert.notEqual(idx, -1, label);
      const { ref, kind, human, state } = rows[idx];
      return runAct(
        driver,
        {
          documentUrl: value.url as string,
          document: value.document as string,
          steps: [
            {
              action: "click",
              target: { ref, kind, label, human, state },
              // Control Plane 이 browser_page_act 의 누르기에 보내는 값이다
              effect: "write",
              free: false,
              wide: false,
              allowHuman: false,
            },
          ],
        },
        { ownedSites: [] },
        () => false,
        remaining,
      );
    };
    const shown = () => page.locator("#state").textContent();

    await t.test(
      "앱에 넣을 코드가 탭 뒤에 있으면 탭을 누른 뒤에 읽힌다",
      async () => {
        await open(`${LOGIN}<button role="tab" onclick="document.querySelector('#code').hidden=false">일회용 번호</button>
          <div id="code" hidden><label>앱에 넣을 인증번호<input readonly value="48213907"></label></div>`);
        const codes = async () =>
          (
            (await page.evaluate(
              pageExpression({ op: "read", fieldValues: true }),
            )) as {
              elements: { shown_code?: string }[];
            }
          ).elements.flatMap((each) => each.shown_code ?? []);
        assert.deepEqual(await codes(), []);
        assert.equal((await press("일회용 번호")).done, 1);
        assert.deepEqual(await codes(), ["48213907"]);
      },
    );

    await t.test(
      "로그인 방식, 간편인증 열기, 인증 앱, 필수 동의, 승인 뒤의 확인을 차례로 누른다",
      async () => {
        await open(`${LOGIN}<p id="state"></p>
          <button onclick="document.querySelector('dialog').show()">간편인증</button>
          <dialog aria-label="간편인증"><form onsubmit="event.preventDefault()">
            <label><input type="radio" name="app">토스</label>
            <label>이름<input></label><label>휴대폰 번호<input type="tel"></label>
            <label><input type="checkbox">[필수] 제3자 제공 동의</label>
            <button type="button" onclick="document.querySelector('#state').textContent='끝'">인증 완료</button>
          </form></dialog>`);
        for (const label of [
          "간편인증",
          "토스",
          "[필수] 제3자 제공 동의",
          "인증 완료",
        ])
          assert.equal((await press(label)).done, 1, label);
        assert.equal(await shown(), "끝");
        assert.ok(await page.getByLabel("[필수]").isChecked());
      },
    );

    await t.test(
      "광고가 로그인 화면을 가리면 덮은 광고의 닫기를 알리고, 닫은 뒤 로그인 방식이 눌린다",
      async () => {
        await open(`${LOGIN}<p id="state"></p>
          <button onclick="document.querySelector('#state').textContent='QR'">QR 로그인</button>
          <div role="dialog" aria-label="오늘의 광고" style="position:fixed;inset:0;background:#fff">
            <button onclick="this.parentElement.remove()">닫기</button></div>`);
        const covered = await press("QR 로그인");
        assert.equal(covered.done, 0);
        assert.deepEqual(
          covered.cover?.elements.map((each) => each.label),
          ["닫기"],
        );
        assert.equal((await press("닫기")).done, 1);
        assert.equal((await press("QR 로그인")).done, 1);
        assert.equal(await shown(), "QR");
      },
    );

    await t.test(
      "광고 동의가 붙은 로그인 유지 물음은 글과 두 단추가 읽히고, 유지하지 않기를 누르면 로그인이 끝난다",
      async () => {
        await open(`<p id="state"></p><dialog open aria-label="로그인 유지"><p>로그인을 유지할까요? 유지하면 광고 수신에도 동의합니다</p>
          <button>유지하기</button><button onclick="document.querySelector('dialog').close();document.querySelector('#state').textContent='로그인됨'">유지하지 않기</button></dialog>`);
        const { value, rows } = await read();
        assert.match(JSON.stringify(value), /광고 수신에도 동의합니다/);
        assert.deepEqual(
          rows.map((each) => each.label),
          ["유지하기", "유지하지 않기"],
        );
        assert.equal((await press("유지하지 않기")).done, 1);
        assert.equal(await shown(), "로그인됨");
      },
    );

    await t.test("비밀번호 칸에는 비서가 글자를 넣지 못한다", async () => {
      await open(LOGIN);
      const { value, rows } = await read();
      const idx = rows.findIndex((each) => each.label === "비밀번호");
      assert.equal(
        (value.elements as { effect?: string }[])[idx].effect,
        "locked",
      );
    });
  },
);
