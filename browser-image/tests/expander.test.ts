// 이름이 같은 펼치기 요소가 둘인 화면에서, 읽은 뒤 화면의 다른 곳이 바뀌어도 고른 쪽만 열리는지 실제 Chromium 으로 확인한다.
// 화면 구조는 옵션 펼침이 위와 아래에 똑같이 있는 상품 화면을 옮겼다. TEST_CHROMIUM 이 없으면 건너뛴다.

import assert from "node:assert/strict";
import test from "node:test";
import { chromium, selectors, type Page } from "playwright-core";
import { type ActRequest, playwrightDriver, runAct } from "../service/acts.ts";
import { pageExpression, selectorEngine } from "../service/page-read.ts";
import { screenRows } from "../service/targets.ts";

const executablePath = process.env.TEST_CHROMIUM;
const URL_NOW = "https://shop.example.org/products/1";
const rules = { ownedSites: [] };

const option = (place: string) => `
<section id="${place}"><div>옵션 선택 (필수)</div><div><div>
  <a href="#" role="button" aria-expanded="false" aria-haspopup="listbox">맛</a>
  <ul hidden><li>플레인 (품절)</li><li>레몬</li></ul>
</div></div></section>`;

const PAGE = `<!doctype html><meta charset="utf-8"><title>상품</title>
<main>${option("top")}<p>상품 설명</p>${option("bottom")}
<div id="extra"><button type="button" aria-expanded="false">삭제</button><button type="button" aria-expanded="false">삭제</button>
<button type="button" aria-expanded="false">바로구매</button><button type="button" aria-expanded="false">바로구매</button>
<a href="/other" role="button" aria-expanded="false">다른 화면</a></div></main>
<script>
document.addEventListener("click", (event) => {
  const toggle = event.target.closest("[aria-expanded]");
  if (!toggle) return;
  event.preventDefault();
  window.clicked = (window.clicked || []).concat(toggle.closest("section")?.id || toggle.textContent);
  const open = toggle.getAttribute("aria-expanded") !== "true";
  toggle.setAttribute("aria-expanded", String(open));
  if (toggle.nextElementSibling?.tagName === "UL") toggle.nextElementSibling.hidden = !open;
});
</script>`;

/** 늦게 뜨는 광고처럼 맨 앞에 링크 둘을 끼운다. 뒤 요소의 번호가 모두 밀린다. */
const lateAds = (page: Page) =>
  page.evaluate(() =>
    document.body.insertAdjacentHTML(
      "afterbegin",
      '<a href="/ad1">광고 하나</a><a href="/ad2">광고 둘</a>',
    ),
  );

