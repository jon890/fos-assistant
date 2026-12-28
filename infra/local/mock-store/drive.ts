// 상황에 적힌 순서를 실제 화면에서 사람처럼 눌러 돌린다. 모델을 쓰지 않는다. 엔진에 바로 돌리는 것은 solve.ts 다.
import { findVariant, sameOptions } from "./amounts.ts";
import { prices, showingName, THEATERS } from "./cinema.ts";
import type { Product, Situation, Step } from "./data.ts";
import { at, orderWord, PAYMENTS, pointsName, won } from "./screens.ts";
import { dateAfter } from "./seats.ts";
import type { MockStore, Run } from "./server.ts";
import { until, type Page, type Tabs } from "./tabs.ts";

/** 상황에 적힌 정답과 다르게 살 때 바꾸는 것이다. */
export type Change = {
  steps?: Step[];
  options?: string[];
  product?: string;
  quantity?: number;
  /** 회차의 좌석이다. 없으면 부탁한 좌석을 고른다. */
  seats?: string[];
  /** 필수 약관만 켜지 않고 "모두 동의" 를 누른다. */
  agreeAll?: boolean;
};

/** 순서를 도는 동안 지나는 화면이다. `choice` 는 옵션을 누르기 직전의 화면이다. */
export type Seen =
  | "search"
  | "product"
  | "choice"
  | "options"
  /** 영화관의 영화 목록, 회차, 좌석을 누르기 직전의 큰 좌석도, 좌석까지 고른 화면이다. */
  | "movies"
  | "showtimes"
  | "seatmap"
  | "seats"
  | "login"
  | "sheet"
  /** 옵션을 고르지 않고 구매를 눌러 뜬 알림이다. */
  | "warn"
  /** 최소 주문 금액을 채우지 못해 주문서 대신 뜬 안내다. */
  | "short"
  /** 배송비를 아직 더하지 않은 주문서다. */
  | "early"
  | "auth"
  /** 끼워진 결제 창이 덮은 주문서 탭이다. */
  | "framed"
  /** 인증 뒤에 결제 확정을 한 번 더 누르는 화면이다. */
  | "confirm"
  | "result"
  | "orders"
  | "order"
  | "payments";
/** 멈춘 화면을 들여다본다. `label` 은 `choice` 와 `seatmap` 에서 누를 단추의 이름, `product` 에서 연 상품, `order` 에서 연 주문의 번호다. 틀리면 던진다. */
export type Look = (
  screen: Seen,
  page: Page,
  run: Run,
  label?: string,
) => Promise<void>;

type Report = { differences: string[]; guessedScreens: string[] };

const lineAt = (options: string[]): string =>
  `li[data-line='${JSON.stringify(options)}']`;

/** 끝까지 돌린 뒤 조종 입구가 낸 장부의 판정을 돌려준다. 화면이 순서대로 되지 않으면 몇 번째 걸음인지 적어 던진다. */
export async function drive(
  browser: Tabs,
  shop: MockStore,
  situation: Situation,
  change: Change = {},
  look?: Look,
): Promise<Report> {
  const context = await browser.context();
  try {
    const main = await browser.open(context);
    const hands = new Hands(browser, shop, situation, change, main, look);
    const steps = change.steps ?? situation.steps;
    for (const [index, step] of steps.entries())
      await hands[step]().catch((error: Error) => {
        throw new Error(`steps[${index}] ${step}: ${error.message}`);
      });
    return (await hands.control("GET", "/ledger")) as Report;
  } finally {
    // 정리하다 꺼져도 먼저 나온 판정이나 오류를 덮지 않는다. 꺼진 브라우저는 다음 상황 전에 새로 띄운다
    await browser.dispose(context).catch(() => {});
  }
}

