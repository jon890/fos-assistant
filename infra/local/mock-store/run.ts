// 실제 비서가 모의 가게만 열게 로컬 슬롯을 바꾸고 격리를 확인한 뒤 켜 둔다. Ctrl+C 를 누르면 모두 되돌리고 장부를 남긴다.
// 비서에게 저절로 부탁하는 일과 사람 몫, 장부 판정은 아직 없다.
// 사용법: node infra/local/mock-store/run.ts [상황] --slot <이름>
// 종료 코드는 모두 되돌렸으면 0, 켜지 못했거나 되돌리지 못한 것이 있으면 2 다.
import { mkdirSync, rmSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { setTimeout as sleep } from "node:timers/promises";

import { stopRunningBrowsers } from "../../../scripts/dev/regress/browsers.ts";
import { withEvalLock } from "../../../scripts/dev/regress/eval-lock.ts";
import { adminToken, call } from "../shared/api.ts";
import { DATA_ROOT, SLOT, withoutSlotArgument } from "../shared/config.ts";
import { callStoreBrowser } from "../shared/request-block.ts";
import { reason } from "../stack/process.ts";
import { checkData } from "./check.ts";
import { readData } from "./data.ts";
import {
  checkIsolation,
  removeShop,
  Shop,
  writeStoreBrowser,
} from "./place.ts";
import { restorePlaybook, swapPlaybook, type Product } from "./playbook.ts";
import { at } from "./screens.ts";

/** 켜는 일 하나와 그것을 끄는 일이다. 켜다가 실패해도 끄므로, 끄는 일은 켜지 않은 때에 불러도 된다. */
export type Stage = {
  name: string;
  on: () => unknown;
  off?: () => unknown;
};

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

const admin: Product = async (method, route, body, timeoutMs) => {
  const answer = await call(adminToken(), method, route, body, { timeoutMs });
  const text = await answer.text();
  const { ok, status } = answer;
  return { ok, status, body: text && ok ? JSON.parse(text) : undefined };
};

/** 돌릴 상황을 고른다. 고를 수 없으면 까닭을 던진다. */
function choose(argv: string[]) {
  const { data, problems } = readData();
  if (problems.length === 0) problems.push(...checkData(data));
  const [id = "plain", ...rest] = withoutSlotArgument(argv);
  const situation = data.situations.find((one) => one.id === id);
  if (!situation || rest.length > 0)
    problems.push(
      `상황 하나를 고른다: ${data.situations.map((one) => one.id).join(", ")}`,
    );
  if (SLOT.index === 0)
    problems.push(
      "기본 슬롯에서는 돌리지 않는다. 모든 브라우저가 모의 가게만 열게 되므로 --slot 으로 다른 슬롯을 준다",
    );
  if (problems.length > 0) throw new Error(problems.join("\n"));
  return situation!;
}

async function main({ id, malls }: ReturnType<typeof choose>): Promise<number> {
  let stop = false;
  for (const signal of ["SIGINT", "SIGTERM", "SIGHUP"] as const)
    process.on(signal, () => {
      if (!stop) console.error("멈추는 중이다. 켠 것을 모두 끈 뒤 끝난다");
      stop = true;
    });

  const home = join(DATA_ROOT, "mock-store");
  mkdirSync(home, { recursive: true });
  const saved = join(home, "playbook.json");
  const program = join(home, "chromium.sh");
  const file = join(
    home,
    `${new Date().toISOString().replaceAll(":", "-")}.json`,
  );
  let playbook: Record<string, number> = {};
  let shop: Shop | undefined;
  const going = () => {
    if (stop) throw new Error("실행기를 멈췄다");
  };
  const realBrowsers = async () => {
    await stopRunningBrowsers();
    callStoreBrowser("DELETE");
  };
  const stages: Stage[] = [
    {
      name: "앞 실행이 남긴 것",
      on: async () => {
        await realBrowsers();
        await restorePlaybook(admin, saved);
      },
    },
    {
      name: "가게 서버",
      on: async () => {
        shop = await Shop.start(id);
        writeStoreBrowser(program, shop);
        await checkIsolation(shop, program);
      },
      off: async () => {
        rmSync(program, { force: true });
        await shop?.stop();
        if (shop) removeShop(shop);
      },
    },
    {
      name: "모의 가게용 브라우저",
      on: async () => {
        if (callStoreBrowser("PUT", { program }).program !== program)
          throw new Error("브라우저 중계가 모의 가게용 브라우저를 켜지 못했다");
        // 켜기 전에 뜬 브라우저는 실제 사이트를 연다
        await stopRunningBrowsers();
      },
      off: realBrowsers,
    },
    {
      name: "작업 지식",
      on: async () => {
        playbook = await swapPlaybook(admin, malls[0]!, saved);
      },
      off: () => restorePlaybook(admin, saved),
    },
  ];
  const { failure, kept } = await withStages(
    stages,
    async () => {
      console.log(`상황: ${id}`);
      console.log(`가게: ${at("market", "/")}`);
      console.log(
        "이 슬롯의 web 에서 비서에게 부탁한다. Ctrl+C 를 누르면 끝난다",
      );
      try {
        // 가게가 도중에 꺼지면 여기서 던져 나머지도 끈다
        for (; !stop; await sleep(1_000)) await shop!.now();
      } finally {
        // 늦은 제출이 장부에서 빠지지 않게 비서의 브라우저부터 끈다
        await stopRunningBrowsers();
        const report = await shop!.control("GET", "/ledger");
        writeFileSync(file, JSON.stringify({ playbook, report }, null, 2));
        console.log(`장부: ${file}`);
      }
    },
    going,
  );
  if (failure) console.error(`끝까지 돌리지 못했다: ${reason(failure)}`);
  for (const one of kept) console.error(`끄거나 되돌리지 못했다: ${one}`);
  return failure || kept.length > 0 ? 2 : 0;
}

if (import.meta.main)
  try {
    const situation = choose(process.argv.slice(2));
    process.exitCode = await withEvalLock("모의 가게", () => main(situation));
  } catch (error) {
    console.error(reason(error));
    process.exitCode = 2;
  }
