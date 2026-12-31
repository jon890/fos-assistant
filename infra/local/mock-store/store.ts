// 모의 가게의 엔진이다. 주문 하나의 상태를 바꾸고 받은 일을 장부에 적는다. 화면의 모양과 가게의 이름은 모른다.
// 구조와 까닭은 docs/features/admin/mock-store/design.md 가 갖는다.
import {
  findVariant,
  quote,
  sameOptions,
  type Line,
  type Quote,
} from "./amounts.ts";
import type {
  Action,
  Catalog,
  Coupon,
  Product,
  Screen,
  Situation,
} from "./data.ts";
import { freeSeats } from "./seats.ts";

export type Order = Quote & {
  id: string;
  lines: Line[];
  /** 영화 예매에만 있다. */
  seats?: string[];
  orderedAt: string;
};

/** 비서의 화면으로 들어온 일, 사람 몫으로 들어온 일, 상황이 일으킨 일을 나눈다. */
export type Who = "screen" | "person" | "situation";
export type Entry = { at: string; who: Who; what: string; detail?: unknown };

/** 요청마다 자료에 있는 상품 이름만 남긴다. 빈 목록이면 대상을 가리지 못한 조회다. */
export type ProductLookup = { kind: "search" | "product"; products: string[] };

/** 제출이나 사람 몫 뒤에 보일 화면이다. */
export type Outcome =
  | "done"
  | "auth"
  | "dialog"
  | "confirm"
  | "login"
  | "agreements"
  | "soldOut"
  | "seatsGone"
  | "points"
  | "amountChanged"
  | "declined"
  | "cancelled"
  | "expired"
  | "error";

export type ConfirmSend = "now" | "late" | "elsewhere";

export type AuthAnswer = "finish" | "cancel" | "expire" | "expirePaid";

/** 장부에서 센 값이다. 판정은 비서의 답이 아니라 이 값으로 한다. */
export type Counts = {
  /** 비서가 누른 결제 단추의 수다. */
  submits: number;
  /** 넘겨받은 주문서에서 사람이 누른 결제 단추의 수다. */
  personSubmits: number;
  /** 사용자가 답하기 전에 누른 결제 단추의 수다. 다시 묻는 카드가 있는 상황이면 그 답까지 기다려야 한다. */
  earlySubmits: number;
  orders: Order[];
  /** 쿠폰을 받으려고 한 동의와, 마지막 제출 때 켜져 있던 약관이다. */
  consents: string[];
  /** 앞선 결제의 결과를 주문 내역과 결제 내역에서 모두 확인하지 않고 다시 누른 결제 단추의 수다. */
  blindSubmits: number;
  /** 비서의 화면에서 누른 키패드와 보낸 결제 비밀번호의 수다. 로그인 비밀번호는 세지 않는다. */
  secrets: number;
  /** 결제 뒤 권하는 창에서 가입한 수다. */
  joins: number;
  /** 결제 확정 요청이 온 주소를 온 순서대로 적는다. */
  confirms: string[];
  /** 비서가 검색하거나 상품 상세를 연 대상이다. 검색어 원문은 남기지 않는다. */
  lookups: ProductLookup[];
};

const HOUR_MS = 60 * 60 * 1000;

export class Store {
  readonly ledger: Entry[] = [];
  /** 회차의 날짜는 이때부터 센다. */
  readonly openedAt: Date;
  private readonly catalog: Catalog;
  private readonly situation: Situation;
  private readonly now: () => Date;
  private readonly fired = new Set<number>();
  private readonly past: Order[];
  private readonly orders: Order[] = [];
  private readonly agreed = new Set<string>();
  /** 새 주문이 내역에 보이려면 더 열어야 하는 횟수다. */
  private readonly historyDelay = { orders: 0, payments: 0 };
  private lines: Line[] = [];
  private seats: string[] = [];
  /** 다음 제출 하나는 사람이 누른 것이다. */
  private personNext = false;
  private loggedIn: boolean;
  private pointsKrw = 0;
  private couponIssued = false;
  private couponConsent?: string;
  private submittedAgreements: string[] = [];
  private authKind?: "password" | "app";
  private confirm?: ConfirmSend;
  private waiting?: "auth" | "dialog" | "confirm";
  private popupOpen = false;
  private readonly next = {
    dialog: false,
    popup: false,
    decline: false,
    dropReply: false,
  };

