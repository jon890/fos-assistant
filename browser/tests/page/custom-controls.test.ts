import assert from "node:assert/strict";
import test from "node:test";
import { chromium, selectors } from "playwright-core";
import {
  elementSelector,
  pageExpression,
  selectorEngine,
} from "../../service/page/page-read.ts";
import { limits } from "../../service/page/read-values.ts";

type Row = {
  ref: string;
  label: string;
  kind: string;
  pressable: boolean;
  effect?: string;
};

const options = (labels: string[]) =>
  `<div role="listbox">${labels.map((label) => `<div role="option">${label}</div>`).join("")}</div>`;
const combo = (text: string) => `<div role="combobox">${text}</div>`;
const period = (text: string, attrs = "") =>
  `<div aria-haspopup="dialog" aria-expanded="false" style="cursor:pointer" ${attrs}>${text}</div>`;
const icon =
  '<svg aria-hidden="true" width="16" height="16"><path d="M1 4l7 7 7-7"/></svg>';
const calendar = (count: number) =>
  `<div role="grid" style="display:grid;grid-template-columns:repeat(7,40px)">${Array.from({ length: count }, (_, i) => `<div role="gridcell" ${i === 6 ? 'aria-disabled="true"' : ""}>${i + 1}일</div>`).join("")}</div>`;

