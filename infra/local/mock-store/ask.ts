// 비서에게 부탁하고 카드에 답하며 비서의 일이 끝나기를 기다린다. 통과인지는 정하지 않는다.
import { setTimeout as sleep } from "node:timers/promises";

import type { Offer, Person } from "./person.ts";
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
};

type Tasks = {
  cards: { state: string; summarizing: boolean }[];
  recheckAt?: string | null;
};

async function activity({ owner, room }: Desk) {
  const at = `/chat/conversations/${room}`;
  const turn = await read<{ running: boolean }>(owner, `${at}/running`);
  const { cards, recheckAt } = await read<Tasks>(owner, `${at}/tasks`);
  const busy = cards.some((one) => one.state === "RUNNING" || one.summarizing);
  if (turn.running || recheckAt || busy) return "working";
  const waits = cards.some(({ state }) =>
    ["NEEDS_ACTION", "PLAN"].includes(state),
  );
  return waits ? "waiting" : "done";
}

/** 비서의 일이 끝나기 전에 그만뒀으면 까닭을 돌려준다. 앞서 떠 있던 카드에는 답하지 않는다. */
export async function ask(
  desk: Desk,
  person: Person,
  text: string,
  waits: Partial<typeof WAITS> = {},
): Promise<string | undefined> {
  const { pollMs, settleMs, stuckMs, limitMs } = { ...WAITS, ...waits };
  const offers = () =>
    read<Offer[]>(
      desk.owner,
      `/chat/conversations/${desk.room}/product-offers`,
    );
  const old = new Set((await offers()).map((one) => one.offerId));
  let sending = true;
  let refused: unknown;
  void desk
    .send(text)
    .catch((error: unknown) => (refused = error))
    .finally(() => (sending = false));
  const deadline = Date.now() + limitMs;
  for (let last = Date.now(); ; await sleep(pollMs)) {
    if (refused) throw refused;
    await desk.alive();
    let acted = false;
    for (const offer of await offers())
      if (!old.has(offer.offerId) && (await person.answer(offer))) acted = true;
    const state = await activity(desk);
    const now = Date.now();
    if (acted || sending || state === "working") last = now;
    else if (state === "done" && now - last >= settleMs) return undefined;
    else if (state === "waiting" && now - last >= stuckMs)
      return "비서가 실행기가 모르는 사람 몫을 기다린다";
    if (now > deadline) return `${limitMs / 60_000}분 안에 끝나지 않았다`;
  }
}
