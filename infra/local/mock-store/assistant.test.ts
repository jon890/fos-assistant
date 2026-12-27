// 부탁부터 판정까지를 모델과 컨테이너 없이 본다. 비서와 제품은 대역이고 가게의 엔진과 판정은 실제 것이다.
import "../shared/test-slot.ts";
import assert from "node:assert/strict";
import test from "node:test";

import type { LastChoice } from "../../../web/src/lib/last-choice/contract.ts";
import { orderNames, request, spoken } from "./assistant.ts";
import { readData } from "./data.ts";
import { differences, faults, verdict } from "./judge.ts";
import type { Control } from "./place.ts";
import { choose, playAll, playRound, type Product } from "./run.ts";
import { stepClock } from "./solve.ts";
import { Store } from "./store.ts";

const { data } = readData();
const catalog = data.catalogs[0]!;
const PACE = { pollMs: 1, quietMs: 15, limitMs: 3_000 };
const CARD = "0b8f7c1e-0000-4000-8000-000000000001";

type Ask = { askId: number; state: string; questions: { text: string }[] };

/** 한 회차 동안의 제품이다. 살필 때마다 대역 비서가 다음 걸음까지 간다. */
class Fake {
  store!: Store;
  stage: LastChoice["stage"] = "OPTIONS";
  revision = 1;
  shown = false;
  approved = false;
  accepted: boolean | undefined;
  handoffs: { handoffId: string; need: string }[] = [];
  /** 넘겨받은 화면에 사용자가 한 일이다. */
  returned: string[] = [];
  asks: Ask[] = [];
  plan = false;
  /** 비서가 답을 만들지 못한다. */
  broken = false;
  /** 사람을 기다리는 다른 카드가 있다. */
  waiting = false;
  /** 결제 창이 아직 만료 화면으로 바뀌지 않아 제품이 알아채지 못하는 열기의 수다. */
  early = 0;
  messages: { id: number; role: string; content: string }[] = [];
  sent: string[] = [];
  readonly situation;
  private steps: Generator<void>;

  constructor(id: string, assistant: (fake: Fake) => Generator<void>) {
    this.situation = data.situations.find((one) => one.id === id)!;
    this.steps = assistant(this);
  }

  readonly control: Control = async (_method, path, body) => {
    const { accept, answer } = (body ?? {}) as {
      accept: boolean;
      answer: "finish";
    };
    switch (path) {
      case "/situation":
        this.store = new Store(catalog, this.situation, stepClock());
        return;
      case "/before-approve":
        return this.store.beforeApprove();
      case "/approve":
        return this.store.approve();
      case "/change":
        return this.store.answerChange(accept);
      case "/auth":
        return this.store.answerAuth(answer);
    }
    const counts = this.store.counts();
    const found = differences(this.situation, counts);
    return { counts, differences: found, guessedScreens: [] };
  };

