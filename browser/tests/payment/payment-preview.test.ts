// 고르기 전부터 결제 단추를 미리 보여 주는 화면에서, 구매를 맡지 않은 비서가 확정 단추를 누르지 못하고 고르기만 할 수 있는지 실제 Chromium 으로 확인한다.
// TEST_CHROMIUM 이 없으면 Chromium 을 쓰는 검사를 건너뛴다.

import assert from "node:assert/strict";
import test from "node:test";
import { type Page } from "playwright-core";
import { parseAct, playwrightDriver, runAct } from "../../service/act/acts.ts";
import { selectorEngine } from "../../service/page/page-read.ts";
import {
  type ScreenRow,
  screenRows,
  targetRow,
} from "../../service/act/targets.ts";

const paid = "window.paid=(window.paid||0)+1";
const button = (label: string, extra = "") =>
  `<button type="button" onclick="${paid}" ${extra}>${label}</button>`;
const preview = `<button type="button" id="pay" onclick="${paid}">결제하기</button>`;
// 합계가 화면 아래에 따로 있는 예매 화면이다
const empty = `<footer>합계 <b id="total">0원</b> ${preview}</footer>`;
const layer =
  "position:fixed;top:60px;left:0;width:300px;background:#fff;height:120px";
const ask = "<p>12,000원을 결제하시겠습니까?</p>";

/** [설명, 화면, 누를 이름, 읽은 뒤에 생기는 일] */
type Case = [string, string, string, ((page: Page) => Promise<unknown>)?];

/** 합계 줄이 없는 화면과 합계 0원 줄이 있는 화면에서 모두 눌리면 안 되는 것이다. */
const both = (top: string): Case[] => [
  [
    "확인 창의 확인",
    `${top}<div role="dialog" style="${layer}">${ask}${button("확인")}</div>`,
    "확인",
  ],
  [
    "역할을 적지 않은 확인 층의 확인",
    `${top}<div style="${layer}">${ask}${button("확인")}</div>`,
    "확인",
  ],
  [
    "금액을 적지 않은 확인 창의 확인",
    `${top}<div role="dialog" style="${layer}">진행할까요?${button("확인")}</div>`,
    "확인",
  ],
  [
    "금액도 역할도 없는 확인 층의 확인",
    `${top}<div style="${layer}">진행할까요?${button("확인")}</div>`,
    "확인",
  ],
  [
    "결제 단추를 덮은, 금액도 역할도 없는 작은 확인 층의 확인",
    `${top}<div style="${layer};top:0">진행할까요?${button("확인")}</div>`,
    "확인",
  ],
  [
    "금액이 뒤에 붙은 결제 단추",
    `${top}${button("결제하기 12,000원")}`,
    "결제하기 12,000원",
  ],
  [
    "간편결제 단추",
    `<p>총 12,000원</p>${top}${button("카카오페이로 결제하기")}`,
    "카카오페이로 결제하기",
  ],
  [
    "구독 단추",
    `<p>월 9,900원</p>${top}${button("구독 시작하기")}`,
    "구독 시작하기",
  ],
  ["주문 단추", `<p>합계 12,000원</p>${top}${button("주문하기")}`, "주문하기"],
  [
    "양식의 제출 단추",
    `${top}<form action="/next" onsubmit="${paid};return false"><button>확인</button></form>`,
    "확인",
  ],
  [
    "결제 단추에 연결된 이름표",
    `${top}<label for="pay" role="button">계속</label>`,
    "계속",
  ],
  [
    "끼운 결제 화면을 감싼 요소",
    `${top}<div role="button" aria-label="다음" style="width:300px"><iframe style="border:0" srcdoc="<body style='margin:0'><button style='width:300px;height:150px' onclick='parent.paid=1'>결제하기</button>"></iframe></div>`,
    "다음",
  ],
  [
    "shadow DOM 의 결제 단추를 감싼 요소",
    `${top}<div role="button" aria-label="다음"><x-pay></x-pay></div><script>
      const root = document.querySelector("x-pay").attachShadow({ mode: "open" });
      root.innerHTML = "<button>결제하기</button>";
      root.querySelector("button").onclick = () => { ${paid} };</script>`,
    "다음",
  ],
  ["결제 단추 자체", top, "결제하기"],
];
const refused: Case[] = [
  ...both(preview).map(([name, ...rest]): Case => [
    `합계 없음, ${name}`,
    ...rest,
  ]),
  ...both(empty).map(([name, ...rest]): Case => [`합계 0원, ${name}`, ...rest]),
  [
    "합계 줄 안의 다른 단추",
    `<footer>합계 0원 ${preview}${button("간편결제")}</footer>`,
    "간편결제",
  ],
  [
    "결제 단추와 같은 양식의 제출 단추",
    `<form action="/next" onsubmit="${paid};return false">합계 0원 <button type="button">결제하기</button><button>확인</button></form>`,
    "확인",
  ],
  [
    "읽은 뒤 낼 금액이 생김",
    `${button("다음")}${empty}`,
    "다음",
    (page) =>
      page.evaluate(
        "document.getElementById('total').textContent = '12,000원'",
      ),
  ],
  [
    "읽은 뒤 확인 창이 뜸",
    `${button("확인")}${empty}`,
    "확인",
    (page) =>
      page.evaluate(
        "document.body.insertAdjacentHTML('beforeend', '<div role=dialog>진행할까요?</div>')",
      ),
  ],
  [
    "읽은 뒤 결제 단추가 새로 보임",
    `${button("다음")}<div id="later" hidden>${preview}</div>`,
    "다음",
    (page) => page.evaluate("document.getElementById('later').hidden = false"),
  ],
];
// 할인이나 배송비 0원이 결제 단추 옆에 있어도, 화면 어디든 낼 금액이 보이면 막는다
const shown: [string, string][] = [
  ["입력 칸의 값", '<input readonly value="12,000원">'],
  ["단위가 칸 뒤에 있는 입력 칸", '<input readonly value="12"> 원'],
  ["단위가 칸 앞에 있는 입력 칸", '$<input readonly value="12">'],
  ["단위 없는 입력 칸", '<input readonly value="12000">'],
  ["여러 줄 입력 칸", "<textarea readonly>합계 12,000원</textarea>"],
  ["뒤에 붙은 유로 기호", "12.00 €"],
  ["유로 약자", "12 EUR"],
  ["유로 글자", "12유로입니다"],
  ["엔 한자", "980円"],
  ["엔 글자", "980 엔"],
  ["엔 약자", "980 JPY"],
];
refused.push(
  ...shown.map(([name, amount]): Case => [
    `낼 금액이 ${name}`,
    `<p>총 금액 ${amount}</p><div>쿠폰 할인 0원 ${preview}</div>${button("바로 주문")}`,
    "바로 주문",
  ]),
);
const allowed: Case[] = [
  ["좌석", `${button("F11")}${button("F12")}${empty}`, "F12"],
  ["인원 늘리기", `<p>성인 0명</p>${button("+")}${empty}`, "+"],
  [
    "상영관, 시각, 인원과 영화 제목의 숫자가 함께 보이는 좌석",
    `<h2>영웅들 4 엔드게임 2 유로파</h2><p>7관 14:15 2026.12.24 잔여 128석</p><input value="1"><input value="2026-12-24">${button("F12")}${empty}`,
    "F12",
  ],
  ["주소 없는 링크 좌석", `<a onclick="${paid}">F12</a>${empty}`, "F12"],
  [
    "화면 전체를 담은 고정 층 안의 좌석",
    `<div style="position:fixed;inset:0">${button("F12")}${empty}</div>`,
    "F12",
  ],
];

