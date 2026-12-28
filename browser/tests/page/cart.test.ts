// 장바구니가 결제 화면으로 읽히는지와 그 까닭 코드를 실제 Chromium 으로 확인한다. 백엔드의 McpBrowserTabToolsTest 가 여기서 나온 값을 쓴다.
// 잠기는 견본은 바라는 결과가 아니라 지금의 한계다. 결제 이름 규칙을 지우는 PR 이 이 견본의 기대값을 함께 바꾼다.
// TEST_CHROMIUM 이 없으면 Chromium 을 쓰는 검사를 건너뛴다.

import assert from "node:assert/strict";
import { test } from "node:test";
import { chromium } from "playwright-core";
import { pageExpression } from "../../service/page/page-read.ts";

type Read = {
  payment_screen: boolean;
  payment_rule?: string;
  elements: { label: string; human_only?: boolean; effect?: string }[];
};

const NUMBER = '<input type="number" value="2" aria-label="수량">';
const SELECT =
  '<select aria-label="수량"><option>1</option><option selected>2</option></select>';
const METHODS = "<p>결제수단은 신용카드와 계좌이체를 쓸 수 있습니다.</p>";

/** 담은 상품, 수량, 합계, 주문 단추가 있는 장바구니다. */
const cart = ({
  button = "주문하기",
  quantity = NUMBER,
  total = "<p>합계</p>",
  guide = "",
}) => `<!doctype html><meta charset="utf-8"><title>장바구니</title><h1>장바구니</h1>
  <table><tr><td><input type="checkbox" checked aria-label="머그컵 선택"></td><td>머그컵</td><td>${quantity}</td><td>12,900원</td></tr></table>
  <section>${total}<p>25,800원</p><button type="button">${button}</button></section>${guide}`;

test(
  "장바구니가 결제 화면으로 읽히는 견본과 그 까닭 코드, 구매를 맡긴 탭의 읽기를 고정한다",
  { skip: !process.env.TEST_CHROMIUM },
  async (t) => {
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
      args: ["--no-sandbox", "--disable-dev-shm-usage"],
    });
    t.after(() => browser.close());
    const context = await browser.newContext({ offline: true });
    const page = await context.newPage();
    let body = "";
    await page.route("**/*", (route) =>
      route.fulfill({ contentType: "text/html; charset=utf-8", body }),
    );
    for (const [name, html, rule] of [
      ["결제수단 안내가 없음", cart({}), undefined],
      ["결제수단 안내가 본문 글", cart({ guide: METHODS }), undefined],
      [
        "결제수단 안내가 제목이고 수량이 고르기 칸",
        cart({ quantity: SELECT, guide: `<h3>결제수단 안내</h3>${METHODS}` }),
        "payment_area:choice",
      ],
      [
        "합계의 제목이 결제금액이고 수량이 고르기 칸",
        cart({ quantity: SELECT, total: "<h2>결제금액</h2>" }),
        "payment_area:choice",
      ],
      [
        "주문서로 가는 단추의 이름이 결제하기",
        cart({ button: "결제하기" }),
        "payment_submit:due",
      ],
    ] as const)
      await t.test(name, async () => {
        body = html;
        await page.goto("https://shop.example.org/cart");
        const read = (await page.evaluate(pageExpression())) as Read;
        assert.equal(read.payment_rule, rule);
        assert.equal(read.payment_screen, rule !== undefined);
        const order = read.elements.at(-1)!;
        assert.equal(order.effect, rule ? "locked" : "blocked");
        assert.equal(
          order.human_only === true,
          rule === "payment_submit:due",
          order.label,
        );
        // 사람이 승인해 맡긴 탭은 같은 장바구니를 잠그지 않는다
        const assigned = (await page.evaluate(
          pageExpression({ op: "read", purchaseAssigned: true }),
        )) as Read;
        assert.equal(assigned.payment_screen, false);
      });
  },
);
