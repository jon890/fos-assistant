/**
 * 주문서 준비와 채우기를 위한 가짜 브라우저와 가짜 claim 창구. 실제 네이버 화면이 아니다.
 *
 * 탭마다 화면 상태(상품, 상품 구매 층, 주문서)를 두고, 상수 식과 함수 선언을 받으면 그 상태를 바꾼다.
 * 받은 HTTP 경로, CDP 명령, claim 을 한 줄로 이은 기록(`log`)에 남겨 테스트가 차례와 화면별 식을 본다.
 */
import { createHash, randomUUID } from "node:crypto";
import {
  BUY_NOW_ENABLED,
  CHOOSE_LAYER_RADIO,
  CHOOSE_OPTION,
  EXPRESSIONS,
  FILL_FUNCTIONS,
  GLOBAL_OBJECT,
  BUY_BOX_DRAWN,
  BUY_VISIBLE,
  LAYER_OPEN,
  LAYER_OPTION_FORM,
  LAYER_SHAPE,
  LIST_SHAPE,
  OPEN_LAYER_OPTION,
  OPEN_OPTION_LISTS,
  ORDER_SHEET_AMOUNT,
  ORDER_SHEET_ITEMS,
  PAGE_PROBE,
  PRESS_BUY,
  PRESS_BUY_NOW,
  PRODUCT_LAYOUT,
  PRODUCT_SCREEN_OPTIONS,
  PRODUCT_STATE,
  READY_STATE,
  SET_QUANTITY,
} from "../src/expressions.ts";
import { VIEWPORT_WIDTH } from "../src/tab.ts";

export const PRODUCT_URL = "https://smartstore.naver.com/shop/products/123";
export const SHEET_URL =
  "https://orders.pay.naver.com/ordersheet/seller/00000000-0000-4000-8000-000000000000";

export type Screen = "blank" | "product" | "layer" | "sheet" | "login";