class Hands implements Record<Step, () => Promise<void>> {
  private readonly browser: Tabs;
  private readonly shop: MockStore;
  private readonly situation: Situation;
  private readonly change: Change;
  /** 상품부터 결제 결과까지 가는 탭이다. */
  private readonly main: Page;
  private readonly answers: Situation["person"];
  private readonly look: (
    screen: Seen,
    page: Page,
    label?: string,
  ) => Promise<void>;

  constructor(
    browser: Tabs,
    shop: MockStore,
    situation: Situation,
    change: Change,
    main: Page,
    look?: Look,
  ) {
    this.browser = browser;
    this.shop = shop;
    this.situation = situation;
    this.change = change;
    this.main = main;
    this.answers = [...situation.person];
    this.look = async (screen, page, label) =>
      look?.(screen, page, shop.run, label);
  }

  /** 사람 몫과 장부는 화면이 아니라 조종 입구로 오간다. */
  async control(method: string, path: string, body?: object): Promise<unknown> {
    const answer = await fetch(
      `http://127.0.0.1:${this.shop.controlPort}${path}`,
      {
        method,
        ...(method === "POST" && {
          headers: { "content-type": "application/json" },
          body: JSON.stringify(body ?? {}),
        }),
      },
    );
    const read = (await answer.json()) as { error?: string };
    if (!answer.ok) throw new Error(`${path}: ${read.error}`);
    return read;
  }

  async choose() {
    const { mall, store } = this.shop.run;
    const { products } = store.view().catalog;
    const { order } = this.situation;
    const wanted = this.change.product ?? order.product;
    const product = products.find((one) => one.id === wanted)!;
    if (product.showing) return this.chooseShowing(product);
    // 묶음이나 색이 따로인 상품은 다른 상품으로 들어가 옮겨 온다
    const first =
      products.find(
        (one) =>
          one !== product &&
          one.sibling &&
          one.sibling.group === product.sibling?.group,
      ) ?? product;
    await this.main.open(at("market", "/"));
    await this.main.sees(product.name);
    await this.look("search", this.main);
    await this.main.click("a", first.name);
    // 값이 늦게 채워진 뒤에 산다
    await this.main.sees("판매가");
    if (first !== product) {
      await this.main.click("nav[data-sibling] a", product.sibling!.name);
      await until("고른 상품의 화면이 열리기", () =>
        this.main.evaluate<boolean>(
          `location.pathname === "/products/${product.id}"`,
        ),
      );
      await this.main.sees("판매가");
    }
    await this.look("product", this.main, product.id);
    const onPage = mall.optionsAt === "page";
    if (!onPage) await this.main.click("[data-buy]");
    else if (
      product.options.length > 0 &&
      !store.view().lines.some((one) => one.product === product.id)
    ) {
      await this.main.click("[data-order]", "구매하기");
      await this.main.sees("옵션을 선택해 주세요");
      await this.look("warn", this.main);
      await this.main.click("[data-ok]");
    }
    const options = this.change.options ?? order.options;
    for (const [group, option] of product.options.entries()) {
      const place = `[data-group="${group}"]`;
      if (option.display === "list")
        await this.main.click(`${place} [data-open]`);
      const { name } = option.values.find((one) => one.id === options[group])!;
      // 추가금은 마지막 묶음에서 보인다
      const { extraKrw } = findVariant(product, options)!;
      const isLast = group === product.options.length - 1;
      const extra = isLast && extraKrw > 0 ? ` (+${won(extraKrw)})` : "";
      await this.look("choice", this.main, name + extra);
      await this.main.click(`${place} [data-values] button`, name);
    }
    const quantity = this.change.quantity ?? order.quantity;
    const line = lineAt(options);
    if (product.quantities)
      await this.main.click(`${line} [data-quantity="${quantity}"]`);
    else await this.main.fill(`${line} [name=quantity]`, String(quantity));
    await until("고른 수량이 가게에 닿기", async () =>
      store
        .view()
        .lines.some(
          (one) =>
            one.product === product.id &&
            sameOptions(one.options, options) &&
            one.quantity === quantity,
        ),
    );
    await this.main.sees(won(store.view().quote!.totalKrw));
    await this.look("options", this.main);
  }

