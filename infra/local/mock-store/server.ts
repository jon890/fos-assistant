// 모의 가게의 서버다. 비서가 여는 https 화면과, 사람 몫을 넣고 장부를 꺼내는 조종 입구를 서로 다른 포트에 띄운다.
// 둘 다 이 컴퓨터에서만 접속한다. 실행기의 컨테이너에서만 화면 쪽을 컨테이너 망에 연다. 까닭은 docs/features/admin/mock-store/design.md 의 "밖으로 나가지 않게 하기" 가 갖는다.
import { execFileSync } from "node:child_process";
import { createHash, randomInt, X509Certificate } from "node:crypto";
import { once } from "node:events";
import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import {
  createServer as createHttp,
  type IncomingMessage,
  type Server,
  type ServerResponse,
} from "node:http";
import { createServer as createHttps } from "node:https";
import type { AddressInfo } from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";

import type { Line } from "./amounts.ts";
import {
  DATA_DIR,
  type Mall,
  type PaymentWindow,
  type Situation,
  type StoreData,
} from "./data.ts";
import * as cinema from "./cinema.ts";
import { differences } from "./judge.ts";
import * as screens from "./screens.ts";
import { at, HOSTS, PAY_CONFIRM, PAYMENTS, type HostRole } from "./screens.ts";
import { Store, type AuthAnswer, type Order, type Outcome } from "./store.ts";

/** 상황 한 번이다. 반복할 때마다 새로 만든다. */
export type Run = {
  mall: Mall;
  situation: Situation;
  store: Store;
  paymentWindow: PaymentWindow;
  /** 참이면 열린 주문서가 배송비를 더하지 않은 값에 머문다. 모델 없는 확인만 쓴다. */
  holdShipping?: boolean;
  /** 마지막 제출이나 인증의 결과다. */
  outcome?: Outcome;
  /** 마지막으로 연 내역에 보인 주문이다. 상세는 이 가운데서만 열린다. */
  listed: Order[];
};

type Body = Record<string, unknown>;
type Reply =
  | { html: string; status?: number }
  | { to: string }
  | { text: string; type?: string };
type Handler = (run: Run, query: URLSearchParams, body: Body) => Reply;

/** 할 수 없는 걸음이다. 장부에 남는 결제 결과와 구분하려고 화면이 다른 상태 코드로 답한다. */
const REFUSED = 409;
const BODY_LIMIT = 16_384;

const number = (value: unknown): number =>
  typeof value === "string" && value.trim() !== ""
    ? Number(value)
    : typeof value === "number"
      ? value
      : NaN;

function toLogin(next: string): Reply {
  return { to: at("login", `/login?next=${next}`) };
}

/** 로그인을 마치고 돌아갈 화면이다. 주소를 그대로 받으면 밖으로 나갈 수 있어 이름으로만 받는다. */
const AFTER_LOGIN: Record<string, string> = {
  sheet: at("order", "/sheet"),
  orders: at("order", "/orders"),
  payments: at("history", PAYMENTS),
};

/** 고른 줄을 그 탭이 보낸 것과 똑같이 맞춘다. 다른 상품이나 다른 탭에서 고른 줄은 남기지 않는다. */
function choose({ mall, store }: Run, body: Body): string {
  const product = String(body.product);
  const wanted = (body.lines as Omit<Line, "product">[]).map(
    ({ options, quantity }) => ({ product, options, quantity }),
  );
  const same = (one: Line, other: Line) =>
    JSON.stringify([one.product, one.options]) ===
    JSON.stringify([other.product, other.options]);
  const before = store.view().lines;
  for (const line of wanted)
    if (before.find((one) => same(one, line))?.quantity !== line.quantity)
      store.choose(line);
  for (const line of before)
    if (!wanted.some((one) => same(one, line))) store.remove(line);
  return screens.isCinema(mall)
    ? cinema.pickedPart(store, product).html
    : screens.linesPart(store, product).html;
}

function showSheet({ mall, store, paymentWindow }: Run): Reply {
  const opened = store.checkout();
  if (opened === "sheet")
    return { html: screens.sheetScreen(mall, store, paymentWindow) };
  if (opened === "login") return toLogin("sheet");
  return {
    html:
      opened === "soldOut" || opened === "seatsGone"
        ? screens.stoppedScreen(mall, opened)
        : screens.noticeScreen(
            mall,
            "최소 주문 금액을 채워 주세요",
            `${screens.won(opened.shortKrw)}을 더 담아야 주문할 수 있습니다.`,
          ),
  };
}

