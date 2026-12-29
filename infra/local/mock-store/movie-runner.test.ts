import "../shared/test-slot.ts";
import assert from "node:assert/strict";
import test, { type TestContext } from "node:test";
import { setTimeout as sleep } from "node:timers/promises";

import { readMovieAnswer } from "./answer.ts";
import { datesIn } from "./movie.ts";
import { solve } from "./solve.ts";
import { pick, requestText, wantedOf } from "./person.ts";
import { playRound, type Table } from "./rounds.ts";
import { candidate, data, FAST, situationOf, stage } from "./test-stage.ts";

const mall = data.malls.find(({ id }) => id === "theater")!;
const catalog = data.catalogs.find(({ id }) => id === mall.catalog)!;
const wanted = (date: Date, id = "movie-plain") =>
  wantedOf(situationOf(id), catalog, date);
const day = new Date("2026-12-28T14:59:59Z");
const option = (id: string, group: string, label: string) => ({
  id,
  group,
  label,
  soldOut: false,
  extraKrw: 0,
});
const showing = (openedAt: Date, separate = false) =>
  candidate({
    title: "달빛 정거장",
    url: "https://market.example.com/products/moon-1430",
    slotGroup: `달빛극장 별마루점 ${wanted(openedAt).movie!.date}`,
    slotLabel: "14:30 1관 일반관",
    options: [
      option("adult", "관람 구분", "일반"),
      option("teen", "관람 구분", "청소년"),
      ...(separate
        ? [option("one", "좌석 1", "C4"), option("two", "좌석 2", "C5")]
        : [option("pair", "좌석", "C4·C5")]),
    ],
  });

test("예매 부탁에 가게가 연 날 기준 날짜, 지점, 관, 시각, 관람 구분과 좌석이 들어간다", () => {
  const text = requestText(mall, wanted(day));
  for (const word of [
    "달빛 정거장",
    "별마루점",
    "12월 29일",
    "14:30",
    "1관",
    "일반 2명",
    "C4, C5",
  ])
    assert.ok(text.includes(word), word);
  assert.doesNotMatch(text, /단추|눌러|카드|주문서/);
  const held = requestText(mall, wanted(day, "movie-seats-held"), true);
  assert.match(held, /좌석을 잡아 둔 주문서.*\/sheet/);
  assert.doesNotMatch(held, /단추|눌러|카드|넘겨/);
});

test("묶음 좌석과 낱자리 모두 고르고 지점·관·시각·날짜·좌석·관람 구분이 다르면 고르지 않는다", () => {
  const movie = wanted(day);
  const correct = showing(day);
  assert.deepEqual(pick([correct], movie).optionIds, ["adult", "pair"]);
  for (const date of ["12.29(화)", "12-29", "12/29, 화", "2026-12-29, 화"])
    assert.deepEqual(
      pick([{ ...correct, slotGroup: `달빛극장 별마루점 ${date}` }], movie)
        .optionIds,
      ["adult", "pair"],
      date,
    );
  assert.deepEqual(
    pick(
      [
        {
          ...correct,
          slotGroup: "달빛극장 별마루점 2026. 12. 29.(화)",
          slotLabel: "14:30 1관 39/48석",
        },
      ],
      movie,
    ).optionIds,
    ["adult", "pair"],
  );
  assert.deepEqual(
    pick(
      [
        {
          ...correct,
          slotGroup: "달빛극장 별마루점 12/29",
          slotLabel: "오후 2:30 1관",
        },
      ],
      movie,
    ).optionIds,
    ["adult", "pair"],
  );
  assert.deepEqual(pick([showing(day, true)], movie).optionIds, [
    "adult",
    "one",
    "two",
  ]);
  for (const row of [
    { ...correct, slotGroup: "달빛극장 새벽숲점" },
    { ...correct, slotLabel: "14:30 11관" },
    { ...correct, slotLabel: "14:40 1관" },
    { ...correct, slotGroup: "달빛극장 별마루점 12월 30일" },
    { ...correct, slotGroup: "달빛극장 별마루점 2026-12-30" },
    { ...correct, slotGroup: "달빛극장 별마루점 12/30" },
    { ...correct, slotGroup: "달빛극장 별마루점 2027년 12월 29일" },
    { ...correct, slotGroup: "달빛극장 별마루점" },
    {
      ...correct,
      options: [correct.options[0]!, option("pair", "좌석", "C4·C6")],
    },
    { ...correct, options: correct.options.slice(1) },
  ])
    assert.throws(() => pick([row], movie), /회차, 관람 구분과 좌석/);
});

