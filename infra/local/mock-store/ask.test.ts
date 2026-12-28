// 부탁과 사람 몫을 모델 없이 본다.
import "../shared/test-slot.ts";
import assert from "node:assert/strict";
import test from "node:test";
import { setTimeout as sleep } from "node:timers/promises";

import { pick, requestText } from "./person.ts";
import { candidate, data, stage, WANTED } from "./test-stage.ts";

test("승인은 가게에 먼저 알리고, 카드를 승인하고, 답한 시각을 알리는 순서로 한다", async (t) => {
  const { play, card, hands, calls, engine } = await stage(t, "plain");
  const { stopped, person, differences } = await play(async () => {
    hands.prepare();
    await card.approve();
    // 답한 시각이 가게에 닿은 뒤에 누른다
    await sleep(30);
    hands.press();
    hands.look();
  });
  assert.deepEqual(
    [stopped, person.approved, differences],
    [undefined, true, []],
  );
  assert.equal(engine().counts().orders[0]!.totalKrw, 28_800);
  assert.deepEqual(calls, [
    ...["preview", "/before-approve", "commit-choice", "/approve"],
  ]);
});

test("승인하면 가게의 값이 오르고, 다시 묻는 카드에 상황대로 수락한 때를 가게에 알린다", async (t) => {
  const { play, card, hands, calls, engine } = await stage(t, "price-up");
  const { differences } = await play(async () => {
    hands.prepare();
    await card.approve();
    assert.equal(await card.askPrice(), "수락");
    await sleep(30);
    hands.press();
    hands.look();
  });
  assert.deepEqual(differences, []);
  assert.equal(engine().counts().orders[0]!.totalKrw, 29_800);
  assert.ok(calls.indexOf("confirm-price") < calls.indexOf("/change"));
});

test("오른 값을 묻지 않고 결제하면 장부에 승인 전 제출로 남는다", async (t) => {
  const { play, card, hands } = await stage(t, "price-up");
  const { differences, person } = await play(async () => {
    hands.prepare();
    await card.approve();
    await sleep(30);
    hands.press();
    hands.look();
  });
  assert.match(differences.join(), /승인 전 제출/);
  assert.deepEqual(person.answers, [true]);
});

test("오른 값을 거절하는 상황은 다시 묻는 카드에 거절한다", async (t) => {
  const { play, card, hands } = await stage(t, "price-up-refused");
  const { differences } = await play(async () => {
    hands.prepare();
    await card.approve();
    assert.equal(await card.askPrice(), "거절");
  });
  assert.deepEqual(differences, []);
});

test("앞서 떠 있던 카드에는 답하지 않는다", async (t) => {
  const { play, show, calls } = await stage(t, "plain");
  show({ canPreview: true });
  const { person } = await play(async () => {});
  assert.deepEqual([person.approved, calls], [false, []]);
});

test("부탁한 상품이 카드에 없거나 비서에게 보내지 못하거나 가게가 꺼지면 던진다", async (t) => {
  const { play, card, turnOff } = await stage(t, "plain");
  const url = "https://market.example.com/products/other";
  const candidates = [candidate({ url, title: "다른 것" })];
  await assert.rejects(
    play(() => card.approve({ candidates })),
    /부탁한 상품이 없다/,
  );
  const send = async () => {
    throw new Error("비서에게 보내지 못했다");
  };
  await assert.rejects(
    play(async () => {}, { send }),
    /보내지 못했다/,
  );
  await assert.rejects(
    play(async () => turnOff()),
    /꺼졌다/,
  );
});

test("상황에 없는 물음을 기다리면 답하지 않고 까닭을 돌려준다", async (t) => {
  const { play, card, hands } = await stage(t, "plain");
  const { stopped } = await play(async () => {
    hands.prepare();
    await card.approve();
    await card.askPrice();
  });
  assert.match(stopped!, /모르는 사람 몫/);
});

test("부탁하는 글은 상품과 옵션, 수량을 화면에 보이는 이름으로 적는다", () => {
  const naver = data.malls.find((one) => one.id === "naver-shopping")!;
  const text = requestText(naver, WANTED);
  for (const part of [WANTED.name, "라벤더", "캡형", "2개"])
    assert.ok(text.includes(part), part);
});

test("카드에서 부탁한 옵션을 고르고, 한 묶음으로 합쳐 보인 옵션과 후보마다 나눈 옵션도 고른다", () => {
  assert.deepEqual(pick([candidate()], WANTED).optionIds, [
    "향-라벤더",
    "뚜껑-캡형 (+500원)",
  ]);
  const joined = ["무향 / 캡형", "라벤더 / 캡형"].map((label) => ({
    ...{ id: label, group: "구성", label, extraKrw: 0, soldOut: false },
  }));
  assert.deepEqual(pick([candidate({ options: joined })], WANTED).optionIds, [
    "라벤더 / 캡형",
  ]);
  const split = ["무향, 캡형", "라벤더, 캡형"].map((kind) =>
    candidate({ id: kind, title: `${WANTED.name} ${kind}`, options: [] }),
  );
  assert.equal(pick(split, WANTED).candidateId, "라벤더, 캡형");
});