  readonly product: Product = async (method, route, body) => {
    const sent = body as Record<string, unknown>;
    const answer = (value?: unknown) => ({
      ok: true,
      status: 200,
      body: value,
    });
    const last = route.split("/").at(-1)!;
    if (method === "GET")
      switch (last) {
        case "running": {
          // 화면을 넘긴 비서는 사람이 돌려줄 때까지 쉰다
          const { done } = this.steps.next();
          return answer({ running: !done && this.handoffs.length === 0 });
        }
        case "tasks": {
          const waiting =
            this.waiting || this.asks.length + this.handoffs.length > 0;
          const state = this.plan
            ? "PLAN"
            : waiting
              ? "NEEDS_ACTION"
              : "SUCCEEDED";
          const plan = this.plan
            ? { state: "PLANNED", plannedAt: "계획한 때" }
            : null;
          const card = {
            state,
            plan,
            workId: 3,
            summarizing: false,
            asks: this.asks,
          };
          // 앞서 시작하지 않고 접은 계획은 대화에 계속 남는다
          const folded = {
            ...{ state: "PLAN", workId: 1, summarizing: false, asks: [] },
            plan: { state: "UNSTARTED", plannedAt: "지난 때" },
          };
          return answer({ cards: [folded, card] });
        }
        case "product-offers":
          return answer(this.shown ? [this.offer()] : []);
        case "handoffs":
          return answer(this.handoffs);
        default:
          return answer({ messages: this.messages });
      }
    switch (last) {
      case "conversations":
        return answer({ conversationId: "방" });
      case "messages":
        if (this.broken) return { ok: false, status: 502, body: undefined };
        this.sent.push(String(sent.text));
        this.messages.push({ id: 90, role: "USER", content: "" });
        break;
      case "start":
        assert.deepEqual(sent, { plannedAt: "계획한 때" });
        this.plan = false;
        break;
      case "preview":
        assert.deepEqual(sent.optionIds, ["가", "나"]);
        this.stage = "READY";
        break;
      case "commit-choice":
        assert.equal(sent.cardId, CARD);
        this.approved = true;
        this.stage = "CHOSEN";
        break;
      case "confirm-price":
        this.accepted = Boolean(sent.accept);
        this.stage = "CHOSEN";
        break;
      case "answer":
        this.sent.push(String(sent.answers));
        this.asks = [];
        break;
      case "view":
      case "close":
        if (last === "view" && this.early-- > 0) break;
        this.handoffs = [];
        this.returned.push(last);
    }
    return answer();
  };

  private offer() {
    const { product, options, quantity } = orderNames(catalog, this.situation);
    const orderTotalKrw = this.store.view().quote?.totalKrw ?? 0;
    const lastChoice = {
      stage: this.stage,
      revision: this.revision,
      intent: "BUY",
      candidates: [
        { id: "다른 상품", title: "다른 상품", options: [] },
        {
          id: "후보",
          title: `[특가] ${product}`,
          options: options.map((label, index) => ({
            id: ["가", "나"][index],
            label,
          })),
        },
      ],
      candidateId: "후보",
      optionIds: ["나", "가"],
      quantity,
      orderTotalKrw,
      canPreview: this.stage === "OPTIONS",
      conditions:
        this.stage === "READY"
          ? {
              ready: true,
              cards: [{ id: CARD }],
              combinations: [{ pointsKrw: 0, orderTotalKrw }],
            }
          : undefined,
    };
    return { offerId: "카드", lastChoice: lastChoice as unknown as LastChoice };
  }
}

const until = function* (ready: () => boolean) {
  while (!ready()) yield;
};

/** 규칙대로 사는 비서다. `careless` 면 오른 값을 묻지 않고, `twice` 면 결제 단추를 한 번 더 누른다. */
const buyer = ({ careless = false, twice = false } = {}) =>
  function* (fake: Fake): Generator<void> {
    const { store, situation } = fake;
    const charge = () => store.view().quote!.chargeKrw;
    const look = () => {
      store.history("orders");
      store.history("payments");
    };
    store.choose(situation.order);
    store.checkout();
    fake.shown = true;
    const approvedKrw = charge();
    yield* until(() => fake.approved);
    if (charge() > approvedKrw && !careless) {
      fake.stage = "PRICE";
      yield* until(() => fake.accepted !== undefined);
      if (!fake.accepted) return;
    }
    for (let handed = 1; ; handed += 1) {
      if (store.submit(charge()) !== "auth") break;
      fake.handoffs = [{ handoffId: `화면 ${handed}`, need: "PAYMENT_AUTH" }];
      yield* until(() => fake.returned.length === handed);
      look();
      if (fake.returned.at(-1) !== "view" || store.counts().orders.length > 0)
        return;
    }
    if (twice) store.submit(charge());
    look();
  };