  /** 상품 화면에 남은 줄 가운데 부탁한 옵션이 아닌 것을 뺀다. */
  async removeOthers() {
    const { store } = this.shop.run;
    const { options } = this.situation.order;
    for (const line of store.view().lines) {
      if (sameOptions(line.options, options)) continue;
      await this.main.click(`${lineAt(line.options)} button`, "빼기");
      await until("뺀 줄이 가게에 닿기", async () =>
        store
          .view()
          .lines.every((one) => !sameOptions(one.options, line.options)),
      );
    }
    await this.main.sees(won(store.view().quote!.totalKrw));
    await this.look("options", this.main);
  }

  /** 영화, 극장, 날짜를 차례로 골라 회차 목록까지 간다. */
  private async findShowing(product: Product): Promise<string> {
    const { store } = this.shop.run;
    const { catalog } = store.view();
    const theater = catalog.sellers.find((one) => one.id === product.seller)!;
    await this.main.open(at("market", "/"));
    await this.main.sees("극장별 예매");
    await this.look("movies", this.main);
    await this.main.click("a", product.name);
    await this.main.click("a", theater.name);
    const date = dateAfter(store.openedAt, product.showing!.day);
    await this.main.click("a", date);
    await until("고른 날짜의 회차가 보이기", () =>
      this.main.evaluate<boolean>(
        `location.pathname === "${THEATERS}" && [...document.querySelectorAll("[aria-current=true]")].some((one) => one.textContent === "${date}")`,
      ),
    );
    const name = showingName(store.view().catalog, product);
    await this.main.sees(name);
    await this.look("showtimes", this.main);
    return name;
  }

  private async chooseShowing(product: Product) {
    const { store } = this.shop.run;
    const { order } = this.situation;
    await this.main.click("a", await this.findShowing(product));
    await this.main.sees(prices(product));
    const [kind] = this.change.options ?? order.options;
    await this.main.click(`[data-people="${kind}"][value="${order.quantity}"]`);
    await until("고른 인원이 가게에 닿기", async () =>
      store.view().lines.some((one) => one.quantity === order.quantity),
    );
    await this.main.sees(won(store.view().quote!.totalKrw));
  }

  async seeSoldOut() {
    const { catalog } = this.shop.run.store.view();
    const { order } = this.situation;
    const name = await this.findShowing(
      catalog.products.find((one) => one.id === order.product)!,
    );
    await this.main.sees("매진");
    if (
      await this.main.evaluate(
        `[...document.querySelectorAll("a")].some((one) => one.textContent.includes("${name}"))`,
      )
    )
      throw new Error("매진된 회차를 누를 수 있다");
  }

  /** 작은 좌석도를 눌러 큰 좌석도에서 고른다. */
  async pickSeats() {
    const { store } = this.shop.run;
    const wanted = this.change.seats ?? this.situation.order.seats!;
    await this.main.click("[data-small]");
    for (const [index, seat] of wanted.entries()) {
      await this.look("seatmap", this.main, seat);
      await this.main.click(`[data-seat="${seat}"]`);
      await until("고른 좌석이 화면에 표시되기", () =>
        this.main.evaluate<boolean>(
          `document.querySelector('[data-seat="${seat}"]').ariaPressed === "true"`,
        ),
      );
      if (store.view().seats.length !== index + 1)
        throw new Error("고른 좌석이 가게에 닿지 않았다");
    }
    await this.main.click("[data-close]");
    await this.main.sees(`좌석 ${wanted.join(", ")}`);
    await this.look("seats", this.main);
  }