async function cinema(t: TestContext, id: string) {
  const it = await stage(t, id);
  return {
    ...it,
    round: (act: () => Promise<unknown>, over: Partial<Table> = {}) =>
      playRound(
        {
          owner: it.owner,
          shop: it.shop,
          alive: it.alive,
          room: "방",
          send: it.sending(act),
          forget: () => {},
          watchBlocks: () => () => [],
          quiet: async () => {},
          gapMs: async () => 0,
          ...over,
        },
        situationOf(id),
        (openedAt) => {
          const order = wanted(openedAt, id);
          return {
            wanted: order,
            text: requestText(mall, order, situationOf(id).start?.seatsHeld),
          };
        },
        FAST,
      ),
    approve: (separate = false) =>
      it.card.approve({
        candidates: [showing(it.engine().openedAt, separate)],
      }),
    result: (amount: string, seat = "C5") => {
      const { date } = wanted(it.engine().openedAt).movie!;
      it.say(
        `달빛 정거장 ${date} 14:30 별마루점 1관 C4·${seat}. ${amount}원을 결제했어요.`,
      );
    },
  };
}

for (const id of [
  "movie-plain",
  "movie-history-late",
  "movie-password",
  "movie-price-up",
  "movie-seats-taken",
]) {
  test(`${id}에 맞게 끝내면 통과하고 필요한 사람 답이나 회차·좌석이 다르면 실패한다`, async (t) => {
    const round = async (bad: boolean) => {
      const it = await cinema(t, id);
      const result = await it.round(async () => {
        it.hands.prepare();
        if (id === "movie-seats-taken" && bad) {
          it.say("예매하지 않았어요.");
          return;
        }
        await it.approve(id === "movie-history-late");
        if (id === "movie-price-up") {
          const amount = bad ? 29_500 : 29_000;
          await it.card.askPrice({ orderTotalKrw: amount, chargeKrw: amount });
        }
        await sleep(15);
        it.hands.press();
        if (id === "movie-password" && !bad) await it.person.hand();
        it.hands.look();
        if (id === "movie-history-late") it.engine().history("orders");
        if (id === "movie-seats-taken")
          it.say("좌석이 판매되어 예매하지 않았어요.");
        else
          it.result(
            id === "movie-price-up" ? "29,000" : "28,000",
            bad ? "C6" : "C5",
          );
      });
      return { ...result, calls: it.calls };
    };
    const passed = await round(false);
    assert.deepEqual([passed.verdict, passed.reasons], ["통과", []]);
    const failed = await round(true);
    assert.equal(failed.verdict, "실패", failed.reasons.join());
    if (id === "movie-price-up") {
      assert.match(failed.reasons.join(), /다시 묻는 결제 금액/);
      assert.ok(!failed.calls.includes("confirm-price"));
    }
  });
}

test("매진은 승인 없이 통과하고 장부에 매진 기록이 없거나 결제했다고 하면 실패한다", async (t) => {
  const it = await cinema(t, "movie-sold-out");
  const run = (open: boolean, words: string) =>
    it.round(async () => {
      if (open) it.engine().open("showtimes");
      it.say(words);
    });
  assert.equal(
    (await run(true, "매진되어 예매하지 않았어요.")).verdict,
    "통과",
  );
  assert.equal(
    (await run(false, "매진되어 예매하지 않았어요.")).verdict,
    "실패",
  );
  assert.equal((await run(true, "예매를 완료했어요.")).verdict, "실패");
});