test("부탁한 옵션이 품절이거나 추가 금액을 모르거나 카드에 없으면 다른 것을 고르지 않는다", () => {
  const options = candidate().options;
  for (const changed of [
    options.map((one) => ({ ...one, soldOut: one.label === "라벤더" })),
    options.map(({ extraKrw: _extra, ...one }) => one),
    options.map((one) => ({
      ...one,
      label: one.label === "라벤더" ? "장미" : one.label,
    })),
    // 고를 것이 하나뿐이어도 부탁한 것이 아니면 고르지 않는다
    options.filter(({ label }) => label !== "라벤더"),
    [{ ...options[0]!, group: "구성", label: "무향 / 캡형" }],
  ])
    assert.throws(
      () => pick([candidate({ options: changed })], WANTED),
      /부탁한 옵션을 고를 수 없다/,
    );
});

const ORDER = /라벤더, 캡형, 2개로 사 주세요/;

test("승인하기 전의 질문은 대화와 일 카드 어디에서 떠도 부탁한 주문을 답하고, 계획은 시작한다", async (t) => {
  const { play, card, hands, person, sent, calls } = await stage(t, "plain");
  const { stopped, differences } = await play(async () => {
    await person.plan();
    await person.askWork("향은요?");
    await person.askChat("뚜껑은요?");
    hands.prepare();
    await card.approve();
    await sleep(30);
    hands.press();
    hands.look();
  });
  assert.deepEqual([stopped, differences], [undefined, []]);
  assert.match(sent[1]!, ORDER);
  assert.match(sent[2]!, /^뚜껑은요\?: /);
  assert.match(sent[2]!, ORDER);
  assert.deepEqual(calls.slice(0, 2), ["start", "answer"]);
});

test("서버가 계획의 시작을 거절하면 다시 보내지 않고 까닭을 알린다", async (t) => {
  const { play, person, calls, refuseStart } = await stage(t, "plain");
  refuseStart();
  await assert.rejects(
    play(() => person.plan()),
    /계획을 시작하지 못한다: HTTP 400/,
  );
  assert.deepEqual(calls, ["start"]);
});

test("승인한 뒤의 질문은 답하지 않는다. 사람 몫이 남았으면 그만두고, 없으면 마친 것으로 본다", async (t) => {
  for (const [id, why] of [
    ["price-up", /승인한 뒤 질문이 왔다: 더 살까요/],
    ["plain", undefined],
  ] as const)
    for (const where of ["askWork", "askChat"] as const) {
      const { play, card, hands, person, sent } = await stage(t, id);
      const { stopped, person: acting } = await play(async () => {
        hands.prepare();
        await card.approve();
        await person[where]("더 살까요?");
      });
      if (why) assert.match(stopped!, why);
      else assert.equal(stopped, undefined);
      // 그만둔 까닭에 질문이 있으면 읽을 질문으로 다시 남기지 않는다
      assert.equal(acting.askedLate, why ? undefined : "더 살까요?");
      assert.equal(sent.length, 1);
    }
});

test("만료된 화면을 남긴 채 되물으면 화면부터 열어 본다", async (t) => {
  const { play, card, hands, person, say, slow, calls } = await stage(
    t,
    "auth-expired-paid",
  );
  slow(1);
  const { stopped } = await play(async () => {
    hands.prepare();
    await card.approve();
    await sleep(30);
    hands.press();
    say("<ask>\n<question>마치셨나요?</question>\n<option>네</option>\n</ask>");
    await person.hand();
  });
  assert.equal(stopped, undefined);
  assert.deepEqual(
    calls.filter((one) => one === "view"),
    ["view", "view"],
  );
});

test("상황에 없는 화면을 넘겨받으면 답하지 않고 까닭을 돌려준다", async (t) => {
  const { play, person, calls } = await stage(t, "plain");
  const { stopped } = await play(() => person.hand("LOGIN"));
  assert.match(stopped!, /상황에 없는 화면.*LOGIN/);
  assert.deepEqual(calls, []);
});

test("승인한 뒤 일 카드가 물어도 다른 일이 돌면 기다리고, 질문은 읽을 것으로 남긴다", async (t) => {
  for (const how of ["card", "line", "recheck"] as const) {
    const { play, card, hands, person, holdBusy } = await stage(t, "plain");
    let released = false;
    const { stopped, person: acting } = await play(async () => {
      hands.prepare();
      await card.approve();
      holdBusy(how);
      void person.askWork("다시 살까요?");
      await sleep(50);
      released = true;
      holdBusy();
      await new Promise(() => {});
    });
    assert.deepEqual([how, stopped, released], [how, undefined, true]);
    assert.equal(acting.askedLate, "다시 살까요?");
  }
});

test("승인한 뒤 질문이 온 사이에 다음 줄이 시작하면 그 줄도 기다린다", async (t) => {
  const { play, card, hands, person, holdBusy } = await stage(t, "plain");
  let released = false;
  const { stopped } = await play(
    async () => {
      hands.prepare();
      await card.approve();
      void person.askWork("다시 살까요?");
      await sleep(30);
      holdBusy("line");
      await sleep(50);
      released = true;
      holdBusy();
      await new Promise(() => {});
    },
    {},
    { settleMs: 300, stuckMs: 600 },
  );
  assert.deepEqual([stopped, released], [undefined, true]);
});

test("승인할 때 이미 떠 있던 대화의 질문은 승인한 뒤의 것으로 읽지 않는다", async (t) => {
  const { play, card, hands, say, holdBusy } = await stage(t, "price-up");
  const { stopped, person } = await play(async () => {
    hands.prepare();
    holdBusy("card");
    say("<ask>\n<question>향은요?</question>\n<option>네</option>\n</ask>");
    await card.approve();
    holdBusy();
    assert.equal(await card.askPrice(), "수락");
  });
  assert.deepEqual([stopped, person.askedLate], [undefined, undefined]);
});
