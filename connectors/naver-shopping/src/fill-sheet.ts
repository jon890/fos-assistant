/**
 * 채우기의 주문서 단계(`fill-split.ts` 가 부른다). 주문서 주소 가리기와 최종 금액 읽기다.
 * 주문서는 승인과 맞춰 보는 안전 경계라 고정 칸으로 읽는다. 결제 단추를 누르는 코드 경로가 없다. 주문서 탭에서는 준비 상태, 화면 분류, 최종 금액 읽기만 부른다.
 */
import { classifyPage } from "./classify.ts";
import { ORDER_SHEET_AMOUNT, PAGE_PROBE } from "./expressions.ts";
import { ORDER_SHEET } from "./fields.ts";
import { waitReady, type Page } from "./tab.ts";

/** 주문서 주소인가. 호스트와 `/ordersheet/` 경로로 가린다. */
export function isOrderSheet(href: unknown) {
  try {
    const url = new URL(typeof href === "string" ? href : "");
    return (
      url.protocol === "https:" &&
      url.hostname === ORDER_SHEET.host &&
      url.pathname.startsWith(ORDER_SHEET.pathPrefix)
    );
  } catch {
    return false;
  }
}

/** 주문서 탭에서 화면 분류를 하고 두 자리의 금액이 같아질 때까지 읽는다. 사람이 해야 하는 화면이거나 읽지 못하면 `null` 이다. */
export async function readSheet(page: Page, stepMs: number, waitMs: number) {
  await waitReady(page, stepMs);
  const probe = ((await page.evaluate(PAGE_PROBE)) ?? {}) as {
    href?: unknown;
  };
  if (classifyPage(probe) !== "ok" || !isOrderSheet(probe.href)) return null;
  const until = Date.now() + Math.min(waitMs, page.remaining());
  while (true) {
    const amount = (await page.evaluate(ORDER_SHEET_AMOUNT)) as {
      total?: unknown;
      summary?: unknown;
    } | null;
    const total = amount?.total;
    if (
      typeof total === "number" &&
      Number.isSafeInteger(total) &&
      total >= 0 &&
      total < 1_000_000_000 &&
      total === amount?.summary
    )
      return total;
    if (Date.now() >= until) return null;
    await Bun.sleep(stepMs);
  }
}
