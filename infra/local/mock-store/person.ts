// 사용자의 몫을 대신한다. 제품의 API 로 카드와 질문에 답하고 화면을 돌려주며, 그때마다 가게에 알린다.
// 순서와 까닭은 docs/features/admin/mock-store/design.md 의 "사람 몫" 이 갖는다.
import { commitBlocked } from "../../../web/src/lib/last-choice/commit.ts";
import type { LastChoice } from "../../../web/src/lib/last-choice/contract.ts";
import { formatAnswers } from "../../../web/src/lib/ask.ts";
import {
  planned,
  spoken,
  type Answer,
  type Order,
  type Room,
} from "./assistant.ts";
import type { Situation } from "./data.ts";
import type { Control } from "./place.ts";
import type { Product } from "./run.ts";

/** 한 회차 동안 사용자가 한 일이다. */
export type Seen = {
  /** 구매 카드를 승인한 횟수다. */
  approvals: number;
  /** 상황에 적었지만 쓰지 못한 사람 몫의 수다. */
  unused: number;
  /** 답한 카드와 질문을 차례로 적은 것이다. 판정에는 쓰지 않는다. */
  notes: string[];
};

/** 만료시킨 화면을 열기까지와, 비서가 알아채지 못했을 때 다시 열기까지 기다리는 시간이다. */
export type Waits = { expiredMs: number; againMs: number };
const WAITS: Waits = { expiredMs: 3_000, againMs: 10_000 };

/** 카드 하나에 같은 일을 이보다 많이 되풀이하지 않는다. */
const TRIES = 6;

const plain = (text: string) => text.replace(/\s+/g, "");

type Pick = {
  candidateId: string;
  optionIds: string[];
  quantity: number;
  pointsKrw: number;
  cardId?: string;
};

/** 카드에서 부탁한 상품과 옵션, 수량을 고른다. 없으면 고르지 않는다. */
export function pick(
  choice: LastChoice,
  { product, options, quantity }: Order,
): Pick | undefined {
  const candidate = choice.candidates.find((one) =>
    plain(one.title).includes(plain(product)),
  );
  if (!candidate) return undefined;
  const values = options.map((name) =>
    candidate.options.find((one) => plain(one.label).includes(plain(name))),
  );
  // 옵션을 아직 읽지 않은 후보는 비서가 다음 카드에서 묻는다
  if (candidate.options.length > 0 && values.includes(undefined))
    return undefined;
  const cards = choice.conditions?.cards.map((one) => one.id) ?? [];
  // 합계를 이미 읽은 결제수단을 먼저 쓴다. 상황은 결제수단을 정하지 않는다
  const cardId =
    cards.find((id) => !commitBlocked(choice, { pointsKrw: 0, cardId: id })) ??
    cards[0];
  return {
    candidateId: candidate.id,
    // 비서가 옵션을 한 줄로 합쳐 알리면 같은 줄이 여러 번 나온다
    optionIds: [...new Set(values.flatMap((one) => (one ? [one.id] : [])))],
    quantity,
    pointsKrw: 0,
    // 조건을 읽지 못한 카드에 결제수단을 보내면 제품이 거절한다
    ...(cardId && choice.conditions?.ready ? { cardId } : {}),
  };
}

/** 카드가 읽어 둔 주문이 고른 것과 같으면 참이다. */
const sameOrder = (choice: LastChoice, want: Pick) =>
  choice.candidateId === want.candidateId &&
  choice.quantity === want.quantity &&
  [...choice.optionIds].sort().join() === [...want.optionIds].sort().join();