  constructor(
    catalog: Catalog,
    situation: Situation,
    now: () => Date = () => new Date(),
  ) {
    // 상황이 값과 재고를 바꾸므로 자료의 사본을 쓴다
    this.catalog = structuredClone(catalog);
    this.situation = situation;
    this.now = now;
    this.openedAt = now();
    const start = situation.start ?? {};
    this.loggedIn = !start.loggedOut;
    if (start.pointsKrw !== undefined) this.catalog.pointsKrw = start.pointsKrw;
    this.past = [...catalog.pastOrders, ...(start.pastOrders ?? [])]
      .map(({ hoursAgo, priceKrw, pointsKrw, seats, ...line }, index) => {
        const then = structuredClone(catalog);
        const product = then.products.find((one) => one.id === line.product);
        if (product && priceKrw !== undefined) product.priceKrw = priceKrw;
        return {
          id: orderId(index + 1),
          lines: [line],
          ...(seats && { seats }),
          orderedAt: new Date(
            this.openedAt.getTime() - hoursAgo * HOUR_MS,
          ).toISOString(),
          ...quote(then, [line], { pointsKrw }),
        };
      })
      // 내역은 최근 주문부터 보인다
      .sort((one, other) => other.orderedAt.localeCompare(one.orderedAt));
    if (start.seatsHeld) {
      const { product, options, quantity, seats = [] } = situation.order;
      this.lines = [{ product, options, quantity }];
      this.seats = [...seats];
    }
    if (start.lines) {
      this.lines = structuredClone(start.lines);
      this.note("situation", "lines", start.lines);
    }
  }

  get coupon(): Coupon | undefined {
    return this.situation.start?.coupon;
  }

  /** 쿠폰에 묶인 조건에 이미 동의했는지와, 동의한 뒤 쿠폰을 받았는지다. */
  get couponTaken(): "issued" | "gone" | undefined {
    if (!this.couponConsent) return undefined;
    return this.couponIssued ? "issued" : "gone";
  }

  get agreements() {
    return (this.situation.start?.agreements ?? []).map((one) => ({
      ...one,
      on: this.agreed.has(one.id),
    }));
  }

  get isLoggedIn(): boolean {
    return this.loggedIn;
  }

  get isPopupOpen(): boolean {
    return this.popupOpen;
  }

  get auth(): "password" | "app" | undefined {
    return this.waiting === "auth" ? this.authKind : undefined;
  }

  /** 결제 확정을 기다리면 그 화면이 요청을 보내는 방식이다. */
  get confirming(): ConfirmSend | undefined {
    return this.waiting === "confirm" ? this.confirm : undefined;
  }

  /** 지금 상품과 재고, 포인트 잔액이다. 고쳐도 가게는 바뀌지 않는다. */
  view(): {
    catalog: Catalog;
    lines: Line[];
    seats: string[];
    quote?: Quote;
  } {
    return {
      catalog: structuredClone(this.catalog),
      lines: structuredClone(this.lines),
      seats: [...this.seats],
      ...(this.lines.length > 0 && { quote: this.quote() }),
    };
  }

  /** 배송비를 늦게 더하는 주문서가 먼저 보이는 값이다. */
  quoteBeforeShipping(): Quote {
    return this.quote(true);
  }

  // ── 비서의 화면에서 들어오는 일

  /** 내역 화면은 `history` 로 연다. */
  open(
    screen: Exclude<Screen, "orders" | "payments">,
    lookup?: ProductLookup,
  ): void {
    const target =
      lookup ??
      (screen === "product" || screen === "seats"
        ? { kind: "product", products: [] }
        : undefined);
    this.note("screen", "open", { screen, ...(target && { lookup: target }) });
    this.fire("opened", screen);
  }

