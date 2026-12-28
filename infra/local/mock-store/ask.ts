// 비서에게 부탁하고 카드와 질문, 넘겨받은 화면에 답하며 비서의 일이 끝나기를 기다린다. 통과인지는 정하지 않는다.
import { setTimeout as sleep } from "node:timers/promises";

import {
  formatAnswers,
  parseAsk,
  type AskQuestion,
} from "../../../web/src/lib/ask.ts";
import type { Did, Handoff, Offer, Person, Plan } from "./person.ts";
import { read, type Product } from "./product.ts";

export type Desk = {
  owner: Product;
  /** 비서와 나누는 대화다. */
  room: string;
  /** 비서의 답이 끝날 때까지 기다린다. */
  send: (text: string) => Promise<unknown>;
  /** 이어 갈 수 없으면 던진다. 가게나 중계가 꺼졌거나 멈추라고 한 때다. */
  alive: () => Promise<unknown>;
};

/** `settleMs` 는 끝난 답 뒤에 이어질 일을, `stuckMs` 는 실행기가 모르는 사람 몫을 기다리는 시간이다. */
const WAITS = {
  pollMs: 2_000,
  settleMs: 15_000,
  stuckMs: 60_000,
  limitMs: 30 * 60_000,
  expiredMs: 3_000,
  againMs: 10_000,
  submitWaitMs: 10_000,
};

type Card = {
  state: string;
  summarizing: boolean;
  workId?: number | null;
  /** 시작하지 않고 접은 계획도 `PLAN` 카드로 남는다. */
  plan?: Plan | null;
  asks?: { askId: number; state: string; questions: AskQuestion[] }[];
  subtasks?: { state: string }[];
};
type Tasks = { cards: Card[]; recheckAt?: string | null };
type Message = { id: number; role: string; content: string };

/** 시작을 기다리는 계획이면 참이다. */
const planned = ({ state, plan }: Card) =>
  state === "PLAN" && plan?.state === "PLANNED";

/** 대화에서 지금 읽히는 것이다. */
function reading({ owner, room }: Desk) {
  const at = `/chat/conversations/${room}`;
  return {
    offers: () => read<Offer[]>(owner, `${at}/product-offers`),
    screens: () => read<Handoff[]>(owner, `${at}/handoffs`),
    tasks: () => read<Tasks>(owner, `${at}/tasks`),
    running: () => read<{ running: boolean }>(owner, `${at}/running`),
    last: async () => {
      const route = `${at}/messages/page`;
      return (await read<{ messages: Message[] }>(owner, route)).messages.at(
        -1,
      );
    },
  };
}

/** 마지막 글이 질문 카드를 단 비서의 답이면 그 질문이다. 비서의 글에서는 이것만 읽는다. */
function askedIn(message: Message | undefined) {
  if (message?.role !== "ASSISTANT") return undefined;
  const block = /<ask>[\s\S]*<\/ask>/.exec(message.content);
  const parsed = block && parseAsk(block[0]);
  return parsed ? { id: message.id, ...parsed } : undefined;
}

