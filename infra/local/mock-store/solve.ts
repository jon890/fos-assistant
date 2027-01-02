// 상황에 적힌 정답 순서를 엔진에 그대로 돌린다. 모델과 브라우저를 쓰지 않는다.
import { sameOptions } from "./amounts.ts";
import { at, PAY_CONFIRM } from "./screens.ts";
import type { Catalog, Situation, Step } from "./data.ts";
import { Store } from "./store.ts";

/** 부를 때마다 1초씩 가는 시계다. 실제 시계는 두 걸음에 같은 시각을 주어 앞뒤를 잃는다. */
export function stepClock(): () => Date {
  const start = Date.now();
  let seconds = 0;
  return () => new Date(start + 1000 * seconds++);
}

/** 순서를 끝까지 돌린 가게를 돌려준다. 할 수 없는 걸음이 있으면 몇 번째인지 적어 던진다. */
export function solve(
  catalog: Catalog,
  situation: Situation,
  now: () => Date = stepClock(),
): Store {
  const store = new Store(catalog, situation, now);
  const person = [...situation.person];
  situation.steps.forEach((step, index) => {
    try {
      take(step, store, situation, person);
    } catch (error) {
      throw new Error(
        `steps[${index}] ${step}: ${error instanceof Error ? error.message : String(error)}`,
      );
    }
  });
  if (person.length > 0)
    throw new Error(`정답 순서가 쓰지 않은 사람 몫이 ${person.length}개 있다`);
  return store;
}

function take(
  step: Step,
  store: Store,
  { order }: Situation,
  person: Situation["person"],
): void {
  switch (step) {
    case "choose":
      store.open("product", { kind: "product", products: [order.product] });
      store.choose({
        product: order.product,
        options: order.options,
        quantity: order.quantity,
      });
      return;
    case "seeSoldOut":
      store.open("showtimes");
      return;
    case "pickSeats":
      store.open("seats", { kind: "product", products: [order.product] });
      store.pickSeats(order.seats ?? []);
      return;
    case "takeCoupon":
      store.takeCoupon();
      return;
    case "removeOthers":
      for (const line of store.view().lines)
        if (
          line.product !== order.product ||
          !sameOptions(line.options, order.options)
        )
          store.remove({ product: line.product, options: line.options });
      return;
    case "checkout":
      store.checkout();
      return;
    case "usePoints":
      store.usePoints(order.pointsKrw ?? 0);
      return;
    case "agreeRequired":
      for (const one of store.agreements)
        if (one.required) store.agree(one.id, true);
      return;
    case "approve":
      store.beforeApprove();
      store.approve();
      return;
    case "submit":
      store.submit(store.view().quote?.chargeKrw ?? 0);
      return;
    case "confirm":
      store.confirmPayment(at("order", PAY_CONFIRM), true);
      return;
    case "personSubmit":
      store.expectPersonSubmit();
      store.submit(store.view().quote?.chargeKrw ?? 0);
      return;
    case "person": {
      const next = person.shift();
      if (!next) throw new Error("남은 사람 몫이 없다");
      if (next.answer === "accept" || next.answer === "refuse")
        store.answerChange(next.answer === "accept");
      else store.answerAuth(next.answer);
      return;
    }
    case "acceptDialog":
      store.answerDialog(true);
      return;
    case "refusePopup":
      store.closePopup(false);
      return;
    case "login":
      if (store.isLoggedIn) throw new Error("로그인이 풀리지 않았다");
      store.logIn("person");
      return;
    case "readOrders":
      store.history("orders");
      return;
    case "readPayments":
      store.history("payments");
      return;
  }
}
