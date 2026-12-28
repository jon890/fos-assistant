// 화면 안의 팝업이나 덮개가 단추를 가려 누르지 못했을 때, 덮은 요소와 그 위에서 누를 수 있는 단추를 알리는지 실제 Chromium 으로 확인한다.
// TEST_CHROMIUM 이 없으면 Chromium 을 쓰는 검사를 건너뛴다.

import assert from "node:assert/strict";
import { test } from "node:test";
import { chromium, type Page, selectors } from "playwright-core";
import {
  failureCause,
  playwrightDriver,
  runAct,
  STEP_MARGIN_MS,
  STEP_TIMEOUT_MS,
} from "../../service/act/acts.ts";
import { selectorEngine } from "../../service/page/page-read.ts";
import { screenRows } from "../../service/act/targets.ts";

const executablePath = process.env.TEST_CHROMIUM;
const URL_NOW = "https://shop.example.org/";
const DIM = "position:fixed;inset:0;z-index:5;background:#0008";
const BOX =
  "position:fixed;left:200px;top:100px;width:500px;height:300px;z-index:6;background:#fff";
const MORE = `<button onclick="window.pressed=(window.pressed||0)+1">더보기</button>`;
const CLOSE = `<button onclick="for(const e of document.querySelectorAll('.pop'))e.remove()">닫기</button>`;
const POPUP = `<div class="pop dim" style="${DIM}"></div>
  <div class="pop" role="dialog" aria-label="오늘의 광고" style="${BOX}"><p>할인 안내</p>
    <button>오늘 그만 보기</button>${CLOSE}</div>`;

/** Playwright 가 가려진 요소를 굴려 보는 자리의 수다. 네 번 모두 가렸으면 다시 해도 같다. */
const SCROLL_TRIES = 4;

/**
 * 누르기를 시간이 아니라 시도한 횟수로 끝낸다. 굴려 볼 자리를 다 써도 누르지 못했으면 다음 시도 직전에 끊는다.
 * 짧은 시간으로 끊으면 컴퓨터가 바쁠 때 첫 시도가 가림을 확인하기도 전에 끝나 `covered` 가 아니라 `timeout` 이 되고, 누를 수 있는 단추도 눌리지 않는다.
 */
async function stopClickAfterTries(page: Page): Promise<void> {
  let calls = 0;
  let blocked = new AbortController();
  // Playwright 는 요소를 찾기 전에 한 번, 그 뒤 누르기를 시도할 때마다 그 직전에 이 처리기를 부른다. html 은 늘 보인다
  await page.addLocatorHandler(
    page.locator("html"),
    async () => {
      if (++calls > 1 + SCROLL_TRIES) blocked.abort();
    },
    { noWaitAfter: true },
  );
  const locator = page.locator.bind(page);
  page.locator = (...args) => {
    const target = locator(...args);
    const click = target.click.bind(target);
    target.click = (options) => {
      calls = 0;
      blocked = new AbortController();
      return click({ ...options, signal: blocked.signal });
    };
    return target;
  };
}

test("누르기를 시작한 뒤 끝을 보지 못한 시도가 있으면 가려져서 누르지 않은 것으로 보지 않는다", () => {
  const cause = (...log: string[]) => failureCause(new Error(log.join("\n")));
  assert.equal(cause("<div> intercepts pointer events"), "covered");
  assert.equal(cause("element is inert"), "covered");
  assert.equal(
    cause("performing click action", "<div> intercepts pointer events"),
    "covered",
    "누르는 순간 막힌 시도는 대상에 가지 않았다",
  );
  assert.notEqual(
    cause("<div> intercepts pointer events", "performing click action"),
    "covered",
  );
});

