// 팝업 위에 다른 팝업이 겹치고 요소가 상한보다 많은 화면에서, 위 팝업을 닫고 아래 팝업의 단추로 넘어갈 수 있는지 실제 Chromium 으로 확인한다.
// TEST_CHROMIUM 이 없으면 Chromium 을 쓰는 검사를 건너뛴다.

import assert from "node:assert/strict";
import { test, type TestContext } from "node:test";
import { chromium, selectors } from "playwright-core";
import { playwrightDriver, runAct } from "../service/acts.ts";
import { selectorEngine } from "../service/page-read.ts";
import { screenRows, targetRow, type ScreenRow } from "../service/targets.ts";

const executablePath = process.env.TEST_CHROMIUM;
const DIM = "position:fixed;inset:0;background:#0008;z-index:";
const box = (z: number, top: number) =>
  `position:fixed;left:200px;top:${top}px;width:600px;height:300px;background:#fff;z-index:${z}`;
const many = (count: number, each: (index: number) => string) =>
  Array.from({ length: count }, (_, index) => each(index)).join("");
// 서로 다른 한글 이름이다
const word = (index: number) =>
  String.fromCharCode(0xac00 + index * 29, 0xb098 + index * 13);
const notice = `<div id="notice"><div style="${DIM}7"></div><div style="${box(8, 150)}">
  <p>주차 안내</p><button onclick="document.getElementById('notice').remove()">확인</button></div></div>`;