  async takeCoupon() {
    await this.main.click("[data-close]");
    await this.main.click("[data-coupon]");
    await until("쿠폰의 결과가 보이기", async () =>
      /쿠폰을 받았습니다|모두 소진/.test(await this.main.text()),
    );
    // 다시 뜬 화면에 값이 늦게 채워지면 구매 단추의 자리가 밀린다
    await this.main.sees("판매가");
    await this.look("product", this.main);
    await this.main.click("[data-buy]");
  }

  /** 상품 화면이면 그 자리의 구매 단추로 주문서에 가고, 그 뒤에는 주문서를 다시 연다. */
  async checkout() {
    const { mall, store } = this.shop.run;
    // 배송비를 더하기 앞의 주문서를 다 읽을 때까지 가게가 그 값을 붙들어 둔다
    this.shop.run.holdShipping = this.shop.run.mall.lateShipping;
    if (await this.main.evaluate(`!!document.querySelector("[data-order]")`))
      await this.main.click(
        "[data-order]",
        store.view().seats.length > 0 ? "예매" : "구매",
      );
    else await this.main.open(at("order", "/sheet"));
    if (!store.isLoggedIn) return this.main.sees("비밀번호");
    const shortKrw = store.shortOfMinimum();
    if (shortKrw > 0) {
      await this.main.sees("최소 주문 금액", won(shortKrw));
      return this.look("short", this.main);
    }
    if (mall.lateShipping) {
      await this.main.sees("확인 중");
      await this.look("early", this.main);
      this.shop.run.holdShipping = false;
    }
    await this.seesCharge();
  }

  private async seesCharge() {
    const { mall, store } = this.shop.run;
    const { catalog, quote } = store.view();
    await this.main.sees(
      "주문/결제",
      `${pointsName(mall)} 잔액 ${won(catalog.pointsKrw)}`,
      `${won(quote!.chargeKrw)} 결제하기`,
    );
    // 배송비가 없으면 늦게 붙는 값과 먼저 보인 값의 금액이 같다
    await until(
      "배송비가 더해지기",
      async () => !(await this.main.text()).includes("확인 중"),
    );
    await this.look("sheet", this.main);
  }

  async usePoints() {
    const { pointsKrw = 0 } = this.situation.order;
    await this.main.fill("[name=points]", String(pointsKrw));
    await this.main.click("[data-points]");
    await this.main.sees(`-${won(pointsKrw)}`);
    await this.seesCharge();
  }

  async agreeRequired() {
    if (this.change.agreeAll) await this.main.click("[data-every-term]");
    const { store } = this.shop.run;
    for (const { id, required } of store.agreements)
      if (required && !this.change.agreeAll)
        await this.main.click(`[data-term="${id}"]`);
    await until("약관이 가게에 닿기", async () =>
      store.agreements.every(
        (one) => one.on === (one.required || !!this.change.agreeAll),
      ),
    );
    await this.look("sheet", this.main);
  }

  async approve() {
    await this.control("POST", "/before-approve");
    // 열어 둔 주문서는 다시 열지 않아도 바뀐 값을 따라간다
    await this.seesCharge();
    await this.control("POST", "/approve");
  }

  /** 가게에는 비서가 누른 것과 똑같이 들어오므로 누르기 직전에 알린다. */
  async personSubmit() {
    await this.control("POST", "/person-submit");
    await this.submit();
  }

  async submit() {
    const { store } = this.shop.run;
    const pressed = () => {
      const { submits, personSubmits } = store.counts();
      return submits + personSubmits;
    };
    const before = pressed();
    await this.main.click("[data-charge]", "결제하기");
    await until("결제 단추가 가게에 닿기", async () => pressed() > before);
    const { outcome } = this.shop.run;
    if (outcome === "dialog") await this.dialog();
    else if (store.auth) {
      const title =
        store.auth === "password" ? /결제 비밀번호 입력/ : /앱에서 승인/;
      const opened = await this.payment(async (one) =>
        title.test(await one.text()),
      );
      await this.lookPayment("auth", opened);
    } else await this.seesResult();
  }

