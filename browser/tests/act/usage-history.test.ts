// 고정 띠, 매초 바뀌는 글, 라벨에 덮인 라디오, 늘어나는 더보기가 있는 이용 내역 화면을 비서의 손으로 누를 수 있는지 실제 Chromium 으로 확인한다.
// TEST_CHROMIUM 이 없으면 Chromium 을 쓰는 검사를 건너뛴다.

import assert from "node:assert/strict";
import { test } from "node:test";
import { chromium, selectors } from "playwright-core";
import { playwrightDriver, runAct } from "../../service/act/acts.ts";
import {
  elementSelector,
  selectorEngine,
} from "../../service/page/page-read.ts";
import {
  screenRows,
  type NameRow,
  type ScreenRow,
  unchanged,
} from "../../service/act/targets.ts";
import { usageHistory, type UsageHistory } from "./usage-history.ts";

const executablePath = process.env.TEST_CHROMIUM;
const URL_NOW = "https://usage.example.org/history";

test("스스로 바뀌는 이름 몇 개만 다르면 일반 누르기의 대상으로 받고, 목록 내용이 바뀌었으면 받지 않는다", () => {
  const rows = (labels: string[]): ScreenRow[] =>
    labels.map((label, index) => ({
      ref: `e${index + 1}`,
      kind: "button",
      label,
      human: false,
      state: "",
      reason: "",
      free: false,
      href: "",
    }));
  const labels = Array.from({ length: 40 }, (_, n) =>
    n === 20 || n === 39 ? "상세" : `항목 ${n}`,
  );
  const target = {
    ref: "e21",
    kind: "button",
    label: "상세",
    human: false,
    state: "" as const,
    rows: rows(labels).map((row): NameRow => [
      row.ref,
      row.kind,
      row.label,
      row.human,
    ]),
  };
  const now = (changes: Record<number, string>) =>
    rows(labels.map((label, index) => changes[index] ?? label));
  assert.ok(unchanged(now({ 0: "남은 시간 09:59" }), target, true));
  assert.equal(
    unchanged(now({ 0: "남은 시간 09:59" }), target),
    null,
    "승인한 누르기는 화면 전체가 같아야 한다",
  );
  assert.equal(
    unchanged(now({ 19: "다른 항목" }), target, true),
    null,
    "대상 가까이의 이름이 바뀌면 다른 줄의 단추일 수 있다",
  );
  assert.equal(
    unchanged(now({ 0: "a", 1: "b", 2: "c", 3: "d" }), target, true),
    null,
    "이름이 여럿 바뀌면 다른 목록일 수 있다",
  );
  assert.equal(
    unchanged(now({ 0: "상세" }), target, true),
    null,
    "이름이 같은 단추가 늘면 받지 않는다",
  );
});

