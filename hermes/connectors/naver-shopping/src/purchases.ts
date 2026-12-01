import { logDiagnostic, ToolError } from "./errors.ts";
import { PURCHASE_HISTORY_STATE } from "./expressions.ts";
import { parsePurchases, PurchasesChanged } from "./parse-purchases.ts";
import { browserUrl, type Env } from "./session.ts";
import { checkQuery, type ToolDeps } from "./tools.ts";
import { readInTab } from "./tab.ts";
import { purchaseHistoryUrl } from "./urls.ts";
import { parseJson } from "./values.ts";

export const PURCHASES_TOOL = "find_shopping_purchases";

const DEFAULT_DEPS: ToolDeps = { read: readInTab };

/**
 * 네이버페이 결제 내역 한 페이지에서 지난 스토어 주문을 읽는다. 검색어가 있으면 결제 내역 화면의 검색 결과 첫 페이지,
 * 없으면 최근 결제 첫 페이지다. 다음 페이지는 읽지 않는다. 여는 주소는 `purchaseHistoryUrl` 이 만들고 모델이 정하지 못한다.
 * 사람이 없는 실행에서도 불린다(spec DECISION38). 사람 화면은 다른 읽기 도구와 같은 넘기기 결과다.
 */
export async function findPurchases(
  env: Env,
  query: string | undefined,
  deps: ToolDeps = DEFAULT_DEPS,
) {
  const cdpUrl = browserUrl(env);
  const checked = query === undefined ? null : checkQuery(query);
  const purchases = await deps.read(
    cdpUrl,
    purchaseHistoryUrl(checked),
    PURCHASE_HISTORY_STATE,
    (raw) => {
      try {
        return parsePurchases(parseJson(raw) ?? null);
      } catch (error) {
        if (!(error instanceof PurchasesChanged)) throw error;
        logDiagnostic(PURCHASES_TOOL, "parse", [error.field]);
        throw new ToolError("NAVER_SHOPPING_PAGE_CHANGED");
      }
    },
    deps.tab,
  );
  return {
    query: checked,
    first_page_only: true as const,
    count: purchases.length,
    purchases,
  };
}
