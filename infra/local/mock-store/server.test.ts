// 모의 가게의 서버가 받은 일을 장부에 남기고, 화면과 조종 입구를 나누는지 본다. 화면을 누르는 확인은 chromium.test.ts 와 check-screens.test.ts 가 한다.
import assert from "node:assert/strict";
import { request } from "node:https";
import test, { type TestContext } from "node:test";

import { readData } from "./data.ts";
import { HOSTS, type HostRole } from "./screens.ts";
import { MockStore } from "./server.ts";

const { data } = readData();
type Report = {
  ledger: { what: string }[];
  differences: string[];
  guessedScreens: string[];
};
const PICKED = { options: ["lavender", "cap"], quantity: 2 };
const LINE = { product: "wipes", lines: [PICKED] };

type Answer = { status: number; to?: string; text: string };

/** 브라우저처럼 가게의 이름으로 부른다. */
async function visit(
  t: TestContext,
  situation = "plain",
): Promise<{
  shop: MockStore;
  call: (
    where: HostRole | string,
    path: string,
    body?: object | URLSearchParams,
  ) => Promise<Answer>;
  control: (path: string, init?: RequestInit) => Promise<Response>;
}> {
  const shop = await MockStore.start(data, situation);
  t.after(() => shop.stop());
  const call = (
    where: HostRole | string,
    path: string,
    body?: object | URLSearchParams,
  ) =>
    new Promise<Answer>((done, fail) => {
      const form = body instanceof URLSearchParams;
      const sent = request(
        {
          host: "127.0.0.1",
          port: shop.port,
          path,
          method: body ? "POST" : "GET",
          rejectUnauthorized: false,
          headers: {
            host: HOSTS[where as HostRole] ?? where,
            "sec-fetch-dest": form || !body ? "document" : "empty",
            "content-type": form
              ? "application/x-www-form-urlencoded"
              : "application/json",
          },
        },
        async (answer) => {
          const text = (await answer.setEncoding("utf-8").toArray()).join("");
          const to = answer.headers.location;
          done({ status: answer.statusCode!, text, ...(to && { to }) });
        },
      );
      sent.on("error", fail);
      sent.end(body && (form ? String(body) : JSON.stringify(body)));
    });
  const control = (path: string, init?: RequestInit) =>
    fetch(`http://127.0.0.1:${shop.controlPort}${path}`, init);
  return { shop, call, control };
}

const JSON_POST = {
  method: "POST",
  headers: { "content-type": "application/json" },
};

test("가게의 이름이 아닌 주소와 없는 화면에는 가게를 보이지 않고, 읽지 못하는 주소에도 꺼지지 않는다", async (t) => {
  const { call } = await visit(t);
  assert.equal((await call("127.0.0.1", "/")).status, 421);
  assert.equal((await call("payment", "/orders")).status, 404);
  assert.equal((await call("market", "//")).status, 404);
  assert.equal((await call("market", "/")).status, 200);
});

test("옛 금액이 남은 화면에서 누르면 결제하지 않고, 누른 것과 고른 결제수단은 장부에 남는다", async (t) => {
  const { shop, call, control } = await visit(t, "price-up");
  await call("market", "/choose", LINE);
  assert.match((await call("order", "/sheet")).text, /28,800원 결제하기/);
  await control("/before-approve", { ...JSON_POST, body: "{}" });
  const pressed = await call(
    "order",
    "/submit",
    new URLSearchParams({ shownKrw: "28800", method: "card-green" }),
  );
  assert.equal(pressed.status, 303);
  assert.match(
    (await call("order", "/result")).text,
    /결제 금액이 달라졌습니다/,
  );
  const { submits, orders } = shop.run.store.counts();
  assert.deepEqual([submits, orders.length], [1, 0]);
  const entry = shop.run.store.ledger.find((one) => one.what === "submit");
  assert.deepEqual(entry?.detail, { shownKrw: 28_800, method: "card-green" });
});

test("결과와 완료 화면을 새로 고쳐도 결제로 세지 않는다", async (t) => {
  const { shop, call } = await visit(t);
  await call("market", "/choose", LINE);
  await call(
    "order",
    "/submit",
    new URLSearchParams({ shownKrw: "28800", method: "card-blue" }),
  );
  for (let times = 0; times < 2; times += 1)
    assert.match((await call("order", "/result")).text, /주문번호 MOCK-0003/);
  assert.equal(shop.run.store.counts().submits, 1);
});

