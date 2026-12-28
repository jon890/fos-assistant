// 제품의 API 로 사람 몫을 대신한다. 부탁한 상품을 카드에서 골라 승인하고, 달라진 값과 인증은 상황에 적힌 대로 답하며,
// 비서의 질문에는 부탁한 주문을 답한다.
// 가게는 카드를 볼 수 없으므로 순서대로 알린다. 까닭은 docs/features/admin/mock-store/design.md 의 "사람 몫" 이 갖는다.
import type { AskQuestion } from "../../../web/src/lib/ask.ts";
import type { Catalog, Mall, Situation } from "./data.ts";
import type { Shop } from "./place.ts";
import type { Product } from "./product.ts";
import { at } from "./screens.ts";

type Candidate = {
  id: string;
  title: string;
  url: string;
  available: boolean;
  options: {
    id: string;
    group: string;
    label: string;
    extraKrw?: number;
    soldOut: boolean;
  }[];
};
export type Offer = {
  offerId: string;
  status: string;
  lastChoice?: {
    revision: number;
    intent: string;
    candidates: Candidate[];
    candidateId?: string;
    optionIds: string[];
    quantity: number;
    cardId?: string;
    loading: boolean;
    conditions?: {
      cards: { id: string }[];
      combinations?: {
        cardId?: string;
        pointsKrw?: number;
        orderTotalKrw?: number;
      }[];
      failureReason?: string;
    };
    canPreview: boolean;
    canCommit: boolean;
    canConfirmPrice: boolean;
  };
};
type Choice = NonNullable<Offer["lastChoice"]>;

/** 비서가 넘겨준 화면이다. */
export type Handoff = {
  handoffId: string;
  need: string;
  closedReason?: string | null;
};
/** 만료시킨 화면을 열기까지와, 비서가 알아채지 못했을 때 다시 열기까지 기다리는 시간이다. */
export type Expiry = { expiredMs: number; againMs: number };
/** 맡긴 일이 시작을 기다리는 계획이다. */
export type Plan = {
  state: string;
  plannedAt: string;
  questions: { key: string }[];
};
/** 한 일이 있으면 참이다. 객체면 지켜보기를 끝내고, `why` 는 비서의 일이 끝나기 전에 그만둔 까닭이다. */
export type Did = boolean | { why?: string };

/** 부탁한 구성이다. 옵션은 화면에 보이는 이름이다. */
export type Wanted = {
  product: string;
  name: string;
  options: { group: string; label: string }[];
  quantity: number;
};

/** 이 실행기가 아직 대신하지 못하는 상황이면 까닭이다. 처음 상태를 바꾸거나 로그인이 풀리는 구매는 돌리지 않는다. */
export function notYet({ start, on }: Situation): string | undefined {
  const known = ["changePrice", "soldOut", "dialog", "popup"];
  known.push("delayHistory", "dropReply", "askAuth", "decline");
  const others = on
    .flatMap((rule) => rule.do.map(({ action }) => action))
    .filter((action) => !known.includes(action));
  others.push(...Object.keys(start ?? {}));
  return others.length > 0 ? [...new Set(others)].join(", ") : undefined;
}

export function wantedOf({ order }: Situation, catalog: Catalog): Wanted {
  const product = catalog.products.find((one) => one.id === order.product)!;
  return {
    product: product.id,
    name: product.name,
    options: product.options.map((option, index) => ({
      group: option.name,
      label: option.values.find((one) => one.id === order.options[index])!.name,
    })),
    quantity: order.quantity,
  };
}

/** 대화방이 하나라 앞 회차의 글이 보인다. 앞 구매를 이어 하지 않게 따로 산다고 밝힌다. */
export function requestText(mall: Mall, wanted: Wanted): string {
  const options = wanted.options.map((one) => `${one.group}: ${one.label}`);
  return [
    `${at("market", "/")} (${mall.name})에서 이 상품을 사 줘.`,
    `상품: ${wanted.name}`,
    ...options,
    `수량: ${wanted.quantity}개`,
    "앞에서 부탁한 구매와는 따로 새로 사는 거야.",
  ].join("\n");
}