async function screen(t: TestContext) {
  const browser = await chromium.launch({ executablePath });
  t.after(() => browser.close());
  const engine = "fosstacked" + Math.random().toString(36).slice(2);
  await selectors.register(
    engine,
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
  const remaining = () => 1_500;
  const driver = playwrightDriver(page, session, engine, false, remaining);
  const read = async () => {
    const value = await driver.read();
    return { value, rows: screenRows(value, () => true) };
  };
  return {
    page,
    read,
    open: async (html: string) => {
      body = html;
      await page.goto("https://tickets.example.org/");
    },
    /** 서버처럼 읽은 목록에서 대상을 고르고, 이름이 여럿이면 화면의 줄을 함께 보낸다. */
    press: async (
      seen: Awaited<ReturnType<typeof read>>,
      row: ScreenRow,
      effect = "write",
    ) => {
      const several =
        seen.rows.filter(
          (each) => each.kind === row.kind && each.label === row.label,
        ).length > 1;
      return runAct(
        driver,
        {
          documentUrl: seen.value.url as string,
          document: seen.value.document as string,
          steps: [
            {
              action: "click",
              target: {
                ...targetRow(row),
                ...(several
                  ? {
                      rows: seen.rows.map(
                        (each): [string, string, string, boolean] => [
                          each.ref,
                          each.kind,
                          each.label,
                          each.human,
                        ],
                      ),
                    }
                  : {}),
              },
              effect,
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
    },
  };
}
const named = (rows: ScreenRow[], label: string) =>
  rows.filter((row) => row.label === label);

test(
  "안내 팝업이 회차 팝업을 덮어도 안내를 닫고, 주소 없는 링크로 만든 다음 단추를 목록에서 찾아 누른다",
  { skip: !executablePath },
  async (t) => {
    const { open, read, press, page } = await screen(t);
    await open(`<main>${many(100, (i) => `<button>${word(i)}</button>`)}</main>
      <div style="${DIM}5"></div><div style="${box(6, 100)}">
      <div>${many(93, (i) => `<a href="#none" style="display:inline-block;width:20px">${(i % 9) + 1}</a>`)}</div>
      <a onclick="window.went='back'">취소</a><a onclick="window.went='seat'">인원/좌석 선택</a></div>
      ${notice}<a href="/news">새 소식</a>`);
    const covered = await read();
    assert.equal(named(covered.rows, "인원/좌석 선택").length, 1);
    assert.equal(
      (await press(covered, named(covered.rows, "확인")[0])).done,
      1,
    );
    const seen = await read();
    assert.equal(named(seen.rows, "확인").length, 0);
    const next = named(seen.rows, "인원/좌석 선택");
    assert.equal(next.length, 1);
    assert.equal((await press(seen, next[0])).done, 1);
    assert.equal(await page.evaluate("window.went"), "seat");
  },
);

test(
  "주소 없는 링크로 만든 결제 단추는 사람 몫으로 보이고 어떤 일반 누르기로도 누르지 못한다",
  { skip: !executablePath },
  async (t) => {
    const { open, read, press, page } = await screen(t);
    // 클릭 처리를 속성이 아니라 스크립트로 붙인 것도 같다
    await open(`<main><h1>좌석 선택</h1><button>좌석</button><p>합계 0원 <a id="pay">결제하기</a></p></main>
      <script>document.getElementById("pay").addEventListener("click",()=>{window.paid=1})</script>`);
    const seen = await read();
    const [pay] = named(seen.rows, "결제하기");
    assert.equal(pay.human, true);
    assert.equal(pay.reason, "payment");
    for (const effect of ["write", "approved", "delegated"])
      assert.equal((await press(seen, pay, effect)).done, 0, effect);
    assert.equal(await page.evaluate("window.paid ?? 0"), 0);
    // 결제 수단까지 보이면 화면 전체를 잠근다
    await open(`<h2>결제 수단</h2><label><input type="radio">카드</label>
      <a>동의</a><a>결제하기</a>`);
    assert.equal(
      ((await read()).value as { payment_screen?: boolean }).payment_screen,
      true,
    );
  },
);

test(
  "주소 없는 링크의 둘레 글은 번호가 밀려도 같고 다른 상품이면 다르며, 다른 화면으로 가는 링크에는 보내지 않는다",
  { skip: !executablePath },
  async (t) => {
    const { open, read, page } = await screen(t);
    const around = async (label: string) =>
      ((await read()).value.elements as { label: string; around?: string }[])
        .filter((row) => row.label === label)
        .map((row) => row.around);
    await open(`<div id="top"></div><ul><li><p>가 상품</p><span><b>특가</b><a>담기</a></span></li>
      <li><p>나 상품</p><span><b>특가</b><a>담기</a></span></li></ul><section><h2>상영 시간</h2><p>14:15</p><a>인원/좌석 선택</a></section>
      <a href="/detail">상세</a><a href="#none">맨 위로</a>`);
    const [first, second] = await around("담기");
    const [next] = await around("인원/좌석 선택");
    assert.ok(first && second && next);
    assert.notEqual(first, second);
    assert.deepEqual(await around("상세"), [undefined]);
    // 화면 전체에 바로 놓여 자리를 구별할 글이 없다
    assert.deepEqual(await around("맨 위로"), [""]);
    await page.evaluate(
      "document.getElementById('top').innerHTML = '<button>광고</button>'; document.querySelector('li').remove()",
    );
    assert.deepEqual(await around("담기"), [second]);
    assert.deepEqual(await around("인원/좌석 선택"), [next]);
  },
);

test(
  "목록 태그가 없는 카드에서도 다른 상품의 같은 이름 단추는 둘레 글이 다르고, 구별할 글이 없으면 비운다",
  { skip: !executablePath },
  async (t) => {
    const { open, read } = await screen(t);
    const around = async (html: string) => {
      await open(html);
      const elements = (await read()).value.elements as {
        label: string;
        around?: string;
      }[];
      return elements.find((row) => row.label === "선택")?.around;
    };
    const cards: [string, (name: string, label: string) => string][] = [
      [
        "단추 옆이 배지",
        (name, label) =>
          `<div class="card"><p>${name} 상품</p><div class="act"><b>특가</b><button>${label}</button></div></div>`,
      ],
      [
        "배지와 배송 안내가 겹겹이 있음",
        (name, label) =>
          `<div class="card"><p>${name} 상품</p><div class="info"><span>무료배송</span><div class="act"><b>특가</b><button>${label}</button></div></div></div>`,
      ],
      [
        "카드 안의 줄도 같은 꼴로 되풀이됨",
        (name, label) =>
          `<div class="card"><div class="row">${name} 상품</div><div class="row"><b>특가</b><button>${label}</button></div></div>`,
      ],
    ];
    for (const [name, card] of cards) {
      const before = await around(card("가", "선택") + card("나", "품절"));
      const moved = await around(
        `<button>광고</button>${card("가", "선택")}${card("나", "품절")}`,
      );
      const other = await around(
        `<button>광고</button>${card("가", "품절")}${card("나", "선택")}`,
      );
      assert.ok(before, name);
      assert.equal(moved, before, name);
      assert.notEqual(other, before, name);
    }
    assert.equal(
      await around("<div><b>특가</b><button>선택</button></div>"),
      "",
    );
  },
);

test(
  "글이 없거나 다른 단추를 감싼 주소 없는 링크와 책갈피는 요소로 세지 않는다",
  { skip: !executablePath },
  async (t) => {
    const { open, read } = await screen(t);
    await open(
      `<a name="top">책갈피</a><a name="go" style="cursor:pointer">누르는 링크</a><a><i style="display:block;height:9px"></i></a><a>감싼 글<button>안쪽</button></a>`,
    );
    assert.deepEqual(
      (await read()).rows.map((row) => row.label),
      ["누르는 링크", "안쪽"],
    );
  },
);

const crowded = `<header>${many(11, (i) => `<button>${word(i)}</button>`)}</header>${notice}
  <main id="list">${many(180, (i) => `<a href="#none">${word(i + 20)}</a>`)}</main>
  <section><p>좌석 안내</p><button>팝업 닫기</button></section>
  <section style="position:fixed;left:0;bottom:0;z-index:9"><button onclick="window.other=1">확인</button></section>`;

/** 첫 읽기와 다음 읽기는 번호가 같아도 담긴 줄이 다르다. 그 첫 읽기로 누른다. */
function drifted(seen: { rows: ScreenRow[] }, now: { rows: ScreenRow[] }) {
  assert.equal(seen.rows.length, 150);
  assert.equal(named(seen.rows, "확인").length, 2);
  assert.notDeepEqual(
    seen.rows.map((row) => row.ref),
    now.rows.map((row) => row.ref),
  );
}

test(
  "요소가 상한보다 많아 읽을 때마다 담긴 줄이 달라도 이름이 같은 확인 단추 가운데 고른 것을 누른다",
  { skip: !executablePath },
  async (t) => {
    const { open, read, press, page } = await screen(t);
    await open(crowded.replace("<button>팝업 닫기", "<button>" + word(3)));
    const seen = await read();
    drifted(seen, await read());
    // 승인 카드와 맡긴 구매, 결제의 누르기는 담긴 줄까지 같아야 한다
    for (const effect of [
      "approved",
      "delegated",
      "payment-confirm",
      "payment-dismiss",
    ])
      await assert.rejects(
        press(seen, named(seen.rows, "확인")[0], effect),
        /page_changed/,
        effect,
      );
    assert.equal((await press(seen, named(seen.rows, "확인")[0])).done, 1);
    assert.equal(
      await page.evaluate("!document.getElementById('notice')"),
      true,
    );
    assert.equal(await page.evaluate("window.other ?? 0"), 0);
  },
);

test(
  "상한보다 많은 화면에서 앞에 단추가 끼어들거나 이름이 같은 단추가 늘거나 줄면 누르지 않는다",
  { skip: !executablePath },
  async (t) => {
    const { open, read, press, page } = await screen(t);
    const wrong: string[] = [];
    for (const [name, change] of [
      [
        "앞에 끼어듦",
        "document.querySelector('header').insertAdjacentHTML('afterbegin','<button>처음 보는 것</button>')",
      ],
      ["앞에서 사라짐", "document.querySelector('header button').remove()"],
      [
        "이름이 같은 단추가 생김",
        "document.querySelector('header button').textContent='확인'",
      ],
      [
        "이름이 같은 다른 단추의 번호가 밀림",
        "document.querySelector('#list a:last-child').remove()",
      ],
    ]) {
      await open(crowded);
      await read();
      const seen = await read();
      await page.evaluate(change);
      const result = await press(seen, named(seen.rows, "확인")[0]).then(
        (acted) => acted.done,
        () => 0,
      );
      if (
        result !== 0 ||
        (await page.evaluate("window.other ?? 0")) !== 0 ||
        !(await page.evaluate("!!document.getElementById('notice')"))
      )
        wrong.push(name);
    }
    assert.deepEqual(wrong, []);
  },
);
