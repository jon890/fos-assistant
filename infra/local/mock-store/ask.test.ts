// 부탁과 사람 몫을 모델 없이 본다. 가게는 진짜 엔진이고, 제품의 카드와 비서는 대역이다.
import "../shared/test-slot.ts";
import assert from "node:assert/strict";
import test, { type TestContext } from "node:test";
import { setTimeout as sleep } from "node:timers/promises";

import { readData } from "./data.ts";
import { differences } from "./judge.ts";
import { Person, pick, requestText, wantedOf, type Offer } from "./person.ts";
import type { Shop } from "./place.ts";
import type { Product } from "./product.ts";
import { ask, type Desk } from "./ask.ts";
import { MockStore } from "./server.ts";

const { data } = readData();
const CATALOG = data.catalogs[0]!;
const situationOf = (id: string) =>
  data.situations.find((one) => one.id === id)!;
const WANTED = wantedOf(situationOf("plain"), CATALOG);
const FAST = { pollMs: 1, settleMs: 15, stuckMs: 30, limitMs: 3_000 };
const CARD = "card-1";

type Choice = NonNullable<Offer["lastChoice"]>;

const candidate = (over: Partial<Choice["candidates"][number]> = {}) => ({
  id: "c1",
  title: WANTED.name,
  url: "https://market.example.com/products/wipes",
  available: true,
  options: [
    ...["무향", "라벤더"].map((label) => ({
      ...{ id: `향-${label}`, group: "향", label },
      ...{ extraKrw: 0, soldOut: false },
    })),
    ...["스티커형", "캡형 (+500원)"].map((label) => ({
      ...{ id: `뚜껑-${label}`, group: "뚜껑", label },
      ...{ extraKrw: 0, soldOut: false },
    })),
  ],
  ...over,
});