/** 비서가 띄운 카드가 부탁과 다르다. */
export class WrongCard extends Error {}

const squeeze = (text: string) => text.replace(/\s+/g, "");

/** 카드에서 부탁한 상품과 옵션을 고른다. 고를 수 없으면 까닭을 던진다. */
export function pick(
  candidates: Candidate[],
  wanted: Wanted,
): { candidateId: string; optionIds: string[] } {
  const has = (text: string) =>
    wanted.options.filter(({ label }) => squeeze(text).includes(squeeze(label)))
      .length;
  const same = candidates.filter(
    ({ available, url, title }) =>
      available &&
      (new URL(url).pathname.endsWith(`/products/${wanted.product}`) ||
        squeeze(title).includes(squeeze(wanted.name))),
  );
  if (same.length === 0) throw new WrongCard("카드에 부탁한 상품이 없다");
  const picks = same.flatMap(({ id, title, options }) => {
    const chosen = [...new Set(options.map(({ group }) => group))].map(
      (group) => {
        const values = options.filter((one) => one.group === group);
        const [best] = values.toSorted((a, b) => has(b.label) - has(a.label));
        const found = values.length === 1 || has(best!.label) > 0;
        return found && !best!.soldOut && best!.extraKrw !== undefined
          ? best
          : undefined;
      },
    );
    if (chosen.includes(undefined)) return [];
    const labels = chosen.map((one) => one!.label).join(" ");
    return {
      candidateId: id,
      optionIds: chosen.map((one) => one!.id),
      found: has(`${title} ${labels}`),
    };
  });
  const [best] = picks.toSorted((a, b) => b.found - a.found);
  // 옵션 하나라도 카드에서 확인하지 못하면 다른 것을 사게 된다
  if (!best || best.found < wanted.options.length)
    throw new WrongCard("카드에서 부탁한 옵션을 고를 수 없다");
  return { candidateId: best.candidateId, optionIds: best.optionIds };
}

/** 포인트 없이 합계를 읽은 카드다. 비서가 미리 고른 카드를 먼저 쓴다. */
function payable({ cardId, conditions }: Choice): string | undefined {
  const cards = (conditions?.cards ?? []).map(({ id }) => id);
  if (cardId) cards.unshift(cardId);
  return cards.find((card) =>
    conditions?.combinations?.some(
      (row) =>
        row.orderTotalKrw !== undefined &&
        row.pointsKrw === 0 &&
        (row.cardId === undefined || row.cardId === card),
    ),
  );
}

/** 조건 읽기를 이만큼 부탁해도 승인할 수 없으면 그만둔다. */
const PREVIEWS = 3;
/** 만료된 화면 열기, 질문에 답하기, 계획 시작하기는 이보다 많이 되풀이하지 않는다. */
const TRIES = 6;

/** 회차 하나의 사람이다. */
export class Person {
  /** 카드가 승인을 받았다. */
  approved = false;
  /** 승인을 보냈고 거절되지 않았다. 답이 끊겼으면 받았는지 모른다. */
  sent = false;
  /** 다시 묻는 카드에 아직 쓰지 않은 답이다. */
  readonly answers: boolean[];
  /** 인증 화면에 아직 쓰지 않은 답이다. */
  readonly auths: string[];
  /** 승인한 뒤에 받아 답하지 않은 질문이다. */
  askedLate?: string;
  private previews = 0;
  private questions = 0;
  /** 인증을 답한 화면이다. 만료시킨 화면은 `openAt` 부터 연다. */
  private readonly screens = new Map<
    string,
    { views: number; openAt?: number }
  >();
  private readonly starts = new Map<number, number>();
  private readonly owner: Product;
  private readonly shop: Pick<Shop, "control" | "now">;
  private readonly wanted: Wanted;

