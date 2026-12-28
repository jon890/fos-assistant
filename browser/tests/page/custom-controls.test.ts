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
  human_only?: boolean;
  effect?: string;
};

const combo = (text: string) =>
  `<div role="combobox" aria-expanded="false">${text}</div>`;
const popup = (text: string) =>
  `<div aria-haspopup="dialog" aria-expanded="false" style="cursor:pointer">${text}</div>`;
const options = (names: string[]) =>
  `<div role="listbox">${names.map((name) => `<div role="option">${name}</div>`).join("")}</div>`;

test(
  "Chromium에서 선택 칸을 좁게 읽고 기존 단추의 판정을 보존한다",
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
      )) as {
        elements: Row[];
        elements_truncated: boolean;
        authentication_required?: boolean;
        payment_screen?: boolean;
      };
    const rows = async () => (await read()).elements;
    const labels = async () => (await rows()).map(({ label }) => label);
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
      const row = (await rows()).find((each) => each.label === label);
      assert.ok(row?.pressable, label);
      await target(row).click();
    };

    await t.test(
      "초점이 없는 팝업과 고르는 칸을 차례로 열어 종목과 시작월을 고른다",
      async () => {
        await page.setContent(`
      <div aria-haspopup="dialog" aria-expanded="false" style="cursor:pointer" onclick="picker.hidden=false">선택 열기</div>
      <div role="dialog" id="picker" hidden>
        <span id="stock-name">종목</span>
        <div role="combobox" aria-labelledby="stock-name" onclick="symbols.hidden=false">종목 선택</div>
        <div role="listbox" id="symbols" hidden><div role="option" onclick="result.value=this.textContent">가상 종목</div></div>
        <button role="combobox" aria-expanded="false" onclick="months.hidden=false">시작월</button>
        <div role="listbox" id="months" hidden><div role="option" onclick="result.value=this.textContent">4월</div></div>
      </div>
      <output id="result"></output>`);
        assert.deepEqual(await labels(), ["선택 열기"]);
        await press("선택 열기");
        await press("종목");
        await press("가상 종목");
        assert.equal(await page.locator("output").textContent(), "가상 종목");
        await press("시작월");
        await press("4월");
        assert.equal(await page.locator("output").textContent(), "4월");
      },
    );

    await t.test(
      "입력 칸을 중복으로 세지 않고 지우기 단추가 있는 선택기는 남긴다",
      async () => {
        await page.setContent(`
      ${combo('<input aria-label="제목 검색">')}
      ${combo('<button aria-label="선택 지우기">×</button> 과일')}
      ${popup(combo("안쪽 선택"))}
      ${popup("<button>기존 단추</button>")}
      <div tabindex="0" style="cursor:pointer">장식 상자</div>
      <div role="menuitem">메뉴 제목</div>
      <div aria-haspopup="false" aria-expanded="true" style="cursor:pointer">팝업 흉내</div>
      <div aria-haspopup="dialog" aria-expanded="unknown" style="cursor:pointer">잘못된 상태</div>
      <div aria-haspopup="dialog" aria-expanded="false">안내 상자</div>
      <div role="combobox" style="height:20px"></div>`);
        assert.deepEqual(await labels(), [
          "제목 검색",
          "× 과일",
          "선택 지우기",
          "안쪽 선택",
          "기존 단추",
        ]);
      },
    );

    await t.test(
      "날짜를 구분할 글을 제목보다 먼저 읽고 하루가 꺼져도 달력을 잠그지 않는다",
      async () => {
        await page.setContent(`<div role="grid" style="display:grid;grid-template-columns:repeat(7,36px)">
      ${Array.from({ length: 31 }, (_, i) => `<div role="gridcell" title="예약 가능" aria-disabled="${i === 6}" style="cursor:${i === 6 ? "auto" : "pointer"}">${i + 1}일</div>`).join("")}</div>
      <span role="gridcell" tabindex="-1" style="cursor:pointer">결제</span><button>조회</button>`);
        const { elements, authentication_required, payment_screen } =
          await read();
        assert.equal(Boolean(authentication_required || payment_screen), false);
        assert.deepEqual(
          elements.slice(0, 5).map(({ label }) => label),
          ["1일", "2일", "3일", "4일", "5일"],
        );
        assert.ok(
          !elements.some(({ label }) => label === "7일" || label === "결제"),
        );
        assert.ok(elements.every(({ pressable }) => pressable));
      },
    );

    await t.test(
      "금융이나 삭제 의미가 섞였거나 안쪽 구조를 확인할 수 없는 칸을 제외한다",
      async () => {
        const omitted = [
          combo(
            '<template shadowrootmode="open"><div>합계 안내<button>확인</button></div></template>항목',
          ),
          popup(
            '<x-panel><template shadowrootmode="open"><span>안내</span></template></x-panel>항목',
          ),
          `<div tabindex="0" style="cursor:pointer" onclick="1">결제 ${popup("안내")}</div>`,
          `<div role="menuitem">이체 ${combo("안내")}</div>`,
          popup('<img alt="결제" width="20" height="20">결제 내역'),
          popup('<span title="선택 삭제">나머지 작업</span>'),
          options(["결제확정", "이체", "탈퇴하기"]),
          Array.from(
            { length: 12 },
            () =>
              '<div tabindex="0" style="cursor:pointer"><img alt="" width="20" height="20"></div>',
          ).join(""),
        ];
        for (const html of omitted) {
          await page.setContent(`${html}<button>조회</button>`);
          assert.deepEqual(await labels(), ["조회"]);
          const [ordinary] = await rows();
          assert.equal(await target(ordinary).count(), 1);
        }
      },
    );

    await t.test(
      "숫자 목록과 펼치기 메뉴가 기존 단추를 잠그지 않고 가입 양식도 같은 판정을 받는다",
      async () => {
        const ordinary = '<button id="ordinary" type="button">계속</button>';
        const pairs = [
          [
            ordinary,
            options(Array.from({ length: 12 }, (_, i) => `${i + 1}`)) +
              options(Array.from({ length: 31 }, (_, i) => `${i + 1}`)),
          ],
          [ordinary, options(Array.from({ length: 10 }, (_, i) => `${i}`))],
          [
            ordinary,
            '<div role="menuitem" aria-expanded="false">결제</div>' +
              combo("결제"),
          ],
          [
            `<form><label>비밀번호<input type="password"></label>${ordinary}</form>`,
            options(["1월", "2월", "3월"]) + popup("다른 항목"),
          ],
          [`<h1>인증번호 입력</h1>${ordinary}`, combo("다른 항목")],
          [`<h1>이체 확인</h1>${ordinary}`, combo("다른 항목")],
          [
            `<h1>결제 정보</h1><button>결제하기</button>${ordinary}`,
            combo("다른 항목"),
          ],
        ];
        const signature = async () => {
          const { elements, authentication_required, payment_screen } =
            await read();
          const { kind, label, pressable, human_only, effect } = elements.find(
            ({ label }) => label === "계속",
          )!;
          return {
            kind,
            label,
            pressable,
            human_only,
            effect,
            authentication_required,
            payment_screen,
          };
        };
        for (const [html, addition] of pairs) {
          await page.setContent(html);
          const before = await signature();
          await page.setContent(addition + html);
          assert.deepEqual(await signature(), before);
          assert.ok(!(await labels()).includes("다른 항목"));
        }
      },
    );

    await t.test("선택 칸을 누르기 직전에 화면을 다시 확인한다", async () => {
      await page.setContent(combo("다른 항목"));
      const [row] = await rows();
      assert.equal(await target(row).count(), 1);
      assert.deepEqual((await read(true)).elements, []);
      assert.equal(await target(row, true).count(), 0);
      await page.setContent(`${combo("다른 항목")}<input type="password">`);
      assert.equal(await target(row).count(), 0);
    });

    await t.test(
      "긴 표의 기존 번호 대상을 먼저 담고 떠 있는 선택 목록도 보여 준다",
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
        assert.equal((await read()).elements_truncated, true);
      },
    );
  },
);
