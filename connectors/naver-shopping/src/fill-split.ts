/**
 * 나눈 주문서 채우기(purchase-flow 설계 「PR1 주문서 채우기를 둘로 나눈다」). 새 Control Plane 이 이어 가기 단계 `start` 나 `sheet` 를
 * 보냈을 때만 돈다. 단계가 없는 옛 요청은 `fill.ts` 의 한 번에 채우기를 그대로 쓴다.
 *
 * `start` 는 가격을 다시 보고 claim 한 뒤 상품 탭을 비서에게 넘긴다. 「구매하기」 부터 주문서까지 가는 길은 비서가 범용 화면 도구로 찾는다.
 * `sheet` 는 claim 을 다시 쓰지 않고 그 탭이나 새로 열린 주문서를 읽어 상품, 옵션, 수량, 최종 금액을 승인과 맞춰 본다.
 * **누르는 식을 부르지 않는다.** 주문서 탭에서는 준비 상태, 화면 분류, 금액과 주문 상품 줄 읽기만 부른다.
 */
import manifest from "../assistant.json";
import { priceOnPage } from "./checkout.ts";
import { ToolError } from "./errors.ts";
import { ORDER_SHEET_ITEMS } from "./expressions.ts";
import { readSheet } from "./fill-sheet.ts";
import type { FillDeps, FillInput } from "./fill.ts";
import type { FillTrace } from "./fill-trace.ts";
import { isOrderSheet } from "./fill-sheet.ts";
import { browserUrl, hasLoginCookies, type Env } from "./session.ts";
import { attachPage, listTabs } from "./tab.ts";

const DEFAULT_STEP_MS = 250;
const DEFAULT_WAIT_MS = 15_000;
const SHEET_TIMEOUT_MS = 30_000;

/** 주문서에서 승인과 맞춰 본 칸. 읽지 못했으면 거짓이고 Control Plane 이 사람에게 확인을 부탁한다. */
export type SheetChecked = {
  product: boolean;
  options: boolean;
  quantity: boolean;
};

/**
 * `start` 단계. 로그인 쿠키를 보고 가격을 다시 계산해 승인보다 크면 claim 없이 거절하고, claim 한 뒤 탭을 남겨 `NAVIGATE` 로 끝낸다.
 * `tab` 이 있으면 사람이 로그인을 마친 그 탭에서 다시 한다.
 */
export async function startSplit(
  env: Env,
  input: FillInput,
  tab: string | null,
  claim: () => Promise<void>,
  deps: FillDeps,
  trace: FillTrace,
) {
  trace.enter("tab");
  const cdpUrl = browserUrl(env);
  return deps.work(
    cdpUrl,
    input.url,
    async (page) => {
      trace.enter("login");
      if (!(await hasLoginCookies(cdpUrl, page.remaining()))) {
        await page.navigate(manifest.owner_browser_login_url);
        throw new ToolError("NAVER_SHOPPING_LOGIN_REQUIRED", {
          need: "login",
          tab: page.id,
        });
      }
      trace.enter("price");
      const priced = await priceOnPage(page, "fill_checkout", {
        url: input.url,
        options: input.optionLabels,
        quantity: input.quantity,
      });
      if (priced.soldOut) throw new ToolError("NAVER_SHOPPING_SOLD_OUT");
      if (priced.expectedTotalKrw > input.expectedTotalKrw)
        throw new ToolError("NAVER_SHOPPING_PRICE_CHANGED");
      trace.enter("claim");
      await claim();
      page.keep();
      trace.end("done");
      return { status: "NAVIGATE" as const, tab: page.id };
    },
    { ...deps.tab, ...(tab ? { tab } : {}), wide: false },
  );
}

/**
 * `sheet` 단계. 남긴 탭이 주문서면 그 탭을, 아니면 그 탭이 연 주문서 탭 하나를 읽는다. 주문서가 없으면 `NOT_SHEET` 이고 비서가 길 찾기를 잇는다.
 * 읽은 상품 번호, 옵션 글, 수량이 승인과 다르면 `SHEET_MISMATCH` 다. 읽지 못한 칸은 `checked` 의 거짓이다.
 * 최종 금액을 읽지 못하면 결과를 모르는 것(`UNKNOWN`)이다. 탭은 닫지 않는다. 비서나 사람이 그 탭을 이어서 쓴다.
 */