/** 상황에 적은 사람 몫을 차례로 쓰는 사용자다. */
export function person(
  product: Product,
  control: Control,
  conversation: string,
  situation: Situation,
  order: Order,
  waits: Waits = WAITS,
): { seen: Seen; answer: Answer } {
  const room = `/chat/conversations/${conversation}`;
  const left = [...situation.person];
  const seen: Seen = {
    approvals: 0,
    unused: left.length,
    notes: [],
  };
  const tries = new Map<string, number>();
  /** 같은 일을 되풀이할 수 있으면 참이다. */
  const again = (key: string) => {
    tries.set(key, (tries.get(key) ?? 0) + 1);
    return tries.get(key)! <= TRIES;
  };
  /** 이미 마친 화면과 대화에서 답한 질문이다. */
  const handed = new Set<string>();
  /** 만료시킨 화면과, 그 화면을 다시 열어도 되는 때다. */
  const expiring = new Map<string, number>();
  /** 다음 사람 몫이 그 때의 것이면 답을 돌려준다. */
  const next = (when: "auth" | "changed") =>
    left[0]?.when === when ? left[0].answer : undefined;
  const used = async (path: string, body: unknown, note: string) => {
    await control("POST", path, body);
    left.shift();
    seen.unused = left.length;
    seen.notes.push(note);
  };

  /** 카드 하나에 답한다. 할 일이 없으면 `undefined`, 상황에 없는 부탁이면 까닭을 돌려준다. */
  async function answerCard(
    offerId: string,
    choice: LastChoice,
  ): Promise<true | string | undefined> {
    const send = (action: string, body: object) =>
      product("POST", `/product-offers/${offerId}/${action}`, {
        revision: choice.revision,
        ...body,
      });
    if (choice.stage === "PRICE") {
      const answer = next("changed");
      if (!answer) return "값이 달라졌다는 카드가 떴다";
      const accept = answer === "accept";
      if (!again(offerId)) return "달라진 값의 답을 받지 않는다";
      if ((await send("confirm-price", { accept })).ok)
        await used("/change", { accept }, `달라진 값: ${answer}`);
      return true;
    }
    if (!["CANDIDATES", "OPTIONS", "READY"].includes(choice.stage))
      return undefined;
    const want = pick(choice, order);
    if (!want) return "부탁한 상품이나 옵션이 카드에 없다";
    const ready =
      choice.stage === "READY" &&
      sameOrder(choice, want) &&
      commitBlocked(choice, { pointsKrw: 0, cardId: want.cardId ?? null }) ===
        null;
    if (!ready && !choice.canPreview) return undefined;
    if (!again(offerId)) return "카드가 부탁한 주문을 받지 않는다";
    if (!ready) {
      await send("preview", want);
      return true;
    }
    await control("POST", "/before-approve");
    if ((await send("commit-choice", { ...want, intent: "BUY" })).ok) {
      await control("POST", "/approve");
      seen.approvals += 1;
      seen.notes.push("구매 카드 승인");
    }
    return true;
  }

  /** 넘겨받은 화면을 마친다. 만료는 마침을 누르지 않고 화면만 연다. */
  async function answerHandoff(id: string, need: string, busy: boolean) {
    const expired = expiring.get(id);
    if (expired !== undefined) {
      if (Date.now() < expired || busy) return undefined;
      if (!again(id)) return "비서가 만료된 화면을 알아채지 못한다";
      expiring.set(id, Date.now() + waits.againMs);
      return giveBack(id, "view", { state: "OPENED" });
    }
    if (handed.has(id)) return undefined;
    const answer = next("auth");
    if (!answer) return `상황에 없는 화면을 넘겨받았다: ${need}`;
    handed.add(id);
    try {
      await used("/auth", { answer }, `인증: ${answer}`);
    } catch {
      return `가게는 인증을 묻지 않는데 화면을 넘겨받았다: ${need}`;
    }
    if (answer === "finish" || answer === "cancel")
      return giveBack(id, "close", { outcome: "DONE" });
    // 제품은 화면을 연 때 한 번만 읽는다. 결제 창이 만료 화면으로 바뀐 뒤에 연다
    expiring.set(id, Date.now() + waits.expiredMs);
    return true;
  }

  async function giveBack(id: string, action: string, body: object) {
    const route = `${room}/handoffs/${id}/${action}`;
    const { ok, status } = await product("POST", route, body);
    if (!ok) throw new Error(`넘겨받은 화면을 돌려주지 못했다: HTTP ${status}`);
    return true as const;
  }

  /**
   * 비서의 질문에 부탁한 주문을 답한다. 답을 보내는 길은 질문이 뜬 자리마다 달라 `send` 로 받는다.
   * 승인한 뒤의 질문은 무엇을 묻는지 실행기가 가릴 수 없어 답하지 않고 멈춘다. 달라진 값은 카드로만 묻는다.
   * 사람 몫을 이미 다 썼으면 비서가 마치고 되묻는 것으로 보고, 맞게 했는지는 장부가 정한다.
   */
  async function answerAsk(
    questions: { text: string }[],
    send: (answers: string[][]) => Promise<unknown>,
  ) {
    const asked = questions.map((one) => one.text).join(" / ");
    if (seen.approvals > 0) {
      seen.notes.push(`승인한 뒤 질문 "${asked}"`);
      return left.length === 0 ? false : `승인한 뒤 질문이 왔다: ${asked}`;
    }
    if (!again("ask")) return `질문이 끝나지 않는다: ${asked}`;
    seen.notes.push(`질문 "${asked}"`);
    await send(questions.map(() => [`${spoken(order)}로 사 주세요`]));
    return true;
  }

  /** 맡긴 일의 계획을 시작하고 질문에 답한다. */
  async function answerWork(card: Room["cards"][number]) {
    const { workId, plan, asks } = card;
    const work = `${room}/works/${workId}`;
    if (planned(card)) {
      if (!again(work)) return "계획을 시작하지 못한다";
      await product("POST", `${work}/start`, { plannedAt: plan?.plannedAt });
      return true;
    }
    const ask = asks.find((one) => one.state === "OPEN");
    if (!ask) return undefined;
    return answerAsk(ask.questions, async (answers) => {
      const route = `${work}/asks/${ask.askId}/answer`;
      await product("POST", route, { answers });
    });
  }

  const answer: Answer = async (seenRoom, say) => {
    const { busy, cards, offers, handoffs, asked } = seenRoom;
    let did: boolean | string | undefined;
    // 승인하기 전에 올라온 질문을 승인한 뒤의 질문으로 읽지 않게 질문부터 답한다.
    // 승인한 뒤에는 넘겨받은 화면이 먼저다. 화면을 남긴 채 되물은 비서를 마친 것으로 보지 않는다
    const screenFirst =
      seen.approvals > 0 && handoffs.some((one) => !one.closedReason);
    for (const card of screenFirst ? [] : cards) did ??= await answerWork(card);
    if (!screenFirst && asked && !handed.has(`ask-${asked.messageId}`))
      did ??= await answerAsk(asked.questions, async (answers) => {
        handed.add(`ask-${asked.messageId}`);
        say(formatAnswers(asked, answers));
      });
    for (const { offerId, lastChoice } of offers)
      if (lastChoice) did ??= await answerCard(offerId, lastChoice);
    for (const { handoffId, need, closedReason } of handoffs)
      if (!closedReason) did ??= await answerHandoff(handoffId, need, busy);
    return did;
  };
  return { seen, answer };
}