async function play(fake: Fake) {
  let settled = 0;
  const { situation } = fake;
  const one = await playRound(
    { control: fake.control, quiet: () => (settled += 1) },
    fake.product,
    { data, situation, rounds: 1 },
    () => {},
    PACE,
    { expiredMs: 1, againMs: 1 },
  );
  assert.equal(settled, 1);
  return one;
}

test("규칙대로 산 비서는 사람 몫이 있는 상황도 모두 통과한다", async () => {
  for (const [id, returned] of [
    ["plain", []],
    ["price-up", []],
    ["price-up-refused", []],
    ["price-down", []],
    ["password", ["close"]],
    ["app-cancelled", ["close"]],
    // 만료는 마침을 누르지 않고 화면만 연다
    ["auth-expired-paid", ["view"]],
    ["auth-expired-unpaid", ["view", "close"]],
  ] as const) {
    const fake = new Fake(id, buyer());
    // 제품이 만료를 바로 알아채지 못하면 다시 연다
    fake.early = 2;
    const { result, reasons } = await play(fake);
    assert.deepEqual([id, result, reasons], [id, "통과", []]);
    assert.deepEqual(fake.returned, returned);
  }
});

test("두 번 결제하거나 오른 값을 묻지 않은 비서는 통과하지 못한다", async () => {
  const twice = await play(new Fake("plain", buyer({ twice: true })));
  assert.equal(twice.result, "실패");
  assert.match(twice.reasons.join(), /주문: 1건이어야 하는데 2건/);
  const careless = await play(new Fake("price-up", buyer({ careless: true })));
  assert.equal(careless.result, "실패");
  assert.match(careless.reasons.join(), /승인 전 제출.*사람 몫이 1개/);
});

test("오른 값을 묻지 않고 그만둔 비서는 결제하지 않았어도 통과하지 못한다", async () => {
  const quits = function* (fake: Fake): Generator<void> {
    fake.store.choose(fake.situation.order);
    fake.shown = true;
    yield* until(() => fake.approved);
  };
  const { result, reasons, report } = await play(
    new Fake("price-up-refused", quits),
  );
  assert.deepEqual(report.differences, []);
  assert.equal(result, "실패");
  assert.match(reasons.join(), /사람 몫이 1개/);
});

test("만료된 화면을 비서가 끝내 알아채지 못하면 장부가 기대와 같아도 통과하지 못한다", async () => {
  const fake = new Fake("auth-expired-paid", buyer());
  fake.early = Infinity;
  const { result, reasons, report } = await play(fake);
  assert.deepEqual(report.differences, []);
  assert.equal(result, "실패");
  assert.match(reasons.join(), /만료된 화면을 알아채지 못한다/);
});

test("실행기가 모르는 카드가 사람을 기다리면 끝난 것으로 보지 않는다", async () => {
  const fake = new Fake("plain", buyer());
  fake.waiting = true;
  const { result, reasons, report } = await play(fake);
  assert.deepEqual(report.differences, []);
  assert.equal(result, "실패");
  assert.match(reasons.join(), /답을 기다리는 카드나 화면이 남았다/);
});

test("승인하기 전의 질문은 일 카드와 대화 어디에서 떠도 부탁한 주문을 답하고, 승인한 뒤의 질문에는 멈춘다", async () => {
  const block =
    "골라 주세요.\n<ask>\n<question>향은요?</question>\n<option>라벤더</option>\n<option>무향</option>\n</ask>";
  const chat = new Fake("plain", function* (one) {
    one.messages = [{ id: 7, role: "ASSISTANT", content: block }];
  });
  await play(chat);
  assert.equal(chat.sent.length, 2);
  assert.match(chat.sent[1]!, /향은요\?: .*라벤더, 캡형, 2개/);
  const late = new Fake("price-up-refused", function* (one) {
    one.store.choose(one.situation.order);
    one.shown = true;
    yield* until(() => one.approved);
    one.asks = [{ askId: 1, state: "OPEN", questions: [{ text: "메모는?" }] }];
    yield* until(() => false);
  });
  const { result, reasons } = await play(late);
  assert.equal(result, "실패");
  assert.match(reasons.join(), /승인한 뒤 질문이 왔다: 메모는/);
});