test(
  "Chromium에서 날짜와 기간, 목록을 읽고 번호로 고른다",
  { skip: !process.env.TEST_CHROMIUM },
  async (t) => {
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    t.after(() => browser.close());
    const engine = "foscustomcontrols";
    await selectors.register(
      engine,
      { content: selectorEngine() },
      { contentScript: true },
    );
    const page = await browser.newPage();
    await page.route("https://example.org/", (route) =>
      route.fulfill({ contentType: "text/html", body: "<!doctype html>" }),
    );
    await page.goto("https://example.org/");
    const read = async (purchaseAssigned = false) =>
      (await page.evaluate(
        pageExpression({ op: "read", purchaseAssigned }),
      )) as { elements: Row[]; elements_truncated: boolean };
    const labels = async (purchaseAssigned = false) =>
      (await read(purchaseAssigned)).elements.map(({ label }) => label);
    const target = (row: Row, purchaseAssigned = false) =>
      page.locator(
        elementSelector(engine, {
          op: "locate",
          intent: "click",
          effect: "write",
          aim: true,
          purchaseAssigned,
          ref: row.ref,
          kind: row.kind,
          label: row.label,
        }),
      );
    const press = async (label: string) => {
      const row = (await read()).elements.find((each) => each.label === label);
      assert.ok(row?.pressable, label);
      await target(row).click();
    };

    await t.test(
      "숨긴 파일 칸의 이름표와 기간 칸이 함께 있어도 둘 다 읽고 다른 이름표는 세지 않는다",
      async () => {
        await page.setContent(
          `${period("2026년 3월")}<label for="file">이력서 올리기</label><input id="file" type="file" hidden><label for="name">이름</label><input id="name">`,
        );
        assert.deepEqual(await labels(), [
          "2026년 3월",
          "이력서 올리기",
          "이름",
        ]);
      },
    );

    await t.test("기간을 열고 시작월 목록에서 월을 고른다", async () => {
      await page.setContent(`${period(`2026년 3월 ${icon} 현재 ${icon}`, 'aria-label="조회 기간" onclick="picker.hidden=false"')}
      <div role="dialog" id="picker" hidden>
        <button role="combobox" aria-expanded="false" onclick="months.hidden=false">시작월</button>
        <div role="listbox" id="months" hidden><div role="option" onclick="result.value=this.textContent">4월</div></div>
      </div><output id="result"></output>`);
      assert.deepEqual(await labels(), ["조회 기간"]);
      await press("조회 기간");
      await press("시작월");
      await press("4월");
      assert.equal(await page.locator("output").textContent(), "4월");
    });

    await t.test("달력의 날짜와 목록 상자에만 번호가 붙는다", async () => {
      await page.setContent(calendar(31));
      const days = (await read()).elements;
      assert.ok(days.find(({ label }) => label === "5일")?.pressable);
      assert.equal(days.find(({ label }) => label === "7일")?.pressable, false);
      await page.setContent(calendar(27) + '<div role="gridcell">3일</div>');
      assert.deepEqual(await labels(), []);
      await page.setContent(`<span id="picker-name">종목</span><div role="combobox" aria-labelledby="picker-name" onclick="choices.hidden=false">종목 선택</div>
      <div role="listbox" id="choices" hidden><div role="option">가상 종목</div></div>`);
      await press("종목");
      assert.deepEqual(await labels(), ["종목", "가상 종목"]);
    });

    await t.test("기간 형식과 조작 칸의 범위를 확인한다", async () => {
      for (const name of [
        "2026.12.01",
        "2026년 12월",
        "3월",
        "3개월",
        "2026.01.01 ~ 2026.12.31",
        "2026.12.01 ~ 현재",
        "2026년 3월 현재",
      ]) {
        await page.setContent(period(name));
        assert.deepEqual(await labels(), [name]);
      }
      await page.setContent(period(`2026년 3월 ${icon} 현재 ${icon}`));
      assert.deepEqual(await labels(), ["2026년 3월 현재"]);
      const omitted = [
        period("3개월 설명"),
        period("2026.12.01 900원"),
        period("3월", 'aria-label="설정"'),
        period(`2026년 현재 ${icon}`),
        period(`3월 현재 ${icon}`),
        period(`3개월 현재 ${icon}`),
        ...["900원", "결제", "주문", "동의"].flatMap((suffix) => [
          period(`2026년 3월 현재 ${suffix} ${icon}`),
          period(`2026년 3월 현재 ${icon}`, `aria-label="조회 기간 ${suffix}"`),
        ]),
        ...[
          icon.replace('aria-hidden="true"', 'aria-hidden="false"'),
          icon.replace("<svg ", '<svg aria-label="안내" '),
          icon.replace("<path", "<title>안내</title><path"),
          icon.replace("<path", "<text>안내</text><path"),
          icon.replace("<path", '<a href="#안내"></a><path'),
          icon.replace("<path", '<path onclick="void 0"'),
        ].map((shape) => period(`2026년 3월 현재 ${shape}`)),
        combo(`다른 값 ${icon}`),
        combo('<img alt="" width="20" height="20">다른 값'),
        combo(
          '<template shadowrootmode="open"><span>안내</span></template>다른 값',
        ),
        `<x-view><template shadowrootmode="open"><slot></slot></template>${combo("다른 값")}</x-view>`,
        `<style>.generated::after{content:"안내"}</style><div class="generated" role="combobox">다른 값</div>`,
        `<div aria-label="인증">${combo("다른 값")}</div>`,
        combo("결제"),
        combo('<span tabindex="0">다른 값</span>'),
      ];
      for (const fixture of omitted) {
        await page.setContent(`${fixture}<button>조회</button>`);
        assert.deepEqual(await labels(), ["조회"]);
      }
      await page.setContent(
        combo('<input aria-label="검색어">') +
          combo("<button>기존 단추</button>"),
      );
      assert.deepEqual(await labels(), ["검색어", "기존 단추"]);
    });

    await t.test(
      "기존 목록 선택지는 화면의 용도가 달라도 번호가 붙는다",
      async () => {
        const examples = [
          [true, "<h1>상품</h1>", ["작은 크기", "큰 크기"]],
          [false, "<button>주문하기</button>", ["파란색", "노란색"]],
          [
            false,
            '<form><input type="password" aria-label="비밀번호"><button>로그인</button></form>',
            ["서울", "부산"],
          ],
          [
            false,
            '<form><label>비밀번호<input type="password"></label><button>가입</button></form>',
            ["1월", "2월"],
          ],
          [false, "<p>정렬</p>", ["구매 많은 순", "최근 순"]],
        ] as const;
        for (const [purchase, html, expected] of examples) {
          await page.setContent(`${html}${options([...expected])}`);
          const original = (await read(purchase)).elements.filter(({ label }) =>
            expected.some((name) => name === label),
          );
          assert.deepEqual(
            original.map(({ label }) => label),
            [...expected],
          );
          await page.setContent(
            `${html}${options([...expected])}${period("3개월")}`,
          );
          const current = (await read(purchase)).elements.filter(({ label }) =>
            expected.some((name) => name === label),
          );
          assert.deepEqual(current, original);
        }
      },
    );

    await t.test("조작 직전에 화면과 조작 대상을 다시 확인한다", async () => {
      await page.setContent(combo("지역"));
      const [row] = (await read()).elements;
      assert.equal(await target(row).count(), 1);
      assert.deepEqual(await labels(true), []);
      assert.equal(await target(row, true).count(), 0);
      await page.setContent(combo("지역") + '<input type="password">');
      assert.equal(await target(row).count(), 0);

      await page.setContent(
        period(`2026년 3월 현재 ${icon}`, 'aria-label="조회 기간"'),
      );
      const [range] = (await read()).elements;
      assert.equal(await target(range).count(), 1);
      await page.locator("svg path").evaluate((shape) => {
        shape.setAttribute("onclick", "void 0");
      });
      assert.deepEqual(await labels(), []);
      assert.equal(await target(range).count(), 0);
    });

    await t.test(
      "긴 표에서는 기존 단추를 먼저 담고 팝업의 선택 칸도 보여 준다",
      async () => {
        const table = (withControls: boolean) =>
          `<table>${Array.from({ length: limits.MAX_ELEMENTS }, (_, index) => `<tr><td>${withControls ? combo(`선택 ${index}`) : "값"}</td><td><button>행 열기 ${index}</button></td></tr>`).join("")}</table>`;
        await page.setContent(table(false));
        const original = await labels();
        await page.setContent(table(true));
        assert.deepEqual(await labels(), original);
        assert.equal((await read()).elements_truncated, true);
        await page.setContent(
          `${table(false)}<div role="dialog" style="position:fixed;top:20px;left:20px;background:white">${combo("팝업의 선택")}</div>`,
        );
        assert.ok((await labels()).includes("팝업의 선택"));
      },
    );

    await t.test("날짜가 많은 팝업에서도 기존 단추가 모두 남는다", async () => {
      const inputs = Array.from(
        { length: limits.MAX_ELEMENTS + 1 },
        (_, index) => `<input aria-label="조건 ${index}">`,
      ).join("");
      const popup = (withDays: boolean) =>
        `<div role="dialog" style="position:fixed;top:20px;left:20px;background:white">
          <button>이전 달</button>${withDays ? calendar(31) : ""}
          <button>적용</button><button>닫기</button>
        </div>`;
      const buttons = async () =>
        (await read()).elements
          .filter(
            ({ kind, label }) => kind === "button" && !/^\d+일$/.test(label),
          )
          .map(({ label }) => label);

      const pageBeforePopup = `<button>조회</button>${inputs}`;
      await page.setContent(pageBeforePopup + popup(false));
      const original = await buttons();
      assert.deepEqual(original, ["조회", "이전 달", "적용", "닫기"]);

      await page.setContent(pageBeforePopup + popup(true));
      assert.deepEqual(await buttons(), original);
      assert.ok(
        (await read()).elements.some(
          ({ label, pressable }) => label === "5일" && pressable,
        ),
      );
      assert.equal((await read()).elements_truncated, true);
    });
  },
);