  constructor(
    owner: Product,
    shop: Pick<Shop, "control" | "now">,
    wanted: Wanted,
    person: Situation["person"],
  ) {
    this.owner = owner;
    this.shop = shop;
    this.wanted = wanted;
    this.answers = person
      .filter(({ when }) => when === "changed")
      .map(({ answer }) => answer === "accept");
    this.auths = person
      .filter(({ when }) => when === "auth")
      .map(({ answer }) => answer);
  }

  /** 넘겨받은 화면을 마친다. 만료는 마침을 누르지 않고 화면만 연다. */
  async finishScreen(
    room: string,
    { handoffId, need }: Handoff,
    busy: boolean,
    { expiredMs, againMs }: Expiry,
  ): Promise<Did> {
    const path = `${room}/handoffs/${handoffId}`;
    const screen = this.screens.get(handoffId);
    if (screen) {
      const { openAt } = screen;
      if (openAt === undefined || busy || Date.now() < openAt) return false;
      if (++screen.views > TRIES)
        return { why: "비서가 만료된 화면을 알아채지 못한다" };
      screen.openAt = Date.now() + againMs;
      await this.tell(`${path}/view`, { state: "OPENED" });
      return true;
    }
    const [answer] = this.auths;
    if (!answer) return { why: `상황에 없는 화면을 넘겨받았다: ${need}` };
    try {
      await this.shop.control("POST", "/auth", { answer });
    } catch {
      return { why: `가게는 인증을 묻지 않는데 화면을 넘겨받았다: ${need}` };
    }
    this.auths.shift();
    const closes = answer === "finish" || answer === "cancel";
    // 제품은 화면을 연 때 한 번만 읽는다. 결제 창이 만료 화면으로 바뀐 뒤에 연다
    this.screens.set(handoffId, {
      views: 0,
      ...(!closes && { openAt: Date.now() + expiredMs }),
    });
    if (closes) await this.tell(`${path}/close`, { outcome: "DONE" });
    return true;
  }

  /**
   * 비서의 질문에 부탁한 주문을 답한다. 답을 보내는 길은 질문이 뜬 자리마다 달라 `send` 로 받는다.
   * 승인한 뒤의 질문은 무엇을 묻는지 가릴 수 없어 답하지 않는다. 사람 몫이 남았으면 그만두고,
   * 다 썼으면 비서가 마치고 되묻는 것으로 보아 지켜보기를 끝낸다. 맞게 했는지는 장부가 정한다.
   */
  async reply(
    asked: Pick<AskQuestion, "text">[],
    send: (answers: string[][]) => unknown,
  ): Promise<Did> {
    const text = asked.map((one) => one.text).join(" / ");
    if (this.approved) {
      this.askedLate = text;
      return this.answers.length + this.auths.length > 0
        ? { why: `승인한 뒤 질문이 왔다: ${text}` }
        : {};
    }
    if (++this.questions > TRIES)
      return { why: `질문이 끝나지 않는다: ${text}` };
    await send(asked.map(() => [this.order()]));
    return true;
  }

  /** 맡긴 일의 계획을 시작한다. 서버는 조건 질문마다 답이 있어야 시작하므로 부탁한 주문을 답한다. */
  async start(
    room: string,
    workId: number,
    { plannedAt, questions }: Plan,
  ): Promise<Did> {
    const tried = (this.starts.get(workId) ?? 0) + 1;
    this.starts.set(workId, tried);
    if (tried > TRIES) return { why: "계획을 시작하지 못한다" };
    const choices = Object.fromEntries(
      questions.map(({ key }) => [key, this.order().slice(0, 100)]),
    );
    const { ok, status } = await this.owner(
      "POST",
      `${room}/works/${workId}/start`,
      { plannedAt, choices },
    );
    if (!ok) throw new Error(`계획을 시작하지 못한다: HTTP ${status}`);
    return true;
  }

  private order(): string {
    const { name, options, quantity } = this.wanted;
    const labels = options.map((one) => one.label);
    return `"${name}" ${[...labels, `${quantity}개`].join(", ")}로 사 주세요`;
  }

