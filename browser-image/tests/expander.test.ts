// 이름이 같은 펼치기 요소가 둘인 화면에서, 읽은 뒤 화면의 다른 곳이 바뀌어도 고른 쪽만 열리는지 실제 Chromium 으로 확인한다.
// 화면 구조는 옵션 펼침이 위와 아래에 똑같이 있는 상품 화면을 옮겼다. 완화하는 조건을 하나라도 빼면 이 파일의 한 건이 실패해야 한다.
// TEST_CHROMIUM 이 없으면 Chromium 을 쓰는 검사를 건너뛴다.

import assert from "node:assert/strict";
import test from "node:test";
import { chromium, selectors, type Page } from "playwright-core";
import {
  type ActDriver,
  type ActRequest,
  type ActStep,
  playwrightDriver,
  runAct,
} from "../service/acts.ts";
import { pageExpression, selectorEngine } from "../service/page-read.ts";
import {
  locateExpander,
  type ScreenRow,
  screenRows,
} from "../service/targets.ts";

const executablePath = process.env.TEST_CHROMIUM;
const URL_NOW = "https://shop.example.org/products/1";
const rules = { ownedSites: [] };

const TOGGLE =
  'href="#" role="button" aria-expanded="false" aria-haspopup="listbox"';
const option = (place: string) => `
<section id="${place}"><div>옵션 선택 (필수)</div><div><div>
  <a ${TOGGLE}>맛</a>
  <ul hidden><li>플레인 (품절)</li><li>레몬</li></ul>
</div></div></section>`;
const BOTH = `${option("top")}<p>상품 설명</p>${option("bottom")}`;