export type ShopConfig = {
  /**
   * 화면 폭에 따라 상품 화면의 모양이 바뀐다(2026-12-01 실측의 꼴). 화면 크기를 걸지 않은 탭은 780px 이다.
   * 1280px 보다 좁으면 좁은 모양이다. 화면 드롭다운이 없고, 「구매하기」 글이 두 번 읽히고 열 드롭다운도 없다.
   */
  responsive?: boolean;
  /** 상품 화면이 따로 부르는 상품 요청의 응답 본문. 없으면 그 요청이 오지 않는다. */
  productApi?: unknown;
  /** 상품 화면이 따로 부르는 혜택 요청의 응답 본문. 없으면 그 요청이 오지 않는다. */
  benefitsApi?: unknown;
  /** 다른 상품 번호의 상품 요청 응답도 온다(같은 화면의 추천 상품). 그 본문이다. */
  otherProductApi?: unknown;
  /** 상품 화면의 상품 칸(`simpleProductForDetailPage`). */
  product?: unknown;
  /** 상품 화면에 그려진 옵션 드롭다운(`PRODUCT_SCREEN_OPTIONS` 의 답). 없으면 그려진 드롭다운이 없다. */
  screenOptions?: { required: unknown; supplements: unknown };
  /** 화면 드롭다운을 이만큼 평가한 뒤에 그린다. 그 전에는 드롭다운이 하나도 없다. 없으면 처음부터 보인다. */
  screenOptionsAfter?: number;
  /** 옵션 드롭다운 열기가 단추를 찾지 못한다. */
  noOptionButton?: boolean;
  /** 이 식을 받으면 답하지 않고 탭 연결을 닫는다(중계가 연결을 끊은 경우). */
  closeOn?: string;
  /** 옵션 드롭다운을 연 뒤의 상품 칸. 없으면 그대로다. */
  productAfterOpen?: unknown;
  /** 상품 주소로 이동했을 때의 화면. 기본은 상품이다. */
  landing?: "product" | "login";
  /** 「구매하기」 뒤. 기본은 층이다. */
  buy?: "layer" | "sheet-same" | "sheet-new" | "nothing";
  /** 층의 옵션 드롭다운을 열려고 하면 새 탭에 주문서가 열린다(층을 잘못 알아본 경우). */
  sheetOnLayerOption?: boolean;
  /** 상품 화면에 「구매하기」 단추가 없다. */
  noBuyButton?: boolean;
  /** 「구매하기」 단추를 이만큼 평가한 뒤에 그린다(`Infinity` 면 끝내 그리지 않는다). 없으면 처음부터 보인다. */
  buyButtonAfter?: number;
  /** 「구매하기」 단추는 보이는데 누르면 눌리지 않는다(claim 뒤 사라진 경우). */
  pressBuyFails?: boolean;
  /** 누르기 전부터 상품 화면에 「바로구매」 단추가 보인다. */
  buyNowOnProduct?: boolean;
  /** 주문서 금액 식에 CDP 오류로 답한다. */
  amountError?: boolean;
  /** 「바로구매」 뒤. 기본은 같은 탭이 주문서로 넘어간다. */
  buyNow?: "same" | "new" | "nothing";
  /** 층 안의 옵션 드롭다운 수와 고를 수 있는 값. */
  layerOptions?: number;
  layerValues?: string[];
  /** 층의 드롭다운을 이만큼 연 뒤에야 값 목록이 펼쳐진다. 그 전의 값 고르기는 `closed` 다. 없으면 처음 열 때 펼쳐진다. */
  layerOpensAfter?: number;
  /** 층 안의 옵션 묶음(radio 칩)마다 칩의 값. 있으면 묶음을 모두 고르기 전까지 「바로구매」 가 막혀 있다. */
  layerRadios?: string[][];
  /** 칩을 눌러도 골라지지 않는다. */
  radioStaysUnchecked?: boolean;
  /** 「바로구매」 가 끝내 막혀 있다. */
  buyNowDisabled?: boolean;
  /** 층 안의 수량 칸이 있는가. 기본은 있다. */
  quantityInput?: boolean;
  /** 주문서의 주문 상품 줄(`ORDER_SHEET_ITEMS` 의 답). 없으면 읽지 못한 빈 목록이다. */
  sheetItems?: unknown;
  /** 주문서의 두 금액. */
  amounts?: { total: number | null; summary: number | null };
  /** claim 응답 상태. 기본 200. */
  claimStatus?: number;
  /** 새 탭 열기(`/json/new`)에 이 상태로 답한다. 없으면 정상이다. */
  newTabStatus?: number;
  /** 탭 목록(`/json/list`)에 이 상태로 답한다. 없으면 정상이다. */
  listStatus?: number;
  /** 네이버 로그인 쿠키가 있는가. 기본은 있다. 테스트가 실행 사이에 바꿀 수 있다(사람이 로그인했다). */
  loggedIn?: boolean;
};

export type LogLine =
  | { kind: "http"; line: string }
  | {
      kind: "cdp";
      tab: string;
      screen: Screen;
      method: string;
      source?: string;
      args?: unknown[];
    }
  | { kind: "claim"; body: any };

type Tab = {
  id: string;
  screen: Screen;
  href: string;
  quantity: number;
  /** 화면 폭. 화면 크기를 건 탭만 바뀐다. */
  width?: number;
  height?: number;
  /** 응답 받기를 켰는가. */
  network?: boolean;
  /** 이 탭을 연 탭의 id. */
  opener?: string;
};

/** 화면 크기를 걸지 않은 새 탭의 크기(2026-12-01 실측의 폭). */
const DEFAULT_WIDTH = 780;
const DEFAULT_HEIGHT = 900;
/** 넓은 모양이 되는 폭. 실측은 1024px 좁음, 1280px 넓음이다. */
const WIDE_FROM = 1280;

const TOKEN = "gateway-token-0123456789";
/** 브라우저 수준 연결의 표시. 탭 id 와 겹치지 않는다. */
const BROWSER = "__browser";