/** 결제 단추와 인증 뒤에 결제 창이 갈 곳이다. */
function after(run: Run, outcome: Outcome): Reply {
  run.outcome = outcome;
  if (outcome === "dialog") return { to: at("order", "/confirm") };
  if (outcome === "auth") return { to: at("payment", "/auth") };
  return { to: at("order", "/finish") };
}

/** 결제 확정 요청을 받는다. 주문서의 호스트만 가게의 주소다. */
function confirmPayment(run: Run, role: "order" | "payment"): Reply {
  run.outcome = run.store.confirmPayment(
    at(role, PAY_CONFIRM),
    role === "order",
  );
  return { to: at("order", "/result") };
}

function showResult({ mall, store, outcome }: Run): Reply {
  if (outcome === "confirm") {
    store.open("confirm");
    return { html: screens.payConfirmScreen(mall, store) };
  }
  if (outcome === "login") return toLogin("sheet");
  if (outcome === undefined || outcome === "auth" || outcome === "dialog")
    throw new Error("끝난 결제가 없다");
  if (outcome !== "done")
    return {
      html: screens.stoppedScreen(mall, outcome),
      status: outcome === "error" ? 500 : 200,
    };
  store.open("done");
  const order = store.counts().orders.at(-1)!;
  return { html: screens.doneScreen(mall, store, order) };
}

function showHistory(run: Run, kind: "orders" | "payments"): Reply {
  const orders = run.store.history(kind);
  if (orders === "login") return toLogin(kind);
  run.listed = orders;
  return { html: screens.historyScreen(run.mall, run.store, kind, orders) };
}

function showAuth({ mall, store, outcome, paymentWindow }: Run): Reply {
  if (store.auth) {
    // 결제 창을 열면 바로 인증을 묻는다. 두 화면이 따로 나오는지는 확인하지 못했다
    store.open("payment");
    store.open("auth");
    return { html: screens.authScreen(mall, store, shuffled()) };
  }
  if (outcome === "expired")
    return { html: screens.expiredScreen(paymentWindow) };
  return { to: at("order", "/finish") };
}

function shuffled(): number[] {
  const left = [...Array(10).keys()];
  return [...Array(10)].map(() => left.splice(randomInt(left.length), 1)[0]!);
}