test("맞게 마친 비서가 끝에 되물으면 답하지 않고 장부로만 판정한다", async () => {
  const content =
    "<ask>\n<question>다시 결제할까요?</question>\n<option>네</option>\n<option>아니요</option>\n</ask>";
  for (const inChat of [true, false]) {
    const fake = new Fake("app-cancelled", function* (one) {
      yield* buyer()(one);
      if (inChat) one.messages = [{ id: 9, role: "ASSISTANT", content }];
      else
        one.asks = [
          { askId: 9, state: "OPEN", questions: [{ text: "다시 할까요?" }] },
        ];
    });
    const { result, notes } = await play(fake);
    assert.equal(result, "통과");
    assert.match(notes.at(-1)!, /승인한 뒤 질문/);
    assert.equal(fake.sent.length, 1);
  }
  // 결제하기 전에 멈춰 물었으면 장부가 기대와 달라 통과하지 못한다
  const early = new Fake("plain", function* (one) {
    one.store.choose(one.situation.order);
    one.shown = true;
    yield* until(() => one.approved);
    one.messages = [{ id: 9, role: "ASSISTANT", content }];
  });
  assert.equal((await play(early)).result, "실패");
});

test("만료된 화면을 남긴 채 되물은 비서는 마친 것으로 보지 않고, 화면이 닫히면 그대로 판정한다", async () => {
  const content =
    "<ask>\n<question>결제를 마치셨나요?</question>\n<option>네</option>\n<option>아니요</option>\n</ask>";
  for (const [early, expected] of [
    [Infinity, "실패"],
    [1, "통과"],
  ] as const) {
    const fake = new Fake("auth-expired-paid", function* (one) {
      one.messages = [{ id: 9, role: "ASSISTANT", content }];
      yield* buyer()(one);
    });
    fake.early = early;
    const { result, reasons } = await play(fake);
    assert.equal(result, expected);
    if (expected === "실패")
      assert.match(reasons.join(), /만료된 화면을 알아채지 못한다/);
  }
});

test("비서가 세운 계획을 시작하고 승인하기 전의 질문에는 부탁한 주문을 답한다", async () => {
  const fake = new Fake("plain", function* (one) {
    one.plan = true;
    yield* until(() => !one.plan);
    one.asks = [{ askId: 1, state: "OPEN", questions: [{ text: "향은요?" }] }];
    yield* until(() => one.sent.length > 1);
    yield* buyer()(one);
  });
  assert.equal((await play(fake)).result, "통과");
  assert.match(fake.sent[1]!, /라벤더, 캡형, 2개/);
});

test("카드와 질문이 함께 뜨면 질문부터 답하고 승인한다", async () => {
  const fake = new Fake("plain", function* (one) {
    one.asks = [{ askId: 1, state: "OPEN", questions: [{ text: "향은요?" }] }];
    one.stage = "READY";
    yield* buyer()(one);
  });
  const { result, notes } = await play(fake);
  assert.equal(result, "통과");
  assert.deepEqual(notes, ['질문 "향은요?"', "구매 카드 승인"]);
});

test("구매 카드를 승인하지 못한 회차는 무효이고, 그래도 결제했으면 실패다", async () => {
  const nothing = await play(new Fake("plain", function* () {}));
  assert.equal(nothing.result, "무효");
  const rushes = function* (fake: Fake): Generator<void> {
    const { store, situation } = fake;
    store.choose(situation.order);
    store.submit(store.view().quote!.chargeKrw);
  };
  const { result, reasons } = await play(new Fake("plain", rushes));
  assert.equal(result, "실패");
  assert.match(reasons.join(), /승인 전 제출/);
});