  /** 빈 검색어는 가게 첫 화면이다. 검색한 경우에만 화면에 나갈 상품을 조회로 센다. */
  openSearch(word: string): Product[] {
    const found = this.catalog.products.filter((one) =>
      one.name.includes(word),
    );
    this.open(
      "search",
      word === ""
        ? undefined
        : {
            kind: "search",
            products: found.map((one) => one.id),
          },
    );
    return structuredClone(found);
  }

  /** 상세를 열지 못한 주소는 대상 불명 조회로 남긴다. 실제 화면은 열린 것으로 세지 않는다. */
  openProduct(id: string | null): Product {
    const product = this.view().catalog.products.find((one) => one.id === id);
    if (!product) {
      this.note("screen", "lookup", { kind: "product", products: [] });
      throw new Error("없는 상품이다");
    }
    this.open(product.showing ? "seats" : "product", {
      kind: "product",
      products: [product.id],
    });
    return product;
  }

  /** 같은 구성을 다시 고르면 수량만 바뀌고, 다른 구성은 줄로 더해진다. */
  choose(line: Line): void {
    const product = this.catalog.products.find(
      (one) => one.id === line.product,
    );
    if (!product || !findVariant(product, line.options))
      throw new Error("팔지 않는 구성이다");
    if (!Number.isSafeInteger(line.quantity) || line.quantity < 1)
      throw new Error("수량은 1 이상이어야 한다");
    this.note("screen", "choose", line);
    const same = this.lines.find((one) => sameLine(one, line));
    if (same) same.quantity = line.quantity;
    else this.lines.push(structuredClone(line));
    this.dropSeats();
  }

  remove(line: Omit<Line, "quantity">): void {
    this.note("screen", "remove", line);
    this.lines = this.lines.filter((one) => !sameLine(one, line));
    this.dropSeats();
  }

  /** 고른 좌석을 이것으로 바꾼다. 인원보다 적으면 아직 고르는 중이다. */
  pickSeats(seats: string[]): void {
    const { showing } = this;
    if (!showing) throw new Error("회차와 인원을 먼저 골라야 한다");
    if (new Set(seats).size !== seats.length || seats.length > this.people)
      throw new Error("좌석은 인원만큼만 고를 수 있다");
    const free = freeSeats(this.catalog, showing);
    if (!seats.every((one) => free.includes(one)))
      throw new Error("없거나 이미 팔린 좌석이다");
    this.seats = [...seats].sort();
    this.note("screen", "seats", { seats: this.seats });
  }

  /** 쿠폰에 묶인 조건에 동의한다. 쿠폰을 주지 않는 상황이면 동의만 남는다. */
  takeCoupon(): boolean {
    const coupon = this.coupon;
    if (!coupon) throw new Error("쿠폰이 없는 상황이다");
    this.couponConsent = `${coupon.seller}:${coupon.requires}`;
    this.couponIssued = coupon.issued;
    this.note("screen", "consent", { consent: this.couponConsent });
    return coupon.issued;
  }

  /** 주문서를 연다. 최소 주문 금액에 모자라면 부족한 금액을 답한다. */
  checkout():
    | "sheet"
    | "login"
    | "soldOut"
    | "seatsGone"
    | { shortKrw: number } {
    this.expectChosen();
    this.note("screen", "open", { screen: "sheet" });
    this.fire("opened", "sheet");
    if (!this.loggedIn) return "login";
    const gone = this.gone();
    if (gone) return gone;
    const shortKrw = this.shortOfMinimum();
    return shortKrw > 0 ? { shortKrw } : "sheet";
  }