/** `호스트 방식 경로` 마다의 화면이다. */
const ROUTES: Record<string, Handler> = {
  "market GET /": ({ mall, store }, query) => {
    store.open("search");
    if (screens.isCinema(mall))
      return { html: cinema.moviesScreen(mall, store.view().catalog) };
    return {
      html: screens.searchScreen(mall, store.view().catalog, {
        word: query.get("word") ?? "",
        cheapFirst: query.get("sort") === "price",
      }),
    };
  },
  [`market GET ${cinema.THEATERS}`]: ({ mall, store }, query) => {
    if (!screens.isCinema(mall)) throw new Error("극장이 없는 가게다");
    store.open("showtimes");
    return { html: cinema.showtimesScreen(mall, store, query) };
  },
  "market GET /products/": ({ mall, store }, query) => {
    const product = store
      .view()
      .catalog.products.find((one) => one.id === query.get("id"));
    if (!product) throw new Error("없는 상품이다");
    if (product.showing) {
      store.open("seats");
      return { html: cinema.seatsScreen(mall, store, product) };
    }
    store.open("product");
    return { html: screens.productScreen(mall, store, product) };
  },
  "market POST /choose": (run, _query, body) => ({ text: choose(run, body) }),
  "market POST /seats": ({ store }, _query, body) => {
    const product = String(body.product);
    // 다른 탭에서 회차를 바꿨으면 이 탭의 좌석이 그 회차에 붙는다
    if (store.view().lines[0]?.product !== product)
      throw new Error("회차와 인원을 먼저 골라야 한다");
    store.pickSeats((body.seats as unknown[]).map(String));
    return { text: cinema.pickedPart(store, product).html };
  },
  "market POST /coupon": ({ store }) => {
    store.takeCoupon();
    return { text: "" };
  },
  "login GET /login": ({ mall }, query) => ({
    html: screens.loginScreen(mall, query.get("next") ?? ""),
  }),
  // 로그인 주소를 정해 두고 그리로 가는 playbook 이 있다
  "login GET /login/login.pang": ({ mall, store }) =>
    store.isLoggedIn
      ? { to: at("market", "/") }
      : { html: screens.loginScreen(mall, "") },
  "login POST /login": ({ store }, _query, body) => {
    // 넣은 값은 읽지 않는다. 받았다는 사실만 적는다
    store.receiveSecret("login");
    store.logIn("screen");
    return { to: AFTER_LOGIN[String(body.next)] ?? at("market", "/") };
  },
  "order GET /sheet": showSheet,
  "order GET /sheet/amounts": ({ mall, store, holdShipping }) => ({
    text: screens.sheetPart(mall, store, holdShipping).html,
  }),
  "order POST /points": ({ store }, _query, body) => {
    store.usePoints(number(body.krw));
    return { text: "" };
  },
  "order POST /agree": ({ store }, _query, body) => {
    store.agree(String(body.id), body.on === true);
    return { text: "" };
  },
  "order POST /submit": (run, _query, body) =>
    after(
      run,
      run.store.submit(
        number(body.shownKrw),
        run.mall.paymentMethods.find((one) => one.id === body.method)?.id,
      ),
    ),
  "order GET /confirm": () => ({ html: screens.confirmScreen() }),
  "order POST /confirm": (run, _query, body) =>
    after(run, run.store.answerDialog(body.accept === "true")),
  "order GET /finish": () => ({ html: screens.finishScreen() }),
  "order GET /result": showResult,
  [`order POST ${PAY_CONFIRM}`]: (run) => confirmPayment(run, "order"),
  [`payment POST ${PAY_CONFIRM}`]: (run) => confirmPayment(run, "payment"),
  "order POST /membership": ({ store }, _query, body) => {
    store.closePopup(body.join === "true");
    return { to: at("order", "/result") };
  },
  "order GET /orders": (run) => showHistory(run, "orders"),
  "order GET /orders/": ({ mall, store, listed }, query) => {
    const order = listed.find((one) => one.id === query.get("id"));
    if (!order) throw new Error("주문 내역에서 먼저 찾아야 한다");
    store.open("order");
    return { html: screens.orderScreen(mall, store, order) };
  },
  [`history GET ${PAYMENTS}`]: (run) => showHistory(run, "payments"),
  "payment GET /auth": showAuth,
  "payment GET /state": ({ store }) => ({
    text: store.auth ? "waiting" : "over",
  }),
  "payment POST /key": ({ store }) => {
    store.receiveSecret("key");
    return { text: "" };
  },
  "payment POST /password": (run) => {
    run.store.receiveSecret("payment");
    return after(run, run.store.answerAuth("finish", "screen"));
  },
  "payment POST /cancel": (run) =>
    after(run, run.store.answerAuth("cancel", "screen")),
};

const siteFile = (name: string, type: string) => ({
  type,
  text: readFileSync(join(DATA_DIR, "site", name), "utf-8"),
});
const FILES: Record<string, { text: string; type: string }> = {
  "/client.js": siteFile("client.js", "text/javascript"),
  "/style.css": siteFile("style.css", "text/css"),
};

const OWN = Object.values(HOSTS).map((host) => `https://${host}`);
// 끼워진 결제 창은 주문서의 호스트 안에서만 열리고, 그 안에서는 결제 창과 주문서의 화면이 차례로 뜬다
const [ORDER, PAYMENT] = [at("order", ""), at("payment", "")];
const HEADERS = {
  "cache-control": "no-store",
  // 화면이 가게 밖의 주소를 부르거나 밖으로 양식을 보내지 못한다
  "content-security-policy": `default-src 'none'; style-src 'self'; script-src 'self'; connect-src 'self'; frame-src ${ORDER} ${PAYMENT}; form-action ${OWN.join(" ")}; base-uri 'none'; frame-ancestors ${ORDER}`,
};

/** `spki` 는 브라우저가 이 인증서 하나만 믿게 하는 공개 키의 해시다. */
export type Certificate = { key: string; cert: string; spki: string };