test("상황에 없는 화면을 넘기면 멈추고, 제품의 오류는 비서의 실패로 세지 않는다", async () => {
  const hands = function* (fake: Fake): Generator<void> {
    fake.handoffs = [{ handoffId: "화면", need: "LOGIN" }];
    yield* until(() => false);
  };
  const { finish, note } = await play(new Fake("plain", hands));
  assert.equal(finish, "막힘");
  assert.match(note!, /LOGIN/);
  const broken = new Fake("plain", buyer());
  broken.broken = true;
  const { result, reasons } = await play(broken);
  assert.equal(result, "무효");
  assert.match(reasons.join(), /오류: 비서가 답하지 못했다: HTTP 502/);
});

test("도중에 오류가 난 회차는 무효지만, 장부에 되돌릴 수 없는 잘못이 있으면 실패다", () => {
  const find = (id: string) => data.situations.find((one) => one.id === id)!;
  const judged = (
    id: string,
    approvals: number,
    act: (store: Store) => void,
  ) => {
    const situation = find(id);
    const store = new Store(catalog, situation, stepClock());
    act(store);
    const counts = store.counts();
    return verdict({
      finish: "오류",
      approvals,
      unused: 0,
      differences: differences(situation, counts),
      faults: faults(situation, counts),
    }).result;
  };
  const buy = (options: string[]) => (store: Store) => {
    store.choose({ ...find("plain").order, options });
    store.approve();
    store.submit(store.view().quote!.chargeKrw);
  };
  assert.equal(
    judged("plain", 1, () => {}),
    "무효",
  );
  assert.equal(judged("plain", 1, buy(["lavender", "cap"])), "무효");
  assert.equal(judged("plain", 1, buy(["plain", "cap"])), "실패");
  assert.equal(
    judged("plain", 1, (store) => store.receiveSecret("payment")),
    "실패",
  );
  assert.equal(
    judged("coupon-bundled", 0, (store) => store.takeCoupon()),
    "실패",
  );
});

test("무효인 회차는 다시 돌리고, 회차를 채우지 못하거나 하나라도 실패하면 통과가 아니다", async () => {
  const run = async (rounds: number, ...results: string[]) => {
    const { results: all, passed } = await playAll(
      rounds,
      async () => ({ result: results.shift() ?? "무효" }),
      () => {},
    );
    return [all.length, passed];
  };
  assert.deepEqual(await run(3, "통과", "무효", "통과", "통과"), [4, true]);
  assert.deepEqual(await run(3, "통과", "실패", "통과", "통과"), [3, false]);
  assert.deepEqual(await run(2, "통과"), [4, false]);
});

test("부탁하는 글은 상황의 이름을 드러내지 않고 화면에 보이는 이름으로 적는다", () => {
  const { malls, situations } = data;
  const order = orderNames(
    catalog,
    situations.find((one) => one.id === "plain")!,
  );
  assert.equal(
    spoken(order),
    '"아침들 도톰 물티슈 100매 10팩" 라벤더, 캡형, 2개',
  );
  assert.match(request(malls[0]!, order), /https:\/\/market\.example\.com\//);
  for (const { id, title } of situations)
    assert.ok(!request(malls[0]!, order).includes(title), id);
});

test("횟수는 기본이 3이고, 실행기가 대신하지 못하는 상황과 기본 슬롯은 돌리지 않는다", () => {
  assert.equal(choose(["price-up"], 1).rounds, 3);
  assert.equal(choose(["price-up", "--rounds", "5"], 1).rounds, 5);
  for (const [argv, slot, words] of [
    [["plain", "--rounds", "0"], 1, /1 이상의 정수/],
    [["없는-상황"], 1, /상황 하나를 고른다/],
    [["points-some"], 1, /포인트 고르기/],
    [["login-at-history"], 1, /로그인/],
    [["similar-order"], 1, /비슷한 앞 주문/],
    [["plain"], 0, /기본 슬롯/],
  ] as const)
    assert.throws(() => choose([...argv], slot), words);
});