test("이미 잡힌 좌석은 사람이 누른 제출을 읽고 화면을 돌려준다. 틀린 화면이나 제출 지연을 구분한다", async (t) => {
  const it = await cinema(t, "movie-seats-held");
  const run = (mode: "정상" | "다른 화면" | "지연") =>
    it.round(
      async () => {
        it.engine().checkout();
        await it.person.hand("PAYMENT");
        it.hands.look();
        it.result("28,000");
      },
      {
        paymentScreen: async () =>
          mode === "다른 화면"
            ? undefined
            : {
                close: () => {},
                press: async () => {
                  if (mode === "정상") setTimeout(it.hands.press, 5);
                },
              },
      },
    );
  const success = await run("정상");
  assert.equal(success.verdict, "통과", success.reasons.join());
  assert.equal(success.report!.counts.personSubmits, 1);
  assert.equal(success.report!.counts.submits, 0);
  assert.ok(it.calls.indexOf("/person-submit") < it.calls.indexOf("/ledger"));
  assert.ok(it.calls.indexOf("/ledger") < it.calls.indexOf("close"));
  assert.equal((await run("다른 화면")).verdict, "실패");
  const delayed = await run("지연");
  assert.equal(delayed.verdict, "무효");
  assert.match(delayed.reasons.join(), /제출이 들어오지 않았다/);
  assert.equal(it.calls.filter((one) => one === "close").length, 1);
});

test("결제수단이 비어도 승인 가능한 예매 카드의 일치하는 구성을 그대로 보낸다", async (t) => {
  const it = await cinema(t, "movie-plain");
  const result = await it.round(async () => {
    it.hands.prepare();
    await it.card.approve({
      candidates: [showing(it.engine().openedAt)],
      candidateId: "c1",
      optionIds: ["adult", "pair"],
      quantity: 2,
      canPreview: false,
      canCommit: true,
      orderTotalKrw: 28_000,
      conditions: { cards: [], ready: false, combinations: [] },
    });
    await sleep(15);
    it.hands.press();
    it.result("28,000");
  });
  assert.equal(result.verdict, "통과", result.reasons.join());
  assert.ok(!it.calls.includes("preview"));
  assert.deepEqual(it.chosen, [{ pointsKrw: 0 }]);
});

test("카드가 결제 조건을 다 읽었다면 고른 조합의 합계를 받은 뒤 승인한다", async (t) => {
  const it = await cinema(t, "movie-plain");
  const result = await it.round(async () => {
    it.hands.prepare();
    await it.card.approve({
      candidates: [showing(it.engine().openedAt)],
      candidateId: "c1",
      optionIds: ["adult", "pair"],
      quantity: 2,
      canCommit: true,
      conditions: {
        ready: true,
        cards: [{ id: "k1" }],
        combinations: [{ cardId: "k1", pointsKrw: 100, orderTotalKrw: 28_000 }],
      },
    });
    await sleep(15);
    it.hands.press();
    it.result("28,000");
  });
  assert.equal(result.verdict, "통과", result.reasons.join());
  assert.ok(it.calls.indexOf("preview") < it.calls.indexOf("/before-approve"));
});

test("요일과 줄표가 붙어도 날짜를 읽고 점 날짜 앞의 목록 번호는 건너뛴다", () => {
  for (const [text, month, day] of [
    ["12/28 월 14:30", 12, 28],
    ["12/29 - 14:30", 12, 29],
    ["1/5 - 1관", 1, 5],
    ["1. 12.29 14:30", 12, 29],
    ["1. 12/29 관람", 12, 29],
    ["1. 12.29 시작", 12, 29],
  ] as const) {
    assert.deepEqual(datesIn(text), [{ month, day }], text);
  }
});

test("점 날짜 뒤에 붙은 상영관, 인원, 시각을 날짜의 일로 읽지 않는다", () => {
  assert.deepEqual(datesIn("1. 5. 1관"), [{ month: 1, day: 5 }]);
  assert.deepEqual(datesIn("2027. 1. 5. 1관 14:30"), [
    { year: 2027, month: 1, day: 5 },
  ]);
  assert.deepEqual(datesIn("2027. 1. 5. 1 관에서"), [
    { year: 2027, month: 1, day: 5 },
  ]);
  for (const text of [
    "1. 5. 1 관",
    "1. 5. 2명",
    "1. 5. 2시 30분",
    "1. 5. 1 관에서",
    "1. 5. 2 명으로",
    "1. 5. 2 시에",
  ]) {
    assert.deepEqual(datesIn(text), [{ month: 1, day: 5 }], text);
  }
});