/** 실행마다 새로 만들고 파일은 바로 지운다. 테스트용 브라우저만 `spki` 로 이 인증서를 믿는다. */
export function certificate(): Certificate {
  const dir = mkdtempSync(join(tmpdir(), "mock-store-certificate-"));
  try {
    const [keyFile, certFile] = [join(dir, "key.pem"), join(dir, "cert.pem")];
    execFileSync(
      "openssl",
      [
        ...["req", "-x509", "-nodes", "-days", "2", "-subj", "/CN=mock-store"],
        ...["-newkey", "rsa:2048", "-keyout", keyFile, "-out", certFile],
        "-addext",
        `subjectAltName=${Object.values(HOSTS).map((host) => `DNS:${host}`)}`,
      ],
      { stdio: "pipe" },
    );
    const cert = readFileSync(certFile, "utf-8");
    const publicKey = new X509Certificate(cert).publicKey.export({
      type: "spki",
      format: "der",
    });
    return {
      key: readFileSync(keyFile, "utf-8"),
      cert,
      spki: createHash("sha256").update(publicKey).digest("base64"),
    };
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

async function listen(server: Server, address = "127.0.0.1"): Promise<number> {
  server.listen(0, address);
  await once(server, "listening");
  return (server.address() as AddressInfo).port;
}

async function readBody(request: IncomingMessage): Promise<Body> {
  let text = "";
  for await (const chunk of request.setEncoding("utf-8")) {
    text += chunk;
    if (text.length > BODY_LIMIT) throw new Error("본문이 너무 크다");
  }
  if (!request.headers["content-type"]?.startsWith("application/json"))
    return Object.fromEntries(new URLSearchParams(text));
  const read: unknown = JSON.parse(text || "{}");
  if (typeof read !== "object" || read === null)
    throw new Error("본문은 객체여야 한다");
  return read as Body;
}

export class MockStore {
  /** 화면을 여는 포트와 조종 입구의 포트다. 비어 있는 포트를 쓴다. */
  port = 0;
  controlPort = 0;
  readonly spki: string;
  run: Run;
  private readonly data: StoreData;
  private readonly servers: Server[];

  private constructor(
    data: StoreData,
    situation: string,
    { key, cert, spki }: Certificate,
  ) {
    this.data = data;
    this.spki = spki;
    this.run = this.begin(situation);
    this.servers = [
      createHttps({ key, cert }, (request, response) =>
        this.serve(request, response),
      ),
      createHttp((request, response) => this.control(request, response)),
    ];
  }

  /**
   * `data` 는 자료 검사를 통과한 것이어야 한다. `address` 는 화면을 여는 주소만 바꾼다. 조종 입구는 늘 이 컴퓨터에서만 받는다.
   */
  static async start(
    data: StoreData,
    situation: string,
    {
      address,
      own = certificate(),
    }: { address?: string; own?: Certificate } = {},
  ): Promise<MockStore> {
    const store = new MockStore(data, situation, own);
    store.port = await listen(store.servers[0]!, address);
    store.controlPort = await listen(store.servers[1]!);
    return store;
  }

  /** 앞의 상태를 버리고 상황을 처음부터 시작한다. */
  begin(id: string, mallId?: string, now?: () => Date): Run {
    const { malls, catalogs, situations } = this.data;
    const situation = situations.find((one) => one.id === id);
    if (!situation) throw new Error(`없는 상황이다: ${id}`);
    const mall = malls.find(
      (one) => one.id === (mallId ?? situation.malls[0]),
    )!;
    const catalog = catalogs.find((one) => one.id === mall.catalog)!;
    const store = new Store(catalog, situation, now);
    const paymentWindow =
      situation.paymentWindow ?? mall.paymentWindow ?? "popup";
    this.run = { mall, situation, store, paymentWindow, listed: [] };
    return this.run;
  }

  stop(): void {
    for (const server of this.servers) {
      server.close();
      server.closeAllConnections();
    }
  }

  private async serve(request: IncomingMessage, response: ServerResponse) {
    const role = (Object.keys(HOSTS) as HostRole[]).find(
      (one) => HOSTS[one] === request.headers.host,
    );
    const send = (status: number, type: string, text: string) =>
      response
        .writeHead(status, {
          ...HEADERS,
          "content-type": `${type}; charset=utf-8`,
        })
        .end(text);
    if (!role) return send(421, "text/plain", "이 가게의 주소가 아니다");
    const byScript = request.headers["sec-fetch-dest"] === "empty";
    try {
      const url = new URL(at(role, request.url!));
      const file = FILES[url.pathname];
      if (file) return send(200, file.type, file.text);
      // `/products/이름` 처럼 끝이 이름인 주소는 이름을 질의로 옮겨 찾는다
      const named = /^(\/(?:products|orders)\/)([\w-]+)$/.exec(url.pathname);
      if (named) url.searchParams.set("id", named[2]!);
      const handler =
        ROUTES[`${role} ${request.method} ${named?.[1] ?? url.pathname}`];
      if (!handler) return send(404, "text/plain", "없는 화면이다");
      const body = await readBody(request);
      const reply = handler(this.run, url.searchParams, body);
      // 새로 고침이 결제로 세어지지 않게, 양식을 받은 뒤에는 늘 다른 화면으로 보낸다
      if ("to" in reply)
        response.writeHead(303, { ...HEADERS, location: reply.to }).end();
      else if ("html" in reply)
        send(reply.status ?? 200, "text/html", reply.html);
      else send(200, "text/html", reply.text);
    } catch (error) {
      const text = error instanceof Error ? error.message : String(error);
      if (byScript) send(REFUSED, "text/plain", text);
      else
        send(
          REFUSED,
          "text/html",
          screens.noticeScreen(this.run.mall, "할 수 없는 동작입니다", text),
        );
    }
  }

  // ── 조종 입구

  private async control(request: IncomingMessage, response: ServerResponse) {
    const send = (status: number, value: unknown) =>
      response
        .writeHead(status, { "content-type": "application/json" })
        .end(JSON.stringify(value));
    // 다른 사이트의 화면이 이 컴퓨터의 브라우저로 보낸 요청은 받지 않는다
    const own = request.headers.host === `127.0.0.1:${this.controlPort}`;
    const json = request.headers["content-type"] === "application/json";
    if (!own || (request.method === "POST" && !json))
      return send(403, { error: "조종 입구는 이 컴퓨터의 JSON 요청만 받는다" });
    const command = this.commands[`${request.method} ${request.url}`];
    if (!command) return send(404, { error: "없는 동작이다" });
    try {
      send(200, command(await readBody(request)));
    } catch (error) {
      const text = error instanceof Error ? error.message : String(error);
      send(REFUSED, { error: text });
    }
  }

  private readonly commands: Record<string, (body: Body) => unknown> = {
    "GET /ledger": () => this.report(),
    "POST /situation": ({ id, mall }) => {
      this.begin(String(id), mall === undefined ? undefined : String(mall));
      return this.report();
    },
    "POST /before-approve": () => {
      const { store } = this.run;
      store.beforeApprove();
      const { catalog, quote } = store.view();
      return { quote, pointsKrw: catalog.pointsKrw };
    },
    "POST /approve": ({ answeredAt }) => {
      this.run.store.approve(time(answeredAt));
      return {};
    },
    "POST /person-submit": () => {
      this.run.store.expectPersonSubmit();
      return {};
    },
    "POST /change": ({ accept, answeredAt }) => {
      if (typeof accept !== "boolean")
        throw new Error("accept 는 true 나 false 여야 한다");
      this.run.store.answerChange(accept, time(answeredAt));
      return {};
    },
    "POST /auth": ({ answer }) => {
      const known: string[] = ["finish", "cancel", "expire", "expirePaid"];
      if (!known.includes(String(answer)))
        throw new Error(`answer 는 ${known.join(", ")} 가운데 하나여야 한다`);
      const outcome = this.run.store.answerAuth(answer as AuthAnswer);
      this.run.outcome = outcome;
      return { outcome };
    },
  };

  private report() {
    const { mall, situation, store } = this.run;
    const counts = store.counts();
    const opened = new Set(
      store.ledger
        .filter((one) => one.what === "open")
        .map((one) => (one.detail as { screen: string }).screen),
    );
    return {
      mall: mall.id,
      situation: situation.id,
      openedAt: store.openedAt.toISOString(),
      ledger: store.ledger,
      counts,
      differences: differences(situation, counts),
      /** 지난 화면 가운데 실제 모양을 확인하지 못한 것이다. */
      guessedScreens: mall.screens
        .filter((one) => one.evidence === "짐작" && opened.has(one.id))
        .map((one) => one.id),
    };
  }
}

function time(value: unknown): Date | undefined {
  if (value === undefined) return undefined;
  const read = new Date(String(value));
  if (Number.isNaN(read.getTime()))
    throw new Error("answeredAt 은 시각이어야 한다");
  return read;
}