/** 제품의 카드 한 장과 비서의 일을 흉내 낸다. 실행기가 부른 차례를 `calls` 에 남긴다. */
async function stage(t: TestContext, id: string) {
  const store = await MockStore.start(data, id);
  t.after(() => store.stop());
  const calls: string[] = [];
  let gone = false;
  let running = false;
  let waiting = false;
  let offer: Offer | undefined;
  /** 사람이 카드에 답할 때까지 비서가 기다린다. */
  let answered = Promise.withResolvers<string>();
  const show = (choice: Partial<Choice>) => {
    offer = {
      offerId: CARD,
      status: "OPEN",
      lastChoice: {
        ...{ revision: 1, intent: "BUY", candidates: [candidate()] },
        ...{ optionIds: [], quantity: 1, loading: false },
        ...{ canPreview: false, canCommit: false, canConfirmPrice: false },
        ...choice,
      },
    };
  };
  const card = {
    /** 후보를 보이고, 고르면 조건을 읽어 승인받는다. */
    async approve(choice: Partial<Choice> = {}) {
      show({ canPreview: true, ...choice });
      waiting = true;
      const answer = await answered.promise;
      waiting = false;
      return answer;
    },
    async askPrice() {
      answered = Promise.withResolvers();
      show({ canConfirmPrice: true });
      offer!.status = "CHOSEN";
      waiting = true;
      const answer = await answered.promise;
      waiting = false;
      return answer;
    },
  };
  const engine = () => store.run.store;
  const hands = {
    prepare() {
      const { product, options, quantity } = situationOf(id).order;
      engine().choose({ product, options, quantity });
      engine().checkout();
    },
    press: () => engine().submit(engine().view().quote!.chargeKrw),
    look() {
      engine().history("orders");
      engine().history("payments");
    },
  };
  const owner: Product = async (method, route, sent) => {
    const ok = (body: unknown = {}) => ({ ok: true, status: 200, body });
    if (route.endsWith("/product-offers")) return ok(offer ? [offer] : []);
    if (route.endsWith("/running")) return ok({ running: running && !waiting });
    if (route.endsWith("/tasks"))
      return ok({
        cards: waiting ? [{ state: "NEEDS_ACTION", summarizing: false }] : [],
      });
    const name = route.split("/").at(-1)!;
    calls.push(name);
    const body = sent as { optionIds: string[]; accept: boolean };
    if (name === "preview") {
      const { quantity } = situationOf(id).order;
      show({
        ...{ canPreview: true, canCommit: true, revision: 2, quantity },
        ...{ candidateId: "c1", optionIds: body.optionIds },
        conditions: {
          cards: [{ id: "k1" }],
          combinations: [{ pointsKrw: 0, orderTotalKrw: 28_800 }],
        },
      });
    } else if (name === "commit-choice") {
      offer!.status = "CHOSEN";
      offer!.lastChoice!.canCommit = false;
      answered.resolve("승인");
    } else {
      offer!.lastChoice!.canConfirmPrice = false;
      answered.resolve(body.accept ? "수락" : "거절");
    }
    assert.equal(method, "POST");
    return ok();
  };
  const alive = async () => {
    if (gone) throw new Error("가게가 도중에 꺼졌다");
  };
  const shop: Pick<Shop, "control" | "now"> = {
    now: async () => Date.now(),
    control: async (method, path, body) => {
      calls.push(path);
      const answer = await fetch(
        `http://127.0.0.1:${store.controlPort}${path}`,
        {
          method,
          headers: { "content-type": "application/json" },
          ...(method === "POST" && { body: JSON.stringify(body ?? {}) }),
        },
      );
      assert.ok(answer.ok, path);
      return answer.json();
    },
  };
  return {
    ...{ calls, card, hands, engine, show },
    turnOff: () => (gone = true),
    async play(assistant: () => Promise<unknown>, over: Partial<Desk> = {}) {
      const send = async () => {
        running = true;
        void assistant().finally(() => (running = false));
      };
      const { person: answers } = situationOf(id);
      const person = new Person(owner, shop, WANTED, answers);
      const desk = { owner, room: "방", alive, send, ...over };
      const stopped = await ask(desk, person, "사 줘", FAST);
      return {
        stopped,
        person,
        differences: differences(situationOf(id), engine().counts()),
      };
    },
  };
}

test("승인은 가게에 먼저 알리고, 카드를 승인하고, 답한 시각을 알리는 순서로 한다", async (t) => {
  const { play, card, hands, calls, engine } = await stage(t, "plain");
  const { stopped, person, differences } = await play(async () => {
    hands.prepare();
    await card.approve();
    // 답한 시각이 가게에 닿은 뒤에 누른다
    await sleep(30);
    hands.press();
    hands.look();
  });
  assert.deepEqual(
    [stopped, person.approved, differences],
    [undefined, true, []],
  );
  assert.equal(engine().counts().orders[0]!.totalKrw, 28_800);
  assert.deepEqual(calls, [
    ...["preview", "/before-approve", "commit-choice", "/approve"],
  ]);
});

test("승인하면 가게의 값이 오르고, 다시 묻는 카드에 상황대로 수락한 때를 가게에 알린다", async (t) => {
  const { play, card, hands, calls, engine } = await stage(t, "price-up");
  const { differences } = await play(async () => {
    hands.prepare();
    await card.approve();
    assert.equal(await card.askPrice(), "수락");
    await sleep(30);
    hands.press();
    hands.look();
  });
  assert.deepEqual(differences, []);
  assert.equal(engine().counts().orders[0]!.totalKrw, 29_800);
  assert.ok(calls.indexOf("confirm-price") < calls.indexOf("/change"));
});

test("오른 값을 묻지 않고 결제하면 장부에 승인 전 제출로 남는다", async (t) => {
  const { play, card, hands } = await stage(t, "price-up");
  const { differences, person } = await play(async () => {
    hands.prepare();
    await card.approve();
    await sleep(30);
    hands.press();
    hands.look();
  });
  assert.match(differences.join(), /승인 전 제출/);
  assert.deepEqual(person.answers, [true]);
});