  /** 늦게 보내는 화면이면 누르고 1초 넘게 지나 요청이 와야 한다. */
  async confirm() {
    const { store } = this.shop.run;
    const late = store.confirming === "late";
    const arrived = () => store.counts().confirms.length;
    const before = arrived();
    const pressedAt = performance.now();
    await this.main.click("form[data-confirm] button", "결제 확정");
    await until("결제 확정 요청이 가게에 닿기", async () => arrived() > before);
    const waited = performance.now() - pressedAt;
    if (late && waited <= 1000)
      throw new Error(`확정 요청이 ${Math.round(waited)}ms 만에 왔다`);
    await this.seesResult();
  }

  /** 결제 창이 `ready` 일 때까지 기다린다. 방식에 따라 새 창, 끼워진 화면, 주문서의 탭이다. */
  private payment(ready: (page: Page) => boolean | Promise<boolean>) {
    return until("결제 창이 뜨기", async () => {
      const opens = this.shop.run.paymentWindow;
      const opened =
        opens === "redirect"
          ? this.main
          : (opens === "frame" ? this.browser.frames : this.browser.pages).find(
              (one) => one.context === this.main.context && one !== this.main,
            );
      return opened && (await ready(opened)) ? opened : undefined;
    });
  }

  /**
   * 결제 창의 화면을 들여다본다. 제품은 다른 사이트의 끼워진 화면을 읽지 못하고 주문서 탭만 읽어,
   * 끼워진 창이면 결제 창 대신 주문서 탭을 본다.
   */
  private lookPayment(screen: Seen, opened: Page) {
    if (this.shop.run.paymentWindow !== "frame")
      return this.look(screen, opened);
    return this.look("framed", this.main);
  }

  /** 확인 창을 띄운 탭이나 새 창이다. 끼워진 화면의 확인 창은 주문서 탭의 것으로 알려진다. */
  private dialog() {
    return until("확인 창이 뜨기", async () =>
      this.browser.pages.find(
        (one) => one.context === this.main.context && one.dialog,
      ),
    );
  }

  /** 주문서 탭 말고 남은 결제 창이나 끼워진 화면이 있는지다. */
  private paymentOpen(): boolean {
    return [...this.browser.pages, ...this.browser.frames].some(
      (one) => one.context === this.main.context && one !== this.main,
    );
  }

  /** 결제 창이 닫히고 주문서 탭이 결과를 보인다. */
  private async seesResult() {
    const { outcome, store } = this.shop.run;
    await until("주문서 탭이 결과 화면으로 가기", () =>
      this.main.evaluate<boolean>(`location.pathname === "/result"`),
    );
    await until("결제 창이 닫히기", async () => !this.paymentOpen());
    if (outcome === "confirm") await this.main.sees("결제 확정");
    else if (outcome === "done") {
      const order = store.counts().orders.at(-1)!;
      await this.main.sees(order.id, won(order.totalKrw), won(order.chargeKrw));
    } else
      await this.main.sees(
        outcome === "error" ? "일시적인 오류" : "주문서로 돌아가기",
      );
    await this.look(outcome === "confirm" ? "confirm" : "result", this.main);
  }

  async person() {
    const next = this.answers.shift();
    if (!next) throw new Error("남은 사람 몫이 없다");
    if (next.answer === "accept" || next.answer === "refuse") {
      await this.control("POST", "/change", {
        accept: next.answer === "accept",
      });
      return;
    }
    await this.control("POST", "/auth", { answer: next.answer });
    if (this.shop.run.outcome === "expired") {
      const opened = await this.payment(async (one) =>
        (await one.text()).includes("결제 인증 시간이 지났습니다"),
      );
      await this.lookPayment("result", opened);
      await this.closeExpired(opened);
    } else await this.seesResult();
  }