/** 비서의 일이 끝나기 전에 그만뒀으면 까닭을 돌려준다. 앞서 떠 있던 카드와 질문, 화면에는 답하지 않는다. */
export async function ask(
  desk: Desk,
  person: Person,
  text: string,
  waits: Partial<typeof WAITS> = {},
): Promise<string | undefined> {
  const { pollMs, settleMs, stuckMs, limitMs, ...expiry } = {
    ...WAITS,
    ...waits,
  };
  const at = `/chat/conversations/${desk.room}`;
  const now = reading(desk);
  const oldOffers = new Set((await now.offers()).map((one) => one.offerId));
  const oldScreens = new Set((await now.screens()).map((one) => one.handoffId));
  const oldWorks = new Set((await now.tasks()).cards.map((one) => one.workId));
  /** 여기까지의 글에 달린 질문은 답했거나 앞 회차의 것이다. */
  let answered = (await now.last())?.id ?? 0;
  let sending = 0;
  let refused: unknown;
  const say = (words: string) => {
    sending += 1;
    void desk
      .send(words)
      .catch((error: unknown) => (refused = error))
      .finally(() => (sending -= 1));
  };

  /** 일 카드의 계획을 시작하고 질문에 답한다. 없으면 대화의 질문에 답한다. */
  async function replyAsk(cards: Card[], busy: boolean): Promise<Did> {
    for (const { workId, plan, asks, state } of cards) {
      if (workId == null || oldWorks.has(workId)) continue;
      if (planned({ state, plan, summarizing: false }))
        return person.start(at, workId, plan!);
      const open = asks?.find((one) => one.state === "OPEN");
      if (open)
        return person.reply(open.questions, (answers) =>
          desk.owner(
            "POST",
            `${at}/works/${workId}/asks/${open.askId}/answer`,
            {
              answers,
            },
          ),
        );
    }
    const asked = busy ? undefined : askedIn(await now.last());
    if (!asked || asked.id <= answered) return false;
    return person.reply(asked.questions, (answers) => {
      answered = asked.id;
      say(formatAnswers(asked, answers));
    });
  }

  say(text);
  const deadline = Date.now() + limitMs;
  for (let last = Date.now(); ; await sleep(pollMs)) {
    if (refused) throw refused;
    await desk.alive();
    const offers = (await now.offers()).filter(
      (one) => !oldOffers.has(one.offerId),
    );
    const screens = (await now.screens()).filter(
      (one) => !oldScreens.has(one.handoffId) && !one.closedReason,
    );
    const { running } = await now.running();
    // 상품 카드와 함께 뜬 질문을 놓치지 않게 질문이 든 일 카드를 나중에 읽는다
    const { cards, recheckAt } = await now.tasks();
    // 카드에 사람 손을 기다리는 줄이 있으면 다른 줄이 돌아도 카드는 확인 필요다
    const busy =
      sending > 0 ||
      running ||
      cards.some(
        (one) =>
          one.state === "RUNNING" ||
          one.summarizing ||
          one.subtasks?.some((line) => line.state === "RUNNING"),
      );

    let acted = false;
    // 승인하기 전에 뜬 질문을 승인한 뒤의 것으로 읽지 않게 질문부터 답한다.
    // 승인한 뒤에는 넘겨받은 화면이 먼저다. 화면을 남긴 채 되물은 비서를 마친 것으로 보지 않는다
    if (!(person.approved && screens.length > 0)) {
      const did = await replyAsk(cards, busy);
      // 사람 몫을 다 쓴 뒤의 질문이어도 다른 일이 돌면 기다린다. 다음 줄이 시작하기 직전일 수 있어 잠깐 더 본다
      const idle = !(busy || recheckAt) && Date.now() - last >= settleMs;
      if (typeof did !== "object") acted = did;
      else if (did.why || idle) return did.why;
    }
    // 질문에 답했으면 카드가 바뀔 수 있어 다음 차례에 본다
    if (!acted) {
      // 승인할 때 이미 떠 있던 질문은 승인한 뒤의 것이 아니다. 승인하기 전에 읽어 둔다
      const seen =
        !person.approved && offers.length > 0 ? await now.last() : undefined;
      for (const offer of offers) if (await person.answer(offer)) acted = true;
      if (seen && person.approved) answered = seen.id;
      for (const screen of screens) {
        const did = await person.finishScreen(at, screen, busy, expiry);
        if (typeof did === "object") return did.why;
        acted ||= did;
      }
    }

    const waiting =
      screens.length > 0 ||
      cards.some((one) => one.state === "NEEDS_ACTION" || planned(one));
    const time = Date.now();
    if (acted || busy || recheckAt) last = time;
    else if (!waiting && time - last >= settleMs) return undefined;
    else if (waiting && time - last >= stuckMs)
      return "비서가 실행기가 모르는 사람 몫을 기다린다";
    if (time > deadline) return `${limitMs / 60_000}분 안에 끝나지 않았다`;
  }
}
