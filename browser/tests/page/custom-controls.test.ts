import assert from "node:assert/strict";
import test from "node:test";
import { chromium, selectors } from "playwright-core";
import {
  elementSelector,
  pageExpression,
  selectorEngine,
} from "../../service/page/page-read.ts";
import { limits } from "../../service/page/read-values.ts";
import { desk } from "../act/dialog-desk.ts";

type Row = {
  ref: string;
  label: string;
  kind: string;
  pressable: boolean;
  human_only?: boolean;
  reason?: string;
  effect?: string;
};

test(
  "표준 역할로 만든 선택 칸과 달력 칸을 읽고 번호로 누른다",
  { skip: !process.env.TEST_CHROMIUM },
  async (t) => {
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
      args: ["--no-sandbox", "--disable-dev-shm-usage"],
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
    const read = async () =>
      (await page.evaluate(
        pageExpression({ op: "read", fieldValues: true }),
      )) as {
        elements: Row[];
        elements_truncated: boolean;
      };
    const rows = async () => (await read()).elements;
    const target = (row: Row) =>
      page.locator(
        elementSelector(engine, {
          op: "locate",
          intent: "click",
          effect: "write",
          aim: true,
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

    await t.test("고르는 칸을 열어 목록에서 종목을 고른다", async () => {
      await page.setContent(`
        <div role="combobox" tabindex="0" aria-expanded="false" aria-controls="choices"
          onclick="document.getElementById('choices').hidden=false; this.setAttribute('aria-expanded','true')">종목</div>
        <ul id="choices" role="listbox" hidden>
          <li role="option" tabindex="-1" onclick="document.querySelector('output').value=this.textContent">가상 종목</li>
        </ul>
        <output></output>
      `);
      assert.deepEqual(
        (await rows()).map(({ ref, label }) => [ref, label]),
        [["e1", "종목"]],
      );
      await press("종목");
      await press("가상 종목");
      assert.equal(await page.locator("output").textContent(), "가상 종목");
    });

    await t.test(
      "시작월 달력에서 선택 가능한 칸을 누르고 제목 칸은 건너뛴다",
      async () => {
        await page.setContent(`
        <button onclick="document.getElementById('months').hidden=false">시작월</button>
        <div id="months" role="grid" hidden><div role="row">
          <span role="gridcell">연도</span>
          <span role="gridcell" tabindex="0" aria-selected="false" style="cursor:pointer"
            onclick="document.querySelector('output').value=this.textContent">3월</span>
        </div></div>
        <output></output>
      `);
        await press("시작월");
        assert.deepEqual(
          (await rows()).map(({ ref, label }) => [ref, label]),
          [
            ["e1", "시작월"],
            ["e2", "3월"],
          ],
        );
        await press("3월");
        assert.equal(await page.locator("output").textContent(), "3월");
      },
    );

    await t.test(
      "초점이 없는 기간 칸을 열고 월 목록에서 시작월을 고른다",
      async () => {
        await page.setContent(`
          <div aria-haspopup="dialog" aria-expanded="false" style="cursor:pointer"
            onclick="document.getElementById('period').hidden=false; this.setAttribute('aria-expanded','true')">기간</div>
          <div id="period" role="dialog" hidden>
            <button role="combobox" aria-expanded="false" aria-controls="start-months"
              onclick="document.getElementById('start-months').hidden=false; this.setAttribute('aria-expanded','true')">시작월</button>
            <div id="start-months" role="listbox" tabindex="0" hidden>
              <div role="option" aria-selected="false" style="cursor:pointer"
                onclick="document.querySelector('output').value=this.textContent">4월</div>
            </div>
          </div>
          <output></output>
        `);
        await press("기간");
        await press("시작월");
        await press("4월");
        assert.equal(await page.locator("output").textContent(), "4월");
      },
    );

    await t.test("새 항목의 번호도 문서 순서대로 붙인다", async () => {
      const buttons = Array.from(
        { length: limits.MAX_ELEMENTS - 2 },
        () => "<button>기존 항목</button>",
      ).join("");
      await page.setContent(
        `<button>처음</button><div role="menuitem">사용자 정의 항목</div>${buttons}`,
      );
      const result = await read();
      assert.deepEqual(
        result.elements.slice(0, 3).map(({ ref, label }) => [ref, label]),
        [
          ["e1", "처음"],
          ["e2", "사용자 정의 항목"],
          ["e3", "기존 항목"],
        ],
      );
      assert.equal(result.elements.length, limits.MAX_ELEMENTS);
      assert.equal(result.elements_truncated, false);
    });

    await t.test(
      "긴 표에서 새 선택 칸이 기존 단추를 목록 상한 밖으로 밀지 않는다",
      async () => {
        const table = (withControls: boolean) =>
          `<table>${Array.from(
            { length: limits.MAX_ELEMENTS },
            (_, index) =>
              `<tr><td>${withControls ? `<span tabindex="0" style="cursor:pointer">선택 ${index}</span>` : "값"}</td><td><button>행 열기 ${index}</button></td></tr>`,
          ).join("")}</table>`;
        await page.setContent(table(false));
        const original = await rows();
        await page.setContent(table(true));
        const result = await read();
        assert.equal(result.elements_truncated, true);
        assert.deepEqual(
          result.elements.map(({ label }) => label),
          original.map(({ label }) => label),
        );
        assert.deepEqual(
          result.elements.slice(0, 2).map(({ ref }) => ref),
          ["e2", "e4"],
        );
      },
    );

    await t.test(
      "팝업을 여는 칸과 초점을 받는 조작 요소에만 번호를 붙인다",
      async () => {
        await page.setContent(`
        <div aria-haspopup="dialog" aria-expanded="false" style="cursor:pointer"
          onclick="document.querySelector('output').value='열림'">선택 창 열기</div>
        <div tabindex="0" style="cursor:pointer"
          onclick="document.querySelector('output').value='접힘'">설정 접기</div>
        <div aria-haspopup="false" aria-expanded="false" style="cursor:pointer">팝업 흉내</div>
        <div aria-haspopup="dialog" aria-expanded="unknown" style="cursor:pointer">잘못된 상태</div>
        <div aria-haspopup="dialog" aria-expanded="false">안내 상자</div>
        <section tabindex="0">초점만 받는 상자</section>
        <div role="tabpanel" tabindex="0" style="cursor:pointer">조작 요소가 아닌 패널</div>
        <div style="cursor:pointer">포인터만 있는 장식</div>
        <output></output>
      `);
        assert.deepEqual(
          (await rows()).map(({ label }) => label),
          ["선택 창 열기", "설정 접기"],
        );
        await press("선택 창 열기");
        assert.equal(await page.locator("output").textContent(), "열림");
        await press("설정 접기");
        assert.equal(await page.locator("output").textContent(), "접힘");
      },
    );

    await t.test(
      "선택기의 바깥 상자와 실제 입력 칸에 번호가 겹치지 않는다",
      async () => {
        await page.setContent(`
        <div role="combobox" aria-haspopup="listbox" aria-expanded="false">
          <input aria-label="종목 검색" aria-autocomplete="list">
        </div>
        <div aria-haspopup="dialog" aria-expanded="false" style="cursor:pointer">
          <button>달력 열기</button>
        </div>
        <div tabindex="0" style="cursor:pointer">
          <button>이미 번호가 있는 단추</button>
        </div>
      `);
        assert.deepEqual(
          (await rows()).map(({ ref, label }) => [ref, label]),
          [
            ["e1", "종목 검색"],
            ["e2", "달력 열기"],
            ["e3", "이미 번호가 있는 단추"],
          ],
        );
      },
    );

    await t.test(
      "겹친 조작 칸에는 번호 하나를 남기고 지우기 단추가 있는 목록도 연다",
      async () => {
        await page.setContent(`
        <div tabindex="0" style="cursor:pointer"><div role="menuitem">안쪽 항목</div></div>
        <div role="combobox" aria-label="목록 열기" aria-controls="pick" aria-expanded="false" style="min-height:2em"
          onclick="document.getElementById('pick').hidden=false">
          <button aria-label="선택 지우기" style="float:right">×</button>
        </div>
        <ul id="pick" role="listbox" hidden><li role="option">다른 선택</li></ul>`);
        assert.deepEqual(
          (await rows()).map(({ label }) => label),
          ["안쪽 항목", "목록 열기", "선택 지우기"],
        );
        await press("목록 열기");
        assert.ok((await rows()).some(({ label }) => label === "다른 선택"));
      },
    );

    await t.test(
      "선택 칸이 함께 있어도 비밀번호와 결제 단추를 보호한다",
      async () => {
        const secret = "synthetic-protected-value";
        await page.setContent(`<h1>주문서</h1>
        <input type="password" aria-label="비밀번호" value="${secret}">
        <div role="combobox" tabindex="0" aria-expanded="false">배송 방법</div>
        <div aria-haspopup="dialog" aria-expanded="false" style="cursor:pointer"><button>결제하기</button></div>`);
        const result = await read();
        for (const [label, reason] of [
          ["비밀번호", "secret"],
          ["결제하기", "payment"],
        ]) {
          const protectedRow = result.elements.find(
            (row) => row.label === label,
          );
          assert.equal(protectedRow?.human_only, true, label);
          assert.equal(protectedRow.reason, reason, label);
        }
        assert.equal(
          result.elements.filter(({ label }) => label === "결제하기").length,
          1,
        );
        assert.ok(result.elements.some(({ label }) => label === "배송 방법"));
        assert.ok(!JSON.stringify(result).includes(secret));
      },
    );

    await t.test(
      "사용자 정의 메뉴의 결제 단추도 일반 누르기를 막는다",
      async () => {
        await page.setContent(
          `<div role="menuitem" tabindex="0">결제하기</div>`,
        );
        const [row] = await rows();
        assert.equal(row?.label, "결제하기");
        assert.equal(row.human_only, true);
        assert.equal(row.reason, "payment");
        assert.equal(await target(row).count(), 0);
      },
    );

    await t.test(
      "선택 칸의 제목이나 그림 이름을 읽고 이름 없는 장식은 건너뛴다",
      async () => {
        await page.setContent(`
        <div role="menuitem"><template shadowrootmode="open"><span>항목 보기</span></template></div>
        <div role="menuitem"><img alt="상세 정보" style="width:20px;height:20px"></div>
        <div role="menuitem"><svg width="20" height="20"><title>선택 확인</title></svg></div>
        <div role="menuitem" style="width:20px;height:20px"></div>`);
        assert.deepEqual(
          (await rows()).map(({ label }) => label),
          ["항목 보기", "상세 정보", "선택 확인"],
        );
        for (const name of [
          '<template shadowrootmode="open"><span>결제하기</span></template>',
          '<img alt="결제하기" style="width:20px;height:20px">',
          '<svg width="20" height="20"><title>결제하기</title></svg>',
        ]) {
          await page.setContent(`<div role="menuitem">${name}</div>`);
          const [row] = await rows();
          assert.equal(row.reason, "payment");
          assert.equal(await target(row).count(), 0);
        }
      },
    );

    const shapes = {
      "기본 단추": (text: string) => `<button type="button">${text}</button>`,
      "초점 칸": (text: string) =>
        `<div tabindex="0" style="cursor:pointer">${text}</div>`,
      "팝업 칸": (text: string) =>
        `<div aria-haspopup="dialog" aria-expanded="false" style="cursor:pointer">${text}</div>`,
      "격자 칸": (text: string) =>
        `<div role="gridcell" aria-selected="false" style="cursor:pointer">${text}</div>`,
      "목록 선택지": (text: string) => `<div role="option">${text}</div>`,
    };
    const protections = {
      "결제 화면": (control: (name: string) => string) =>
        `<h1>결제 정보</h1>${control("결제하기")}`,
      "이체 화면": (control: (name: string) => string) =>
        `<h1>이체 확인</h1>${control("보내기")}`,
      "인증 키패드": (control: (name: string) => string) =>
        `<section style="display:grid;grid-template-columns:repeat(3,40px)">${Array.from({ length: 10 }, (_, index) => control(String(index))).join("")}</section>`,
      "비밀번호가 있는 주문 양식": (control: (name: string) => string) =>
        `<form><label>비밀번호<input type="password"></label>${control("주문하기")}</form>`,
    };
    for (const [name, screen] of Object.entries(protections)) {
      await t.test(
        `${name}에서 사용자 정의 조작도 기본 단추와 같은 보호를 받는다`,
        async () => {
          await page.setContent(screen(shapes["기본 단추"]));
          const baseline = (await rows()).filter(
            ({ kind }) => kind === "button",
          );
          for (const [shape, control] of Object.entries(shapes)) {
            await page.setContent(screen(control));
            const buttons = (await rows()).filter(
              ({ kind }) => kind === "button",
            );
            assert.deepEqual(
              buttons.map(({ label }) => label),
              baseline.map(({ label }) => label),
              shape,
            );
            for (const [index, row] of buttons.entries()) {
              assert.ok(
                row.human_only || row.effect === "locked",
                `${shape}: ${row.label}`,
              );
              if (baseline[index].human_only)
                assert.equal(row.human_only, true, shape);
              assert.equal(await target(row).count(), 0, shape);
            }
          }
        },
      );
    }

    await t.test(
      "결제 메뉴 열기와 결제 수단 고르기는 화면을 잠그지 않는다",
      async () => {
        for (const html of [
          `<div role="menuitem" aria-expanded="false">결제</div>`,
          `<div role="combobox" aria-expanded="false">결제</div>`,
          `<div role="listbox"><div role="option">계좌이체</div></div>`,
        ]) {
          await page.setContent(`${html}<button>일반 항목</button>`);
          const [newControl, ordinary] = await rows();
          assert.equal(newControl.human_only, undefined);
          assert.equal(await target(ordinary).count(), 1);
        }
      },
    );

    await t.test(
      "선택 가능한 날짜가 일주일 단위로 놓인 달력은 누를 수 있다",
      async () => {
        await page.setContent(`<div role="grid" style="display:grid;grid-template-columns:repeat(7,36px)">
        ${[
          27,
          28,
          29,
          30,
          31,
          ...Array.from({ length: 31 }, (_, i) => i + 1),
          1,
          2,
          3,
          4,
          5,
          6,
          7,
        ]
          .map(
            (day) =>
              `<span role="gridcell" aria-selected="false" style="cursor:pointer">${day}</span>`,
          )
          .join("")}</div>`);
        const days = await rows();
        assert.ok(days.some(({ label }) => label === "31"));
        assert.ok(
          days.every(({ human_only, pressable }) => !human_only && pressable),
        );
      },
    );
  },
);

test(
  "메뉴 항목에서 사이트의 확인 창이 열리면 삭제 전에 멈춘다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 60_000 },
  async (t) => {
    const { live, go, read, act, fresh, loaded } = await desk(t);
    live.pages.set(
      "/custom-confirm",
      `<p>삭제 전</p>
      <div role="menuitem" tabindex="0"
        onclick="if(confirm('항목을 삭제할까요?')) document.querySelector('p').textContent='삭제됨'">항목 삭제</div>`,
    );
    const tab = await fresh();
    const { answer } = await go("custom-confirm");
    assert.equal(answer.ok, true, JSON.stringify(answer));
    await loaded("삭제 전", tab);
    const stopped = (await act((await read()).answer, ["항목 삭제"])).answer;
    assert.equal(stopped.result?.stopped, "failed");
    assert.equal((await read()).answer.code, "dialog_open");
  },
);
