import { expect, test } from "bun:test";
import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import * as expressions from "../src/expressions.ts";
import {
  CLICKING,
  EXPRESSIONS,
  FILL_EXPRESSIONS,
  OPEN_OPTION_LISTS,
  ORDER_SHEET_AMOUNT,
} from "../src/expressions.ts";

/**
 * 주문서의 결제 단추와 결제로 이어질 수 있는 단추(2026-11-13 실측). 이 이름 조각은 플러그인 소스 어디에도 없어야 한다.
 * design.md 「채우기(REQ11, PR3c)」 의 금지 선택자와 같다.
 */
const FORBIDDEN = [
  "SubmitButton",
  "button-pay",
  "area-button",
  "NpayMoneyPromotionBanner",
  "Counter_",
];

/** 이 파일이 export 한 글 상수 모두. 식과 그 조각이다. */
const constants = Object.values(expressions).filter(
  (value): value is string => typeof value === "string",
);

test("식 상수에 결제 단추 선택자와 「결제」 글이 없다", () => {
  for (const source of [...constants, ...EXPRESSIONS]) {
    expect(source).not.toContain("결제");
    for (const fragment of FORBIDDEN) expect(source).not.toContain(fragment);
  }
});

/** 결제 단추 선택자를 둘 수 있는 유일한 파일. 실측한 결제 레이아웃이고 누르지 않는다(누르기는 `payment-click.ts`). */
const PAYMENT_LAYOUT_FILE = "payment-layout.ts";

test("결제 레이아웃 파일 말고는 플러그인 소스 어디에도 결제 단추 선택자 조각이 없다", () => {
  const dir = join(import.meta.dir, "../src");
  for (const file of readdirSync(dir).filter(
    (name) => name.endsWith(".ts") && name !== PAYMENT_LAYOUT_FILE,
  )) {
    const text = readFileSync(join(dir, file), "utf8");
    for (const fragment of FORBIDDEN) expect(text).not.toContain(fragment);
  }
});

test("결제 레이아웃은 결제 단추만 고르고 스스로 누르거나 결제로 이어지는 단추를 고르지 않는다", () => {
  const text = readFileSync(
    join(import.meta.dir, "../src", PAYMENT_LAYOUT_FILE),
    "utf8",
  );
  expect(text).toContain("SubmitButton_button-pay");
  for (const fragment of [
    "NpayMoneyPromotionBanner",
    "Counter_",
    "area-button",
  ])
    expect(text).not.toContain(fragment);
  for (const call of [".click(", "dispatchEvent", "Input.dispatch"])
    expect(text).not.toContain(call);
});

test("누르는 식은 모두 스토어 호스트에서만 누르고, 주문서 식은 누르지 않는다", () => {
  for (const source of CLICKING) {
    expect(source).toContain("smartstore.naver.com");
    expect(source).toContain("location.hostname");
  }
  for (const source of FILL_EXPRESSIONS) {
    expect(source).not.toContain(".click(");
    expect(source).not.toContain("dispatchEvent");
  }
  expect(FILL_EXPRESSIONS.has(ORDER_SHEET_AMOUNT)).toBe(true);
  // 누르기는 CLICKING 의 식에만 있다.
  for (const source of EXPRESSIONS)
    if (source.includes(".click(")) expect(CLICKING.has(source)).toBe(true);
});

test("누르는 식은 옵션 드롭다운 열기 하나뿐이다. 구매하기부터 주문서까지의 누르기는 비서가 화면 도구로 한다", () => {
  expect([...CLICKING]).toEqual([OPEN_OPTION_LISTS]);
  for (const source of EXPRESSIONS) expect(source).not.toContain("바로구매");
});

test("읽기 도구가 쓸 수 있는 누르기 식은 옵션 드롭다운 열기 하나다", () => {
  const readOnly = [...EXPRESSIONS].filter(
    (source) => !FILL_EXPRESSIONS.has(source),
  );
  expect(readOnly.filter((source) => CLICKING.has(source))).toEqual([
    OPEN_OPTION_LISTS,
  ]);
});
