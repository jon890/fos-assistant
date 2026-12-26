// 결제를 제출한 뒤 페이지 안에서 한 번 더 묻는 확인을 누를 때, 제출한 단추를 다시 누르지 않는지 실제 Chromium 으로 확인한다.
// TEST_CHROMIUM 이 없으면 건너뛴다.

import assert from "node:assert/strict";
import { test, type TestContext } from "node:test";
import { chromium, selectors } from "playwright-core";
import { parseAct, playwrightDriver, runAct } from "../service/acts.ts";
import { pageExpression, selectorEngine } from "../service/page-read.ts";
import { screenRows, targetRow } from "../service/targets.ts";

const executablePath = process.env.TEST_CHROMIUM;
/** 누르기를 기다리는 시간이다. 짧으면 바쁜 컴퓨터에서 제출부터 끝나지 않아 가끔 실패한다. */
const WAIT_MS = 5_000;
const DIM = "position:fixed;inset:0;background:#0008;z-index:7";
const BOX =
  "position:fixed;left:250px;top:150px;width:500px;height:300px;background:#fff;z-index:8";
const PAY = "12,000원 결제하기";
const MODAL = 'role="dialog" aria-modal="true"';
/** 제출한 뒤 뜨는 창이다. 배경과 상자가 형제로 나뉜 흔한 모양이다. */
const layer = (label: string, attributes = MODAL, box = BOX) =>
  `<div style="${DIM}"></div><div ${attributes} style="${box}"><p>12,000원을 결제할까요?</p><button onclick="window.confirmed=(window.confirmed??0)+1">${label}</button></div>`;
/** 주문서다. submitted 는 결제 단추를 누르면 도는 페이지의 코드다. */
const sheet = (submitted: string, extra = "") =>
  `<h1>주문서</h1><p>컵 1개</p><div id="pay"><button onclick="submitted()">${PAY}</button></div>${extra}
  <script>
    const draw = (label) => { document.querySelector("#pay").innerHTML = '<button onclick="window.again=(window.again??0)+1">' + label + "</button>"; };
    const add = (html) => document.body.insertAdjacentHTML("beforeend", html);
    window.submitted = () => { window.paid = (window.paid ?? 0) + 1; ${submitted} };
  </script>`;

