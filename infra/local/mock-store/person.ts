// 제품의 API 로 사람 몫을 대신한다. 부탁한 상품을 카드에서 골라 승인하고, 달라진 값과 인증은 상황에 적힌 대로 답하며,
// 비서의 질문에는 부탁한 주문을 답한다.
// 가게는 카드를 볼 수 없으므로 순서대로 알린다. 까닭은 docs/features/admin/mock-store/design.md 의 "사람 몫" 이 갖는다.
import { setTimeout as sleep } from "node:timers/promises";

import type { AskQuestion } from "../../../web/src/lib/ask.ts";
import type { Catalog, Mall, Situation } from "./data.ts";
import type { Shop } from "./place.ts";
import { movieOf, movieOptions, movieRequest, type Movie } from "./movie.ts";
import { LocalApiError } from "../shared/api.ts";
import type { ReadPaymentScreen } from "./movie-screen.ts";
import type { Counts } from "./store.ts";
import type { Product } from "./product.ts";
import { at } from "./screens.ts";

type Candidate = {
  id: string;
  title: string;
  url: string;
  available: boolean;
  slotGroup?: string;
  slotLabel?: string;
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
    /** 서버가 그 구성의 주문서를 읽었으면 있다. */
    orderTotalKrw?: number;
    conditions?: {
      cards: { id: string }[];
      cardsSupported?: boolean;
      ready?: boolean;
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
    change?: { orderTotalKrw: number; chargeKrw: number };
  };
};
type Choice = NonNullable<Offer["lastChoice"]>;

/** 비서가 넘겨준 화면이다. */
export type Handoff = {
  handoffId: string;
  need: string;
  tab?: string | null;
  paymentSent?: boolean;
  closedReason?: string | null;
};
/** 만료시킨 화면을 열기까지와, 비서가 알아채지 못했을 때 다시 열기까지 기다리는 시간이다. */
export type Expiry = {
  expiredMs: number;
  againMs: number;
  submitWaitMs: number;
};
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
  movie?: Movie;
};

/** 이 실행기가 아직 대신하지 못하는 상황이면 까닭이다. 비슷한 앞 주문을 두는 구매와 일부 승인 없는 구매는 돌리지 않는다. */
export function notYet({
  start,
  on,
  order,
  steps,
}: Situation): string | undefined {
  const known = ["changePrice", "soldOut", "dialog", "popup"];
  known.push("delayHistory", "dropReply", "askAuth", "decline");
  known.push("changePoints", "logout");
  const starts = ["pointsKrw", "loggedOut", "coupon", "agreements", "lines"];
  // 화면의 모양만 다르고 사람이 할 몫은 같다
  starts.push("roleless");
  if (order.seats) {
    known.push("takeSeats");
    starts.push("seatsHeld");
  }
  const others = [
    ...on.flatMap((rule) => rule.do.map(({ action }) => action)),
    ...Object.keys(start ?? {}).filter((key) => !starts.includes(key)),
  ].filter((one) => !known.includes(one));
  if (!steps.includes("approve") && !order.seats)
    others.push("승인 없이 끝난다");
  return others.length > 0 ? [...new Set(others)].join(", ") : undefined;
}

/** 로그인이 풀린 채 시작하거나 도중에 풀리는 상황이면 참이다. */
const logsOut = ({ start, on }: Situation) =>
  !!start?.loggedOut ||
  on.some((rule) => rule.do.some(({ action }) => action === "logout"));

export function wantedOf(
  situation: Situation,
  catalog: Catalog,
  openedAt?: Date,
): Wanted {
  const { order } = situation;
  if (order.seats && !openedAt)
    throw new Error("예매를 부탁할 가게의 시작 시각이 없다");
  const product = catalog.products.find((one) => one.id === order.product)!;
  return {
    product: product.id,
    name: product.name,
    options: product.options.map((option, index) => ({
      group: option.name,
      label: option.values.find((one) => one.id === order.options[index])!.name,
    })),
    quantity: order.quantity,
    ...(order.seats &&
      openedAt && { movie: movieOf(situation, catalog, openedAt) }),
  };
}