export async function sheetSplit(
  env: Env,
  input: FillInput,
  tab: string,
  deps: FillDeps,
  trace: FillTrace,
) {
  const stepMs = deps.stepMs ?? DEFAULT_STEP_MS;
  const waitMs = deps.waitMs ?? DEFAULT_WAIT_MS;
  const deadline = Date.now() + (deps.tab?.timeoutMs ?? SHEET_TIMEOUT_MS);
  const remaining = () => {
    const left = deadline - Date.now();
    if (left <= 0) throw new ToolError("NAVER_SHOPPING_UNAVAILABLE");
    return left;
  };
  trace.enter("tab");
  const cdpUrl = browserUrl(env);
  const tabs = await listTabs(cdpUrl, remaining());
  const own = tabs.find((each) => each.id === tab);
  if (!own) throw new ToolError("NAVER_SHOPPING_TAB_GONE");
  // 이 구매의 탭이 주문서이거나, 그 탭이 연 새 탭 하나가 주문서일 때만 읽는다. 앞선 구매에서 남은 주문서 탭을 이 승인의 결과로 읽지 않는다.
  const opened = tabs.filter(
    (each) =>
      each.id !== tab && each.openerId === tab && isOrderSheet(each.url),
  );
  const target = isOrderSheet(own.url)
    ? own
    : opened.length === 1
      ? opened[0]!
      : null;
  if (!target) {
    trace.end("done", undefined, "not_sheet");
    return { status: "NOT_SHEET" as const, tab };
  }
  trace.enter("sheet");
  const page = await attachPage(cdpUrl, target, remaining);
  try {
    const finalAmount = await readSheet(page, stepMs, waitMs);
    if (finalAmount === null) {
      trace.end("unknown", undefined, "amount_unread");
      return { status: "UNKNOWN" as const, tab: target.id };
    }
    const rows = await page.evaluate(ORDER_SHEET_ITEMS).catch(() => null);
    const checked = compare(rows, input);
    if (checked === "mismatch") {
      trace.end("done", undefined, "sheet_mismatch");
      return { status: "SHEET_MISMATCH" as const, tab: target.id };
    }
    trace.end("done");
    return {
      status: "ORDER_SHEET_READY" as const,
      finalAmountKrw: finalAmount,
      tab: target.id,
      checked,
    };
  } finally {
    page.close();
  }
}

/** 승인한 상품 주소의 상품 번호. 스토어 주소는 `/products/<번호>` 로 끝난다(`urls.ts` 의 `store` 갈래). */
function productId(url: string) {
  return /\/products\/([0-9]{1,20})/.exec(new URL(url).pathname)?.[1] ?? null;
}

/**
 * 주문 상품 줄을 승인과 맞춰 본다. 줄이 둘 이상이면 한 상품 주문이 아니라 다르다. 읽은 칸이 다르면 `mismatch`, 같거나 읽지 못했으면
 * 칸마다 확인했는지다. 옵션 글은 승인한 옵션 값 글을 모두 낱말 경계로 품어야 같다(`hasOption`). 승인한 옵션이 없으면 맞춰 볼 것이 없어 확인한 것으로 본다.
 */
export function compare(
  rows: unknown,
  input: FillInput,
): SheetChecked | "mismatch" {
  const unread = {
    product: false,
    options: input.optionLabels.length === 0,
    quantity: false,
  };
  if (!Array.isArray(rows) || rows.length === 0) return unread;
  if (rows.length > 1) return "mismatch";
  const row = (rows[0] ?? {}) as {
    product?: unknown;
    options?: unknown;
    quantity?: unknown;
  };
  const product = typeof row.product === "string" ? row.product : null;
  const options =
    typeof row.options === "string" && row.options ? row.options : null;
  const quantity = Number.isSafeInteger(row.quantity)
    ? (row.quantity as number)
    : null;
  if (product !== null && product !== productId(input.url)) return "mismatch";
  if (quantity !== null && quantity !== input.quantity) return "mismatch";
  if (
    options !== null &&
    !input.optionLabels.every((label) => hasOption(options, label))
  )
    return "mismatch";
  return {
    product: product !== null,
    options: input.optionLabels.length === 0 || options !== null,
    quantity: quantity !== null,
  };
}

/** 낱말을 나누는 글자. 주문서 옵션 글의 「색상: 검정 / 사이즈: L」 같은 구분이다. */
const OPTION_EDGE = /[\s/,:|·()]/;

/**
 * 주문서 옵션 글에 승인한 옵션 값이 낱말 경계로 들어 있는가. 「L」 을 승인했으면 「XL」 은 맞지 않는다.
 * 경계는 글의 처음과 끝, 빈칸과 구분 글자다.
 */
export function hasOption(text: string, label: string) {
  for (
    let at = text.indexOf(label);
    at >= 0;
    at = text.indexOf(label, at + 1)
  ) {
    const before = at === 0 ? "" : text[at - 1]!;
    const after = text[at + label.length] ?? "";
    if (
      (!before || OPTION_EDGE.test(before)) &&
      (!after || OPTION_EDGE.test(after))
    )
      return true;
  }
  return false;
}