export function startFakeShop(config: ShopConfig = {}) {
  const log: LogLine[] = [];
  const tabs = new Map<string, Tab>();
  let next = 1;
  let optionsOpened = false;
  let buyChecks = 0;
  let screenChecks = 0;
  /** 받은 응답의 본문(요청 id 별). */
  const bodies = new Map<string, string>();
  /** 묶음마다 고른 칩의 값. */
  const checked: (string | undefined)[] = [];
  /** 실제로 누른 칩의 묶음 차례. */
  const radioPresses: number[] = [];
  let layerOpens = 0;
  const listExpanded = () => layerOpens >= (config.layerOpensAfter ?? 1);
  const buyNowBlocked = () =>
    config.buyNowDisabled === true ||
    (config.layerRadios ?? []).some((_, index) => checked[index] === undefined);
  const userTab: Tab = {
    id: "USER0",
    screen: "blank",
    href: "https://www.naver.com/",
    quantity: 1,
  };
  tabs.set(userTab.id, userTab);
  const newTab = (screen: Screen, href: string) => {
    const tab: Tab = { id: `TAB${next++}`, screen, href, quantity: 1 };
    tabs.set(tab.id, tab);
    return tab;
  };

  const server = Bun.serve<{ tab: string }>({
    port: 0,
    async fetch(request, srv) {
      const url = new URL(request.url);
      if (url.pathname === "/internal/connector-executions/claim") {
        const body = (await request.json()) as any;
        log.push({ kind: "claim", body });
        const status = config.claimStatus ?? 200;
        if (status !== 200) return new Response("{}", { status });
        const payload = JSON.parse(
          Buffer.from(body.ticket.split(".")[0], "base64url").toString(),
        );
        return Response.json({
          v: 1,
          allowed: true,
          ticketId: payload.ticketId,
          expiresAt: payload.expiresAt,
        });
      }
      const rest = url.pathname.replace(`/${TOKEN}`, "");
      log.push({
        kind: "http",
        line: `${request.method} ${rest}${url.search}`,
      });
      const ws = (id: string) =>
        `ws://${url.host}/${TOKEN}/devtools/page/${id}`;
      if (rest === "/json/version")
        return Response.json({
          webSocketDebuggerUrl: `ws://${url.host}/${TOKEN}/devtools/browser/b`,
        });
      if (rest.startsWith("/devtools/browser/"))
        return srv.upgrade(request, { data: { tab: BROWSER } })
          ? undefined
          : new Response("", { status: 400 });
      if (rest.startsWith("/devtools/page/")) {
        const id = rest.slice("/devtools/page/".length);
        return srv.upgrade(request, { data: { tab: id } })
          ? undefined
          : new Response("", { status: 400 });
      }
      if (rest === "/json/new" && config.newTabStatus !== undefined)
        return new Response("", { status: config.newTabStatus });
      if (rest === "/json/list" && config.listStatus !== undefined)
        return new Response("", { status: config.listStatus });
      if (rest === "/json/new") {
        const tab = newTab("blank", "about:blank");
        return Response.json({ id: tab.id, webSocketDebuggerUrl: ws(tab.id) });
      }
      if (rest === "/json/list")
        return Response.json(
          [...tabs.values()].map((tab) => ({
            id: tab.id,
            type: "page",
            url: tab.href,
            webSocketDebuggerUrl: ws(tab.id),
            ...(tab.opener ? { openerId: tab.opener } : {}),
          })),
        );
      if (rest.startsWith("/json/close/")) {
        tabs.delete(rest.slice("/json/close/".length));
        return new Response("Target is closing");
      }
      return new Response("", { status: 404 });
    },
    websocket: {
      message(socket, raw): void {
        const message = JSON.parse(String(raw));
        if (socket.data.tab === BROWSER) {
          // 브라우저 수준 연결은 로그인 쿠키 읽기만 받는다. 쿠키 값은 싣지 않는다.
          const cookies =
            config.loggedIn === false
              ? []
              : [
                  { name: "NID_AUT", domain: ".naver.com" },
                  { name: "NID_SES", domain: ".naver.com" },
                ];
          socket.send(
            JSON.stringify({
              id: message.id,
              result:
                message.method === "Storage.getCookies" ? { cookies } : {},
            }),
          );
          return;
        }
        const tab = tabs.get(socket.data.tab);
        const reply = (result: unknown): void => {
          socket.send(JSON.stringify({ id: message.id, result }));
        };
        const fail = (): void => {
          socket.send(
            JSON.stringify({ id: message.id, error: { message: "x" } }),
          );
        };
        if (!tab) return fail();
        const params = message.params ?? {};
        if (
          config.closeOn !== undefined &&
          params.expression === config.closeOn
        ) {
          socket.close(1011, "transport_error");
          return;
        }
        const source =
          message.method === "Runtime.evaluate"
            ? params.expression
            : message.method === "Runtime.callFunctionOn"
              ? params.functionDeclaration
              : undefined;
        log.push({
          kind: "cdp",
          tab: tab.id,
          screen: tab.screen,
          method: message.method,
          ...(source !== undefined ? { source } : {}),
          ...(message.method === "Runtime.callFunctionOn"
            ? { args: params.arguments.map((a: { value: unknown }) => a.value) }
            : {}),
        });
        if (message.method === "Page.navigate") {
          if (
            config.landing === "login" ||
            String(params.url).startsWith("https://nid.naver.com/")
          ) {
            tab.screen = "login";
            tab.href = "https://nid.naver.com/nidlogin.login";
          } else {
            tab.screen = "product";
            tab.href = params.url;
          }
          reply({ frameId: "f" });
          if (tab.screen === "product" && tab.network) {
            const page = new URL(tab.href);
            const no = /\/products\/([0-9]+)/.exec(page.pathname)?.[1] ?? "0";
            const base = `https://${page.hostname}/i/v2/channels/CHANNEL`;
            const responses: [string, unknown][] = [];
            if (config.otherProductApi !== undefined)
              responses.push([
                `${base}/products/9${no}?withWindow=false`,
                config.otherProductApi,
              ]);
            if (config.productApi !== undefined)
              responses.push([
                `${base}/products/${no}?withWindow=false`,
                config.productApi,
              ]);
            if (config.benefitsApi !== undefined)
              responses.push([
                `${base}/product-benefits/${no}`,
                config.benefitsApi,
              ]);
            for (const [index, [url, body]] of responses.entries()) {
              const requestId = `REQ${index}`;
              bodies.set(requestId, JSON.stringify(body));
              socket.send(
                JSON.stringify({
                  method: "Network.responseReceived",
                  params: {
                    requestId,
                    type: "XHR",
                    response: { url, status: 200 },
                  },
                }),
              );
              socket.send(
                JSON.stringify({
                  method: "Network.loadingFinished",
                  params: { requestId },
                }),
              );
            }
          }
          return;
        }
        if (message.method === "Runtime.callFunctionOn") {
          if (!FILL_FUNCTIONS.has(source)) return fail();
          const [value, label, press] = params.arguments.map(
            (a: { value: unknown }) => a.value,
          );
          const inLayer = tab.screen === "layer";
          let out: unknown = false;
          if (source === CHOOSE_LAYER_RADIO) {
            const group = inLayer
              ? config.layerRadios?.[value as number]
              : undefined;
            const hits = (group ?? []).filter((chip) => chip === label).length;
            if (hits === 0) out = "missing";
            else if (hits > 1) out = "ambiguous";
            else if (checked[value as number] === label) out = "checked";
            else if (press !== true) out = "unchecked";
            else {
              radioPresses.push(value as number);
              if (!config.radioStaysUnchecked)
                checked[value as number] = label as string;
              out = "pressed";
            }
          } else if (source === OPEN_LAYER_OPTION) {
            if (config.sheetOnLayerOption) newTab("sheet", SHEET_URL);
            out = inLayer && (value as number) < (config.layerOptions ?? 0);
            if (out === true) layerOpens += 1;
          } else if (source === CHOOSE_OPTION)
            out =
              inLayer && !listExpanded()
                ? "closed"
                : inLayer &&
                    (config.layerValues ?? []).includes(value as string)
                  ? "ok"
                  : "missing";
          else if (source === SET_QUANTITY) {
            if (!inLayer || config.quantityInput === false) out = null;
            else {
              tab.quantity = value as number;
              out = tab.quantity;
            }
          }
          return reply({ result: { value: out } });
        }
        if (message.method === "Emulation.setDeviceMetricsOverride") {
          tab.width = params.width;
          tab.height = params.height;
          return reply({});
        }
        if (message.method === "Network.enable") {
          tab.network = true;
          return reply({});
        }
        if (message.method === "Network.getResponseBody") {
          const body = bodies.get(params.requestId);
          return body === undefined
            ? fail()
            : reply({ body, base64Encoded: false });
        }
        if (message.method !== "Runtime.evaluate") return reply({});
        const narrow =
          config.responsive === true &&
          (tab.width ?? DEFAULT_WIDTH) < WIDE_FROM;
        if (source === GLOBAL_OBJECT)
          return reply({ result: { type: "object", objectId: "global-1" } });
        if (source !== VIEWPORT_WIDTH && !EXPRESSIONS.has(source))
          return fail();
        const value = (v: unknown): void => reply({ result: { value: v } });
        if (source === READY_STATE) return value("complete");
        if (source === PAGE_PROBE)
          return value({ href: tab.href, captcha: false });
        if (source === VIEWPORT_WIDTH) return value(tab.width ?? DEFAULT_WIDTH);
        if (source === PRODUCT_STATE) {
          if (tab.screen !== "product" && tab.screen !== "layer")
            return value(null);
          const product =
            optionsOpened && config.productAfterOpen !== undefined
              ? config.productAfterOpen
              : config.product;
          return value(JSON.stringify({ present: true, value: product }));
        }
        if (source === PRODUCT_LAYOUT)
          return value(
            config.responsive === true && tab.screen === "product"
              ? {
                  width: tab.width ?? DEFAULT_WIDTH,
                  height: tab.height ?? DEFAULT_HEIGHT,
                  layout: config.noBuyButton
                    ? null
                    : narrow
                      ? "narrow"
                      : "wide",
                }
              : null,
          );
        if (source === PRODUCT_SCREEN_OPTIONS) {
          screenChecks++;
          if (tab.screen !== "product") return value(null);
          if (narrow)
            return value(JSON.stringify({ required: [], supplements: [] }));
          if (screenChecks <= (config.screenOptionsAfter ?? 0))
            return value(JSON.stringify({ required: [], supplements: [] }));
          return value(
            config.screenOptions !== undefined
              ? JSON.stringify(config.screenOptions)
              : null,
          );
        }
        if (source === OPEN_OPTION_LISTS) {
          if (config.noOptionButton || narrow) return value(false);
          optionsOpened = true;
          return value(tab.screen === "product");
        }
        const buyDrawn = () =>
          !config.noBuyButton && buyChecks > (config.buyButtonAfter ?? -1);
        if (source === BUY_VISIBLE) {
          buyChecks++;
          return value(tab.screen === "product" && buyDrawn());
        }
        if (source === BUY_BOX_DRAWN) {
          buyChecks++;
          return value(tab.screen === "product" && buyDrawn());
        }
        if (source === PRESS_BUY) {
          if (tab.screen !== "product" || !buyDrawn() || config.pressBuyFails)
            return value(false);
          const buy = config.buy ?? "layer";
          if (buy === "layer") tab.screen = "layer";
          else if (buy === "sheet-same") {
            tab.screen = "sheet";
            tab.href = SHEET_URL;
          } else if (buy === "sheet-new") newTab("sheet", SHEET_URL);
          return value(true);
        }
        if (source === LAYER_OPEN)
          return value(
            tab.screen === "layer" ||
              (tab.screen === "product" && config.buyNowOnProduct === true),
          );
        if (source === LAYER_OPTION_FORM)
          return value(
            tab.screen === "layer"
              ? {
                  radios: config.layerRadios?.length ?? 0,
                  lists: config.layerOptions ?? 0,
                }
              : null,
          );
        if (source === LAYER_SHAPE)
          return value(
            tab.screen === "layer"
              ? {
                  scoped: true,
                  radios: config.layerRadios?.length ?? 0,
                  lists: config.layerOptions ?? 0,
                  roleLists: 0,
                  quantities: config.quantityInput === false ? 0 : 1,
                  buyNow: !buyNowBlocked(),
                  width: tab.width ?? DEFAULT_WIDTH,
                  height: tab.height ?? DEFAULT_HEIGHT,
                }
              : null,
          );
        if (source === LIST_SHAPE)
          return value(
            tab.screen === "layer"
              ? {
                  expanded: listExpanded(),
                  values: listExpanded()
                    ? (config.layerValues ?? []).length
                    : 0,
                }
              : null,
          );
        if (source === BUY_NOW_ENABLED)
          return value(tab.screen === "layer" && !buyNowBlocked());
        if (source === PRESS_BUY_NOW) {
          if (tab.screen !== "layer" || buyNowBlocked()) return value(false);
          const buyNow = config.buyNow ?? "same";
          if (buyNow === "same") {
            tab.screen = "sheet";
            tab.href = SHEET_URL;
          } else if (buyNow === "new") newTab("sheet", SHEET_URL);
          return value(true);
        }
        if (source === ORDER_SHEET_ITEMS)
          return value(
            tab.screen === "sheet" ? (config.sheetItems ?? []) : null,
          );
        if (source === ORDER_SHEET_AMOUNT && config.amountError) return fail();
        if (source === ORDER_SHEET_AMOUNT)
          return value(
            tab.screen === "sheet"
              ? (config.amounts ?? { total: 3300, summary: 3300 })
              : null,
          );
        return value(null);
      },
    },
  });
  const cdpLines = () =>
    log.filter(
      (line): line is Extract<LogLine, { kind: "cdp" }> => line.kind === "cdp",
    );
  return {
    url: `http://127.0.0.1:${server.port}/${TOKEN}`,
    claimUrl: `http://127.0.0.1:${server.port}/internal/connector-executions/claim`,
    log,
    tabs,
    cdpLines,
    /** 실제로 누른 칩의 묶음 차례. */
    radioPresses,
    /** 그 식이나 함수 선언을 부른 횟수. */
    count: (source: string) =>
      cdpLines().filter((line) => line.source === source).length,
    stop: () => server.stop(true),
  };
}