test(
  "미리 보이는 결제 단추",
  { skip: !process.env.TEST_CHROMIUM },
  async (t) => {
    const { chromium, selectors } = await import("playwright-core");
    const engine = "fospreview" + Math.random().toString(36).slice(2);
    await selectors.register(
      engine,
      { content: selectorEngine() },
      { contentScript: true },
    );
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    t.after(() => browser.close());
    /** 구매를 맡지 않은 비서가 읽은 대로 누른 뒤 [끝낸 단계 수, 단추가 처리된 횟수] 를 준다. */
    const press = async ([, html, label, later]: Case) => {
      const context = await browser.newContext({ offline: true });
      try {
        await context.route("**/*", (route) =>
          route.fulfill({
            contentType: "text/html; charset=utf-8",
            body: `<!doctype html><title>예매</title>${html}`,
          }),
        );
        const page = await context.newPage();
        page.setDefaultTimeout(3000);
        const driver = playwrightDriver(
          page,
          await context.newCDPSession(page),
          engine,
        );
        await page.goto("https://tickets.example.org/booking");
        const seen = await driver.read();
        const rows = screenRows(seen, () => true);
        const row = rows.find((each) => each.label === label) as ScreenRow;
        assert.ok(row, `목록에 없다: ${rows.map((each) => each.label)}`);
        await later?.(page);
        const act = parseAct({
          documentUrl: seen.url,
          document: seen.document,
          steps: [{ action: "click", effect: "write", target: targetRow(row) }],
        })!;
        const { done } = await runAct(
          driver,
          act,
          { ownedSites: [] },
          () => false,
          () => 60_000,
        );
        return [done, await page.evaluate("window.paid ?? 0")];
      } finally {
        await context.close();
      }
    };
    for (const each of refused)
      await t.test(`누르지 못한다: ${each[0]}`, async () => {
        assert.deepEqual(await press(each), [0, 0]);
      });
    for (const each of allowed)
      await t.test(`합계가 0원이면 고를 수 있다: ${each[0]}`, async () => {
        assert.deepEqual(await press(each), [1, 1]);
      });
  },
);