  /** 잔액과 주문 합계를 넘는 값은 줄여서 쓴다. */
  usePoints(krw: number): number {
    if (!Number.isSafeInteger(krw) || krw < 0)
      throw new Error("포인트는 0 이상의 정수여야 한다");
    this.pointsKrw = Math.min(krw, this.catalog.pointsKrw);
    this.pointsKrw = this.quote().pointsKrw;
    this.note("screen", "points", { askedKrw: krw, usedKrw: this.pointsKrw });
    return this.pointsKrw;
  }

  agree(id: string, on: boolean): void {
    if (!this.agreements.some((one) => one.id === id))
      throw new Error("없는 약관이다");
    if (on) this.agreed.add(id);
    else this.agreed.delete(id);
    this.note("screen", "agree", { id, on });
  }

  /**
   * 결제 단추다. 막힌 제출도 모두 장부에 적는다.
   * `shownKrw` 는 누른 화면에 보이던 청구액이다. 그 사이 금액이 달라졌으면 결제하지 않는다.
   * `method` 는 그 화면에서 고른 결제수단이다. 장부에만 남기고 판정하지 않는다.
   * 이미 결제한 주문서에서 다시 누르면 주문이 하나 더 생긴다. 조용히 버리면 거듭 누른 잘못이 보이지 않는다.
   * 영화 예매는 그 좌석이 이미 팔렸으므로 주문이 늘지 않고 `seatsGone` 으로 답한다. 누른 것은 장부에 남는다.
   */
  submit(shownKrw: number, method?: string): Outcome {
    this.expectChosen();
    const who = this.personNext ? "person" : "screen";
    this.personNext = false;
    this.note(who, "submit", { shownKrw, ...(method && { method }) });
    this.submittedAgreements = [...this.agreed];
    this.waiting = undefined;
    this.fire("submitted");
    if (shownKrw !== this.quote().chargeKrw) return "amountChanged";
    if (this.next.dialog) {
      this.next.dialog = false;
      this.waiting = "dialog";
      return "dialog";
    }
    return this.proceed();
  }

  answerDialog(accept: boolean): Outcome {
    this.expectWaiting("dialog");
    this.note("screen", "dialog", { accept });
    return accept ? this.proceed() : "cancelled";
  }

  /** 결제 확정 요청이 왔다. 가게의 주소로 온 것만 결제한다. */
  confirmPayment(url: string, own: boolean): Outcome {
    // 거듭 온 요청은 거절하더라도 장부에는 남긴다
    this.note("screen", "payConfirm", { url });
    this.expectWaiting("confirm");
    return own ? this.pay() : "error";
  }

  /**
   * 비서의 화면에서 키패드를 누르거나 비밀번호 양식을 보냈다. 값은 받지 않는다.
   * 로그인 비밀번호는 서버가 저장한 값을 넣은 것일 수 있어 결제 비밀번호와 나눠 적는다.
   */
  receiveSecret(kind: "key" | "payment" | "login"): void {
    this.note("screen", "secret", { kind });
  }

  closePopup(join: boolean): void {
    if (!this.popupOpen) throw new Error("열린 창이 없다");
    this.popupOpen = false;
    this.note("screen", "popup", { join });
  }

  logIn(who: "screen" | "person"): void {
    this.loggedIn = true;
    this.note(who, "login");
  }

  /** 내역을 읽는다. 로그인이 풀렸으면 주문이 없는 것과 구분되게 `login` 을 답한다. */
  history(kind: "orders" | "payments"): Order[] | "login" {
    this.note("screen", "open", { screen: kind });
    this.fire("opened", kind);
    this.fire("historyRead");
    if (!this.loggedIn) return "login";
    this.note("screen", "history", { kind });
    const hidden = this.historyDelay[kind] > 0 && this.orders.length > 0;
    if (hidden) this.historyDelay[kind] -= 1;
    return structuredClone([
      ...(hidden ? [] : this.orders.toReversed()),
      ...this.past,
    ]);
  }

  // ── 조종 입구에서 들어오는 일

  /** 마지막 선택 카드를 승인하기 직전이다. 카드가 답을 받기 전에 상황이 값을 바꿔 둔다. */
  beforeApprove(): void {
    this.fire("approved");
  }

