// 팝업 위에 다른 팝업이 겹치고 요소가 상한보다 많은 화면에서, 위 팝업을 닫고 아래 팝업의 단추로 넘어갈 수 있는지 실제 Chromium 으로 확인한다.
// TEST_CHROMIUM 이 없으면 Chromium 을 쓰는 검사를 건너뛴다.

import assert from "node:assert/strict";
import { test, type TestContext } from "node:test";
import { chromium, selectors } from "playwright-core";
import { playwrightDriver, runAct } from "../../service/act/acts.ts";
import { selectorEngine } from "../../service/page/page-read.ts";
import {
  screenRows,
  targetRow,
  type ScreenRow,
} from "../../service/act/targets.ts";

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

const action = (label: string, name = label) =>
  `<b>특가</b><b>무료배송</b><a onclick="window.hit='${name}'">${label}</a>`;
type Card = (name: string, label: string) => string;
const cards: [string, Card][] = [
  [
    "카드 안의 줄이 되풀이됨",
    (name, label) =>
      `<div class="card"><div class="row">${name} 상품</div><div class="row">${action(label, name)}</div></div>`,
  ],
  [
    "배송 안내와 단추 줄이 되풀이됨",
    (name, label) =>
      `<div class="card"><p>${name} 상품</p><div class="info"><div class="row">무료배송</div><div class="row">${action(label, name)}</div></div></div>`,
  ],
  [
    "상품 이름이 단추",
    (name, label) =>
      `<div class="card"><div class="row"><button>${name} 상품</button></div><div class="row">${action(label, name)}</div></div>`,
  ],
  [
    "품절이면 카드의 class 가 바뀜",
    (name, label) =>
      `<div class="card ${label === "품절" ? "soldout" : ""}"><p>${name} 상품</p><div>${action(label, name)}</div></div>`,
  ],
  [
    "이름은 dt, 단추는 dd",
    (name, label) => `<dt>${name} 상품</dt><dd>${action(label, name)}</dd>`,
  ],
  [
    "이름과 단추 줄이 나란함",
    (name, label) => `<h3>${name} 상품</h3><div>${action(label, name)}</div>`,
  ],
  ...[
    ["상품마다 링크 주소가 같음", "", "/cart"],
    ["base 아래의 # 링크", '<base href="/shop/">', "#"],
  ].map(([title, base, href]): [string, Card] => [
    title,
    (name, label) =>
      label === "품절"
        ? `<p>${name} 상품</p>품절`
        : `${base}<p>${name} 상품</p><a href="${href}" onclick="window.hit='${name}';return false">${label}</a>`,
  ]),
];
const time = `<section><p>14:15</p>${"<a onclick=\"window.hit='좌석'\">인원/좌석 선택</a>"}</section>`;
const popup = `<div style="${box(8, 150)}"><h2>7관 14:15</h2><p>잔여 128석</p><a onclick="window.hit='좌석'">인원/좌석 선택</a></div>`;
const ad = "<button>광고</button>";

for (const [name, before, after, label, hit] of [
  ...cards.map(([name, card]) => [
    name,
    card("가", "선택") + card("나", "품절"),
    ad + card("가", "품절") + card("나", "선택"),
    "선택",
    "나",
  ]),
  ["단추 옆에 회차 시각만 있음", time, ad + time, "인원/좌석 선택", "좌석"],
  ["회차 팝업 뒤의 화면이 바뀜", popup, ad + popup, "인원/좌석 선택", "좌석"],
])
  test(
    `번호가 밀리면 누르지 않고, 다시 읽은 새 번호로는 누른다: ${name}`,
    { skip: !executablePath },
    async (t) => {
      const { open, read, press, page } = await screen(t);
      await open(`<div id="all">${before}</div>`);
      const old = await read();
      const [seen] = named(old.rows, label);
      await page.evaluate((html) => {
        document.getElementById("all")!.innerHTML = html;
      }, after);
      await assert.rejects(press(old, seen), /page_changed/);
      assert.equal(await page.evaluate("window.hit ?? ''"), "");
      const now = await read();
      const [moved] = named(now.rows, label);
      assert.notEqual(moved.ref, seen.ref);
      assert.equal((await press(now, moved)).done, 1);
      assert.equal(await page.evaluate("window.hit"), hit);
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
