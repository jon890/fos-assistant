// 실제 비서가 모의 가게만 열게 로컬 슬롯을 바꾸고 격리를 확인한 뒤, 상황마다 정한 횟수만큼 부탁하고 장부로 판정한다. 끝나면 모두 되돌린다.
// 사용법: node infra/local/mock-store/run.ts [상황[=횟수]...] --slot <이름>
//        node infra/local/mock-store/run.ts [상황] --manual --slot <이름>   켜 두기만 하고 사람이 부탁한다. Ctrl+C 로 끝낸다
// 모두 통과했으면 0, 실패한 회차가 있으면 1, 횟수를 채우지 못했거나 켜거나 되돌리지 못했으면 2 로 끝난다.
import { mkdirSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { setTimeout as sleep } from "node:timers/promises";

import { stopRunningBrowsers } from "../../../scripts/dev/regress/browsers.ts";
import { adminToken, call, LocalApiError, userToken } from "../shared/api.ts";
import {
  CONTAINER_PREFIX,
  DATA_ROOT,
  EVAL_LOCK_ROOT,
  SLOT,
  withoutSlotArgument,
} from "../shared/config.ts";
import { callStoreBrowser } from "../shared/request-block.ts";
import { acquireLockInTurn } from "../stack/locks.ts";
import { reason } from "../stack/process.ts";
import { slotQuery } from "../stack/slot-db.ts";
import { checkData } from "./check.ts";
import { readData, type Situation } from "./data.ts";
import { Knowledge } from "./knowledge.ts";
import { notYet, requestText, wantedOf } from "./person.ts";
import { paymentScreen } from "./movie-screen.ts";
import {
  checkIsolation,
  clockGapMs,
  removeShop,
  startShop,
  writeStoreBrowser,
  type Shop,
} from "./place.ts";
import { as, type Product } from "./product.ts";
import {
  exitCode,
  playRound,
  repeat,
  type Result,
  type Table,
} from "./rounds.ts";
import { at } from "./screens.ts";

/** 켜는 일 하나와 그것을 끄는 일이다. 켜다가 실패해도 끄므로, 끄는 일은 켜지 않은 때에 불러도 된다. */
export type Stage = { name: string; on: () => unknown; off?: () => unknown };

/**
 * 차례로 켜고 일을 한 뒤, 어떻게 끝나든 켠 것을 거꾸로 모두 끈다. 하나를 끄지 못해도 나머지를 끈다.
 * `kept` 는 끄지 못한 것의 이름과 까닭이다. `going` 은 멈추라고 했으면 던진다.
 */
export async function withStages(
  stages: Stage[],
  work: () => Promise<unknown>,
  going: () => void = () => {},
): Promise<{ failure?: unknown; kept: string[] }> {
  const begun: Stage[] = [];
  const kept: string[] = [];
  let failure: unknown;
  try {
    for (const stage of stages) {
      going();
      begun.unshift(stage);
      await stage.on();
    }
    going();
    await work();
  } catch (error) {
    failure = error;
  }
  for (const { name, off } of begun)
    try {
      await off?.();
    } catch (error) {
      kept.push(`${name}: ${reason(error)}`);
    }
  return { failure, kept };
}

type Turn = { running: boolean; executionId: number };
type Tasks = {
  cards: { state: string; workId?: number; taskId?: number }[];
  /** 막 맡겨 아직 카드가 되지 않은 일이 있으면 다시 볼 때다. */
  recheckAt?: string | null;
};
type Offers = {
  offerId: string;
  status: string;
  lastChoice?: { canCancel: boolean };
  purchaseApproval?: { revision: number; status: string };
}[];

/**
 * 대화 하나의 도는 답과 끝나지 않은 일을 그만두게 하고, 다시 확인해야 할 것의 수를 돌려준다.
 * 답을 기다리는 카드도 닫는다. 나중에 답하면 그 구매가 실제 브라우저에서 이어진다.
 */
export async function stopRoom(owner: Product, id: string): Promise<number> {
  const room = `/chat/conversations/${id}`;
  const read = async (route: string) => {
    const { ok, status, body } = await owner("GET", room + route);
    if (!ok) throw new Error(`대화를 읽지 못했다${route}: HTTP ${status}`);
    return body;
  };
  const turn = (await read("/running")) as Turn;
  let left = 0;
  if (turn.running) {
    left += 1;
    await owner("POST", `/chat/executions/${turn.executionId}/stop`);
  }
  const { cards, recheckAt } = (await read("/tasks")) as Tasks;
  if (recheckAt) left += 1;
  for (const { state, workId, taskId } of cards) {
    const live = ["RUNNING", "NEEDS_ACTION"].includes(state);
    if (!live && !["TIMED_OUT", "PLAN", "DEFERRED"].includes(state)) continue;
    const card = workId ? `works/${workId}` : `tasks/${taskId}`;
    const { body } = await owner("POST", `${room}/${card}/stop`);
    // 시간이 지났거나 나중에 하기로 한 카드는 이미 끝났어도 상태가 그대로라 이번에 그만둔 것만 센다
    if (live || (body as { result?: string })?.result === "STOPPED") left += 1;
  }
  // 비서가 맡기지 않고 직접 띄운 상품 카드는 일 카드에 나오지 않는다
  for (const offer of (await read("/product-offers")) as Offers) {
    const { status, revision } = offer.purchaseApproval ?? {};
    const card = `/product-offers/${offer.offerId}`;
    if (status === "READY" || status === "WAITING")
      await owner("POST", `${card}/purchase-approval`, {
        revision,
        decision: "STOP",
      });
    else if (offer.status === "OPEN" || offer.lastChoice?.canCancel)
      await owner("POST", `${card}/cancel`);
    else continue;
    left += 1;
  }
  return left;
}

/** 나중에 하기로 내린 결제 할 일을 그만둔다. 남겨 두면 "지금 하기" 가 비서를 실제 사이트로 보낸다. */
export async function dropPayments(owner: Product): Promise<number> {
  const { ok, status, body } = await owner("GET", "/follow-ups");
  if (!ok) throw new Error(`할 일을 읽지 못했다: HTTP ${status}`);
  const todos = (body as { id: string; paymentResumable: boolean }[]).filter(
    (one) => one.paymentResumable,
  );
  for (const { id } of todos) await owner("POST", `/follow-ups/${id}/drop`);
  return todos.length;
}

const query = (sql: string) =>
  slotQuery(`${CONTAINER_PREFIX}mysql`, sql).split("\n").filter(Boolean);

/**
 * 이 슬롯의 모든 대화를 멈추고, 아직 남은 일의 수를 돌려준다. 예약 작업처럼 대화 밖에서 도는 실행도 센다.
 * 막은 사용자는 카드에 답할 수 없고 제품이 읽기도 거절하므로 대화를 보지 않는다.
 */
async function stopRooms(): Promise<number> {
  const running = "SELECT id FROM agent_execution WHERE status = 'RUNNING';";
  let left = query(running).length;
  const rows = query(
    "SELECT u.email, BIN_TO_UUID(c.public_id) FROM conversation c JOIN app_user u ON u.id = c.user_id LEFT JOIN allowed_person p ON LOWER(p.email) = LOWER(u.email) WHERE c.deleted_at IS NULL AND COALESCE(p.enabled, TRUE);",
  ).map((row) => row.split("\t") as [email: string, id: string]);
  // 할 일을 그만두면 비서가 깨어날 수 있어 대화보다 먼저 닫는다
  for (const email of new Set(rows.map(([owner]) => owner)))
    left += await dropPayments(as(() => userToken(email)));
  for (const [email, id] of rows)
    left += await stopRoom(
      as(() => userToken(email)),
      id,
    );
  return left;
}

/** 비서의 일을 모두 멈추고 브라우저를 끈다. 끄는 사이 새로 시작한 일이 있으면 되풀이하고, 멈추지 않으면 던진다. */
export async function quiet(
  stopWork: () => Promise<number> = stopRooms,
  stopBrowsers: () => Promise<unknown> = stopRunningBrowsers,
  { pollMs = 2_000, limitMs = 120_000 } = {},
): Promise<void> {
  const deadline = Date.now() + limitMs;
  for (;;) {
    let left = await stopWork();
    if (left === 0) {
      await stopBrowsers();
      left = await stopWork();
    }
    if (left === 0) return;
    if (Date.now() > deadline)
      throw new Error(`비서가 하던 일 ${left}개가 멈추지 않는다`);
    await sleep(pollMs);
  }
}

/**
 * 가게와 비서의 브라우저를 켜고 끄는 차례다. 앞 실행이 남긴 붙이기는 지우지 않고 새것으로 덮는다.
 * 지운 채로 준비하면 그 틈에 뜬 브라우저가 실제 사이트를 연다. 같은 까닭으로 격리도 붙인 채로 확인한다.
 */
export function shopStages(steps: {
  open: () => unknown;
  close: () => unknown;
  attach: () => unknown;
  detach: () => unknown;
  /** 새 브라우저가 지금 모의 가게만 열면 참이다. 읽지 못하면 던진다. */
  attached: () => boolean;
  check: () => unknown;
  /** 비서의 일을 모두 멈추고 브라우저를 끈다. 멈추지 못하면 던진다. */
  quiet: () => unknown;
}): Stage[] {
  let begun = false;
  /** 붙이기 전에 떠 있던 브라우저까지 껐으면 참이다. */
  let cleared = false;
  let checked = false;
  return [
    { name: "가게 서버", on: steps.open, off: steps.close },
    {
      name: "모의 가게용 브라우저",
      on: async () => {
        // 답을 받지 못했어도 켜졌을 수 있다
        begun = true;
        await steps.attach();
        // 붙이기 전에 뜬 브라우저는 실제 사이트를 연다
        await steps.quiet();
        cleared = true;
        await steps.check();
        checked = true;
      },
      off: async () => {
        if (!begun) return;
        try {
          // 붙인 채로 멈춘다. 멈추지 못하거나 확인하지 못했으면 떼지 않는다
          await steps.quiet();
          cleared = true;
          if (!checked) throw new Error("격리를 확인하지 못했다");
        } catch (error) {
          // 읽지 못하면 붙지 않은 것으로 본다
          const safe =
            cleared && (await Promise.try(steps.attached).catch(() => false));
          const left = safe
            ? "모의 가게만 여는 상태로 둔다"
            : "실제 사이트를 열 수 있다. 구매를 부탁하지 않는다";
          throw new Error(`${reason(error)}. ${left}`);
        }
        await steps.detach();
        // 떼는 틈에 시작한 일과 켜진 브라우저를 다시 끈다
        await steps.quiet();
      },
    },
  ];
}

type Plan = { manual: boolean; rounds: { id: string; times: number }[] };

/** 실행기는 상황의 첫 가게에서 돌린다. */
const mallOf = (situations: Situation[], id: string) =>
  situations.find((one) => one.id === id)?.malls[0];

/** 인자에서 상황과 횟수를 읽는다. 돌릴 수 없는 것이 있으면 까닭을 모아 던진다. */
export function planOf(argv: string[], situations: Situation[]): Plan {
  const manual = argv.includes("--manual");
  const names = argv.filter((one) => one !== "--manual");
  const problems: string[] = [];
  const rounds = (names.length > 0 ? names : ["plain"]).map((name) => {
    const [id = "", count = "3"] = name.split(/=(.*)/s);
    const situation = situations.find((one) => one.id === id);
    const why = situation && !manual && notYet(situation);
    if (!situation)
      problems.push(
        `없는 상황이다: ${id}. ${situations.map((one) => one.id).join(", ")} 가운데 고른다`,
      );
    if (why)
      problems.push(
        `${id} 는 아직 저절로 돌리지 못한다(${why}). --manual 로 켜고 사람이 답한다`,
      );
    if (!/^[1-9]\d?$/.test(count))
      problems.push(`횟수는 1부터 99까지다: ${name}`);
    return { id, times: Number(count) };
  });
  if (new Set(rounds.map(({ id }) => id)).size < rounds.length)
    problems.push("같은 상황을 두 번 적었다");
  if (manual && rounds.length > 1)
    problems.push("--manual 은 상황 하나만 받는다");
  if (new Set(rounds.map(({ id }) => mallOf(situations, id))).size > 1)
    // 가게마다의 작업 지식이 같은 가게 주소를 갖게 되어 제품이 하나를 고르지 못한다
    problems.push("한 번에 한 가게의 상황만 돌린다");
  if (problems.length > 0) throw new Error(problems.join("\n"));
  return { manual, rounds };
}

function choose(argv: string[]) {
  const { data, problems } = readData();
  if (problems.length === 0) problems.push(...checkData(data));
  if (problems.length > 0) throw new Error(problems.join("\n"));
  return { data, plan: planOf(argv, data.situations) };
}

/** 관리자가 받아들이기 전의 공용 제안이다. 찾은 사람의 비서는 다음 대화에서 이것을 읽는다. */
const MEMOS =
  "FROM memory WHERE scope = 'SERVICE' AND collection = 'task-knowledge' AND status = 'PROPOSED' AND task_proposal IS NOT NULL";

/** 이 슬롯의 제안된 작업 메모를 지운다. 앞 회차의 비서가 정답을 적어 두면 다음 회차가 알고 시작한다. */
export function forgetMemos(run: (sql: string) => string[] = query): void {
  const [left] = run(`DELETE ${MEMOS};\nSELECT COUNT(*) ${MEMOS};`);
  if (left !== "0")
    throw new Error(
      `제안된 작업 메모가 ${left ?? "몇"}건 남아 시작하지 않는다`,
    );
}

/** 이 뒤로 구매 단추를 막은 규칙의 코드를 읽는다. 다른 사용자의 실행은 이 슬롯에 없다. */
function watchBlocks(): () => string[] {
  const [last = "0"] = query(
    "SELECT COALESCE(MAX(id), 0) FROM execution_event;",
  );
  return () =>
    query(
      `SELECT DISTINCT error_summary FROM execution_event WHERE id > ${Number(last)} AND error_summary LIKE 'money\\_recheck:%';`,
    );
}

/** 가게와 비서의 브라우저가 켜진 채인지 본다. 아니면 던진다. */
async function alive(shop: Shop, program: string): Promise<void> {
  await shop.now();
  if (callStoreBrowser("GET").program !== program)
    throw new Error("브라우저 중계가 모의 가게용 브라우저를 껐다");
}

/** 답을 기다리는 요청이 이보다 길면 끊는다. 답은 서버에서 이어지고 실행기는 상태를 읽어 기다린다. */
const SEND_MS = 280_000;

async function sendMessage(conversationId: string, text: string) {
  const answer = await call(
    ...([adminToken(), "POST", "/chat/messages"] as const),
    { conversationId, text },
    { timeoutMs: SEND_MS },
  ).catch((error: unknown) => {
    if (error instanceof LocalApiError) return undefined;
    throw error;
  });
  if (!answer || answer.ok) return;
  const { code = "" } = (await answer.json().catch(() => ({}))) as {
    code?: string;
  };
  throw new Error(`비서에게 보내지 못했다: HTTP ${answer.status} ${code}`);
}

/** 상황마다 되풀이하고, 회차마다 결과 파일을 고쳐 쓴다. */
async function runAll(
  { data, plan }: ReturnType<typeof choose>,
  { shop, knowledge }: { shop: Shop; knowledge: Knowledge },
  live: () => Promise<void>,
  file: string,
): Promise<Result[]> {
  const owner = as(adminToken);
  // 사람마다 대화방이 하나다. 만들기를 부르면 그 방을 준다
  const opened = await owner("POST", "/chat/conversations", {});
  if (!opened.ok) throw new Error(`대화를 열지 못했다: HTTP ${opened.status}`);
  const { conversationId: room } = opened.body as { conversationId: string };
  const table: Table = {
    ...{ owner, room, shop, quiet, watchBlocks, alive: live },
    send: (text) => sendMessage(room, text),
    forget: () => forgetMemos(),
    gapMs: () => clockGapMs(shop),
    paymentScreen: paymentScreen(owner),
  };
  console.log(`결과와 장부, 비서의 답을 회차마다 남긴다: ${file}`);
  const results = await repeat(
    plan.rounds,
    async (id) => {
      // 중계가 꺼졌으면 비서가 실제 사이트를 연다. 회차를 무효로 두지 않고 모두 멈춘다
      await live();
      const situation = data.situations.find((one) => one.id === id)!;
      const mall = data.malls.find((one) => one.id === situation.malls[0])!;
      const catalog = data.catalogs.find((one) => one.id === mall.catalog)!;
      return playRound(table, situation, (openedAt) => {
        const wanted = wantedOf(situation, catalog, openedAt);
        return {
          wanted,
          text: requestText(mall, wanted, situation.start?.seatsHeld),
        };
      });
    },
    (all, { id, rounds }, { verdict, reasons }) => {
      console.log(`${id} ${rounds.length}번째: ${verdict}`);
      for (const why of reasons) console.log(`  - ${why}`);
      writeFileSync(
        file,
        JSON.stringify(
          { knowledge: knowledge.versions, results: all },
          null,
          2,
        ),
      );
    },
  );
  for (const { id, times, passed, failed, invalid } of results)
    console.log(
      `${id}: ${passed}/${times} 통과, 실패 ${failed}, 무효 ${invalid}`,
    );
  return results;
}

/** 사람이 부탁하도록 켜 둔다. 멈추라고 하면 장부를 남긴다. */
async function hold(shop: Shop, live: () => Promise<void>, file: string) {
  console.log(`가게: ${at("market", "/")}`);
  console.log("이 슬롯의 web 에서 부탁한다. Ctrl+C 를 누르면 끝난다");
  try {
    // 가게가 도중에 꺼지면 여기서 던져 나머지도 끈다
    for (; ; await sleep(3_000)) await live();
  } catch (error) {
    // 사람이 켜 둔 것은 멈추라고 해야 끝난다
    if (!stop) throw error;
  } finally {
    // 늦은 제출이 장부에서 빠지지 않게 먼저 멈춘다. 멈추지 못한 것은 되돌릴 때 다시 멈추고 알린다
    await quiet().catch(() => {});
    const report = await shop.control("GET", "/ledger");
    writeFileSync(file, JSON.stringify(report, null, 2));
    console.log(`장부: ${file}`);
  }
}

let stop = false;

async function main(chosen: ReturnType<typeof choose>): Promise<number> {
  for (const signal of ["SIGINT", "SIGTERM", "SIGHUP"] as const)
    process.on(signal, () => {
      if (!stop) console.error("멈추는 중이다. 켠 것을 모두 끈 뒤 끝난다");
      stop = true;
    });

  const { data, plan } = chosen;
  const home = join(DATA_ROOT, "mock-store");
  mkdirSync(home, { recursive: true });
  const program = join(home, "chromium.sh");
  const mall = mallOf(data.situations, plan.rounds[0]!.id);
  const knowledge = new Knowledge(
    as(adminToken),
    data.malls.filter((one) => one.id === mall),
    data.malls.filter((one) => one.id !== mall),
  );
  let shop: Shop | undefined;
  let results: Result[] = [];
  const going = () => {
    if (stop) throw new Error("실행기를 멈췄다");
  };
  const stages = shopStages({
    open: async () => {
      shop = await startShop(plan.rounds[0]!.id);
      writeStoreBrowser(program, shop);
    },
    close: async () => {
      await shop?.stop();
      if (shop) removeShop(shop);
    },
    attach: () => {
      if (callStoreBrowser("PUT", { program }).program !== program)
        throw new Error("브라우저 중계가 모의 가게용 브라우저를 켜지 못했다");
    },
    detach: () => callStoreBrowser("DELETE"),
    attached: () => callStoreBrowser("GET").program !== "",
    check: () => checkIsolation(shop!, program),
    quiet,
  });
  stages.push({
    name: "작업 지식",
    on: () => knowledge.swap(),
    off: () => knowledge.restore(),
  });
  const { failure, kept } = await withStages(
    stages,
    async () => {
      const live = async () => {
        going();
        await alive(shop!, program);
      };
      const file = (kind: string) => join(home, `${kind}-${Date.now()}.json`);
      if (plan.manual) return hold(shop!, live, file("ledger"));
      const place = { shop: shop!, knowledge };
      results = await runAll(chosen, place, live, file("result"));
    },
    going,
  );
  if (failure) console.error(`끝까지 돌리지 못했다: ${reason(failure)}`);
  for (const one of kept) console.error(`끄거나 되돌리지 못했다: ${one}`);
  return failure || kept.length > 0 ? 2 : exitCode(results);
}

if (import.meta.main)
  try {
    if (SLOT.index === 0)
      throw new Error(
        "기본 슬롯에서는 돌리지 않는다. 모든 브라우저가 모의 가게만 열게 되므로 --slot 으로 다른 슬롯을 준다",
      );
    const chosen = choose(withoutSlotArgument(process.argv.slice(2)));
    // 같은 슬롯의 평가와 겹치지 않게 eval-lock.ts 와 같은 잠금을 잡는다. 사람을 기다리므로 머신의 평가 자리는 잡지 않는다
    const release = await acquireLockInTurn(
      `슬롯 ${SLOT.name} 의 평가`,
      join(EVAL_LOCK_ROOT, `slot-${SLOT.name}.lock`),
      () => `모의 가게, pid ${process.pid}`,
    );
    process.exitCode = await main(chosen).finally(release);
  } catch (error) {
    console.error(reason(error));
    process.exitCode = 2;
  }