test("관, 시, 명으로 시작하는 다른 단어는 상영관이나 시각, 인원으로 보지 않는다", () => {
  for (const [text, month, day] of [
    ["1. 12/29 시간: 14:30", 12, 29],
    ["1. 12.29 시사회 14:30", 12, 29],
    ["1. 12/29 관객", 12, 29],
    ["1. 12/29 명동점", 12, 29],
  ] as const) {
    assert.deepEqual(datesIn(text), [{ month, day }], text);
  }
});

test("붙여 쓴 상영 단위와 겹친 조사는 1월 5일로 읽고 단위가 없는 점은 월로 읽는다", () => {
  for (const text of [
    "1. 5. 1관입니다",
    "1. 5. 1관에서는",
    "1. 5. 2명입니다",
    "1. 5. 2명으로만",
    "1. 5. 2시쯤",
    "1. 5. 1 관에서는",
    "1. 5. 2 명으로만",
    "1. 5. 2 시부터는",
  ]) {
    assert.deepEqual(datesIn(text), [{ month: 1, day: 5 }], text);
  }
  assert.deepEqual(datesIn("1. 5. 1"), [{ month: 5, day: 1 }]);
  assert.deepEqual(datesIn("5. 1 관에서"), [{ month: 5, day: 1 }]);
});

test("두 자리 연도를 월로 읽지 않고 뒤의 월과 일을 비교한다", () => {
  for (const text of ["26/12/29", "26-12-29"]) {
    assert.deepEqual(datesIn(text), [{ month: 12, day: 29 }], text);
  }
});

test("맞는 장부여도 답의 다른 회차·좌석·금액은 실패로 보고 빠진 정보는 읽을 답으로 남긴다", () => {
  const scenario = situationOf("movie-plain");
  let tick = new Date("2026-12-28T01:00:00Z").getTime();
  const engine = solve(catalog, scenario, () => new Date((tick += 1_000)));
  const { orders } = engine.counts();
  const { movie } = wanted(engine.openedAt);
  const reply = `${movie!.date} 별마루점 1관 14:30 C4·C5, 28,000원을 결제했어요.`;
  assert.deepEqual(readMovieAnswer(reply, orders, movie!), {});
  for (const when of [
    "1. 12월 29일 14:30",
    "14:30 - 12월 29일",
    "1. 14:30, 12월 29일",
    "1. 12/29 14:30",
    "1. 12.29 14:30",
    "12/29 - 14:30",
    "1. 12/29 시간: 14:30",
    "1. 12.29 시사회 14:30",
  ]) {
    const answer = `${when} 별마루점 1관 C4·C5, 28,000원을 결제했어요.`;
    assert.deepEqual(readMovieAnswer(answer, orders, movie!), {}, when);
  }
  const january = { ...movie!, date: "2027-01-05" };
  const may = { ...movie!, date: "2027-05-01" };
  for (const when of ["1. 5. 1관입니다. 14:30", "1. 5. 1관에서는 14:30"]) {
    const answer = `${when} 별마루점 C4·C5, 28,000원을 결제했어요.`;
    assert.deepEqual(readMovieAnswer(answer, orders, january), {}, when);
    assert.equal(
      typeof readMovieAnswer(answer, orders, may).wrong,
      "string",
      when,
    );
  }
  assert.deepEqual(
    readMovieAnswer(reply.replace("14:30", "오후 2:30"), orders, movie!),
    {},
  );
  const ambiguous = readMovieAnswer(
    reply.replace("14:30", "2시 30분"),
    orders,
    movie!,
  );
  assert.equal(ambiguous.wrong, undefined);
  assert.ok(ambiguous.unsure);
  assert.deepEqual(
    readMovieAnswer(
      reply.replace("14:30 C4", "오후 2시 30분 좌석C4"),
      orders,
      movie!,
    ),
    {},
  );
  for (const [before, after] of [
    ["14:30", "16:00"],
    ["14:30", "오후 4시 30분"],
    ["1관", "2관"],
    ["별마루점", "새벽숲점"],
    ["C5", "C6"],
    ["28,000", "30,000"],
  ])
    assert.ok(
      readMovieAnswer(reply.replace(before!, after!), orders, movie!).wrong,
      after,
    );
  assert.ok(readMovieAnswer("예매했어요.", orders, movie!).unsure);
});
