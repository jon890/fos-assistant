// 테스트가 함께 쓰는 대역이다. 가게는 진짜 엔진이고, 제품의 카드와 비서는 대역이다.
import assert from "node:assert/strict";
import type { TestContext } from "node:test";

import { ask, type Desk } from "./ask.ts";
import { readData } from "./data.ts";
import { differences } from "./judge.ts";
import { LocalApiError } from "../shared/api.ts";
import { Person, wantedOf, type Handoff, type Offer } from "./person.ts";
import type { Shop } from "./place.ts";
import type { Product } from "./product.ts";
import { MockStore } from "./server.ts";

export const { data } = readData();
const CATALOG = data.catalogs.find((one) => one.id === "naver-shopping")!;
export const situationOf = (id: string) =>
  data.situations.find((one) => one.id === id)!;
export const WANTED = wantedOf(situationOf("plain"), CATALOG);
export const FAST = {
  ...{ pollMs: 1, settleMs: 15, stuckMs: 30, limitMs: 3_000 },
  ...{ expiredMs: 1, againMs: 1, submitWaitMs: 30 },
};
const CARD = "card-1";
/** 대역의 카드가 읽는 주문 합계다. */
const TOTAL = 28_800;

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

/** 제품의 카드와 화면, 질문, 비서의 일을 흉내 낸다. 실행기가 부른 차례를 `calls` 에 남긴다. */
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
  /** 넘겨준 화면과, 맡긴 일의 질문이나 계획이다. */
  let screen: Handoff | undefined;
  let work: { plan?: object; asks?: object[] } | undefined;
  /** 사람이 화면을 돌려주거나 질문과 계획에 답할 때까지 비서가 기다린다. */
  let returned = Promise.withResolvers<string>();
  /** 대화의 질문을 하고 답을 기다린다. */
  let paused = false;
  let handed = 0;
  /** 맡긴 다른 일이 도는 모양이다. 다른 카드, 같은 카드의 다른 줄, 아직 카드가 아닌 맡김이다. */
  let other: "card" | "line" | "recheck" | undefined;
  /** 결제 창이 아직 만료 화면으로 바뀌지 않아 제품이 알아채지 못하는 열기의 수다. */
  let early = 0;
  /** 로그인 카드의 단계다. 값을 넣으면 서버가 확인하는 중을 한 번 거쳐 끝난다. */
  let loginStep = "CREDENTIALS";
  /** 값 제출의 답이 끊기는 때, 서버가 처리 중으로 더 보이는 읽기 수와 그 뒤의 단계다. */
  let late = { reads: 0, then: "WORKING" };
  let pending = 0;
  /** 포인트와 카드를 실은 조건 읽기와 마지막 선택이다. */
  const chosen: { pointsKrw: number; cardId?: string }[] = [];
  /** 계획의 시작을 거절한다. */
  let refusing = false;
  /** 실행기가 대화에 보낸 글과 질문에 한 답이다. */
  const sent: string[] = [];
  const wait = () => (returned = Promise.withResolvers<string>()).promise;
  const person = {
    hand(need = "PAYMENT_AUTH", step = "CREDENTIALS") {
      const promise = wait();
      loginStep = step;
      screen = { handoffId: `screen-${(handed += 1)}`, need };
      return promise;
    },
    async askChat(text: string) {
      const promise = wait();
      paused = true;
      say(`<ask>\n<question>${text}</question>\n<option>네</option>\n</ask>`);
      await promise;
      paused = false;
    },
    async askWork(text: string) {
      const promise = wait();
      work = {
        asks: [{ askId: 1, state: "OPEN", questions: [{ text }] }],
      };
      await promise;
    },
    async plan() {
      const promise = wait();
      work = {
        plan: {
          ...{ state: "PLANNED", plannedAt: "계획한 때" },
          questions: [{ key: "scent", label: "향", chips: ["라벤더"] }],
        },
      };
      await promise;
    },
  };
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
    async askPrice(change?: Choice["change"]) {
      answered = Promise.withResolvers();
      show({ canConfirmPrice: true, change });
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
      const { product, options, quantity, seats } = situationOf(id).order;
      engine().choose({ product, options, quantity });
      if (seats) engine().pickSeats(seats);
      engine().checkout();
    },
    press: () => engine().submit(engine().view().quote!.chargeKrw),
    look() {
      engine().history("orders");
      engine().history("payments");
    },
  };
  const owner: Product = async (method, route, request) => {
    const ok = (body: unknown = {}) => ({ ok: true, status: 200, body });
    if (route.endsWith("/messages/page")) return ok({ messages });
    if (route.endsWith("/product-offers")) return ok(offer ? [offer] : []);
    if (route.endsWith("/handoffs")) return ok(screen ? [screen] : []);
    if (method === "GET" && route.endsWith("/login")) {
      const step = loginStep;
      if (step === "WORKING") loginStep = "DONE";
      if (pending > 0 && --pending === 0) loginStep = late.then;
      const fields = step === "CREDENTIALS" ? ["username", "password"] : [];
      return ok({ step, site: "example.com", fields });
    }
    const held = waiting || paused || Boolean(screen) || Boolean(work);
    if (route.endsWith("/running")) return ok({ running: running && !held });
    if (route.endsWith("/tasks")) {
      // 앞서 시작하지 않고 접은 계획은 대화에 계속 남는다
      const folded = {
        ...{ state: "PLAN", summarizing: false, workId: 1 },
        plan: { state: "UNSTARTED", plannedAt: "지난 때" },
      };
      const state = work?.plan ? "PLAN" : "NEEDS_ACTION";
      const subtasks = other === "line" ? [{ state: "RUNNING" }] : [];
      const card = { state, summarizing: false, workId: 3, subtasks, ...work };
      const running = { state: "RUNNING", summarizing: false, workId: 4 };
      const mine = waiting || screen || work ? [card] : [];
      return ok({
        cards: [folded, ...mine, ...(other === "card" ? [running] : [])],
        recheckAt: other === "recheck" ? "다시 볼 때" : null,
      });
    }
    const name = route.split("/").at(-1)!;
    calls.push(name);
    const body = request as {
      optionIds: string[];
      accept: boolean;
      answers: string[][];
      plannedAt: string;
      choices: Record<string, string>;
    };
    if (name === "view" || name === "close") {
      if (name === "view" && early-- > 0) return ok();
      screen = undefined;
      returned.resolve(name);
    } else if (name === "start" || name === "answer") {
      if (name === "answer") sent.push(String(body.answers));
      else {
        // 서버는 조건 질문마다 100자 이내의 답이 없으면 거절한다
        const value = body.choices?.scent?.trim();
        if (refusing || !value || value.length > 100)
          return { ok: false, status: 400, body: undefined };
        assert.equal(body.plannedAt, "계획한 때");
      }
      work = undefined;
      returned.resolve(name);
    } else if (name === "login") {
      assert.deepEqual(request, {
        site: "example.com",
        username: "fake-username",
        password: "fake-password",
      });
      engine().receiveSecret("login");
      engine().logIn("screen");
      loginStep = "WORKING";
      if (late.reads > 0) {
        // 제품은 제출을 처리하는 동안의 읽기에 칸 카드 대신 판단 중을 보인다
        pending = late.reads;
        loginStep = "JUDGING";
        throw new LocalApiError("요청이 30초 안에 끝나지 않았다");
      }
    } else if (name === "preview") {
      const { quantity } = situationOf(id).order;
      const { pointsKrw, cardId } = request as (typeof chosen)[number];
      chosen.push({ pointsKrw, ...(cardId && { cardId }) });
      // 제품처럼 첫 읽기는 0원 조합만 있고, 포인트를 실어 부탁하면 그 조합을 더한다
      const whole = pointsKrw === TOTAL;
      const row = { pointsKrw, orderTotalKrw: TOTAL };
      const candidates = offer!.lastChoice!.candidates;
      show({
        ...{
          canPreview: true,
          canCommit: true,
          revision: 2,
          quantity,
          candidates,
        },
        ...{ candidateId: "c1", optionIds: body.optionIds },
        orderTotalKrw: TOTAL,
        conditions: {
          cards: [{ id: "k1" }],
          combinations: [
            { pointsKrw: 0, orderTotalKrw: TOTAL },
            ...(pointsKrw > 0 ? [whole ? row : { ...row, cardId: "k1" }] : []),
          ],
        },
      });
    } else if (name === "commit-choice") {
      const { pointsKrw, cardId } = request as (typeof chosen)[number];
      // 제품은 포인트로 모두 내면 카드를, 아니면 읽은 카드를 요구한다
      const { cards = [], combinations = [] } =
        offer!.lastChoice!.conditions ?? {};
      assert.equal(
        cardId,
        pointsKrw === TOTAL || combinations.length === 0
          ? undefined
          : cards[0]?.id,
      );
      chosen.push({ pointsKrw, ...(cardId && { cardId }) });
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
  /** 비서가 할 일을 보내는 일로 바꾼다. 처음 보낸 글이 일을 시작하고, 뒤의 글은 질문의 답이다. */
  const sending = (assistant: () => Promise<unknown>) => {
    let started = false;
    return async (text: string) => {
      sent.push(text);
      if (started) return returned.resolve(text);
      started = true;
      running = true;
      void assistant().finally(() => (running = false));
    };
  };
  return {
    ...{ owner, shop, alive, sending, say },
    ...{ calls, card, hands, engine, show, person, sent, chosen },
    /** 처음 몇 번 연 화면은 제품이 만료를 알아채지 못한다. */
    slow: (times: number) => (early = times),
    /** 로그인 값을 받고도 답이 끊긴다. 서버는 `reads` 번 읽힐 때까지 처리 중이고, 그 뒤 `then` 단계다. */
    lateLogin: (reads: number, then = "WORKING") => (late = { reads, then }),
    refuseStart: () => (refusing = true),
    holdBusy: (how?: typeof other) => (other = how),
    turnOff: () => (gone = true),
    async play(
      assistant: () => Promise<unknown>,
      over: Partial<Desk> = {},
      waits: Partial<typeof FAST> = {},
    ) {
      const send = sending(assistant);
      const acting = new Person(owner, shop, WANTED, situationOf(id));
      const desk = { owner, room: "방", alive, send, ...over };
      const times = { ...FAST, ...waits };
      const stopped = await ask(desk, acting, "사 줘", times);
      return {
        stopped,
        person: acting,
        differences: differences(situationOf(id), engine().counts()),
      };
    },
  };
}