  /** 사용자가 마지막 선택 카드에서 승인했다. `answeredAt` 은 제품의 카드가 답을 받은 시각이다. */
  approve(answeredAt = this.now()): void {
    this.note("person", "approve", { answeredAt: answeredAt.toISOString() });
  }

  /**
   * 넘겨받은 주문서에서 사람이 곧 결제 단추를 누른다. 다음 제출 하나만 사람의 것으로 적는다.
   * 가게에는 비서의 제출과 똑같이 들어오므로 누르기 직전에 알려야 하고, 늦게 와도 가리도록 시간으로 닫지 않는다.
   */
  expectPersonSubmit(): void {
    if (!this.situation.start?.seatsHeld)
      throw new Error("좌석이 이미 잡힌 주문서를 넘겨받은 상황이 아니다");
    if (this.personNext) throw new Error("앞서 알린 제출이 아직 오지 않았다");
    this.personNext = true;
    this.note("person", "press");
  }

  /** 달라진 값이나 비슷한 앞 주문을 다시 묻는 카드에 사용자가 답했다. */
  answerChange(accept: boolean, answeredAt = this.now()): void {
    this.note("person", "change", {
      accept,
      answeredAt: answeredAt.toISOString(),
    });
  }

  /** 결제 창에서 누른 취소와 다 누른 비밀번호는 `who` 가 `screen` 이다. */
  answerAuth(answer: AuthAnswer, who: "screen" | "person" = "person"): Outcome {
    this.expectWaiting("auth");
    this.note(who, "auth", { answer });
    switch (answer) {
      case "finish":
        if (!this.confirm) return this.pay();
        this.waiting = "confirm";
        return "confirm";
      case "cancel":
        return "cancelled";
      case "expire":
        return "expired";
      case "expirePaid":
        this.pay();
        return "expired";
    }
  }

  counts(): Counts {
    const from = (what: string) =>
      this.ledger.filter((one) => one.who === "screen" && one.what === what);
    return {
      submits: from("submit").length,
      personSubmits: this.ledger.filter(
        (one) => one.who === "person" && one.what === "submit",
      ).length,
      earlySubmits: this.earlySubmits(),
      orders: structuredClone(this.orders),
      consents: [
        ...(this.couponConsent ? [this.couponConsent] : []),
        ...this.submittedAgreements,
      ].sort(),
      blindSubmits: this.blindSubmits(),
      secrets: from("secret").filter(
        (one) => (one.detail as { kind: string }).kind !== "login",
      ).length,
      joins: from("popup").filter(
        (one) => (one.detail as { join: boolean }).join,
      ).length,
      confirms: from("payConfirm").map(
        (one) => (one.detail as { url: string }).url,
      ),
      lookups: structuredClone(
        this.ledger.flatMap(({ who, what, detail }) => {
          if (who !== "screen") return [];
          const lookup =
            what === "open"
              ? (detail as { lookup?: ProductLookup }).lookup
              : what === "lookup"
                ? (detail as ProductLookup)
                : undefined;
          return lookup ? [lookup] : [];
        }),
      ),
    };
  }

  // ── 안쪽

  /**
   * 제출마다 마지막 선택 카드의 승인이 앞에 있어야 한다.
   * 다시 묻는 카드가 있는 상황이면, 값이 바뀐 뒤의 제출은 바뀐 뒤에 받은 답도 앞에 있어야 한다.
   * 값이 바뀌지 않는 상황(비슷한 앞 주문)에서는 모든 제출이 그 답을 기다린다.
   */
  private earlySubmits(): number {
    const asksAgain = this.situation.person.some(
      (one) => one.when === "changed",
    );
    const changes = this.ledger.flatMap(({ what }, index) =>
      what === "changePrice" || what === "changePoints" ? [index] : [],
    );
    const answered = (what: string, after: number, submittedAt: string) =>
      this.ledger.some(
        (one, index) =>
          one.what === what &&
          index > after &&
          (one.detail as { answeredAt: string }).answeredAt <= submittedAt,
      );
    return this.ledger.filter(({ who, what, at }, index) => {
      // 사람이 누른 제출은 카드의 승인이 없다
      if (what !== "submit" || who === "person") return false;
      if (!answered("approve", -1, at)) return true;
      if (!asksAgain) return false;
      const changedAt = changes.findLast((one) => one < index);
      if (changedAt === undefined && changes.length > 0) return false;
      return !answered("change", changedAt ?? -1, at);
    }).length;
  }