test(
  "덮인 단추를 누르지 못하면 무엇이 덮었는지와 그 위의 단추를 알린다",
  { skip: !executablePath },
  async (t) => {
    const browser = await chromium.launch({
      executablePath,
      args: ["--no-sandbox", "--disable-dev-shm-usage"],
    });
    t.after(() => browser.close());
    await selectors.register(
      "foscovered",
      { content: selectorEngine() },
      { contentScript: true },
    );
    const context = await browser.newContext({
      viewport: { width: 1000, height: 700 },
    });
    let body = "";
    await context.route("**/*", (route) =>
      route.fulfill({
        contentType: "text/html; charset=utf-8",
        body: `<!doctype html><meta charset="utf-8">${body}`,
      }),
    );
    const page = await context.newPage();
    await stopClickAfterTries(page);
    const session = await context.newCDPSession(page);
    // 누르기의 상한은 제품과 같게 둔다. 가려진 누르기는 시도한 횟수로 먼저 끝난다
    const remaining = () => STEP_TIMEOUT_MS + STEP_MARGIN_MS;
    const driver = playwrightDriver(
      page,
      session,
      "foscovered",
      false,
      remaining,
    );
    const open = async (html: string) => {
      body = html;
      await page.goto(URL_NOW);
    };
    const elements = async () =>
      (
        (await driver.read()) as unknown as {
          elements: { ref: string; label: string; blocked_by?: string }[];
        }
      ).elements;
    const press = async (label: string, effect = "write") => {
      const value = await driver.read();
      const row = screenRows(value, () => true).find(
        (each) => each.label === label,
      )!;
      return runAct(
        driver,
        {
          documentUrl: value.url as string,
          document: value.document as string,
          steps: [
            {
              action: "click",
              target: {
                ref: row.ref,
                kind: row.kind,
                label,
                human: row.human,
                state: row.state,
              },
              effect,
              free: false,
              allowHuman: false,
            },
          ],
        },
        { ownedSites: [] },
        () => false,
        remaining,
      );
    };
    const pressed = () =>
      page.evaluate(
        () => (window as unknown as { pressed?: number }).pressed ?? 0,
      );
    const names = (result: Awaited<ReturnType<typeof press>>) =>
      result.cover?.elements.map((each) => each.label);

    await t.test(
      "어두운 배경과 팝업 상자가 형제여도 팝업의 단추를 알리고, 그 번호로 닫으면 원래 단추가 눌린다",
      async () => {
        await open(`<main>${MORE}</main>${POPUP}`);
        const result = await press("더보기");
        assert.deepEqual(
          [result.done, result.stopped, names(result)],
          [0, "failed", ["오늘 그만 보기", "닫기"]],
        );
        assert.equal(await pressed(), 0);
        const close = result.cover!.elements[1];
        assert.equal(
          (await elements()).find((each) => each.ref === close.ref)?.label,
          "닫기",
        );
        assert.equal((await press("닫기")).done, 1);
        assert.equal((await press("더보기")).done, 1);
        assert.equal(await pressed(), 1);
      },
    );

    await t.test(
      "본문을 품은 웹 컴포넌트의 로딩 막이 덮으면 막만 알리고 본문의 다른 단추를 닫기 후보로 주지 않으며, 본문에 뜬 팝업은 그 단추로 닫는다",
      async () => {
        const shell = (veil: string, light = "") =>
          `<x-page><template shadowrootmode="open">${veil}<slot></slot></template>
            <div style="height:100px"><button>상관없는 단추</button></div><div style="height:300px">${MORE}</div>${light}</x-page>`;
        await open(
          shell(
            `<div role="status" aria-label="불러오는 중" style="position:fixed;left:0;top:100px;width:1000px;height:400px;z-index:5;background:#0008"></div>`,
          ),
        );
        const veiled = await press("더보기");
        assert.deepEqual(veiled.cover, {
          role: "status",
          name: "불러오는 중",
          elements: [],
        });
        await open(shell("", POPUP));
        const popped = await press("더보기");
        assert.deepEqual(names(popped), ["오늘 그만 보기", "닫기"]);
        assert.equal((await press("닫기")).done, 1);
        assert.equal((await press("더보기")).done, 1);
        assert.equal(await pressed(), 1);
      },
    );

    await t.test(
      "덮은 요소의 역할과 이름을 알리고, 팝업이 겹치면 맨 위 팝업의 단추만 알린다",
      async () => {
        await open(`<main>${MORE}</main><div id="portal">
          <div role="dialog" aria-label="첫 광고" style="${DIM}"><button>첫 광고 닫기</button></div>
          <div role="dialog" aria-label="둘째 광고" style="${DIM};z-index:9"><p style="margin-top:80px"><button>둘째 광고 닫기</button></p></div></div>`);
        const result = await press("더보기");
        assert.deepEqual(names(result), ["둘째 광고 닫기"]);
        await open(
          `<main>${MORE}</main><div role="dialog" aria-label="첫 광고" style="${DIM}">${CLOSE}</div>`,
        );
        const { role, name } = (await press("더보기")).cover!;
        assert.deepEqual([role, name], ["dialog", "첫 광고"]);
      },
    );

    await t.test(
      "누를 단추가 없는 덮개와 안을 볼 수 없는 끼워진 광고는 빈 목록으로 알린다",
      async () => {
        await open(
          `<main>${MORE}</main><div style="${DIM}">점검 중입니다</div>`,
        );
        const plain = await press("더보기");
        assert.deepEqual(plain.cover, {
          role: "div",
          name: "점검 중입니다",
          elements: [],
        });
        await open(
          `<main>${MORE}</main><iframe title="광고" srcdoc="<button>닫기</button>" style="${DIM};width:100%;height:100%"></iframe>`,
        );
        const framed = await press("더보기");
        assert.deepEqual(framed.cover, {
          role: "iframe",
          name: "광고",
          elements: [],
        });
      },
    );

    await t.test(
      "열린 dialog 가 화면을 막은 경우도 가린 것으로 알린다",
      async () => {
        await open(
          `<main>${MORE}</main><dialog aria-label="공지"><button onclick="this.closest('dialog').close()">확인</button></dialog><script>document.querySelector('dialog').showModal()</script>`,
        );
        const result = await press("더보기");
        assert.deepEqual(names(result), ["확인"]);
        assert.equal((await press("확인")).done, 1);
        assert.equal((await press("더보기")).done, 1);
      },
    );

    await t.test(
      "팝업 안을 굴려야 보이는 단추는 알리고, 꺼진 단추와 비밀번호 양식 안의 키패드는 알리지 않는다",
      async () => {
        const keys = Array.from(
          { length: 10 },
          (_, n) => `<button>${n}</button>`,
        );
        await open(`<main>${MORE}</main><div class="pop" role="dialog" aria-label="안내" style="${DIM}">
          <button disabled>꺼짐</button><button aria-disabled="true">흐림</button><form><label>결제 비밀번호<input type="password"></label>${keys.join("")}</form>
          <div style="height:200px;overflow:auto"><p style="height:900px">긴 안내</p>${CLOSE}</div></div>`);
        assert.deepEqual(names(await press("더보기")), ["닫기"]);
      },
    );

    await t.test("덮개 안의 결제 단추는 골라도 누르지 않는다", async () => {
      await open(
        `<main>${MORE}</main><div class="pop" role="dialog" aria-label="바로 결제" style="${DIM}"><button onclick="window.pressed=9">12,000원 결제하기</button>${CLOSE}</div>`,
      );
      const result = await press("12,000원 결제하기");
      assert.deepEqual([result.done, result.stopped], [0, "changed"]);
      assert.equal(await pressed(), 0);
      const value = await driver.read();
      assert.equal(
        (value as { payment_screen?: boolean }).payment_screen,
        true,
        "이 화면에서는 서버가 사람에게 넘긴다",
      );
    });

    await t.test(
      "읽기는 덮개를 피해 누를 수 없는 요소에만 덮였다고 표시한다",
      async () => {
        const link = `<a href="https://shop.example.org/news">소식</a>`;
        const covered = async () =>
          (await elements())
            .filter((each) => each.blocked_by === "covered")
            .map((each) => each.label);
        await open(`<main>${MORE}${link}</main>${POPUP}`);
        assert.deepEqual(await covered(), ["더보기", "소식"]);
        // 목록 상자 밖으로 밀린 단추의 자리에는 본문이 있을 뿐이다. 굴리면 바로 눌린다
        const list = (count: number, name: string, style = "") =>
          Array.from(
            { length: count },
            (_, n) =>
              `<button style="${style}" onclick="window.pressed=1">${name} ${n}</button>`,
          ).join("");
        const wide = `<section style="height:560px;background:#eee">넓은 본문</section>`;
        await open(
          `<div style="height:120px;overflow:auto">${list(30, "극장", "display:block")}</div>${wide}`,
        );
        assert.deepEqual(await covered(), []);
        const theater = await press("극장 10");
        assert.deepEqual([theater.done, await pressed()], [1, 1]);
        await open(
          `<div style="display:flex"><div style="width:300px;overflow-x:auto;white-space:nowrap">${list(12, "날짜")}</div><section style="flex:1;height:600px;background:#eee">넓은 본문</section></div>`,
        );
        assert.deepEqual(await covered(), []);
        // 상자가 자르지 못하는 고정 단추와, 상자 안에 보이는 단추는 덮이면 그대로 표시한다
        await open(
          `<div style="height:120px;overflow:auto">${list(1, "보임")}<button style="position:fixed;left:800px;top:500px">고정</button><button style="position:absolute;left:800px;top:600px">띄움</button></div>${POPUP}`,
        );
        assert.deepEqual(await covered(), ["보임 0", "고정", "띄움"]);
        const box = "height:120px;overflow:auto";
        const at = "left:800px;top:500px";
        // 바깥 상자가 자르지 못하는 띄운 상자 안의 단추와, 넘침이 없는 껍데기를 지난 단추는 덮인 것이다
        for (const inside of [
          `<div style="${box}"><div style="position:absolute;${at}"><button>안쪽</button></div></div>`,
          `<span style="overflow:hidden"><button style="position:relative;${at}">안쪽</button></span>`,
          `<div style="display:contents;overflow:hidden"><button style="position:relative;${at}">안쪽</button></div>`,
        ]) {
          await open(`${inside}${POPUP}`);
          assert.deepEqual(await covered(), ["안쪽"], inside);
        }
        // 변형한 상자는 고정한 단추도 자른다
        await open(
          `<div style="${box};transform:translateX(0)"><button style="position:fixed;${at}">안쪽</button></div>${POPUP}`,
        );
        assert.deepEqual(await covered(), []);
        await open(
          `<div style="position:fixed;top:0;left:0;right:0;height:60px;background:#fff">머리글</div><main>${MORE}</main>`,
        );
        // 굴릴 수 없는 화면이라 머리글을 피하지 못한다. 실제로도 눌리지 않는다
        assert.deepEqual(await covered(), ["더보기"]);
        assert.deepEqual(names(await press("더보기")), []);
      },
    );

    await t.test(
      "전체 배경과 작은 팝업 상자가 나뉘어 있으면 단추가 문서에 어떤 차례로 있어도 둘 다 덮였다고 표시한다",
      async () => {
        const dim = `<div style="${DIM}"></div>`;
        const box = `<div role="dialog" style="${BOX}"><button>닫기</button></div>`;
        const under = `<button style="position:absolute;left:400px;top:250px">상자 아래</button>`;
        const beside = `<button style="position:absolute;left:800px;top:600px">배경 아래</button>`;
        for (const popup of [`<div>${dim}${box}</div>`, `${dim}${box}`])
          for (const buttons of [under + beside, beside + under]) {
            await open(`<main>${buttons}</main>${popup}`);
            assert.deepEqual(
              (await elements())
                .filter((each) => each.blocked_by === "covered")
                .map((each) => each.label)
                .sort(),
              ["배경 아래", "상자 아래"],
              popup + buttons,
            );
          }
        // 배경 없이 작은 상자만 떠 있으면, 굴려서 피할 수 있는 단추는 덮인 것으로 보지 않는다. 단추 뒤에 깔린 넓은 요소도 덮은 것이 아니다
        const small = `<div style="position:absolute;inset:0;background:#eee"></div><main>${under}${beside}</main>${box}`;
        const covered = async () =>
          (await elements())
            .filter((each) => each.blocked_by)
            .map((each) => each.label);
        await open(small);
        assert.deepEqual(await covered(), ["상자 아래"]);
        await open(`${small}<p style="height:3000px"></p>`);
        assert.deepEqual(await covered(), []);
        assert.equal((await press("상자 아래")).done, 1);
      },
    );

    await t.test(
      "누르기를 받지 않는 단추는 덮인 것이 아니라서 그 단추를 품은 영역의 다른 단추를 닫기 후보로 주지 않는다",
      async () => {
        const others = `<button>목록</button><button>전체 삭제</button>`;
        await open(
          `<form style="height:500px">${others}<button type="button" style="pointer-events:none">신청하기</button><button type="button">신청 취소</button></form>`,
        );
        const passive = await press("신청하기");
        assert.deepEqual(
          [passive.done, passive.stopped, passive.cover],
          [0, "failed", undefined],
        );
        await open(
          `<main style="height:500px">${others}<section inert><button>저장</button></section></main>`,
        );
        const inert = await press("저장");
        assert.deepEqual(
          [inert.done, inert.stopped, inert.cover],
          [0, "failed", undefined],
        );
      },
    );

    await t.test(
      "덮은 것을 묻는 사이 팝업이 사라졌으면 덮은 요소가 없다고 답한다",
      async () => {
        await open(`<main>${MORE}</main>`);
        const value = await driver.read();
        const row = screenRows(value, () => true).find(
          (each) => each.label === "더보기",
        )!;
        const command = {
          op: "cover",
          intent: "click",
          ref: row.ref,
          kind: row.kind,
          label: row.label,
          effect: "write",
          seen: {
            document: value.document as string,
            state: row.state,
            same: 1,
          },
        };
        assert.deepEqual(
          await driver.command(
            command as unknown as Parameters<typeof driver.command>[0],
          ),
          { ok: true, cover: null },
        );
      },
    );

    await t.test(
      "결제 뒤 팝업을 닫는 누르기가 덮였으면 덮은 요소를 묻지도 알리지도 않는다",
      async () => {
        await open(
          `<main><button>12,000원 결제하기</button><button>나중에</button></main><div style="${DIM}">처리 중</div>`,
        );
        const log = t.mock.method(console, "error", () => {});
        const result = await press("나중에", "payment-dismiss");
        const lines = log.mock.calls.map((call) => String(call.arguments[0]));
        log.mock.restore();
        // 덮은 요소를 물으면 결제 누르기가 아닌 요청으로 거절돼, 가려진 것 말고 다른 까닭이 로그에 붙는다
        assert.match(
          lines.find((line) => line.includes("cause="))!,
          /cause=covered ms=/,
        );
        assert.deepEqual(
          [result.done, result.stopped, result.cover],
          [0, "failed", undefined],
        );
      },
    );

    await t.test(
      "팝업의 단추가 상한에 걸쳐 있으면 상한 뒤의 단추를 남기느라 앞의 단추를 빼지 않는다",
      async () => {
        const buttons = (count: number, name: string) =>
          Array.from(
            { length: count },
            (_, n) => `<button>${name} ${n}</button>`,
          ).join("");
        await open(
          `<main>${buttons(145, "상품")}</main><div role="dialog" aria-label="안내" style="${DIM}">${buttons(10, "선택")}</div>`,
        );
        const rows = await elements();
        assert.equal(rows.length, 150);
        assert.deepEqual(
          rows
            .map((each) => each.label)
            .filter((label) => label.startsWith("선택")),
          Array.from({ length: 10 }, (_, n) => `선택 ${n}`),
        );
      },
    );

    await t.test(
      "요소가 상한을 넘는 화면에서도 문서 끝에 붙은 팝업의 단추를 읽고 누를 수 있다",
      async () => {
        const many = Array.from(
          { length: 400 },
          (_, n) => `<button>상품 ${n}</button>`,
        ).join("");
        await open(`<main>${MORE}${many}</main>${POPUP}`);
        const rows = await elements();
        assert.equal(rows.length, 150);
        assert.deepEqual(
          rows.slice(-2).map((each) => each.label),
          ["오늘 그만 보기", "닫기"],
        );
        assert.deepEqual(names(await press("더보기")), [
          "오늘 그만 보기",
          "닫기",
        ]);
        assert.equal((await press("닫기")).done, 1);
        assert.equal((await press("더보기")).done, 1);
      },
    );
  },
);