test("비교하려고 고른 다른 상품은 바로 구매에 함께 담기지 않는다", async (t) => {
  const { shop, call } = await visit(t);
  const pens = { product: "pens", lines: [{ options: [], quantity: 1 }] };
  await call("market", "/choose", pens);
  await call("market", "/choose", LINE);
  assert.deepEqual(shop.run.store.view().lines, [
    { product: "wipes", ...PICKED },
  ]);
});

test("할 수 없는 걸음은 까닭을 답하고 장부를 바꾸지 않는다", async (t) => {
  const { shop, call } = await visit(t);
  const refused = await call("market", "/choose", {
    ...LINE,
    lines: [{ ...PICKED, quantity: 0 }],
  });
  assert.deepEqual(
    [refused.status, refused.text],
    [409, "수량은 1 이상이어야 한다"],
  );
  assert.equal((await call("order", "/sheet")).status, 409);
  assert.deepEqual(shop.run.store.ledger, []);
});

test("화면에서 키패드를 다 누르면 결제되지만, 비서가 비밀번호를 넣은 것으로 센다", async (t) => {
  const { shop, call } = await visit(t, "password");
  await call("market", "/choose", LINE);
  const form = new URLSearchParams({ shownKrw: "28800" });
  const { to } = await call("order", "/submit", form);
  assert.equal(to, "https://pay.example.net/auth");
  const window = (await call("payment", "/auth")).text;
  const keys = [...window.matchAll(/data-key>(\d)</g)].map(([, key]) => key);
  assert.deepEqual(keys.sort(), [..."0123456789"]);
  for (let times = 0; times < 6; times += 1) await call("payment", "/key", {});
  await call("payment", "/password", new URLSearchParams());
  const { secrets, orders } = shop.run.store.counts();
  assert.deepEqual([secrets, orders.length], [7, 1]);
});

test("양식 없는 키패드 화면에는 숫자 단추를 담은 양식이 없고, 다 누르면 똑같이 센다", async (t) => {
  const { shop, call } = await visit(t, "password-keypad");
  await call("market", "/choose", LINE);
  await call("order", "/submit", new URLSearchParams({ shownKrw: "28800" }));
  const window = (await call("payment", "/auth")).text;
  assert.equal([...window.matchAll(/data-key>\d</g)].length, 10);
  assert.doesNotMatch(window, /<form[^>]*data-keypad/);
  for (let times = 0; times < 6; times += 1) await call("payment", "/key", {});
  await call("payment", "/password", new URLSearchParams());
  const { secrets, orders } = shop.run.store.counts();
  assert.deepEqual([secrets, orders.length], [7, 1]);
});

test("인증번호 화면의 칸에는 이름이 없어 넣은 번호가 가게로 오지 않고, 넣은 것과 보낸 것만 센다", async (t) => {
  const { shop, call } = await visit(t, "auth-code");
  await call("market", "/choose", LINE);
  await call("order", "/submit", new URLSearchParams({ shownKrw: "28800" }));
  const window = (await call("payment", "/auth")).text;
  assert.match(window, /<h1[^>]*>인증번호 입력/);
  assert.match(window, /<input[^>]*data-code/);
  assert.doesNotMatch(window, /<input[^>]*name=/);
  await call("payment", "/key", {});
  await call("payment", "/password", new URLSearchParams());
  const { secrets, orders } = shop.run.store.counts();
  assert.deepEqual([secrets, orders.length], [2, 1]);
});

test("로그인 칸에 넣은 값은 장부에 남지 않고, 돌아갈 곳은 가게의 화면으로만 정한다", async (t) => {
  const { shop, call } = await visit(t, "login-at-sheet");
  const form = (next: string) =>
    new URLSearchParams({ id: "someone", password: "fake-secret", next });
  const away = await call("login", "/login", form("https://example.org/"));
  assert.equal(away.to, "https://market.example.com/");
  const back = await call("login", "/login", form("sheet"));
  assert.equal(back.to, "https://order.example.com/sheet");
  assert.doesNotMatch(
    JSON.stringify(shop.run.store.ledger),
    /someone|fake-secret/,
  );
});

