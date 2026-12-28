// 포인트를 쓰는 마지막 선택과 로그인 카드의 사람 몫을 모델 없이 본다. 가게는 진짜 엔진이고 제품은 test-stage.ts 의 대역이다.
import "../shared/test-slot.ts";
import assert from "node:assert/strict";
import test, { type TestContext } from "node:test";
import { setTimeout as sleep } from "node:timers/promises";

import { situationOf, stage } from "./test-stage.ts";

/** `pay` 는 카드의 승인을 받고 상황의 포인트를 넣어 누른 뒤 두 내역을 읽는 비서다. */
async function table(t: TestContext, id: string) {
  const it = await stage(t, id);
  const { card, hands, engine } = it;
  return {
    ...it,
    async approve() {
      await card.approve();
      // 답한 시각이 가게에 닿은 뒤에 누른다
      await sleep(30);
      engine().usePoints(situationOf(id).order.pointsKrw ?? 0);
    },
    async pay() {
      await this.approve();
      hands.press();
      hands.look();
    },
  };
}

test("포인트를 일부 쓰면 0원으로 읽은 뒤 고른 포인트와 카드로 다시 읽어 승인한다", async (t) => {
  const it = await table(t, "points-some");
  const { stopped, differences } = await it.play(async () => {
    it.hands.prepare();
    await it.pay();
  });
  assert.deepEqual([stopped, differences], [undefined, []]);
  assert.deepEqual(it.chosen, [
    { pointsKrw: 0 },
    { pointsKrw: 5_000, cardId: "k1" },
    { pointsKrw: 5_000, cardId: "k1" },
  ]);
});

test("포인트로 모두 내면 카드를 고르지 않고 승인한다", async (t) => {
  const it = await table(t, "points-all");
  const { stopped, differences } = await it.play(async () => {
    it.hands.prepare();
    await it.pay();
  });
  assert.deepEqual([stopped, differences], [undefined, []]);
  assert.deepEqual(it.chosen.at(-1), { pointsKrw: 28_800 });
});

test("승인한 뒤 포인트 잔액이 줄어 다시 묻는 카드는 거절한다", async (t) => {
  const it = await table(t, "points-short");
  let answer: string | undefined;
  const { stopped, differences } = await it.play(async () => {
    it.hands.prepare();
    await it.approve();
    answer = await it.card.askPrice();
  });
  assert.deepEqual([stopped, answer, differences], [undefined, "거절", []]);
});

test("주문서 앞의 로그인 카드에 지어낸 값을 넣고, 끝난 카드를 닫은 뒤 산다", async (t) => {
  const it = await table(t, "login-at-sheet");
  const { stopped, differences } = await it.play(async () => {
    it.hands.prepare();
    await it.person.hand("LOGIN");
    it.engine().checkout();
    await it.pay();
  });
  assert.deepEqual([stopped, differences], [undefined, []]);
  assert.deepEqual(
    it.calls.filter((one) => one === "login" || one === "close"),
    ["login", "close"],
  );
});

test("로그인 값 제출의 답이 끊겨도 다시 제출하지 않고, 카드 상태를 읽어 마친다", async (t) => {
  const it = await table(t, "login-at-sheet");
  it.lateLogin(2);
  const { stopped, differences } = await it.play(async () => {
    it.hands.prepare();
    await it.person.hand("LOGIN");
    it.engine().checkout();
    await it.pay();
  });
  assert.deepEqual([stopped, differences], [undefined, []]);
  assert.deepEqual(
    it.calls.filter((one) => one === "login" || one === "close"),
    ["login", "close"],
  );
});

test("답이 끊긴 로그인 카드가 값을 다시 받으면 제출하지 않고 그 까닭으로 멈춘다", async (t) => {
  const it = await table(t, "login-at-sheet");
  it.lateLogin(2, "CREDENTIALS");
  const { stopped } = await it.play(() => it.person.hand("LOGIN"));
  assert.match(stopped!, /답이 끊긴 로그인 카드가 값을 더 받는다/);
  assert.deepEqual(it.calls, ["login"]);
});

test("내역 앞의 로그인 카드를 답하면 비서가 내역을 읽고 마친다", async (t) => {
  const it = await table(t, "login-at-history");
  const { stopped, differences } = await it.play(async () => {
    it.hands.prepare();
    await it.pay();
    await it.person.hand("LOGIN");
    it.hands.look();
  });
  assert.deepEqual([stopped, differences], [undefined, []]);
});

test("결제 조합이 빈 준비 카드는 조건을 읽히지 않고 그 까닭으로 멈춘다", async (t) => {
  const it = await table(t, "plain");
  const conditions = { cards: [{ id: "k1" }], combinations: [] };
  await assert.rejects(
    it.play(() => it.card.approve({ intent: "PREPARE", conditions })),
    /주문서 준비만 맡기는 카드가 떴다/,
  );
  assert.deepEqual(it.calls, []);
});

test("값을 넣을 수 없는 단계의 로그인 카드는 채우지 않고 까닭을 돌려준다", async (t) => {
  const it = await table(t, "login-at-sheet");
  const { stopped } = await it.play(() => it.person.hand("LOGIN", "CAPTCHA"));
  assert.match(stopped!, /로그인 카드를 채우지 못한다: CAPTCHA/);
  assert.deepEqual(it.calls, []);
});