test(
  "이름이 같은 펼치기 요소는 화면이 바뀌어도 고른 차례의 것만 열고, 그 밖의 경우는 누르지 않는다",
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
      route.fulfill({ contentType: "text/html; charset=utf-8", body: PAGE }),
    );
    const page = await context.newPage();
    const session = await context.newCDPSession(page);
    const driver = playwrightDriver(page, session, "fosexpander");

    /** 지금 화면을 읽고, 이름이 label 인 요소 가운데 ordinal 번째를 Control Plane 과 같은 모양의 대상으로 만든다. */
    async function read(label: string, ordinal: number) {
      await page.goto(URL_NOW);
      const value = (await driver.read()) as {
        url: string;
        document: string;
      };
      const rows = screenRows(value, () => true);
      const same = rows.filter((row) => row.label === label);
      const row = same[ordinal];
      const target = {
        ref: row.ref,
        kind: row.kind,
        label: row.label,
        human: row.human,
        state: row.state,
        ...(same.length > 1
          ? {
              rows: rows.map(
                (each) =>
                  [each.ref, each.kind, each.label, each.human] as [
                    string,
                    string,
                    string,
                    boolean,
                  ],
              ),
            }
          : {}),
        ...(row.expanded ? { expanded: row.expanded } : {}),
      };
      return { value, target };
    }
    const request = (
      seen: Awaited<ReturnType<typeof read>>,
      steps = 1,
    ): ActRequest => ({
      documentUrl: seen.value.url,
      document: seen.value.document,
      steps: Array.from({ length: steps }, () => ({
        action: "click" as const,
        target: seen.target,
        effect: "delegated",
        free: false,
        wide: false,
        allowHuman: false,
      })),
    });
    const act = (body: ActRequest) =>
      runAct(
        driver,
        body,
        rules,
        () => false,
        () => 5_000,
      );
    const clicked = () =>
      page.evaluate(
        () => (window as unknown as { clicked?: string[] }).clicked ?? [],
      );
    const refused = async (body: ActRequest) => {
      await assert.rejects(act(body), { code: "page_changed" });
      assert.deepEqual(await clicked(), []);
    };

    await t.test("위와 아래를 각각 누르면 그것만 열린다", async () => {
      for (const [ordinal, place] of [
        [0, "top"],
        [1, "bottom"],
      ] as const) {
        assert.equal((await act(request(await read("맛", ordinal)))).done, 1);
        assert.deepEqual(await clicked(), [place]);
      }
    });

    await t.test(
      "읽은 뒤 앞에 요소가 끼어 번호가 밀려도 고른 쪽을 누른다",
      async () => {
        for (const [ordinal, place] of [
          [0, "top"],
          [1, "bottom"],
        ] as const) {
          const seen = await read("맛", ordinal);
          await lateAds(page);
          assert.equal((await act(request(seen))).done, 1);
          assert.deepEqual(await clicked(), [place]);
        }
      },
    );

    await t.test("같은 이름의 수가 바뀌면 누르지 않는다", async () => {
      const seen = await read("맛", 0);
      await page.evaluate(() =>
        document.body.insertAdjacentHTML(
          "afterbegin",
          '<a href="#" role="button" aria-expanded="false">맛</a>',
        ),
      );
      await refused(request(seen));
    });

    await t.test(
      "그 요소의 펼침 값이 읽은 때와 다르면 누르지 않는다(연 것을 닫지 않는다)",
      async () => {
        const seen = await read("맛", 0);
        await lateAds(page);
        await page.evaluate(() =>
          document
            .querySelector("#top [aria-expanded]")!
            .setAttribute("aria-expanded", "true"),
        );
        await refused(request(seen));
      },
    );

    await t.test(
      "수는 같고 순서만 바뀌면 같은 차례의 펼치기를 열 뿐이다",
      async () => {
        const seen = await read("맛", 0);
        await page.evaluate(() =>
          document
            .querySelector("main")!
            .prepend(document.querySelector("#bottom")!),
        );
        await lateAds(page);
        assert.equal((await act(request(seen))).done, 1);
        assert.deepEqual(await clicked(), ["bottom"]);
      },
    );

    await t.test(
      "삭제, 구매 이름과 다른 주소로 가는 링크는 aria-expanded 가 있어도 다시 찾지 않는다",
      async () => {
        for (const label of ["삭제", "바로구매", "다른 화면"]) {
          const seen = await read(label, 0);
          assert.equal(seen.target.expanded, undefined, label);
          await lateAds(page);
          // 이름이 하나뿐인 대상도 번호가 밀리면 지금처럼 첫 대조에서 멈춘다
          await refused(request(seen));
        }
      },
    );

    await t.test("여러 단계 묶음에는 다시 찾기를 쓰지 않는다", async () => {
      const seen = await read("맛", 0);
      await lateAds(page);
      await refused(request(seen, 2));
    });

    await t.test(
      "결제 화면이 된 뒤의 읽기는 펼치기 표시를 붙이지 않는다",
      async () => {
        await page.goto(URL_NOW);
        await page.evaluate(() =>
          document.body.insertAdjacentHTML(
            "afterbegin",
            '<h2>주문서</h2><label><input type="radio">카드</label>',
          ),
        );
        const value = await session.send("Runtime.evaluate", {
          expression: pageExpression(),
          returnByValue: true,
        });
        const rows = screenRows(value.result.value, () => true);
        assert.ok(rows.some((row) => row.label === "맛"));
        assert.ok(rows.every((row) => row.expanded === undefined));
      },
    );
  },
);
