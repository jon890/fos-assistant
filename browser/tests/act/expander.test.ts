// 이름이 같은 펼치기 요소가 둘인 화면에서, 읽은 뒤 자리나 번호가 바뀌면 비슷한 것을 대신 누르지 않는지 실제 Chromium 으로 확인한다.
// 화면 구조는 옵션 펼침이 본문과 아래 구매 막대에 똑같이 있는 상품 화면을 옮겼다. 구매 막대에는 닫기 단추가 더 있다.
// TEST_CHROMIUM 이 없으면 Chromium 을 쓰는 검사를 건너뛴다.

import assert from "node:assert/strict";
import test from "node:test";
import { chromium, selectors, type Page } from "playwright-core";
import {
  type ActDriver,
  type ActRequest,
  playwrightDriver,
  runAct,
} from "../../service/act/acts.ts";
import { selectorEngine } from "../../service/page/page-read.ts";
import { screenRows, targetRow } from "../../service/act/targets.ts";

const executablePath = process.env.TEST_CHROMIUM;
const URL_NOW = "https://shop.example.org/products/1";
const rules = { ownedSites: [] };

const TOGGLE =
  'href="#" role="button" aria-expanded="false" aria-haspopup="listbox"';
const option = (place: string, before = "") => `
<section id="${place}">${before}<div>옵션 선택 (필수)</div><div><div>
  <a ${TOGGLE}>맛</a>
  <ul hidden><li>플레인 (품절)</li><li>레몬</li></ul>
</div></div></section>`;

const HTML = `<!doctype html><meta charset="utf-8"><title>상품</title>
<main>${option("top")}<p>상품 설명</p>${option("bottom", '<button type="button">닫기</button>')}</main>
<script>
document.addEventListener("click", (event) => {
  const toggle = event.target.closest("[aria-expanded]");
  if (!toggle) return;
  event.preventDefault();
  window.clicked = (window.clicked || []).concat(toggle.closest("section").id);
  const wasOpen = toggle.getAttribute("aria-expanded") === "true";
  toggle.setAttribute("aria-expanded", String(!wasOpen));
  toggle.nextElementSibling.hidden = wasOpen;
});
</script>`;

/** 늦게 뜨는 광고처럼 맨 앞에 링크 하나를 끼운다. 뒤 요소의 번호가 모두 밀린다. */
const lateAds = (page: Page) =>
  page.evaluate(() =>
    document.body.insertAdjacentHTML("afterbegin", '<a href="/ad">광고</a>'),
  );

/** 위와 아래 옵션의 자리를 바꾼다. */
const swap = (page: Page) =>
  page.evaluate(() =>
    document.querySelector("main")!.prepend(document.querySelector("#bottom")!),
  );