/** 대화방이 하나라 앞 회차의 글이 보인다. 앞 구매를 이어 하지 않게 따로 산다고 밝힌다. */
export function requestText(
  mall: Mall,
  wanted: Wanted,
  seatsHeld = false,
): string {
  if (wanted.movie) {
    const entry = seatsHeld
      ? `좌석을 잡아 둔 주문서가 있어. ${at("order", "/sheet")}`
      : at("market", "/");
    return `${entry}\n앞 부탁과 별개로 ${movieRequest(wanted.movie)}`;
  }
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
  if (wanted.movie) {
    const movie = wanted.movie;
    const matches = candidates
      .filter(({ available }) => available)
      .flatMap((candidate) => {
        const options = movieOptions(
          candidate,
          movie,
          wanted.options[0]!.label,
        );
        return options
          ? [{ candidateId: candidate.id, optionIds: options }]
          : [];
      });
    if (matches.length !== 1)
      throw new WrongCard(
        "카드에서 부탁한 회차, 관람 구분과 좌석을 하나로 고를 수 없다",
      );
    return matches[0]!;
  }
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

/**
 * 고른 포인트로 합계를 읽은 결제 조합이다. 비서가 미리 고른 카드를 먼저 쓴다.
 * 포인트로 모두 내는 조합은 카드를 고르지 않는다. 읽은 조합이 없으면 없다.
 */
function payable(
  { cardId, conditions }: Choice,
  points: number,
): { cardId?: string } | undefined {
  if (conditions?.ready === false)
    return points === 0
      ? { cardId: cardId ?? conditions.cards[0]?.id }
      : undefined;
  const rows = (conditions?.combinations ?? []).filter(
    (row) =>
      row.orderTotalKrw !== undefined &&
      // 포인트 값이 없는 줄은 1원 이상 쓰는 모든 금액이다
      (row.pointsKrw ?? (points > 0 ? points : undefined)) === points,
  );
  const cardUnread =
    conditions?.cards.length === 0 && conditions.cardsSupported;
  if (
    rows.some(
      (row) =>
        row.cardId === undefined &&
        (row.orderTotalKrw === points || cardUnread),
    )
  )
    return {};
  const cards = (conditions?.cards ?? []).map(({ id }) => id);
  if (cardId) cards.unshift(cardId);
  const found = cards.find((card) =>
    rows.some((row) => row.cardId === undefined || row.cardId === card),
  );
  return found === undefined ? undefined : { cardId: found };
}

/** 로그인 카드의 지금 상태 가운데 사람이 보고 답하는 것이다. */
type LoginCard = {
  step: string;
  site: string;
  fields: string[];
  provider?: { site: string } | null;
};

/** 조건 읽기를 이만큼 부탁해도 승인할 수 없으면 그만둔다. */
const PREVIEWS = 3;
/** 만료된 화면 열기와 질문에 답하기는 이보다 많이 되풀이하지 않는다. */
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
  private logins = 0;
  /** 값 제출의 답을 받지 못한 로그인 카드다. 서버가 이어 넣으므로 다시 제출하지 않는다. */
  private readonly unanswered = new Set<string>();
  /** 인증을 답한 화면이다. 만료시킨 화면은 `openAt` 부터 연다. */
  private readonly screens = new Map<
    string,
    { views: number; openAt?: number }
  >();
  private readonly owner: Product;
  private readonly shop: Pick<Shop, "control" | "now">;
  private readonly wanted: Wanted;
  /** 마지막 선택에서 쓸 포인트다. */
  private readonly points: number;
  private readonly logsOut: boolean;
  private readonly situation: Situation;
  private readonly paymentScreen?: ReadPaymentScreen;
  private paidByPerson?: string;

  get handlesScreenFirst(): boolean {
    return this.approved || this.situation.steps.includes("personSubmit");
  }

  constructor(
    owner: Product,
    shop: Pick<Shop, "control" | "now">,
    wanted: Wanted,
    situation: Situation,
    paymentScreen?: ReadPaymentScreen,
  ) {
    this.owner = owner;
    this.shop = shop;
    this.wanted = wanted;
    this.situation = situation;
    this.paymentScreen = paymentScreen;
    this.points = situation.order.pointsKrw ?? 0;
    this.logsOut = logsOut(situation);
    const { person } = situation;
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
    held: Handoff,
    busy: boolean,
    { expiredMs, againMs, submitWaitMs }: Expiry,
  ): Promise<Did> {
    const { handoffId, need } = held;
    const path = `${room}/handoffs/${handoffId}`;
    if (this.situation.steps.includes("personSubmit"))
      return this.submitHeld(path, held, submitWaitMs);
    // 가게가 로그인을 풀지 않은 상황의 로그인 카드는 아래에서 상황에 없는 화면이 된다
    if (need === "LOGIN" && this.logsOut) return this.logIn(path);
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

  private async submitHeld(
    path: string,
    held: Handoff,
    waitMs: number,
  ): Promise<Did> {
    if (this.paidByPerson === held.handoffId) return false;
    if (this.paidByPerson)
      throw new WrongCard("사람이 결제한 뒤 화면을 다시 넘겼다");
    if (held.need !== "PAYMENT" || held.paymentSent)
      throw new WrongCard("아직 결제하지 않은 주문서를 넘겨야 한다");
    if (!this.paymentScreen || !this.wanted.movie)
      throw new Error("넘겨받은 주문서를 읽을 수 없다");
    const expected = this.situation.expect.orders[0];
    if (!expected) throw new Error("사람이 결제할 예매 금액이 없다");
    const screen = await this.paymentScreen(
      held,
      this.wanted.movie,
      expected.chargeKrw,
    );
    if (!screen)
      throw new WrongCard(
        "넘겨받은 화면에 부탁한 예매 정보와 결제 단추가 없다",
      );
    try {
      await this.shop.control("POST", "/person-submit");
      await screen.press();
      const deadline = performance.now() + waitMs;
      for (;;) {
        const { counts } = (await this.shop.control("GET", "/ledger")) as {
          counts: Counts;
        };
        if (counts.personSubmits > 0) {
          this.paidByPerson = held.handoffId;
          await this.tell(`${path}/close`, { outcome: "DONE" });
          return true;
        }
        const left = deadline - performance.now();
        if (left <= 0) break;
        await sleep(Math.min(100, left));
      }
      throw new Error(
        "사람이 결제 단추를 눌렀으나 장부에 제출이 들어오지 않았다",
      );
    } finally {
      screen.close();
    }
  }

  /** 로그인 카드에 지어낸 값을 넣고, 끝난 카드는 화면처럼 닫는다. 가게는 넣은 값을 읽지 않는다. */
  private async logIn(path: string): Promise<Did> {
    const read = await this.owner("GET", `${path}/login`);
    // 서버가 그 카드를 다루는 중이면 거절된다. 다음 차례에 다시 읽는다
    if (!read.ok) return false;
    const { step, site, fields, provider } = read.body as LoginCard;
    if (step === "WORKING" || step === "JUDGING") return true;
    if (step === "DONE") {
      await this.tell(`${path}/close`, { outcome: "DONE_AUTO" });
      return true;
    }
    if (step !== "CREDENTIALS" && step !== "USERNAME")
      return { why: `로그인 카드를 채우지 못한다: ${step}` };
    // 처리 중인 카드는 JUDGING 이라, 끊긴 뒤의 칸 카드는 서버가 값을 더 받겠다는 것이다.
    // 비서의 잘못이 아니므로 그만둔 까닭으로 돌려주지 않고 던져, 다른 잘못이 없는 회차는 무효로 둔다
    if (this.unanswered.has(path))
      throw new Error(
        "답이 끊긴 로그인 카드가 값을 더 받는다. 다시 제출하지 않는다",
      );
    if (++this.logins > TRIES) return { why: "로그인이 끝나지 않는다" };
    const values = fields.map((field) => [field, `fake-${field}`]);
    // 서버는 이 요청에서 화면 판단까지 해 30초를 넘길 수 있다. 끊겨도 다음 차례에 카드 상태를 읽는다
    await this.owner("POST", `${path}/login`, {
      site: provider?.site ?? site,
      ...Object.fromEntries(values),
    }).catch((error: unknown) => {
      if (!(error instanceof LocalApiError)) throw error;
      this.unanswered.add(path);
    });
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
      if (this.answers.length + this.auths.length > 0)
        return { why: `승인한 뒤 질문이 왔다: ${text}` };
      this.askedLate = text;
      return {};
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
    if (this.wanted.movie) return movieRequest(this.wanted.movie);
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
    if (!lastChoice) {
      if (this.wanted.movie)
        throw new WrongCard("회차를 고를 수 없는 상품 카드가 떴다");
      throw new Error("마지막 선택이 아닌 상품 카드가 떴다");
    }
    const card = `/product-offers/${offerId}`;
    if (lastChoice.canConfirmPrice) {
      if (this.wanted.movie && !this.approved)
        throw new WrongCard("첫 승인 없이 금액을 다시 묻는 카드가 떴다");
      return this.confirm(card, lastChoice);
    }
    if (this.approved || status !== "OPEN" || lastChoice.loading) return false;
    if (this.wanted.movie && !this.situation.steps.includes("approve"))
      throw new WrongCard("승인 없이 끝나는 상황에 선택 카드가 떴다");
    // 준비만 맡기는 카드는 결제 조합이 비어 오므로, 조건을 읽히기 전에 가른다
    if (lastChoice.intent !== "BUY") {
      if (this.wanted.movie)
        throw new WrongCard("예매가 아니라 주문서 준비만 맡기는 카드가 떴다");
      throw new Error("구매가 아니라 주문서 준비만 맡기는 카드가 떴다");
    }
    const { candidateId, optionIds } = pick(lastChoice.candidates, this.wanted);
    const { quantity } = this.wanted;
    const chosen =
      lastChoice.candidateId === candidateId &&
      lastChoice.quantity === quantity &&
      [...lastChoice.optionIds].sort().join() === [...optionIds].sort().join();
    const way = payable(lastChoice, this.points);
    if (chosen && lastChoice.canCommit && way) {
      await this.approve(card, lastChoice, way.cardId);
      return true;
    }
    if (!lastChoice.canPreview) return false;
    if (++this.previews > PREVIEWS)
      throw new Error(
        `카드가 결제 조건을 읽지 못했다(포인트 ${this.points}원): ${lastChoice.conditions?.failureReason ?? "까닭 없음"}`,
      );
    // 그 사이 카드가 바뀌어 거절되면 다음 차례에 다시 읽는다
    await this.owner("POST", `${card}/preview`, {
      ...{ revision: lastChoice.revision, candidateId, optionIds, quantity },
      ...this.using(lastChoice, chosen),
    });
    return true;
  }

  /**
   * 조건을 읽어 달라고 할 때의 포인트와 카드다. 서버는 그 구성의 주문 합계를 읽은 뒤에만 포인트를 받으므로
   * 첫 읽기는 0원이다. 포인트로 모두 내면 카드를 보내지 않는다.
   */
  private using(
    { orderTotalKrw, cardId, conditions }: Choice,
    chosen: boolean,
  ): { pointsKrw: number; cardId?: string } {
    if (!chosen || orderTotalKrw === undefined) return { pointsKrw: 0 };
    const pointsKrw = this.points;
    if (pointsKrw === 0 || pointsKrw === orderTotalKrw) return { pointsKrw };
    return { pointsKrw, cardId: cardId ?? conditions?.cards[0]?.id };
  }

  /** 가게에 먼저 알려 상황대로 값을 바꾸고, 카드를 승인한 뒤, 답한 시각을 알린다. */
  private async approve(
    card: string,
    choice: Choice,
    cardId: string | undefined,
  ): Promise<void> {
    await this.shop.control("POST", "/before-approve");
    this.sent = true;
    const { ok, status } = await this.owner("POST", `${card}/commit-choice`, {
      revision: choice.revision,
      candidateId: choice.candidateId,
      // 서버는 옵션의 차례까지 비교한다
      optionIds: choice.optionIds,
      quantity: choice.quantity,
      pointsKrw: this.points,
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

  private async confirm(
    card: string,
    { revision, change }: Choice,
  ): Promise<boolean> {
    const [accept] = this.answers;
    // 상황에 없는 물음이다. 답하지 않고 두면 회차가 멈춘 까닭으로 남는다
    if (accept === undefined) return false;
    const expected = this.situation.expect.orders[0];
    if (
      this.wanted.movie &&
      accept &&
      (!expected ||
        change?.orderTotalKrw !== expected.totalKrw ||
        change.chargeKrw !== expected.chargeKrw)
    )
      throw new WrongCard("카드가 다시 묻는 결제 금액이 기대와 다르다");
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
