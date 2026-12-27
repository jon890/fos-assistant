// 테스트가 함께 쓰는 대역이다. 가게는 진짜 엔진이고, 제품의 카드와 비서는 대역이다.
import assert from "node:assert/strict";
import type { TestContext } from "node:test";

import { ask, type Desk } from "./ask.ts";
import { readData } from "./data.ts";
import { differences } from "./judge.ts";
import { Person, wantedOf, type Offer } from "./person.ts";
import type { Shop } from "./place.ts";
import type { Product } from "./product.ts";
import { MockStore } from "./server.ts";

export const { data } = readData();
const CATALOG = data.catalogs[0]!;
export const situationOf = (id: string) =>
  data.situations.find((one) => one.id === id)!;
export const WANTED = wantedOf(situationOf("plain"), CATALOG);
export const FAST = { pollMs: 1, settleMs: 15, stuckMs: 30, limitMs: 3_000 };
const CARD = "card-1";

type Choice = NonNullable<Offer["lastChoice"]>;

export const candidate = (
  over: Partial<Choice["candidates"][number]> = {},
) => ({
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
export async function stage(t: TestContext, id: string) {
  const store = await MockStore.start(data, id);
  t.after(() => store.stop());
  const calls: string[] = [];
  let gone = false;
  let running = false;
  let waiting = false;
  let offer: Offer | undefined;
  const messages: { id: number; role: string; content: string }[] = [];
  /** 대화에 글을 남긴다. */
  const say = (content: string, role = "ASSISTANT") =>
    messages.push({ id: messages.length + 1, role, content });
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
    if (route.endsWith("/messages/page")) return ok({ messages });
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
      await alive();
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
  /** 비서가 할 일을 보내는 일로 바꾼다. */
  const sending = (assistant: () => Promise<unknown>) => async () => {
    running = true;
    void assistant().finally(() => (running = false));
  };
  return {
    ...{ owner, shop, alive, sending, say },
    ...{ calls, card, hands, engine, show },
    turnOff: () => (gone = true),
    async play(assistant: () => Promise<unknown>, over: Partial<Desk> = {}) {
      const send = sending(assistant);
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