const html = (
  main: string,
) => `<!doctype html><meta charset="utf-8"><title>상품</title>
<main>${main}</main>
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

/** 완화하지 않는 요소다. 저마다 조건 하나만 어긴다. 이름이 target 인 요소에 펼침 값이 붙으면 안 된다. */
const EXCLUDED: [string, string][] = [
  ["목록을 여는 표시가 없다", `<a href="#" aria-expanded="false">대상</a>`],
  ["펼침 값이 없다", `<a href="#" aria-haspopup="listbox">대상</a>`],
  [
    "도움말처럼 목록이 아닌 것을 여는 표시",
    `<button type="button" aria-haspopup="true" aria-expanded="false">대상</button>`,
  ],
  [
    "여는 것의 종류가 없는 상세정보 펼쳐보기",
    `<a href="#" role="button" aria-expanded="false">대상</a>`,
  ],
  ["이름이 비었다", `<a ${TOGGLE} id="empty"><i>　</i></a>`],
  [
    "펼침 값이 참거짓이 아니다",
    `<a ${TOGGLE.replace('aria-expanded="false"', 'aria-expanded="mixed"')}>대상</a>`,
  ],
  [
    "비활성 단추",
    `<button type="button" disabled ${TOGGLE.replace('href="#" role="button"', "")}>대상</button>`,
  ],
  [
    "단추도 링크도 아닌 입력칸",
    `<input type="text" aria-label="대상" aria-haspopup="listbox" aria-expanded="false">`,
  ],
  ["폼 안의 링크", `<form><a ${TOGGLE}>대상</a></form>`],
  [
    "폼 밖에서 form 속성으로 연결한 단추",
    `<form id="f"></form><button type="button" form="f" ${TOGGLE}>대상</button>`,
  ],
  ["단추 안", `<button type="button"><span ${TOGGLE}>대상</span></button>`],
  ["다른 주소 링크 안", `<a href="/other"><span ${TOGGLE}>대상</span></a>`],
  [
    "안에 주소 없는 링크",
    `<div role="button" aria-expanded="false" aria-haspopup="listbox">대상<a>이동</a></div>`,
  ],
  [
    "안에 다른 조작 요소",
    `<div ${TOGGLE}>대상<button type="button">x</button></div>`,
  ],
  ["다른 주소로 가는 링크", `<a ${TOGGLE.replace('"#"', '"/other"')}>대상</a>`],
  ["꺼짐 표시", `<a ${TOGGLE} aria-disabled="true">대상</a>`],
  ["눌림 표시", `<a ${TOGGLE} aria-pressed="false">대상</a>`],
  ["탭 역할", `<a ${TOGGLE.replace('"button"', '"tab"')}>대상</a>`],
  [
    "스위치",
    `<a ${TOGGLE.replace('"button"', '"switch"')} aria-checked="false">대상</a>`,
  ],
  ["결제 낱말", `<a ${TOGGLE}>결제 방식</a>`],
  ["구매 낱말", `<a ${TOGGLE}>바로구매</a>`],
  ["삭제 낱말", `<a ${TOGGLE}>삭제</a>`],
  ["띄어 쓴 낱말", `<a ${TOGGLE}>환 불</a>`],
  ["영어 낱말", `<a ${TOGGLE}>Unsubscribe</a>`],
  ["title 의 낱말", `<a ${TOGGLE} title="삭제">X</a>`],
  [
    "자손 alt 의 낱말",
    `<a ${TOGGLE}>X<img alt="삭제" width="9" height="9"></a>`,
  ],
  [
    "svg title 의 낱말",
    `<a ${TOGGLE}>X<svg width="9" height="9"><title>바로구매</title></svg></a>`,
  ],
  [
    "value 로 이름을 단 입력 단추",
    `<input type="button" value="삭제" aria-haspopup="listbox" aria-expanded="false">`,
  ],
  ["aria-label 의 낱말", `<a ${TOGGLE}><span aria-label="삭제">X</span></a>`],
  [
    "aria-labelledby 의 낱말",
    `<span id="n" hidden>삭제</span><a ${TOGGLE} aria-labelledby="n">X</a>`,
  ],
];

/** 화면 전체가 완화하지 않는 화면이다. 맛 펼침에도 값이 붙지 않아야 한다. */
const GUARDED: [string, string][] = [
  ["추가 인증 화면", `<h2>인증번호 입력</h2>${option("top")}`],
  ["주문서 제목", `<h2>주문서</h2>${option("top")}`],
  [
    "결제 확정 단추가 있는 화면",
    `<button type="button">29,900원 결제하기</button>${option("top")}`,
  ],
  ["이체 확인 화면", `<h2>이체 확인</h2>${option("top")}`],
  [
    "금액이 붙은 송금 확정 단추가 있는 화면",
    `<button type="button">10,000원 송금하기</button>${option("top")}`,
  ],
  ["결제 수단 제목", `<h2>결제 수단</h2>${option("top")}`],
  ["주문/결제 제목", `<h1>주문/결제</h1>${option("top")}`],
  ...["결제하기 29,900원", "총 29,900원 결제", "₩29,900 결제", "주문하기"].map(
    (name): [string, string] => [
      `${name} 단추가 있는 화면`,
      `<button type="button">${name}</button>${option("top")}`,
    ],
  ),
  [
    "비밀 칸이 든 결제 묶음",
    `<fieldset><input type="password" aria-label="비밀번호">${option("top")}</fieldset><button>결제하기</button>`,
  ],
];

/** 늦게 뜨는 광고처럼 맨 앞에 링크 둘을 끼운다. 뒤 요소의 번호가 모두 밀린다. */
const lateAds = (page: Page) =>
  page.evaluate(() =>
    document.body.insertAdjacentHTML(
      "afterbegin",
      '<a href="/ad1">광고 하나</a><a href="/ad2">광고 둘</a>',
    ),
  );

test("번호로 다시 찾기는 사람 몫, 켜짐 상태, 펼침 값, 같은 이름의 수가 모두 같을 때만 고른다", () => {
  const row = (ref: string, extra: Partial<ScreenRow> = {}): ScreenRow => ({
    ref,
    kind: "link",
    label: "맛",
    human: false,
    state: "",
    reason: "",
    free: false,
    wide: false,
    href: "",
    expanded: "false",
    ...extra,
  });
  const target = {
    ref: "e1",
    kind: "link",
    label: "맛",
    human: false,
    state: "" as const,
    expanded: "false" as const,
  };
  assert.equal(locateExpander([row("e3")], target)?.row.ref, "e3");
  assert.equal(locateExpander([row("e3", { human: true })], target), null);
  assert.equal(locateExpander([row("e3")], { ...target, human: true }), null);
  assert.equal(locateExpander([row("e3", { state: true })], target), null);
  assert.equal(locateExpander([row("e3", { expanded: "true" })], target), null);
  assert.equal(locateExpander([row("e3"), row("e4")], target), null);
  assert.equal(
    locateExpander([row("e3", { expanded: undefined })], {
      ...target,
      expanded: undefined,
    }),
    null,
  );
});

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
    let body = BOTH;
    await context.route("**/*", (route) =>
      route.fulfill({
        contentType: "text/html; charset=utf-8",
        body: html(body),
      }),
    );
    const page = await context.newPage();
    const session = await context.newCDPSession(page);
    const driver = playwrightDriver(page, session, "fosexpander");
    const open = async (main = BOTH) => {
      body = main;
      await page.goto(URL_NOW);
    };

    /** 지금 화면을 읽고, 이름이 label 인 요소 가운데 ordinal 번째를 Control Plane 과 같은 모양의 대상으로 만든다. */
    async function read(label: string, ordinal: number, reload = true) {
      if (reload) await open();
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
        rows: rows.map(
          (each) =>
            [each.ref, each.kind, each.label, each.human] as [
              string,
              string,
              string,
              boolean,
            ],
        ),
        expanded: row.expanded,
      };
      return { value, target };
    }
    const request = (
      seen: Awaited<ReturnType<typeof read>>,
      step: Partial<ActStep> = {},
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
        ...step,
      })),
    });
    const act = (
      requested: ActRequest,
      hands: ActDriver = driver,
      remaining = 5_000,
    ) =>
      runAct(
        hands,
        requested,
        rules,
        () => false,
        () => remaining,
      );
    const clicked = () =>
      page.evaluate(
        () => (window as unknown as { clicked?: string[] }).clicked ?? [],
      );
    const refused = async (requested: ActRequest) => {
      await assert.rejects(act(requested), { code: "page_changed" });
      assert.deepEqual(await clicked(), []);
    };
    /** 첫 대조를 지난 뒤, 선택자 엔진이 요소를 집기 직전에 화면을 바꾼다. */
    const between = (change: () => Promise<unknown>): ActDriver => ({
      ...driver,
      click: async (command, timeout) => {
        await change();
        return driver.click(command, timeout);
      },
    });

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

    await t.test(
      "옵션이 여러 단계일 때 위의 선택1을 연 뒤에도 아래의 닫힌 선택1을 누른다",
      async () => {
        const stages = (place: string) =>
          `<section id="${place}">${[1, 2, 3]
            .map((n) => `<div><div><a ${TOGGLE}>선택${n}</a></div></div>`)
            .join("")}</section>`;
        await open(`${stages("top")}<p>상품 설명</p>${stages("bottom")}`);
        assert.equal(
          (await act(request(await read("선택1", 0, false)))).done,
          1,
        );
        const seen = await read("선택1", 1, false);
        assert.equal(seen.target.expanded, "false");
        await lateAds(page);
        assert.equal((await act(request(seen))).done, 1);
        assert.deepEqual(await clicked(), ["top", "bottom"]);
      },
    );

    await t.test("집기 직전에 번호가 또 밀려도 고른 쪽을 누른다", async () => {
      const seen = await read("맛", 1);
      await lateAds(page);
      const result = await act(
        request(seen),
        between(() => lateAds(page)),
      );
      assert.equal(result.done, 1);
      assert.deepEqual(await clicked(), ["bottom"]);
    });

    await t.test("집기 직전에 펼침 값이 바뀌면 누르지 않는다", async () => {
      const seen = await read("맛", 0);
      await lateAds(page);
      const result = await act(
        request(seen),
        between(() =>
          page.evaluate(() =>
            document
              .querySelector("#top [aria-expanded]")!
              .setAttribute("aria-expanded", "true"),
          ),
        ),
        1_300,
      );
      assert.equal(result.done, 0);
      assert.deepEqual(await clicked(), []);
    });

    await t.test("집기 직전에 주소가 바뀌면 누르지 않는다", async () => {
      const seen = await read("맛", 0);
      await lateAds(page);
      const result = await act(
        request(seen),
        between(() =>
          page.evaluate(() => history.pushState({}, "", "/products/2")),
        ),
        1_300,
      );
      assert.equal(result.done, 0);
      assert.deepEqual(await clicked(), []);
    });

    await t.test("같은 이름의 수가 바뀌면 누르지 않는다", async () => {
      const seen = await read("맛", 0);
      await page.evaluate(
        (toggle) =>
          document.body.insertAdjacentHTML("afterbegin", `<a ${toggle}>맛</a>`),
        TOGGLE,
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
      "묶음, 누르기가 아닌 동작, 결제 효과, 사람 몫 허락에는 다시 찾기를 쓰지 않는다",
      async () => {
        for (const [name, step, steps] of [
          ["묶음", {}, 2],
          ["글자 넣기", { action: "type", text: "1" }, 1],
          ["결제 효과", { effect: "payment-dismiss" }, 1],
          ["사람 몫 허락", { allowHuman: true }, 1],
        ] as const) {
          const seen = await read("맛", 0);
          await lateAds(page);
          await assert.rejects(
            act(request(seen, step, steps)),
            { code: "page_changed" },
            name,
          );
          assert.deepEqual(await clicked(), [], name);
        }
      },
    );

    /** 지금 화면의 읽기 결과에서 펼침 값이 붙은 요소의 수다. 맡긴 탭의 읽기 식으로도 읽는다. */
    const marked = async (purchaseAssigned: boolean) => {
      const answer = await session.send("Runtime.evaluate", {
        expression: pageExpression(
          purchaseAssigned ? { op: "read", purchaseAssigned } : null,
        ),
        returnByValue: true,
      });
      // 걸러내기 전의 읽기 결과에서 센다
      const raw = JSON.stringify(answer.result.value);
      return raw.match(/"expanded":/g)?.length ?? 0;
    };

    await t.test("조건을 갖춘 펼치기에는 값이 붙는다", async () => {
      await open(`<a ${TOGGLE}>대상</a>`);
      assert.equal(await marked(false), 1);
      assert.equal(await marked(true), 1);
    });

    for (const [name, element] of EXCLUDED)
      await t.test(`펼침 값을 붙이지 않는다: ${name}`, async () => {
        await open(element);
        assert.equal(await marked(false), 0);
        assert.equal(await marked(true), 0);
      });

    await t.test(
      "구매하기와 장바구니가 있는 상품 화면에는 값이 붙는다",
      async () => {
        await open(
          `<button type="button">구매하기</button><button type="button">장바구니</button><a href="#">N Pay 구매</a><a ${TOGGLE}>대상</a>`,
        );
        assert.equal(await marked(false), 1);
        assert.equal(await marked(true), 1);
      },
    );

    for (const label of ["수건 10매", "도매", "거제"])
      await t.test(
        `이름을 이어 붙여야만 낱말이 생기는 옵션에는 값이 붙는다: ${label}`,
        async () => {
          await open(`<a ${TOGGLE} title="${label}">${label}</a>`);
          assert.equal(await marked(false), 1);
          assert.equal(await marked(true), 1);
        },
      );

    for (const [name, main] of GUARDED)
      await t.test(
        `맡긴 탭이어도 이 화면에는 펼침 값을 붙이지 않는다: ${name}`,
        async () => {
          await open(main);
          assert.equal(await marked(false), 0);
          assert.equal(await marked(true), 0);
        },
      );
  },
);
