// 결제에 딸린 현재 창은 남기고, 제출 당시의 주문서에서만 내역을 읽는다.
import type { CDPSession } from "playwright-core";
import { sha256Hex } from "./protocol.ts";
import { ScreenFailure } from "./sites.ts";
import type { BrowserWindows } from "./windows.ts";

export type OrderLookup = {
  sheet: string;
  popup: string;
  sheetUrl: string;
  document: string;
};

export function orderLookup(body: Record<string, unknown>): OrderLookup {
  const pair = body.orderLookup as OrderLookup;
  if (
    !pair ||
    ![
      pair.sheet,
      pair.popup,
      pair.sheetUrl,
      pair.document,
      body.ordersUrl,
    ].every((s) => typeof s === "string" && s.length > 0) ||
    pair.sheet === pair.popup ||
    body.url !== undefined ||
    !Array.isArray(body.excludedTabIds) ||
    body.excludedTabIds.includes(pair.sheet) ||
    body.excludedTabIds.includes(pair.popup)
  )
    throw new ScreenFailure("page_changed");
  const url = new URL(String(body.ordersUrl));
  if (
    url.origin !== new URL(pair.sheetUrl).origin ||
    url.username ||
    url.password ||
    url.href === pair.sheetUrl
  )
    throw new ScreenFailure("blocked_site");
  return pair;
}

export function orderSheet(
  windows: BrowserWindows,
  snapshot: Awaited<ReturnType<BrowserWindows["snapshot"]>>,
  pair: OrderLookup,
  expected: string,
) {
  const sheet = snapshot.tabs.find((tab) => tab.id === pair.sheet);
  if (
    !sheet ||
    sheet.url !== expected ||
    snapshot.currentTabId !== pair.popup ||
    !snapshot.tabs.some((tab) => tab.id === pair.popup) ||
    windows.order.parents.get(pair.popup) !== pair.sheet ||
    windows.isLogin(pair.sheet) ||
    windows.isLogin(pair.popup)
  )
    throw new ScreenFailure("page_changed");
  return sheet;
}

/** 같은 주소로 다시 연 주문서도 거절한다. 화면을 읽을 때와 같은 격리 환경에서 문서 번호를 본다. */
export async function checkSheet(
  session: CDPSession,
  pair: OrderLookup,
  destination: string,
) {
  const {
    frameTree: { frame },
  } = await session.send("Page.getFrameTree");
  const { executionContextId } = await session.send(
    "Page.createIsolatedWorld",
    { frameId: frame.id, worldName: "fos-read" },
  );
  // 주소는 코드에 섞지 않고 인자로 넘긴다. 원래 문서에 실제로 보이는 링크만 연다.
  const { result } = await session.send("Runtime.callFunctionOn", {
    executionContextId,
    functionDeclaration: `function (url, sheetUrl) {
      return location.href === sheetUrl &&
        Array.from(document.links).some(link => link.href === url &&
          !link.hasAttribute("download") && link.checkVisibility() && link.getClientRects().length > 0)
        ? String(performance.timeOrigin) : null;
    }`,
    arguments: [{ value: destination }, { value: pair.sheetUrl }],
    returnByValue: true,
    userGesture: false,
  });
  // PageReadScript.screen과 같은 주소와 문서 시작 시각으로 제출 당시 지문을 대조한다.
  if (
    frame.url !== pair.sheetUrl ||
    typeof result.value !== "string" ||
    sha256Hex(frame.url + "\n" + result.value) !== pair.document
  )
    throw new ScreenFailure("page_changed");
}