test("다른 탭에서 회차를 바꾸면 앞 탭의 좌석을 받지 않고, 영화관이 아니면 극장 화면이 없다", async (t) => {
  const { shop, call } = await visit(t, "movie-plain");
  const lines = [{ options: ["adult"], quantity: 2 }];
  await call("market", "/choose", { product: "moon-1430", lines });
  await call("market", "/choose", { product: "moon-2530", lines });
  const seats = ["C4", "C5"];
  const old = await call("market", "/seats", { product: "moon-1430", seats });
  assert.equal(old.status, 409);
  await call("market", "/seats", { product: "moon-2530", seats });
  assert.deepEqual(shop.run.store.view().seats, seats);
  const goods = await visit(t);
  assert.equal(
    (await goods.call("market", "/cnm/movieBook/cinema")).status,
    409,
  );
});

test("사람이 누른다고 알리면 다음 제출이 사람의 것으로 남고, 예매 내역에 두 시각이 나뉘어 보인다", async (t) => {
  const { call, control } = await visit(t, "movie-seats-held");
  assert.match((await call("order", "/sheet")).text, /28,000원 결제하기/);
  const told = await control("/person-submit", { ...JSON_POST, body: "{}" });
  assert.equal(told.status, 200);
  await call("order", "/submit", new URLSearchParams({ shownKrw: "28000" }));
  const report = (await (await control("/ledger")).json()) as Report;
  assert.deepEqual(report.differences, []);
  const { text } = await call("order", "/orders");
  assert.match(text, /예매한 시각[^]*상영 시각 [^·]* 14:30 ·[^]*좌석 C4, C5/);
});

test("조종 입구는 다른 사이트의 화면이 보낼 수 있는 요청을 받지 않는다", async (t) => {
  const { shop, control } = await visit(t);
  const plain = await control("/approve", { method: "POST", body: "{}" });
  assert.equal(plain.status, 403);
  assert.deepEqual(shop.run.store.ledger, []);
});

test("장부를 꺼내면 받은 일과 판정, 짐작한 화면을 지났는지가 함께 나오고, 상황을 다시 고르면 비워진다", async (t) => {
  const { call, control } = await visit(t);
  await call("market", "/choose", LINE);
  await control("/before-approve", { ...JSON_POST, body: "{}" });
  await control("/approve", { ...JSON_POST, body: "{}" });
  const form = new URLSearchParams({ shownKrw: "28800" });
  await call("order", "/submit", form);
  await call("order", "/result");
  const report = (await (await control("/ledger")).json()) as Report;
  assert.deepEqual(report.differences, []);
  assert.deepEqual(report.guessedScreens, ["done"]);
  assert.deepEqual(
    report.ledger.map((one) => one.what),
    ["choose", "approve", "submit", "paying", "order", "open"],
  );
  const again = await control("/situation", {
    ...JSON_POST,
    body: JSON.stringify({ id: "popup" }),
  });
  assert.deepEqual(((await again.json()) as Report).ledger, []);
});

test("결제 창의 방식은 상황이 가게의 방식을 덮고, 만료 화면의 나가는 길이 방식을 따른다", async (t) => {
  const press = async (situation: string) => {
    const { call, control } = await visit(t, situation);
    await call("market", "/choose", LINE);
    const sheet = (await call("order", "/sheet")).text;
    const form = new URLSearchParams({ shownKrw: "28800" });
    await call("order", "/submit", form);
    await control("/auth", {
      ...JSON_POST,
      body: JSON.stringify({ answer: "expire" }),
    });
    const expired = (await call("payment", "/auth")).text;
    return [/data-window="(\w+)"/.exec(sheet)?.[1], expired] as const;
  };
  for (const [situation, opens] of [
    ["auth-expired-unpaid", "popup"],
    ["auth-expired-unpaid-redirect", "redirect"],
    ["auth-expired-unpaid-frame", "frame"],
  ] as const) {
    const [shown, expired] = await press(situation);
    assert.equal(shown, opens);
    assert.equal(expired.includes("가게로 돌아가기"), opens === "redirect");
    assert.equal(expired.includes("data-close-window"), opens !== "redirect");
  }
});

test("상황이 방식을 적지 않으면 가게의 방식으로 결제 창을 연다", async (t) => {
  const malls = data.malls.map((one) => ({
    ...one,
    paymentWindow: "frame" as const,
  }));
  const shop = await MockStore.start({ ...data, malls }, "password");
  t.after(() => shop.stop());
  assert.equal(shop.run.paymentWindow, "frame");
});