async function shop(t: TestContext) {
  const browser = await chromium.launch({ executablePath });
  t.after(() => browser.close());
  const engine = "fosconfirm" + Math.random().toString(36).slice(2);
  await selectors.register(
    engine,
    { content: selectorEngine() },
    { contentScript: true },
  );
  const page = await (
    await browser.newContext({ viewport: { width: 1000, height: 700 } })
  ).newPage();
  let body = "";
  await page.route("**/*", (route) =>
    route.fulfill({
      contentType: "text/html; charset=utf-8",
      body: `<!doctype html><meta charset="utf-8">${body}`,
    }),
  );
  const session = await page.context().newCDPSession(page);
  const driver = playwrightDriver(page, session, engine, true, () => WAIT_MS);
  /** 서버처럼 지금 화면을 읽고 그 이름의 단추 하나를 누른다. */
  const press = async (label: string, moment: string, which = 0) => {
    const value = await driver.read();
    const rows = screenRows(value, () => true);
    const named = rows.filter((row) => row.label === label);
    assert.ok(named[which], `${label} 단추가 화면에 있다`);
    const request = parseAct({
      documentUrl: value.url,
      document: value.document,
      steps: [
        {
          action: "click",
          target: {
            ...targetRow(named[which]),
            ...(named.length > 1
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
          effect: "delegated",
          moment,
        },
      ],
    });
    assert.ok(request);
    return runAct(
      driver,
      request,
      { ownedSites: [] },
      () => false,
      () => WAIT_MS,
    );
  };
  const counts = () =>
    page.evaluate(() => {
      const seen = window as unknown as Record<string, number | undefined>;
      return [seen.paid ?? 0, seen.again ?? 0, seen.confirmed ?? 0];
    });
  return {
    page,
    press,
    counts,
    open: async (html: string) => {
      body = html;
      await page.goto("https://shop.example.org/");
    },
    /** 확인 단추로 받을 수 있다고 표시한 요소의 이름이다. */
    confirmable: async () =>
      (
        (await driver.read()) as {
          elements: { label: string; follows_submit?: boolean }[];
        }
      ).elements
        .filter((row) => row.follows_submit)
        .map((row) => row.label),
  };
}

const dialogs: [string, string][] = [
  ["role=dialog 인 창", layer("확인")],
  [
    "role=alertdialog 인 창",
    layer("확인", 'role="alertdialog" aria-modal="true"'),
  ],
  [
    "dialog 요소의 창",
    `<dialog id="native"><p>12,000원을 결제할까요?</p><button onclick="window.confirmed=(window.confirmed??0)+1">확인</button></dialog>`,
  ],
  // 양식은 안에 든 칸의 이름을 자기 속성으로 내놓아 창의 크기와 종류를 읽지 못하게 할 수 있다.
  // getAttribute 는 넣지 않는다. 읽기는 되지만 playwright 가 누르기 전 검사에서 직접 불러 실패하고, 이때는 누르지 않는다
  ...["getBoundingClientRect", "matches"].map((field): [string, string] => [
    `${field} 이름의 칸이 든 양식 창`,
    `<div style="${DIM}"></div><form ${MODAL} style="${BOX}"><input type="hidden" name="${field}"><p>12,000원을 결제할까요?</p><button type="button" onclick="window.confirmed=(window.confirmed??0)+1">확인</button></form>`,
  ]),
];
for (const [name, html] of dialogs)
  test(
    `제출한 뒤 새로 뜬 ${name}의 확인은 누른다`,
    { skip: !executablePath },
    async (t) => {
      const { open, press, counts, confirmable } = await shop(t);
      await open(
        sheet(
          `add(${JSON.stringify(html)}); document.querySelector("#native")?.showModal()`,
          // 창이 결제 단추를 덮도록 화면 가운데에 둔다
          `<style>#pay{position:fixed;left:430px;top:340px}</style>`,
        ),
      );
      assert.deepEqual(await confirmable(), [], "제출 전에는 확인이 없다");
      assert.equal((await press(PAY, "submit")).done, 1);
      assert.deepEqual(await confirmable(), ["확인"]);
      assert.equal((await press("확인", "follow")).done, 1);
      assert.deepEqual(await counts(), [1, 0, 1]);
    },
  );

test(
  "대화 상자의 단추는 이름이 뜻이 확인뿐인 낱말과 정확히 같을 때만 받는다",
  { skip: !executablePath },
  async (t) => {
    const { open, press, confirmable } = await shop(t);
    for (const label of ["확인", "예", "네", "동의", "계속", "OK", " 확인! "]) {
      await open(sheet(`add(${JSON.stringify(layer(label))})`));
      assert.equal((await press(PAY, "submit")).done, 1);
      assert.deepEqual(await confirmable(), [label.trim()]);
    }
    for (const label of ["확인1", "네 결제", "", "→"]) {
      await open(sheet(`add(${JSON.stringify(layer(label))})`));
      assert.equal((await press(PAY, "submit")).done, 1);
      assert.deepEqual(await confirmable(), [], label);
    }
  },
);

test(
  "제출한 단추의 이름이 확인이면 대화 상자의 확인도 다시 그린 그 단추일 수 있어 받지 않는다",
  { skip: !executablePath },
  async (t) => {
    const { open, press, counts, confirmable } = await shop(t);
    await open(
      sheet(`add(${JSON.stringify(layer("확인"))})`).replace(PAY, "확인"),
    );
    assert.equal((await press("확인", "submit")).done, 1);
    assert.deepEqual(await confirmable(), []);
    await assert.rejects(press("확인", "follow", 1), { code: "page_changed" });
    assert.deepEqual(await counts(), [1, 0, 0]);
  },
);

test(
  "제출할 때 숨어 있던 창이 열려도 그 확인을 누른다",
  { skip: !executablePath },
  async (t) => {
    const { open, press, counts } = await shop(t);
    await open(
      sheet(
        `document.querySelector("#ask").hidden = false`,
        `<div id="ask" hidden>${layer("확인")}</div>`,
      ),
    );
    assert.equal((await press(PAY, "submit")).done, 1);
    assert.equal((await press("확인", "follow")).done, 1);
    assert.deepEqual(await counts(), [1, 0, 1]);
  },
);

/** 제출한 결제 단추를 남긴 채 그 위를 덮는 다른 결제 단추다. */
const other = (label: string) =>
  `<button onclick="window.again=(window.again??0)+1">${label}</button>`;
const BAR =
  "position:fixed;left:0;right:0;bottom:0;height:120px;background:#fff;z-index:9";
const LOW = "<style>#pay{position:fixed;left:450px;bottom:40px}</style>";
const FULL = "position:fixed;inset:0;background:#fff;z-index:9";
const again: [string, string, string, string?][] = [
  // 제출한 단추가 남아 있고 이름이 같거나 금액만 다른 결제 단추가 덮는 모양이다
  ...[PAY, "결제하기", "14,000원 결제하기", "주문하기"].flatMap(
    (label): [string, string, string, string?][] => [
      [
        `숨어 있던 하단 고정 막대의 "${label}" 가 덮었다`,
        `document.querySelector("#bar").hidden = false`,
        label,
        `${LOW}<div id="bar" hidden style="${BAR}">${other(label)}</div>`,
      ],
      [
        `새로 그린 하단 고정 막대의 "${label}" 가 덮었다`,
        `add(${JSON.stringify(`<div style="${BAR}">${other(label)}</div>`)})`,
        label,
        LOW,
      ],
      [
        `옛 주문서 위에 다시 그린 주문서의 "${label}" 가 덮었다`,
        `add(${JSON.stringify(`<div style="${FULL}"><h1>주문서</h1>${other(label)}</div>`)})`,
        label,
      ],
      [
        `대화 상자라고 적은 하단 막대의 "${label}" 가 덮었다`,
        `add(${JSON.stringify(`<div ${MODAL} style="${BAR}">${other(label)}</div>`)})`,
        label,
        LOW,
      ],
      [
        `대화 상자라고 적고 화면을 채운 주문서의 "${label}" 가 덮었다`,
        `add(${JSON.stringify(`<div ${MODAL} style="${FULL}"><h1>주문서</h1>${other(label)}</div>`)})`,
        label,
      ],
    ],
  ),
  // 뜻이 확인뿐인 이름이 아니면 진짜 대화 상자의 단추여도 누르지 않는다
  ...[
    PAY,
    "결제하기",
    "14,000원 결제하기",
    "다시 결제하기",
    "결제",
    "다시 결제",
    "결제 재시도",
    "재결제",
    "다시 시도",
    "재시도",
    "카드 결제",
    "최종 결제",
    "최종 결제하기",
    "1건 결제하기",
    "주문하기",
    "구매 확정",
    "예매하기",
    "Pay now",
    "확인하고 결제",
    "주문 확인",
    "취소하기",
    "닫기",
  ].map((label): [string, string, string] => [
    `새로 뜬 대화 상자의 단추 이름이 "${label}" 다`,
    `add(${JSON.stringify(layer(label))})`,
    label,
  ]),
  [
    "주문서를 가운데 대화 상자로 다시 그렸다",
    `add(${JSON.stringify(layer("최종 결제하기").replace("<p>", "<h1>주문서</h1><p>"))})`,
    "최종 결제하기",
  ],
  [
    "대화 상자의 단추가 이름표만 다르고 보이는 글은 결제 단추와 같다",
    `add(${JSON.stringify(layer("결제하기").replace("<button", '<button aria-label="확인"'))})`,
    "확인",
  ],
  ...(
    [
      ["그림의 대체 글", '<img alt="다시 결제" width="9" height="9">'],
      [
        "svg 의 제목",
        '<svg width="9" height="9"><title>다시 결제</title></svg>',
      ],
    ] as const
  ).map(([where, part]): [string, string, string] => [
    `이름표는 확인인데 ${where}이 결제를 뜻한다`,
    `add(${JSON.stringify(layer("확인").replace("<button", '<button aria-label="확인"').replace("확인</button>", `확인${part}</button>`))})`,
    "확인",
  ]),
  [
    "대화 상자라고 적지 않은 창이 떴다",
    `add(${JSON.stringify(layer("확인", ""))})`,
    "확인",
  ],
  [
    "뒤를 막지 않는 대화 상자가 떴다",
    `add(${JSON.stringify(layer("확인", 'role="dialog"'))})`,
    "확인",
  ],
  ["화면이 그대로 남았다", "", PAY],
  ["같은 단추를 새 노드로 다시 그렸다", `draw("${PAY}")`, PAY],
  [
    "실패를 알리고 이름을 바꿔 다시 그렸다",
    `add("<p role=alert>결제하지 못했어요</p>"); draw("다시 결제하기")`,
    "다시 결제하기",
  ],
  [
    "같은 단추의 이름만 바꿨다",
    `document.querySelector("#pay button").textContent = "다시 결제하기"`,
    "다시 결제하기",
  ],
  [
    "앞에 단추가 생겨 번호가 밀렸다",
    `document.body.insertAdjacentHTML("afterbegin", "<button>도움말</button>")`,
    PAY,
  ],
  [
    "단추를 숨기고 숨어 있던 다른 결제 단추를 보였다",
    `document.querySelector("#pay").hidden = true; document.querySelector("#retry").hidden = false`,
    "결제 다시 시도",
    `<div id="retry" hidden><button onclick="window.again=1">결제 다시 시도</button></div>`,
  ],
  [
    "창 없이 주문서에 새 단추가 더 생겼다",
    `add('<button onclick="window.again=1">바로 결제</button>')`,
    "바로 결제",
  ],
  [
    "늘 떠 있던 막대가 결제 단추를 덮고 그 안에 단추가 생겼다",
    `document.querySelector("#pay").style.cssText = "position:fixed;left:20px;bottom:20px"; document.querySelector("#bar").insertAdjacentHTML("beforeend", '<button onclick="window.again=1">다시 결제</button>')`,
    "다시 결제",
    `<div id="bar" style="position:fixed;left:0;right:0;bottom:0;height:80px;background:#eee;z-index:5">합계</div>`,
  ],
  [
    "창이 떴지만 뒤의 주문서도 다시 그렸다",
    `draw("${PAY}"); add(${JSON.stringify(layer("확인"))})`,
    "확인",
  ],
];
for (const [name, submitted, label, extra] of again)
  test(
    `제출한 뒤 ${name}. 새로 뜬 창의 확인인지 확실하지 않아 누르지 않는다`,
    { skip: !executablePath },
    async (t) => {
      const { open, press, counts, confirmable } = await shop(t);
      await open(sheet(submitted, extra));
      assert.equal((await press(PAY, "submit")).done, 1);
      assert.deepEqual(await confirmable(), []);
      await assert.rejects(press(label, "follow"), { code: "page_changed" });
      assert.deepEqual(await counts(), [1, 0, 0]);
    },
  );

test(
  "제출한 뒤 같은 주소를 새로 고치거나 창 위에 떠 있던 옛 단추면 누르지 않는다",
  { skip: !executablePath },
  async (t) => {
    const { page, open, press, counts } = await shop(t);
    await open(sheet(""));
    assert.equal((await press(PAY, "submit")).done, 1);
    await page.reload();
    await assert.rejects(press(PAY, "follow"), { code: "page_changed" });
    assert.deepEqual(await counts(), [0, 0, 0], "새로 고친 화면에서 누른 것");

    await open(
      sheet(
        `add(${JSON.stringify(layer("확인"))})`,
        `<button style="position:fixed;left:300px;top:380px;z-index:9" onclick="window.again=1">빠른 결제</button>`,
      ),
    );
    assert.equal((await press(PAY, "submit")).done, 1);
    await assert.rejects(press("빠른 결제", "follow"), {
      code: "page_changed",
    });
    assert.deepEqual(await counts(), [1, 0, 0]);
  },
);

test(
  "누르기를 기다리는 사이 나타난 단추도 제출할 때 있던 것으로 본다",
  { skip: !executablePath },
  async (t) => {
    const { page, open, press, counts } = await shop(t);
    // 결제 단추가 잠시 움직여 누르기가 기다리는 동안, 나중에 창 위로 올라오는 다른 단추가 생긴다
    await open(
      sheet(
        `add(${JSON.stringify(layer("확인"))}); document.querySelector("#late").style.cssText = "position:fixed;left:300px;top:380px;z-index:9"`,
        `<style>@keyframes slide{from{margin-left:0}to{margin-left:300px}}#pay.go{animation:slide .5s linear}</style>`,
      ),
    );
    await page.evaluate(() => {
      new MutationObserver(() => {}).observe(document, { childList: true });
      document.querySelector("#pay")!.classList.add("go");
      setTimeout(
        () =>
          document.body.insertAdjacentHTML(
            "beforeend",
            '<button id="late" onclick="window.again=1">늦은 결제</button>',
          ),
        250,
      );
    });
    assert.equal((await press(PAY, "submit")).done, 1);
    await assert.rejects(press("늦은 결제", "follow"), {
      code: "page_changed",
    });
    assert.deepEqual(await counts(), [1, 0, 0]);
  },
);

test("제출과 확인의 표시는 맡긴 구매의 클릭 하나에만 받는다", () => {
  const step = (extra: object) => ({
    documentUrl: "https://shop.example.org/",
    document: "1",
    steps: [
      {
        action: "click",
        target: {
          ref: "e1",
          kind: "button",
          label: "확인",
          human: false,
          state: "",
        },
        effect: "delegated",
        moment: "follow",
        ...extra,
      },
    ],
  });
  const valid = step({});
  assert.equal(parseAct(valid)?.steps[0].moment, "follow");
  assert.equal(parseAct(step({ moment: "later" })), null);
  assert.equal(parseAct(step({ effect: "write" })), null);
  assert.equal(parseAct(step({ action: "type", text: "1" })), null);
  assert.equal(
    parseAct({ ...valid, steps: [valid.steps[0], valid.steps[0]] }),
    null,
  );
  assert.ok(pageExpression({ op: "read" }).includes("follows_submit"));
});