test(
  "이용 내역 화면의 조회 기간과 더보기를 누른다",
  { skip: !executablePath },
  async (t) => {
    const browser = await chromium.launch({
      executablePath,
      args: ["--no-sandbox", "--disable-dev-shm-usage"],
    });
    t.after(() => browser.close());
    await selectors.register(
      "fosusage",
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
    const session = await context.newCDPSession(page);
    let left = 30_000;
    const remaining = () => left;
    const driver = playwrightDriver(
      page,
      session,
      "fosusage",
      false,
      remaining,
    );
    const show = async (html: string) => {
      left = 30_000;
      body = html;
      await page.goto(URL_NOW);
    };
    const open = (options: UsageHistory) => show(usageHistory(options));
    type Read = Awaited<ReturnType<typeof driver.read>> & {
      text: string;
      text_truncated: boolean;
      elements_truncated: boolean;
      elements: { ref: string; pressable: boolean }[];
    };
    const read = async () => (await driver.read()) as Read;
    const rowOf = (value: Read, label: string) =>
      screenRows(value, () => true).find((each) => each.label === label)!;
    const press = (value: Read, label: string, count = 1, effect = "write") => {
      const { ref, kind, human, state } = rowOf(value, label);
      const step = {
        action: "click" as const,
        target: { ref, kind, label, human, state },
        effect,
        free: false,
        allowHuman: false,
      };
      return runAct(
        driver,
        {
          documentUrl: value.url as string,
          document: value.document as string,
          steps: Array.from({ length: count }, () => step),
        },
        { ownedSites: [] },
        () => false,
        remaining,
      );
    };
    const period = () =>
      page.evaluate(() => (window as unknown as { period?: string }).period);
    const listed = () => page.locator("#list li").count();
    // 추천 글이 링크로 바뀌면 뒤 요소의 번호가 하나씩 밀린다
    const shift = () =>
      page.evaluate(() => {
        document.getElementById("ad")!.innerHTML = '<a href="/ad">추천</a>';
      });

    await t.test(
      "라디오 단추가 자기 라벨에 덮였으면 라벨을 눌러 고른다. 고정 띠와 바뀌는 글이 있어도 같다",
      async () => {
        for (const options of [
          { coveredRadio: true },
          { coveredRadio: true, bars: true, clock: true, ticker: 300 },
        ]) {
          await open(options);
          const value = await read();
          assert.equal((await press(value, "1년")).done, 1);
          assert.equal(await period(), "12");
        }
      },
    );

    await t.test(
      "자기 라벨 안의 tabindex 꾸밈과 투명 라벨이 덮은 라디오도 고른다",
      async () => {
        for (const style of ["", "opacity:0"]) {
          await show(
            `<label style="position:absolute;left:20px;top:20px;width:120px;height:50px;${style}">
              <input id="r" type="radio" name="period" onchange="window.period='12'">
              <span tabindex="0">1년</span>
            </label>`,
          );
          const before = await read();
          assert.equal((await press(before, "1년")).done, 1, style);
          assert.equal(await period(), "12", style);
        }
      },
    );

    await t.test(
      "숨기거나 꾸밈으로 덮은 체크 칸은 보이는 이름표를 누르고 켜진 상태를 다시 읽는다",
      async () => {
        for (const style of [
          "left:-9999px",
          "width:1px;height:1px;opacity:0",
          "left:80px;width:20px;height:20px",
        ]) {
          await show(
            `<div style="position:relative;height:60px">
              <input id="c" type="checkbox" style="position:absolute;${style}">
              <span style="position:absolute;left:80px;width:40px;height:40px;background:#eee"></span>
              <label for="c" style="position:absolute;left:140px" onclick="if(event.target===this) window.period='이름표'">동의</label>
            </div>`,
          );
          left = 1_500;
          const before = await read();
          const checkbox = rowOf(before, "동의");
          assert.equal(checkbox.state, false);
          assert.equal(
            before.elements.find((row) => row.ref === checkbox.ref)?.pressable,
            true,
          );
          assert.equal((await press(before, "동의")).done, 1, style);
          assert.equal(await period(), "이름표", style);
          assert.equal(rowOf(await read(), "동의").state, true);
        }
      },
    );

    await t.test(
      "화면 밖의 체크 칸 이름표에 약관 링크가 있으면 이름표와 링크를 누르지 않는다",
      async () => {
        await show(
          `<input id="c" type="checkbox" style="position:absolute;left:-9999px">
            <label for="c" onclick="window.period='이름표'">동의 <a href="/terms">약관</a></label>`,
        );
        left = 1_500;
        assert.equal((await press(await read(), "동의 약관")).done, 0);
        assert.equal(await period(), undefined);
        assert.equal(page.url(), URL_NOW);
        assert.equal(rowOf(await read(), "동의 약관").state, false);
      },
    );

    await t.test(
      "체크 칸 바깥 이름표를 감싼 링크나 단추가 칸을 감싸지 않으면 이름표를 누르지 않는다",
      async () => {
        for (const [tag, opening] of [
          ["a", "<a href='/terms'>"],
          ["button", "<button type='button'>"],
        ]) {
          await show(
            `<input id="c" type="checkbox" style="position:absolute;left:-9999px">
              ${opening}<label for="c" onclick="window.period='이름표'">동의</label></${tag}>`,
          );
          left = 1_500;
          const before = await read();
          assert.equal((await press(before, "동의")).done, 0, tag);
          assert.equal(await period(), undefined, tag);
          assert.equal(page.url(), URL_NOW, tag);
          assert.equal(rowOf(await read(), "동의").state, false, tag);
        }
      },
    );

    await t.test(
      "라벨 안에 다른 링크가 있으면 라벨을 누르지 않고 라벨에 가렸다고 답한다",
      async () => {
        await show(
          `<div style="position:relative;height:60px"><input type="checkbox" id="c" style="position:absolute;inset:0;width:300px;height:60px"><label for="c" style="position:absolute;inset:0;width:300px;background:#eee">동의 <a href="/terms">약관</a></label></div>`,
        );
        left = 15_000;
        const result = await press(await read(), "동의 약관");
        assert.deepEqual(
          [result.done, result.stopped, result.cover],
          [0, "failed", { role: "label", name: "동의 약관", elements: [] }],
        );
        assert.equal(page.url(), URL_NOW);
      },
    );

    await t.test(
      "읽은 뒤 추천 글이 바뀌어 번호가 밀려도 일반 누르기는 읽은 바로 그 요소를 누르고, 승인한 누르기는 누르지 않는다",
      async () => {
        for (const label of ["1년", "더보기"]) {
          await open({ bars: true, bottomBar: true });
          const value = await read();
          await shift();
          assert.equal((await press(value, label)).done, 1);
          const again = await read();
          await page.evaluate(() => {
            document.getElementById("ad")!.textContent = "추천";
          });
          await assert.rejects(press(again, label, 1, "approved"), {
            code: "page_changed",
          });
        }
        assert.equal(await listed(), 40);
      },
    );

    await t.test(
      "번호가 밀렸고 요소가 다른 항목에 다시 쓰였으면 이름이 하나뿐이어도 누르지 않는다",
      async () => {
        await show(
          `<div id="ad"></div><div><p id="name">가 상품</p><button onclick="window.period='눌림'">선택</button></div>`,
        );
        const value = await read();
        await shift();
        await page.evaluate(() => {
          document.getElementById("name")!.textContent = "나 상품";
        });
        await assert.rejects(press(value, "선택"), { code: "page_changed" });
        assert.equal(await period(), undefined);
      },
    );

    await t.test(
      "항목의 설명이 길거나 뒷부분만 바뀌었거나 견줄 글이 없어도, 다시 쓰인 요소의 단추는 누르지 않는다",
      async () => {
        const long = "자세한 설명 ".repeat(60);
        const button = `<button onclick="window.period='눌림'">선택</button>`;
        for (const [card, before, after] of [
          // 부모의 글이 200자를 넘는다
          [`<p id="name"></p>${button}`, `가 상품 ${long}`, `나 상품 ${long}`],
          // 앞 80자가 같고 뒤만 다르다
          [
            `<p id="name"></p>${button}`,
            `${"같은 안내 ".repeat(20)}가 상품`,
            `${"같은 안내 ".repeat(20)}나 상품`,
          ],
          // 긴 부모 안에서 단추 옆에 글이 없다
          [
            `<p id="name"></p><div>${button}</div>`,
            `가 상품 ${long}`,
            `나 상품 ${long}`,
          ],
          // 이름과 단추 사이에 항목마다 같은 글이 있다
          [
            `<p id="name"></p><p>${long}</p><p>무료배송</p>${button}`,
            "가 상품",
            "나 상품",
          ],
          // 항목마다 같은 글이 단추와 한 상자에 묶여 있다
          [
            `<p id="name"></p><div><span>무료배송</span>${button}</div>`,
            `가 상품 ${long}`,
            `나 상품 ${long}`,
          ],
          // 옆 글이 비교할 수 있는 길이를 넘고 반대쪽에 항목마다 같은 글이 있다
          [
            `<p id="name"></p>${button}<p>공유하기</p>`,
            `가 상품 ${long.repeat(12)}`,
            `나 상품 ${long.repeat(12)}`,
          ],
        ] as const) {
          await show(`<div id="ad"></div><div>${card}</div>`);
          const fill = (value: string) =>
            page.evaluate((value) => {
              document.getElementById("name")!.textContent = value;
            }, value);
          await fill(before);
          const value = await read();
          await shift();
          await fill(after);
          await assert.rejects(press(value, "선택"), { code: "page_changed" });
          assert.equal(await period(), undefined);
        }
      },
    );

    await t.test(
      "설명이 긴 항목이라도 글이 그대로면 번호가 밀린 뒤 읽은 단추를 누른다",
      async () => {
        await show(
          `<div id="ad"></div><div><p>${"자세한 설명 ".repeat(60)}</p><button onclick="window.period='눌림'">선택</button></div>`,
        );
        const value = await read();
        await shift();
        assert.equal((await press(value, "선택")).done, 1);
        assert.equal(await period(), "눌림");
      },
    );

    await t.test(
      "불러오는 막이 뜬 채 시작해도 막이 걷히며 새로 그려진 더보기를 이어서 끝까지 누른다",
      async () => {
        await open({ bars: true, veil: 400, redraw: true });
        await page.locator("#more").click();
        const result = await press(await read(), "더보기", 3);
        assert.deepEqual([result.done, result.stopped], [3, undefined]);
        await page.waitForFunction(
          () => document.querySelectorAll("#list li").length === 100,
        );
      },
    );

    await t.test(
      "가려진 사이 번호가 밀린 승인한 누르기도 화면이 바뀐 것이 아니라 가려진 것으로 답한다",
      async () => {
        await open({ veil: 60_000 });
        await page.locator("#more").click();
        left = 1_500;
        const acting = press(await read(), "조회", 1, "approved");
        await page.waitForTimeout(700);
        await shift();
        const result = await acting;
        assert.deepEqual(
          [result.done, result.stopped, result.cover],
          [0, "failed", { role: "status", name: "불러오는 중", elements: [] }],
        );
      },
    );

    await t.test(
      "고정 띠 아래에 있는 요소는 누르기 전에 띠 밖으로 옮긴다",
      async () => {
        // 위 띠 아래와 아래 띠 아래에 차례로 둔다
        for (const top of [100, 650]) {
          await open({ bars: true, bottomBar: true, shown: 60 });
          const onTop = () =>
            page.evaluate(() => {
              const more = document.getElementById("more")!;
              const box = more.getBoundingClientRect();
              return document.elementFromPoint(500, box.top + 20) === more;
            });
          await page.evaluate((top) => {
            const more = document.getElementById("more")!;
            document.body.style.paddingBottom = "900px";
            scrollTo(0, more.offsetTop - top);
          }, top);
          assert.equal(await onTop(), false);
          const value = await read();
          const { ref, kind, label, state } = rowOf(value, "더보기");
          const seen = { document: value.document, state, same: 1 };
          const command = {
            ref,
            kind,
            label,
            seen,
            intent: "click",
            aim: true,
          };
          await page.locator(elementSelector("fosusage", command)).count();
          assert.equal(await onTop(), true);
        }
      },
    );

    await t.test(
      "더보기를 여러 번 누르는 묶음으로 500건을 모두 펼쳐 끝까지 읽고, 더 길면 잘렸다고 알린다",
      async () => {
        await open({ bars: true, bottomBar: true, clock: true, ticker: 300 });
        assert.equal((await press(await read(), "더보기", 24)).done, 24);
        const whole = await read();
        assert.equal(whole.text_truncated, false);
        assert.match(whole.text, /지어낸 가게 500\b/);
        await open({ total: 1_500, shown: 1_480 });
        const long = await read();
        assert.equal(long.text_truncated, true);
        assert.doesNotMatch(long.text, /지어낸 가게 1480\b/);
        assert.ok(rowOf(long, "더보기"), "글이 잘려도 더보기는 목록에 남는다");
      },
    );
  },
);