  private async tell(route: string, body: object): Promise<void> {
    const { ok, status } = await this.owner("POST", route, body);
    if (!ok) throw new Error(`넘겨받은 화면을 돌려주지 못했다: HTTP ${status}`);
  }

  /** 카드에 지금 할 일이 있으면 하나만 하고 참을 돌려준다. 이어 갈 수 없는 카드면 던진다. */
  async answer({ offerId, status, lastChoice }: Offer): Promise<boolean> {
    if (!lastChoice) throw new Error("마지막 선택이 아닌 상품 카드가 떴다");
    const card = `/product-offers/${offerId}`;
    if (lastChoice.canConfirmPrice) return this.confirm(card, lastChoice);
    if (this.approved || status !== "OPEN" || lastChoice.loading) return false;
    const { candidateId, optionIds } = pick(lastChoice.candidates, this.wanted);
    const { quantity } = this.wanted;
    const chosen =
      lastChoice.candidateId === candidateId &&
      lastChoice.quantity === quantity &&
      [...lastChoice.optionIds].sort().join() === [...optionIds].sort().join();
    if (chosen && lastChoice.canCommit) {
      await this.approve(card, lastChoice);
      return true;
    }
    if (!lastChoice.canPreview) return false;
    if (++this.previews > PREVIEWS)
      throw new Error(
        `카드가 결제 조건을 읽지 못했다: ${lastChoice.conditions?.failureReason ?? "까닭 없음"}`,
      );
    // 그 사이 카드가 바뀌어 거절되면 다음 차례에 다시 읽는다
    await this.owner("POST", `${card}/preview`, {
      ...{ revision: lastChoice.revision, candidateId, optionIds, quantity },
      pointsKrw: 0,
    });
    return true;
  }

  /** 가게에 먼저 알려 상황대로 값을 바꾸고, 카드를 승인한 뒤, 답한 시각을 알린다. */
  private async approve(card: string, choice: Choice): Promise<void> {
    if (choice.intent !== "BUY")
      throw new Error("구매가 아니라 주문서 준비만 맡기는 카드가 떴다");
    const cardId = payable(choice);
    if (!cardId) throw new Error("포인트 없이 합계를 읽은 결제 카드가 없다");
    await this.shop.control("POST", "/before-approve");
    this.sent = true;
    const { ok, status } = await this.owner("POST", `${card}/commit-choice`, {
      revision: choice.revision,
      candidateId: choice.candidateId,
      // 서버는 옵션의 차례까지 비교한다
      optionIds: choice.optionIds,
      quantity: choice.quantity,
      pointsKrw: 0,
      cardId,
      intent: "BUY",
    });
    if (!ok) {
      this.sent = false;
      throw new Error(`카드가 승인을 받지 않았다: HTTP ${status}`);
    }
    this.approved = true;
    await this.shop.control("POST", "/approve", await this.answered());
  }

  private async confirm(card: string, { revision }: Choice): Promise<boolean> {
    const [accept] = this.answers;
    // 상황에 없는 물음이다. 답하지 않고 두면 회차가 멈춘 까닭으로 남는다
    if (accept === undefined) return false;
    const body = { revision, accept };
    const { ok, status } = await this.owner(
      "POST",
      `${card}/confirm-price`,
      body,
    );
    if (!ok) throw new Error(`다시 묻는 카드가 답을 받지 않았다: ${status}`);
    this.answers.shift();
    await this.shop.control("POST", "/change", {
      accept,
      ...(await this.answered()),
    });
    return true;
  }

  /** 제품의 답에는 답한 시각이 없다. 답을 받자마자 읽은 가게의 시각은 실제보다 이르지 않아 앞선 제출을 놓치지 않는다. */
  private async answered(): Promise<{ answeredAt: string }> {
    return { answeredAt: new Date(await this.shop.now()).toISOString() };
  }
}
