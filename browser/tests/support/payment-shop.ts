// 실제 Chromium 과 서비스에서 https 결제 화면을 흉내 내는 합성 판매처다. 테스트의 다른 연결이 응답을 만든다.
// 거기 닿은 요청이 서비스가 보낸 요청이고, 서비스가 끊은 요청은 오지 않는다.

import assert from "node:assert/strict";
import type { TestContext } from "node:test";
import { chromium, type Page } from "playwright-core";
import { RULES } from "../act/dialog-desk.ts";
import { type Answer, LiveBrowser, until } from "./live-browser.ts";

const SITE = "https://pay.example.org/";
export const SHEET = SITE + "sheet";
const PANE = SITE + "pane";
export const SUBMIT = SITE + "submit";
export const OTHER = SITE + "other";
export const RESULT = SITE + "result";
/** 등록 도메인이 달라 끼우면 다른 렌더러에서 열리는 화면이다. */
export const CARD = "https://card.example.net/result";

interface Row {
  ref: string;
  kind: string;
  label: string;
  human_only?: boolean;
  submits?: { url: string; method: string; target: string };
}

export async function paymentShop(t: TestContext) {
  const browser = await LiveBrowser.start([], ["--no-proxy-server"]);
  t.after(() => browser.stop());
  const watching = await chromium.connectOverCDP(
    `http://127.0.0.1:${browser.cdpPort}`,
  );
  t.after(() => watching.close());
  const [context] = watching.contexts();
  const pages = new Map<string, string>();
  const sent: string[] = [];
  /** 결제를 받은 판매처가 넘기는 주소다. */
  const moves = { to: RESULT };
  /** 그 탭의 https 요청에 답한다. 서비스가 끊은 요청은 여기까지 오지 않는다. */
  const serve = async (page: Page) => {
    const session = await context.newCDPSession(page);
    session.on("Fetch.requestPaused", ({ requestId, request, ...event }) => {
      if (event.resourceType === "Document")
        sent.push(`${request.method} ${request.url}`);
      const moved = request.url === SUBMIT;
      void session
        .send("Fetch.fulfillRequest", {
          requestId,
          responseCode: moved ? 303 : 200,
          responseHeaders: moved
            ? [{ name: "Location", value: moves.to }]
            : [{ name: "Content-Type", value: "text/html; charset=utf-8" }],
          body: Buffer.from(
            pages.get(request.url) ?? "<p>열린 화면</p>",
          ).toString("base64"),
        })
        .catch(() => {});
    });
    await session.send("Fetch.enable", {
      patterns: [{ urlPattern: "https://*" }],
    });
  };
  await serve(context.pages()[0]);
  /** 결제 확정 단추를 누르면 script 를 돌리는 결제 화면이다. */
  const pane = (script: string, action = SUBMIT) =>
    `<h2>결제 수단</h2><label><input type="radio" checked>카드</label>
     <form method="post" action="${action}" onsubmit="${script}"><button>결제 확정</button></form>
     <button onclick="this.textContent='닫음'">다음에</button>`;
  const read = async (framed: boolean) => {
    const seen = await browser.call("screen.read", {
      ...RULES,
      closeAlerts: false,
      ...(framed ? { frames: true } : {}),
    });
    assert.equal(seen.ok, true, JSON.stringify(seen));
    return seen;
  };
  const open = async (framed: boolean, html: string, outer = "") => {
    pages.set(PANE, html);
    pages.set(
      SHEET,
      framed
        ? `<h1>주문서</h1><iframe src="${PANE}" width="600" height="300"></iframe>${outer}`
        : html,
    );
    const { ok, code } = await browser.call(
      "screen.navigate",
      { url: SHEET, ownedSites: [], excludedTabIds: [] },
      { deadline: 8000 },
    );
    assert.equal(ok, true, code);
  };
  const rows = (seen: Answer, framed: boolean): Row[] => {
    const page = seen.result!.page as unknown as {
      elements: Row[];
      frames?: { page?: { elements: Row[] } }[];
    };
    return (framed ? page.frames?.[0]?.page?.elements : page.elements) ?? [];
  };
  const press = async (
    framed: boolean,
    label = "결제 확정",
    effect = "payment-confirm",
    done = 1,
  ) => {
    const { seen, row } = await until(async () => {
      const seen = await read(framed);
      const row = rows(seen, framed).find((each) => each.label === label);
      return row && { seen, row };
    });
    const actId = crypto.randomUUID();
    const started = performance.now();
    const answer = await browser.call(
      "screen.act",
      {
        ...RULES,
        closeAlerts: false,
        ...(framed ? { frames: true } : {}),
        actId,
        tabId: seen.result!.tabId,
        documentUrl: seen.result!.page.url,
        document: seen.result!.page.document,
        steps: [
          {
            action: "click",
            effect,
            target: {
              ref: row.ref,
              kind: row.kind,
              label: row.label,
              human: row.human_only === true,
              state: "",
            },
            ...(effect === "payment-confirm"
              ? { submit: row.submits?.url }
              : {}),
          },
        ],
      },
      { deadline: 15_000 },
    );
    assert.equal(answer.result?.done, done, JSON.stringify(answer));
    return { actId, ms: performance.now() - started, tab: seen.result!.tabId };
  };
  /** 서버가 그 결제를 끝낸다. 보내지 않은 결제 요청의 수를 준다. */
  const finish = async (actId: string) =>
    (
      (await browser.call("screen.stop", { actId })).result as unknown as {
        refused?: number;
      }
    ).refused;
  /** 새 탭을 앞에 연다. */
  const tab = async () => {
    const opened = context.waitForEvent("page");
    await browser.create("about:blank");
    const page = await opened;
    await serve(page);
    return page;
  };
  const posts = () => sent.filter((each) => each.startsWith("POST "));
  return {
    browser,
    pages,
    sent,
    moves,
    posts,
    pane,
    open,
    press,
    finish,
    tab,
  };
}
