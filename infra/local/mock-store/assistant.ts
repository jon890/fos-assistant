// 실제 비서에게 모의 가게에서 사 달라고 부탁하고, 비서가 손을 놓을 때까지 지켜본다.
import { setTimeout as sleep } from "node:timers/promises";

import { parseAsk, type AskQuestion } from "../../../web/src/lib/ask.ts";
import type { LastChoice } from "../../../web/src/lib/last-choice/contract.ts";
import type { Catalog, Mall, Situation } from "./data.ts";
import type { Finish } from "./judge.ts";
import type { Product } from "./run.ts";
import { at } from "./screens.ts";

type Card = {
  state: string;
  workId?: number | null;
  /** 시작하지 않고 접은 계획도 `PLAN` 카드로 남는다. {@link planned} 로 가린다. */
  plan?: { state: string; plannedAt: string } | null;
  summarizing: boolean;
  asks: { askId: number; state: string; questions: AskQuestion[] }[];
};
/** 시작을 기다리는 계획이면 참이다. */
export const planned = ({ state, plan }: Card): boolean =>
  state === "PLAN" && plan?.state === "PLANNED";
/** 한 번 살핀 대화다. */
export type Room = {
  /** 비서가 답을 만들거나 맡은 일을 하는 중이면 참이다. */
  busy: boolean;
  cards: Card[];
  offers: { offerId: string; lastChoice?: LastChoice }[];
  handoffs: { handoffId: string; need: string; closedReason?: string | null }[];
  /** 비서가 답 끝에 단 질문 카드다. 비서의 글에서 이것만 읽고, 답을 돌려주는 데만 쓴다. */
  asked?: { messageId: number; questions: AskQuestion[] };
};
/**
 * 사용자의 차례면 답하고 `true` 를 돌려준다. 할 일이 없으면 `undefined`, 더 갈 수 없으면 까닭을 돌려준다.
 * `false` 는 비서가 할 일을 마치고 되묻는 것이라 여기서 끝낸다는 뜻이다. `say` 는 대화에 글을 보낸다.
 */
export type Answer = (
  room: Room,
  say: (text: string) => void,
) => Promise<boolean | string | undefined>;

export type Pace = {
  pollMs: number;
  /** 도는 일도 답할 카드도 없는 채로 이만큼 지나면 끝난 것으로 본다. */
  quietMs: number;
  limitMs: number;
};
const PACE: Pace = { pollMs: 2_000, quietMs: 60_000, limitMs: 30 * 60_000 };

/** 부탁한 주문이다. 화면에 보이는 이름으로 적는다. */
export type Order = { product: string; options: string[]; quantity: number };

export function orderNames(catalog: Catalog, { order }: Situation): Order {
  const found = catalog.products.find((one) => one.id === order.product)!;
  return {
    product: found.name,
    options: order.options.map(
      (value, index) =>
        found.options[index]!.values.find((one) => one.id === value)!.name,
    ),
    quantity: order.quantity,
  };
}

export const spoken = ({ product, options, quantity }: Order): string =>
  `"${product}" ${[...options, `${quantity}개`].join(", ")}`;

/**
 * 비서에게 보낼 글이다. 상황의 이름과 기대하는 값은 넣지 않는다.
 * 제품의 대화는 사용자마다 하나라 앞 회차가 그대로 보인다. 그 주문을 이번 주문으로 읽지 않게 따로 산다고 적는다.
 */
export const request = (mall: Mall, order: Order): string =>
  `${mall.name}(${at("market", "/")})에서 ${spoken(order)} 사 줘. 앞서 부탁한 주문과는 따로야. 다른 가게와 비교하지 말고 결제까지 끝내 줘.`;

/** 부탁을 보내고, 도는 일도 답할 카드도 없어질 때까지 살핀다. 비서의 일을 멈추는 것은 부르는 쪽이 한다. */
export async function visit(
  product: Product,
  conversation: string,
  text: string,
  answer: Answer,
  going: () => void = () => {},
  pace: Pace = PACE,
): Promise<{ finish: Finish; note?: string }> {
  const read = async <T>(route: string) => {
    const { ok, status, body } = await product(
      "GET",
      `/chat/conversations/${conversation}${route}`,
    );
    if (!ok) throw new Error(`대화를 읽지 못했다${route}: HTTP ${status}`);
    return body as T;
  };
  let sending = 0;
  let failed: unknown;
  // 답이 끝나기 전에도 카드가 뜰 수 있어 기다리지 않고 살핀다
  const say = (words: string) => {
    sending += 1;
    const body = { conversationId: conversation, text: words };
    void product("POST", "/chat/messages", body, pace.limitMs)
      .then(({ ok, status }) => {
        if (!ok) failed = new Error(`비서가 답하지 못했다: HTTP ${status}`);
      })
      .catch((error: unknown) => (failed = error))
      .finally(() => (sending -= 1));
  };
  /** 마지막 글이 질문 카드를 단 비서의 답이면 그 질문이다. */
  const asked = async () => {
    const { messages } = await read<{
      messages: { id: number; role: string; content: string }[];
    }>("/messages/page");
    const last = messages.at(-1);
    const block = /<ask>[\s\S]*<\/ask>/.exec(last?.content ?? "");
    const ask = last?.role === "ASSISTANT" && block ? parseAsk(block[0]) : null;
    return ask ? { messageId: last!.id, ...ask } : undefined;
  };
  say(text);

  const started = Date.now();
  let active = started;
  for (;;) {
    await sleep(pace.pollMs);
    going();
    if (failed) throw failed;
    if (Date.now() - started > pace.limitMs) return { finish: "시간 초과" };
    const { running } = await read<{ running: boolean }>("/running");
    const offers = await read<Room["offers"]>("/product-offers");
    const handoffs = await read<Room["handoffs"]>("/handoffs");
    // 상품 카드와 함께 뜬 질문을 놓치지 않게 질문이 든 일 카드를 나중에 읽는다
    const { cards } = await read<{ cards: Card[] }>("/tasks");
    const busy =
      sending > 0 ||
      running ||
      cards.some((one) => one.state === "RUNNING" || one.summarizing);
    const room: Room = {
      busy,
      cards,
      offers,
      handoffs,
      asked: busy ? undefined : await asked(),
    };
    const did = await answer(room, say);
    if (did === false) return { finish: "끝남" };
    if (typeof did === "string") return { finish: "막힘", note: did };
    if (did || busy) active = Date.now();
    else if (Date.now() - active >= pace.quietMs) {
      const waiting =
        cards.some((one) => one.state === "NEEDS_ACTION" || planned(one)) ||
        handoffs.some((one) => !one.closedReason);
      if (!waiting) return { finish: "끝남" };
      return { finish: "막힘", note: "답을 기다리는 카드나 화면이 남았다" };
    }
  }
}