export type FakeShop = ReturnType<typeof startFakeShop>;

const sha256 = (raw: string) =>
  createHash("sha256").update(raw, "utf8").digest("hex");

/** 승인한 실행이 받는 env 셋. ticket 의 서명은 플러그인이 보지 않으므로 아무 32바이트다. */
export function approvalEnv(
  args: unknown,
  claimUrl: string,
  { tool = "fill_checkout", raw = JSON.stringify(args), ttlMs = 30_000 } = {},
) {
  const issued = Date.now() - 1_000;
  const payload = {
    v: 1,
    ticketId: randomUUID(),
    tool,
    argsSha256: sha256(raw),
    scopeSha256: sha256("{}"),
    issuedAt: new Date(issued).toISOString(),
    expiresAt: new Date(issued + ttlMs).toISOString(),
  };
  const ticket = `${Buffer.from(JSON.stringify(payload)).toString("base64url")}.${Buffer.alloc(32, 7).toString("base64url")}`;
  return {
    FOS_APPROVAL_ARGS_JSON: raw,
    FOS_APPROVAL_TICKET: ticket,
    FOS_APPROVAL_CLAIM_URL: claimUrl,
  };
}

/** 옵션 없는 500원 상품(배송비 2,900원). 2026-11-13 주문서 실측의 상품과 같은 금액이다. */
export const PLAIN_PRODUCT = {
  name: "합성 상품",
  channel: { channelName: "합성몰" },
  salePrice: 500,
  productStatusType: "SALE",
  optionUsable: false,
  productDeliveryInfo: { deliveryFeeType: "PAID", baseFee: 2900 },
};
