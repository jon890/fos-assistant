// 실행기가 켜고 확인하고 끄는 차례를 모델과 컨테이너 없이 본다.
import "../shared/test-slot.ts";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test, { type TestContext } from "node:test";

import { BLOCKED, CHROMIUM } from "./chromium.ts";
import { readData } from "./data.ts";
import { leaks, startShop, writeStoreBrowser, type Shop } from "./place.ts";
import type { Product } from "./product.ts";
import {
  dropPayments,
  forgetMemos,
  planOf,
  quiet,
  shopStages,
  stopRoom,
  withStages,
} from "./run.ts";
import { at } from "./screens.ts";

const NODE = [process.execPath];

function folder(t: TestContext): string {
  const dir = mkdtempSync(join(tmpdir(), "mock-store-run-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  return dir;
}

async function openShop(t: TestContext, situation = "plain"): Promise<Shop> {
  const shop = await startShop(situation, NODE);
  t.after(() => shop.stop());
  return shop;
}

test("가게의 화면만 망에 열리고 조종은 표준 입력으로만 된다", async (t) => {
  const shop = await openShop(t);
  const { address, controlPort } = shop.opened;
  const { situation, counts } = (await shop.control("GET", "/ledger")) as {
    situation: string;
    counts: { submits: number };
  };
  assert.equal(situation, "plain");
  assert.equal(counts.submits, 0);
  assert.ok(Math.abs((await shop.now()) - Date.now()) < 2_000);
  await assert.rejects(
    shop.control("POST", "/auth", { answer: "finish" }),
    /가게가 \/auth 를 거절했다/,
  );
  if (address !== "127.0.0.1")
    await assert.rejects(fetch(`http://${address}:${controlPort}/ledger`));
  await shop.stop();
  await assert.rejects(shop.control("GET", "/ledger"), /도중에 꺼졌다/);
});

test("가게가 뜨지 않으면 기다리지 않고 알린다", async () => {
  await assert.rejects(startShop("plain", ["false"]), /가게가 뜨지 않았다/);
  await assert.rejects(startShop("plain", ["없는-명령"]), /뜨지 않았다/);
});

test(
  "비서에게 붙일 브라우저는 가게만 열고 가게 자신의 주소도 열지 못한다",
  { skip: CHROMIUM ? false : "Chromium 이 없다", timeout: 60_000 },
  async (t) => {
    const shop = await openShop(t);
    const program = join(folder(t), "chromium");
    writeStoreBrowser(program, shop, CHROMIUM);
    const { address, port, controlPort } = shop.opened;
    const { stdout } = spawnSync(
      process.execPath,
      [
        ...[`${import.meta.dirname}/probe.ts`, at("market", "/")],
        `https://${address}:${port}/`,
        `http://${address}:${controlPort}/ledger`,
        CHROMIUM!,
      ],
      {
        encoding: "utf-8",
        env: { ...process.env, TEST_CHROMIUM: program },
      },
    );
    const probe = JSON.parse(stdout);
    assert.equal(probe.store, undefined);
    assert.equal(probe.blocked, BLOCKED);
    // 원래 Chromium 이 캐시에 남긴 화면도 다시 보이지 않는다
    assert.equal(probe.used, BLOCKED);
    const seen = { ports: {}, networks: ["망"], network: "망", gapMs: 0 };
    if (address !== "127.0.0.1")
      assert.deepEqual(leaks({ ...seen, probe }), []);
  },
);

test("격리가 하나라도 어긋나면 어긋난 것을 알린다", () => {
  const safe = {
    probe: {
      blocked: BLOCKED,
      used: BLOCKED,
      reached: false,
    },
    ports: { "80/tcp": null },
    networks: ["망"],
    network: "망",
    gapMs: 1_000,
  };
  assert.deepEqual(leaks(safe), []);
  const { probe } = safe;
  for (const [broken, words] of [
    [{ ports: { "80/tcp": [{ HostPort: "80" }] } }, /포트가 컨테이너 밖/],
    [{ networks: ["망", "다른 망"] }, /망이 아닌 곳/],
    [{ probe: { ...probe, reached: true } }, /조종 입구에 접속/],
    [{ probe: { ...probe, blocked: undefined } }, /막히지 않았다: 열렸다/],
    [{ probe: { ...probe, used: undefined } }, /앞서 연 화면이 막히지 않았다/],
    [{ probe: { ...probe, store: BLOCKED } }, /가게를 열지 못한다/],
    [{ gapMs: -3_000 }, /시각이 -3000ms/],
    [{ gapMs: Number.NaN }, /시각이/],
  ] as const) {
    const found = leaks({ ...safe, ...broken } as Parameters<typeof leaks>[0]);
    assert.equal(found.length, 1);
    assert.match(found[0]!, words);
  }
});

test("켜다가 실패해도 켠 것을 거꾸로 모두 끄고, 끄지 못한 것을 알린다", async () => {
  const done: string[] = [];
  const stage = (name: string, problem?: "on" | "off") => ({
    name,
    on: () => {
      done.push(`${name} 켬`);
      if (problem === "on") throw new Error("켜지 못했다");
    },
    off: () => {
      done.push(`${name} 끔`);
      if (problem === "off") throw new Error("남았다");
    },
  });
  const { failure, kept } = await withStages(
    [stage("가게"), stage("브라우저", "off"), stage("지식", "on"), stage("끝")],
    async () => done.push("부탁"),
  );
  assert.match(String(failure), /켜지 못했다/);
  assert.deepEqual(kept, ["브라우저: 남았다"]);
  assert.deepEqual(done, [
    ...["가게 켬", "브라우저 켬", "지식 켬"],
    ...["지식 끔", "브라우저 끔", "가게 끔"],
  ]);
});

test("멈추라고 하면 다음 것을 켜지 않고 켠 것을 끈다", async () => {
  const done: string[] = [];
  const { failure, kept } = await withStages(
    [
      { name: "가게", on: () => done.push("켬"), off: () => done.push("끔") },
      { name: "브라우저", on: () => done.push("켜면 안 된다") },
    ],
    async () => done.push("부탁하면 안 된다"),
    () => {
      if (done.length > 0) throw new Error("멈췄다");
    },
  );
  assert.match(String(failure), /멈췄다/);
  assert.deepEqual(kept, []);
  assert.deepEqual(done, ["켬", "끔"]);
});

/**
 * 걸음의 앞과 뒤마다 비서가 브라우저를 켜는 슬롯이다. 그때 중계에 붙은 것이 그 브라우저가 여는 곳을 정한다.
 * `broken` 인 걸음은 던진다.
 */
function slot(left: string, broken?: string, unreadable = false) {
  let program = left;
  let open: string[] = [];
  /** 켜는 일을 시작한 뒤 뜬 브라우저를 모두 적는다. */
  const seen: string[] = [];
  const launch = () => {
    open.push(program || "실제 사이트");
    seen.push(program || "실제 사이트");
  };
  const step = (name: string, run: () => void) => () => {
    launch();
    if (name === broken) throw new Error(`${name} 실패`);
    run();
    launch();
  };
  const stages = shopStages({
    open: step("가게", () => {}),
    close: step("가게 끄기", () => {}),
    attach: step("붙이기", () => (program = "새 가게")),
    detach: step("떼기", () => {
      // 바로 앞에서 모두 끄고 왔으므로 떼기를 시작할 때 켜진 하나만 있다
      assert.equal(open.length, 1);
      program = "";
    }),
    attached: () => {
      if (unreadable) throw new Error("중계가 답하지 않는다");
      return program !== "";
    },
    check: step("격리 확인", () => assert.equal(program, "새 가게")),
    quiet: () => {
      launch();
      if (broken === "멈추기") throw new Error("멈추기 실패");
      open = [];
    },
  });
  return {
    stages,
    seen,
    now: () => ({ program, open }),
  };
}

test("앞 실행이 남긴 붙이기를 새것으로 덮어, 켜서 끝낼 때까지 실제 사이트를 여는 브라우저가 없다", async () => {
  const { stages, seen, now } = slot("옛 가게");
  const { failure, kept } = await withStages(stages, async () => {
    assert.deepEqual(new Set(seen), new Set(["옛 가게", "새 가게"]));
    assert.equal(now().program, "새 가게");
  });
  assert.equal(failure, undefined);
  assert.deepEqual(kept, []);
  assert.equal(now().program, "");
  // 떼는 틈에 켜진 것도 꺼졌고, 남은 것은 모두 되돌린 뒤 가게를 끄는 동안 켜진 것이다
  assert.deepEqual(now().open, ["실제 사이트", "실제 사이트"]);
});

test("부탁을 받기 전에, 붙이기 전에 뜬 실제 브라우저를 모두 끈다", async () => {
  const { stages, now } = slot("");
  await withStages(stages, async () =>
    assert.deepEqual(new Set(now().open), new Set(["새 가게"])),
  );
});

test("격리를 확인하지 못하거나 멈추지 못하면 붙이기를 떼지 않고 알린다", async () => {
  for (const [broken, told] of [
    ["격리 확인", /모의 가게만 여는 상태로 둔다/],
    // 붙이기 전에 뜬 브라우저가 남았을 수 있다
    ["멈추기", /실제 사이트를 열 수 있다/],
  ] as const) {
    const { stages, seen, now } = slot("옛 가게", broken);
    const { failure, kept } = await withStages(stages, async () =>
      assert.fail("부탁하면 안 된다"),
    );
    assert.match(String(failure), new RegExp(`${broken} 실패`));
    assert.match(kept.join(), told);
    assert.equal(now().program, "새 가게");
    assert.ok(!seen.includes("실제 사이트"));
  }
});

test("붙이지 못했거나, 붙었는지 읽지 못하거나, 먼저 뜬 브라우저를 끄지 못하면 실제 사이트를 열 수 있다고 알린다", async () => {
  const work = async () => assert.fail("부탁하면 안 된다");
  for (const { stages } of [
    slot("", "붙이기"),
    slot("옛 가게", "붙이기", true),
    slot("", "멈추기"),
  ]) {
    const { kept } = await withStages(stages, work);
    assert.match(kept.join(), /실제 사이트를 열 수 있다/);
  }
  const { kept } = await withStages(slot("옛 가게", "붙이기").stages, work);
  assert.match(kept.join(), /모의 가게만 여는 상태로 둔다/);
});

test("가게를 띄우지 못하면 앞 실행이 남긴 붙이기를 그대로 둔다", async () => {
  const { stages, seen, now } = slot("옛 가게", "가게");
  await withStages(stages, async () => assert.fail("부탁하면 안 된다"));
  assert.equal(now().program, "옛 가게");
  assert.ok(!seen.includes("실제 사이트"));
});

test("대화의 도는 답과, 답을 기다리는 일과 카드까지 그만두게 하고 이미 끝난 것은 세지 않는다", async () => {
  const sent: string[] = [];
  const cards = [
    { state: "NEEDS_ACTION", workId: 3 },
    { state: "RUNNING", taskId: 4 },
    { state: "SUCCEEDED", workId: 5 },
    { state: "TIMED_OUT", workId: 6 },
    { state: "PLAN", workId: 8 },
    { state: "DEFERRED", workId: 9 },
  ];
  const bodies: Record<string, unknown> = {
    "/running": { running: true, executionId: 7 },
    "/tasks": { cards },
    "/product-offers": [
      { offerId: "가", status: "OPEN" },
      { offerId: "나", status: "CANCELLED" },
      {
        offerId: "다",
        status: "CHOSEN",
        purchaseApproval: { revision: 2, status: "READY" },
      },
      { offerId: "라", status: "CHOSEN", lastChoice: { canCancel: true } },
    ],
    "/works/6/stop": { result: "ALREADY_ENDED" },
    "/works/8/stop": { result: "STOPPED" },
    "/works/9/stop": { result: "STOPPED" },
  };
  const room = "/chat/conversations/방";
  const owner: Product = async (method, route) => {
    if (method === "POST") sent.push(route);
    return { ok: true, status: 200, body: bodies[route.replace(room, "")] };
  };
  assert.equal(await stopRoom(owner, "방"), 8);
  assert.deepEqual(sent, [
    "/chat/executions/7/stop",
    `${room}/works/3/stop`,
    `${room}/tasks/4/stop`,
    `${room}/works/6/stop`,
    `${room}/works/8/stop`,
    `${room}/works/9/stop`,
    "/product-offers/가/cancel",
    "/product-offers/다/purchase-approval",
    "/product-offers/라/cancel",
  ]);
});

test("나중에 하기로 내린 결제 할 일만 그만두고 다른 할 일은 두고 간다", async () => {
  const sent: string[] = [];
  const owner: Product = async (method, route) => {
    if (method === "POST") sent.push(route);
    const body = [
      { id: "결제", paymentResumable: true },
      { id: "장보기", paymentResumable: false },
    ];
    return { ok: true, status: 200, body };
  };
  assert.equal(await dropPayments(owner), 1);
  assert.deepEqual(sent, ["/follow-ups/결제/drop"]);
});

test("막 맡겨 카드가 되지 않은 일이 있으면 아직 남은 것으로 센다", async () => {
  const bodies: Record<string, unknown> = {
    running: { running: false },
    tasks: { cards: [], recheckAt: "2026-12-27T00:00:00Z" },
    "product-offers": [],
  };
  const owner: Product = async (_method, route) => ({
    ...{ ok: true, status: 200 },
    body: bodies[route.split("/").at(-1)!],
  });
  assert.equal(await stopRoom(owner, "방"), 1);
});

test("브라우저를 끄는 사이 새로 시작한 일도 멈추고, 멈추지 않으면 알린다", async () => {
  const left = [2, 0, 1, 0, 0];
  const done: string[] = [];
  const stopWork = async () => {
    done.push("일");
    return left.shift()!;
  };
  const stopBrowsers = async () => done.push("브라우저");
  await quiet(stopWork, stopBrowsers, { pollMs: 1 });
  assert.deepEqual(done, [
    ...["일", "일", "브라우저", "일"],
    ...["일", "브라우저", "일"],
  ]);
  await assert.rejects(
    quiet(async () => 1, stopBrowsers, { pollMs: 1, limitMs: 10 }),
    /1개가 멈추지 않는다/,
  );
});

test("상황마다 횟수를 받고, 적지 않으면 plain 을 3번 돌린다", () => {
  const { situations } = readData().data;
  const plan = (...argv: string[]) => planOf(argv, situations);
  assert.deepEqual(plan().rounds, [{ id: "plain", times: 3 }]);
  assert.deepEqual(plan("plain=1", "price-up").rounds, [
    { id: "plain", times: 1 },
    { id: "price-up", times: 3 },
  ]);
  assert.equal(plan("password", "--manual").manual, true);
});

test("없는 상황과 틀린 횟수, 저절로 못 돌리는 상황, 가게가 다른 상황은 켜기 전에 거절한다", () => {
  const { situations } = readData().data;
  for (const [argv, why] of [
    [["없음"], /없는 상황이다: 없음/],
    [["plain=0"], /횟수는/],
    [["plain="], /횟수는/],
    [["plain", "plain=2"], /두 번 적었다/],
    [["plain", "price-up", "--manual"], /하나만/],
    [["similar-order"], /저절로 돌리지 못한다.*pastOrders/],
    [["movie-plain"], /저절로 돌리지 못한다.*회차와 좌석/],
    [["coupang-minimum"], /저절로 돌리지 못한다.*승인 없이/],
    [["plain", "coupang-cash"], /한 가게의 상황만/],
  ] as const)
    assert.throws(() => planOf([...argv], situations), why);
});

test("비슷한 앞 주문과 승인이 없는 것, 영화 예매를 뺀 모든 상황은 가게마다 저절로 돌린다", () => {
  const { situations } = readData().data;
  const skipped = ["similar-order", "coupang-minimum"];
  const auto = situations.filter(({ id }) => !id.startsWith("movie-"));
  for (const [, own] of Map.groupBy(auto, (one) => one.malls[0]!)) {
    const ids = own.map(({ id }) => id).filter((id) => !skipped.includes(id));
    assert.equal(planOf(ids, situations).rounds.length, ids.length);
  }
});

test("제안된 작업 메모만 지우고 센다. 0건이 아니거나 세지 못하면 던진다", () => {
  const sent: string[] = [];
  const answering = (rows: string[]) => (sql: string) => {
    sent.push(sql);
    return rows;
  };
  forgetMemos(answering(["0"]));
  const [remove, count] = sent[0]!.split("\n");
  const only = /status = 'PROPOSED' AND task_proposal IS NOT NULL;$/;
  assert.match(remove!, /^DELETE FROM memory WHERE scope = 'SERVICE'/);
  assert.match(remove!, only);
  assert.match(count!, only);
  assert.throws(() => forgetMemos(answering(["2"])), /2건 남아/);
  assert.throws(() => forgetMemos(answering([])), /남아/);
});