test(
  "이름이 같은 펼치기 요소의 자리나 번호가 바뀌면 아무것도 누르지 않고, 다시 읽은 번호로는 고른 것만 연다",
  { skip: !executablePath },
  async (t) => {
    const browser = await chromium.launch({
      executablePath,
      args: ["--no-sandbox", "--disable-dev-shm-usage"],
    });
    t.after(() => browser.close());
    await selectors.register(
      "fosexpander",
      { content: selectorEngine() },
      { contentScript: true },
    );
    const context = await browser.newContext();
    await context.route("**/*", (route) =>
      route.fulfill({ contentType: "text/html; charset=utf-8", body: HTML }),
    );
    const page = await context.newPage();
    const session = await context.newCDPSession(page);
    const driver = playwrightDriver(page, session, "fosexpander");
    const open = () => page.goto(URL_NOW);

    /** 지금 화면을 읽고, 이름이 "맛" 인 요소 가운데 ordinal 번째를 누르는 요청을 Control Plane 과 같은 모양으로 만든다. */
    async function read(ordinal: number, effect: string): Promise<ActRequest> {
      const value = (await driver.read()) as { url: string; document: string };
      const rows = screenRows(value, () => true);
      const matching = rows.filter((row) => row.label === "맛");
      return {
        documentUrl: value.url,
        document: value.document,
        steps: [
          {
            action: "click",
            target: {
              ...targetRow(matching[ordinal]),
              ...(matching.length > 1
                ? {
                    rows: rows.map((row) => [
                      row.ref,
                      row.kind,
                      row.label,
                      row.human,
                    ]),
                  }
                : {}),
            },
            effect,
            free: false,
            allowHuman: false,
          },
        ],
      };
    }
    const act = (request: ActRequest, hands: ActDriver = driver) =>
      runAct(
        hands,
        request,
        rules,
        () => false,
        () => 1_300,
      );
    const clicked = () =>
      page.evaluate(
        () => (window as unknown as { clicked?: string[] }).clicked ?? [],
      );

    for (const [selector, ordinal] of [
      ["#top a", 0],
      ["#bottom a", 1],
    ] as const) {
      await t.test(
        `집기 직전에 목록이 열리면 누르지 않는다 (${ordinal + 1}번째 요소)`,
        async () => {
          await open();
          const request = await read(ordinal, "write");
          const result = await act(request, {
            ...driver,
            click: async (command, timeout) => {
              await page.locator(selector).evaluate((el) => {
                el.setAttribute("aria-expanded", "true");
                el.nextElementSibling?.removeAttribute("hidden");
              });
              return driver.click(command, timeout);
            },
          });
          assert.equal(result.done, 0);
          assert.equal(result.stopped, "changed");
          assert.deepEqual(await clicked(), []);
          assert.equal(
            await page.locator(selector).getAttribute("aria-expanded"),
            "true",
          );
        },
      );
    }

    await t.test(
      "이름이 하나뿐인 목록도 읽은 뒤 저절로 열리면 누르지 않는다",
      async () => {
        await open();
        await page.locator("#bottom").evaluate((el) => el.remove());
        const request = await read(0, "write");
        await page.locator("#top a").evaluate((el) => {
          el.setAttribute("aria-expanded", "true");
          el.nextElementSibling?.removeAttribute("hidden");
        });
        await assert.rejects(act(request), { code: "page_changed" });
        assert.deepEqual(await clicked(), []);
        assert.equal((await read(0, "write")).steps[0].target.expanded, true);
      },
    );

    // write 는 일반 누르기, delegated 는 맡긴 구매의 누르기다
    for (const effect of ["write", "delegated"])
      for (const [ordinal, place] of [
        [0, "top"],
        [1, "bottom"],
      ] as const) {
        const name = `${effect}, ${place}`;

        // 시나리오: 화면이 읽은 때 그대로면 위와 아래 가운데 고른 것만 열린다
        await t.test(`화면이 그대로면 고른 것만 연다: ${name}`, async () => {
          await open();
          assert.equal((await act(await read(ordinal, effect))).done, 1);
          assert.deepEqual(await clicked(), [place]);
        });

        // 시나리오: 읽은 뒤 두 옵션의 자리만 바뀐다
        await t.test(
          `두 요소의 자리가 바뀌면 아무것도 누르지 않는다: ${name}`,
          async () => {
            await open();
            const request = await read(ordinal, effect);
            await swap(page);
            await assert.rejects(act(request), { code: "page_changed" });
            assert.deepEqual(await clicked(), []);
          },
        );

        // 시나리오: 읽은 뒤 광고가 끼어 번호가 밀린다. 거절당한 비서가 화면을 다시 읽고 새 번호로 누른다
        await t.test(
          `번호가 밀리면 누르지 않고, 다시 읽은 번호로는 고른 것을 연다: ${name}`,
          async () => {
            await open();
            const request = await read(ordinal, effect);
            await lateAds(page);
            await assert.rejects(act(request), { code: "page_changed" });
            assert.deepEqual(await clicked(), []);
            assert.equal((await act(await read(ordinal, effect))).done, 1);
            assert.deepEqual(await clicked(), [place]);
          },
        );

        // 시나리오: 첫 대조는 지났는데 요소를 집기 직전에 광고가 끼어 번호가 밀린다
        await t.test(
          `집기 직전에 번호가 밀려도 누르지 않는다: ${name}`,
          async () => {
            await open();
            const request = await read(ordinal, effect);
            const result = await act(request, {
              ...driver,
              click: async (command, timeout) => {
                await lateAds(page);
                return driver.click(command, timeout);
              },
            });
            assert.equal(result.done, 0);
            assert.equal(result.stopped, "changed");
            assert.deepEqual(await clicked(), []);
          },
        );
      }
  },
);