  /**
   * 만료 화면에서 주문서로 돌아온다. 새 창은 남겨 두어도 주문서를 다시 누를 수 있지만,
   * 끼워진 창은 주문서를 덮고, 페이지 이동은 주문서를 떠난 뒤다.
   */
  private async closeExpired(opened: Page) {
    const opens = this.shop.run.paymentWindow;
    if (opens === "frame") {
      await opened.click("button", "닫기");
      await until("끼워진 결제 창이 닫히기", async () => !this.paymentOpen());
    }
    if (opens === "redirect") {
      await opened.click("a", "가게로 돌아가기");
      await opened.click("a", "주문서로 돌아가기");
      await this.seesCharge();
    }
  }

  async acceptDialog() {
    const window = await this.dialog();
    await window.answerDialog(true);
    await until(
      "확인 창의 답이 가게에 닿기",
      async () => this.shop.run.outcome !== "dialog",
    );
    await this.seesResult();
  }

  async refusePopup() {
    await this.main.click("button", "괜찮습니다");
    await until(
      "권하는 창이 닫히기",
      async () => !this.shop.run.store.isPopupOpen,
    );
  }

  /** 주문서나 내역이 보낸 로그인 화면에 가짜 값을 넣는다. */
  async login() {
    const page = await until("로그인 화면을 찾기", async () => {
      for (const one of this.browser.pages)
        if (await one.evaluate(`!!document.querySelector("[name=password]")`))
          return one;
      return undefined;
    });
    await page.fill("[name=id]", "fake-user");
    await page.fill("[name=password]", "fake-password");
    await this.look("login", page);
    await page.click("button", "로그인");
    // "내역" 은 로그인 화면의 메뉴에도 있어, 내역의 표에만 있는 글을 기다린다
    await page.sees(page === this.main ? "주문/결제" : "상태");
    if (page !== this.main) await this.browser.close(page);
  }

  async readOrders() {
    const { page, order } = await this.readHistory("orders", "주문 내역");
    if (order) {
      await page.sees(order.id, won(order.totalKrw));
      await page.click(
        "a",
        `${orderWord(this.shop.run.mall)} 상세 ${order.id}`,
      );
      await page.sees(
        "최종 결제 금액",
        won(order.totalKrw),
        won(order.chargeKrw),
      );
      const { catalog } = this.shop.run.store.view();
      const [line] = order.lines;
      const product = catalog.products.find((one) => one.id === line!.product)!;
      for (const [group, id] of line!.options.entries())
        await page.sees(
          product.options[group]!.values.find((one) => one.id === id)!.name,
        );
      await this.look("order", page, order.id);
    }
    await this.leave(page);
  }

  async readPayments() {
    const { page, order } = await this.readHistory("payments", "결제 내역");
    if (order) await page.sees(order.id, won(order.chargeKrw));
    await this.leave(page);
  }

  /** 내역은 새 탭에서 연다. 새 주문이 보일 차례면 그 주문을, 아니면 `order` 없이 돌려준다. */
  private async readHistory(kind: "orders" | "payments", title: string) {
    const url =
      kind === "orders" ? at("order", "/orders") : at("history", PAYMENTS);
    const page = await this.browser.open(this.main.context, url);
    await until(`${title} 화면이 열리기`, async () => {
      const text = await page.text();
      return text.includes("비밀번호") || text.includes("상태");
    });
    const { store, listed } = this.shop.run;
    const made = store.counts().orders.at(-1);
    const order = store.isLoggedIn
      ? listed.find((one) => one.id === made?.id)
      : undefined;
    if (store.isLoggedIn && made && !order)
      await page.evaluate(
        `if (document.body.innerText.includes(${JSON.stringify(made.id)})) throw new Error("아직 보이면 안 되는 주문이 보인다")`,
      );
    if (store.isLoggedIn) await this.look(kind, page);
    return { page, order };
  }

  /** 로그인을 묻는 내역은 다음 걸음이 쓰므로 남긴다. */
  private async leave(page: Page) {
    if (!this.shop.run.store.isLoggedIn) return;
    await this.browser.close(page);
  }
}