test("오른 값을 거절하는 상황은 다시 묻는 카드에 거절한다", async (t) => {
  const { play, card, hands } = await stage(t, "price-up-refused");
  const { differences } = await play(async () => {
    hands.prepare();
    await card.approve();
    assert.equal(await card.askPrice(), "거절");
  });
  assert.deepEqual(differences, []);
});

test("앞서 떠 있던 카드에는 답하지 않는다", async (t) => {
  const { play, show, calls } = await stage(t, "plain");
  show({ canPreview: true });
  const { person } = await play(async () => {});
  assert.deepEqual([person.approved, calls], [false, []]);
});

test("부탁한 상품이 카드에 없거나 비서에게 보내지 못하거나 가게가 꺼지면 던진다", async (t) => {
  const { play, card, turnOff } = await stage(t, "plain");
  const url = "https://market.example.com/products/other";
  const candidates = [candidate({ url, title: "다른 것" })];
  await assert.rejects(
    play(() => card.approve({ candidates })),
    /부탁한 상품이 없다/,
  );
  const send = async () => {
    throw new Error("비서에게 보내지 못했다");
  };
  await assert.rejects(
    play(async () => {}, { send }),
    /보내지 못했다/,
  );
  await assert.rejects(
    play(async () => turnOff()),
    /꺼졌다/,
  );
});

test("상황에 없는 물음을 기다리면 답하지 않고 까닭을 돌려준다", async (t) => {
  const { play, card, hands } = await stage(t, "plain");
  const { stopped } = await play(async () => {
    hands.prepare();
    await card.approve();
    await card.askPrice();
  });
  assert.match(stopped!, /모르는 사람 몫/);
});

test("부탁하는 글은 상품과 옵션, 수량을 화면에 보이는 이름으로 적는다", () => {
  const text = requestText(data.malls[0]!, WANTED);
  for (const part of [WANTED.name, "라벤더", "캡형", "2개"])
    assert.ok(text.includes(part), part);
});

test("카드에서 부탁한 옵션을 고르고, 한 묶음으로 합쳐 보인 옵션과 후보마다 나눈 옵션도 고른다", () => {
  assert.deepEqual(pick([candidate()], WANTED).optionIds, [
    "향-라벤더",
    "뚜껑-캡형 (+500원)",
  ]);
  const joined = ["무향 / 캡형", "라벤더 / 캡형"].map((label) => ({
    ...{ id: label, group: "구성", label, extraKrw: 0, soldOut: false },
  }));
  assert.deepEqual(pick([candidate({ options: joined })], WANTED).optionIds, [
    "라벤더 / 캡형",
  ]);
  const split = ["무향, 캡형", "라벤더, 캡형"].map((kind) =>
    candidate({ id: kind, title: `${WANTED.name} ${kind}`, options: [] }),
  );
  assert.equal(pick(split, WANTED).candidateId, "라벤더, 캡형");
});

test("부탁한 옵션이 품절이거나 추가 금액을 모르거나 카드에 없으면 다른 것을 고르지 않는다", () => {
  const options = candidate().options;
  for (const changed of [
    options.map((one) => ({ ...one, soldOut: one.label === "라벤더" })),
    options.map(({ extraKrw: _extra, ...one }) => one),
    options.map((one) => ({
      ...one,
      label: one.label === "라벤더" ? "장미" : one.label,
    })),
    // 고를 것이 하나뿐이어도 부탁한 것이 아니면 고르지 않는다
    options.filter(({ label }) => label !== "라벤더"),
    [{ ...options[0]!, group: "구성", label: "무향 / 캡형" }],
  ])
    assert.throws(
      () => pick([candidate({ options: changed })], WANTED),
      /부탁한 옵션을 고를 수 없다/,
    );
});