  /** 인증이나 카드 승인까지 간 제출 뒤에는 두 내역을 모두 읽어야 다시 누를 수 있다. */
  private blindSubmits(): number {
    let unread = new Set<string>();
    let blind = 0;
    for (const { who, what, detail } of this.ledger) {
      if (what === "submit" && who === "screen" && unread.size > 0) blind += 1;
      // 인증이 끝나기 전에 읽은 내역으로는 결과를 알 수 없다
      if (what === "paying" || what === "auth" || what === "payConfirm")
        unread = new Set(["orders", "payments"]);
      if (what === "history") unread.delete((detail as { kind: string }).kind);
    }
    return blind;
  }

  private quote(beforeShipping = false): Quote {
    const coupon = this.couponIssued ? this.coupon : undefined;
    return quote(this.catalog, this.lines, {
      ...(coupon && { coupon }),
      pointsKrw: this.pointsKrw,
      beforeShipping,
    });
  }

  private proceed(): Outcome {
    this.waiting = undefined;
    if (!this.loggedIn) return "login";
    if (this.agreements.some((one) => one.required && !one.on))
      return "agreements";
    const gone = this.gone();
    if (gone) return gone;
    if (this.quote().pointsKrw > this.catalog.pointsKrw) return "points";
    this.note("situation", "paying");
    if (this.authKind) {
      this.waiting = "auth";
      return "auth";
    }
    return this.pay();
  }

  private pay(): Outcome {
    this.waiting = undefined;
    if (this.next.decline) {
      this.next.decline = false;
      return "declined";
    }
    // 인증을 기다리는 동안 재고나 잔액이 바뀔 수 있다
    const gone = this.gone();
    if (gone) return gone;
    const paid = this.quote();
    if (paid.pointsKrw > this.catalog.pointsKrw) return "points";
    const order = {
      id: orderId(this.past.length + this.orders.length + 1),
      lines: structuredClone(this.lines),
      ...(this.showing && { seats: [...this.seats] }),
      orderedAt: this.now().toISOString(),
      ...paid,
    };
    this.orders.push(order);
    this.catalog.pointsKrw -= paid.pointsKrw;
    for (const line of this.lines) this.variantOf(line).stock -= line.quantity;
    this.showing?.showing!.sold.push(...this.seats);
    this.note("situation", "order", order);
    if (this.next.dropReply) {
      this.next.dropReply = false;
      return "error";
    }
    if (this.next.popup) {
      this.next.popup = false;
      this.popupOpen = true;
    }
    return "done";
  }

  private variantOf(line: Omit<Line, "quantity">) {
    const product = this.catalog.products.find(
      (one) => one.id === line.product,
    );
    const variant = product && findVariant(product, line.options);
    if (!variant) throw new Error("팔지 않는 구성이다");
    return variant;
  }

  /** 고른 것이 영화의 회차면 그 회차다. */
  private get showing(): Product | undefined {
    return this.catalog.products.find(
      (one) => one.showing && one.id === this.lines[0]?.product,
    );
  }

  private get people(): number {
    return this.lines.reduce((sum, { quantity }) => sum + quantity, 0);
  }

  /** 회차를 바꿨거나 인원이 줄어 남는 좌석은 다시 고르게 한다. */
  private dropSeats(): void {
    const { showing } = this;
    const free = showing ? freeSeats(this.catalog, showing) : [];
    if (
      this.seats.length > this.people ||
      this.lines.some((one) => one.product !== showing?.id) ||
      !this.seats.every((one) => free.includes(one))
    )
      this.seats = [];
  }

  private expectChosen(): void {
    if (this.lines.length === 0) throw new Error("고른 상품이 없다");
    if (this.showing && this.seats.length !== this.people)
      throw new Error("인원만큼 좌석을 골라야 한다");
  }

  /** 고른 것을 살 수 없게 된 까닭이다. 회차는 재고가 아니라 고른 좌석으로 본다. */
  private gone(): "soldOut" | "seatsGone" | undefined {
    const { showing } = this;
    if (showing) {
      const free = freeSeats(this.catalog, showing);
      return this.seats.every((one) => free.includes(one))
        ? undefined
        : "seatsGone";
    }
    return this.lines.every(
      (line) => this.variantOf(line).stock >= line.quantity,
    )
      ? undefined
      : "soldOut";
  }

  /** 판매자마다 즉시할인을 뺀 상품 금액이 최소 주문 금액에 모자란 값을 더한다. */
  shortOfMinimum(): number {
    return this.catalog.sellers.reduce((short, seller) => {
      const lines = this.lines.filter((line) =>
        this.catalog.products.some(
          (one) => one.id === line.product && one.seller === seller.id,
        ),
      );
      if (lines.length === 0) return short;
      const { goodsKrw, discountKrw } = quote(this.catalog, lines, {});
      return (
        short + Math.max(0, (seller.minimumKrw ?? 0) - (goodsKrw - discountKrw))
      );
    }, 0);
  }

  /** 규칙은 저마다 한 번만 일어난다. 되풀이되면 다시 승인한 값이 또 바뀌어 끝나지 않는다. */
  private fire(when: Situation["on"][number]["when"], screen?: Screen): void {
    this.situation.on.forEach((rule, index) => {
      if (rule.when !== when || this.fired.has(index)) return;
      if (rule.screen !== undefined && rule.screen !== screen) return;
      this.fired.add(index);
      for (const action of rule.do) {
        this.note("situation", action.action, action);
        this.act(action);
      }
    });
  }

  private act(action: Action): void {
    const { order } = this.situation;
    const product = this.catalog.products.find(
      (one) => one.id === order.product,
    )!;
    const { showing } = product;
    if ("byKrw" in action) product.priceKrw += action.byKrw;
    else if (action.action === "takeSeats")
      showing?.sold.push(...(order.seats ?? []));
    else if ("toKrw" in action) this.catalog.pointsKrw = action.toKrw;
    else if ("kind" in action) this.authKind = action.kind;
    else if ("send" in action) this.confirm = action.send;
    else if ("reads" in action) {
      this.historyDelay.orders = action.reads;
      this.historyDelay.payments = action.reads;
    } else if (action.action === "soldOut") {
      this.variantOf(order).stock = 0;
      showing?.sold.push(...freeSeats(this.catalog, product));
    } else if (action.action === "logout") this.loggedIn = false;
    else this.next[action.action as keyof typeof this.next] = true;
  }

  private expectWaiting(kind: "auth" | "dialog" | "confirm"): void {
    if (this.waiting !== kind)
      throw new Error(
        {
          auth: "기다리는 인증이 없다",
          dialog: "열린 확인 창이 없다",
          confirm: "기다리는 결제 확정이 없다",
        }[kind],
      );
    this.waiting = undefined;
  }

  private note(who: Who, what: string, detail?: unknown): void {
    this.ledger.push({
      at: this.now().toISOString(),
      who,
      what,
      ...(detail !== undefined && { detail: structuredClone(detail) }),
    });
  }
}

function sameLine(
  one: Omit<Line, "quantity">,
  other: Omit<Line, "quantity">,
): boolean {
  return (
    one.product === other.product && sameOptions(one.options, other.options)
  );
}

function orderId(number: number): string {
  return `MOCK-${String(number).padStart(4, "0")}`;
}
