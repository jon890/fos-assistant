#!/usr/bin/env node
// 로컬 실제 검증 스택에서 시나리오를 실제 모델로 돌리고, 칸마다 통과 횟수와 비용을 남긴다.
// 시나리오는 기능의 품질 묶음에서 읽는다. 형식과 쓰는 법은 infra/local/README.md 가 갖는다.
//
//   node scripts/dev/local-regress.ts                      # 사람 없이 도는 시나리오 전체
//   node scripts/dev/local-regress.ts --scenario chat-today-date --repeat 1
//   node scripts/dev/local-regress.ts --changed            # 바꾼 파일에 걸린 시나리오만(PR 열기 전)
//   node scripts/dev/local-regress.ts --with-human         # 사람 계정 칸도 돈다. 사람 단계 앞에서 멈춰 기다린다
//   node scripts/dev/local-regress.ts schedule install     # 맥에서 밤마다 사람 없이 도는 칸 전체를 돌린다(launchd)
//   node scripts/dev/local-regress.ts compare <앞 결과> <뒤 결과>   # 두 결과에 모두 있는 문항만 견주고, 통과한 답을 문항마다 하나씩 싣는다
//   node scripts/dev/local-regress.ts --slot a ...          # 슬롯 a 의 스택에 돈다. 없으면 기본 슬롯이고, 연결된 워크트리에서는 멈춘다
//
// 이 명령을 무거운 검사 대기열(orch slot heavy)로 감싸지 않는다. 스택을 다시 띄우는 구간만 스스로 대기열을 거치고,
// 모델의 답을 기다리는 동안에는 자리를 쥐지 않는다. 대신 평가는 같은 슬롯에서 한 건씩, 이 머신에서 세 건까지 함께 돈다(EVAL_SEATS).
//
// 결과는 저장소 밖 결과 자리에 실행마다 남기고, 직전 실행과 비교해 새로 실패한 칸을 맨 위에 보인다.
// `result.json` 과 `report.md` 에는 답 본문, 토큰, 개인 정보를 남기지 않는다. 평가 API 가 주는 판정 코드, 실행 오류 코드, 도구 수, 토큰 수, 모델 이름만 남긴다.
// 통과한 답의 글은 같은 자리의 `answers.json` 과 비교 보고에만 둔다. 화면 출력과 알림에는 넣지 않는다.
import { spawnSync } from "node:child_process";
import { mkdirSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { createInterface } from "node:readline/promises";
import { parseArgs } from "node:util";

import {
  ensureModelRoute,
  modelRouteProblem,
  pinnedModelProblem,
} from "../../infra/local/local-stack.ts";
import {
  adminToken,
  BASE_URL,
  evaluationToken,
  LocalApiError,
} from "../../infra/local/shared/api.ts";
import {
  SLOT,
  SOURCE_ROOT as ROOT,
  withoutSlotArgument,
} from "../../infra/local/shared/config.ts";
import {
  answerWatcher,
  readConversation,
  writeAnswers,
  type PassedAnswer,
} from "./regress/answers.ts";
import { addEval, emptyCell, newStreak, type Cell } from "./regress/cells.ts";
import { compareResults } from "./regress/compare.ts";
import {
  attachConnectors,
  LeftoverError,
  leftoverText,
} from "./regress/connectors.ts";
import { firstLine, RegressError } from "./regress/error.ts";
import { withEvalLock } from "./regress/eval-lock.ts";
import { ensureEvaluationUser } from "./regress/evaluation-user.ts";
import {
  anyEvalRunning,
  runEval,
  type ModelPin,
} from "./regress/evaluation.ts";
import { runHuman } from "./regress/human.ts";
import {
  alertNewFailures,
  alertRunFailure,
  schedule,
} from "./regress/nightly.ts";
import {
  latestCells,
  newFailures,
  pastRecords,
  RESULT_ROOT,
  resultDirName,
  writeProgress,
  type RunRecord,
} from "./regress/record.ts";
import { render } from "./regress/report.ts";
import {
  BlockLeftError,
  clearLeftBlock,
  withRequestBlock,
} from "./regress/request-block.ts";
import {
  changedFiles,
  chooseScenarios,
  loadScenarios,
  unfinishedScenarios,
} from "./regress/scenario.ts";
import { bundlesLoaded, resetStack, runStack } from "./regress/stack.ts";

const USAGE = `사용법: node scripts/dev/local-regress.ts [--slot <이름>] [--scenario <이름>]... [--changed [--base <브랜치>]] [--with-human] [--reset-db] [--repeat <횟수>]
                                        [--provider <provider> --model <모델> | --tier <단계>] [--nightly]
       node scripts/dev/local-regress.ts schedule <install|remove>
       node scripts/dev/local-regress.ts [--slot <이름>] compare <앞 결과> <뒤 결과>   결과는 결과 자리의 폴더 이름이나 경로다
결과 자리: ${RESULT_ROOT}. 종료 코드: 0 모두 통과, 1 실패한 칸이 있다, 2 사용법이나 환경 오류`;

async function main(argv: string[]): Promise<number> {
  if (argv[0] === "schedule") {
    schedule(argv[1]);
    return 0;
  }
  // 연결된 워크트리에서는 어느 명령이든 --slot 을 적어야 한다. 결과 이름으로 읽지 않게 뺀다
  const [command, ...names] = withoutSlotArgument(argv);
  if (command === "compare") {
    console.log(compareResults(names));
    return 0;
  }
  const { values } = parseArgs({
    args: argv,
    options: {
      scenario: { type: "string", multiple: true },
      changed: { type: "boolean" },
      base: { type: "string" },
      "with-human": { type: "boolean" },
      repeat: { type: "string" },
      provider: { type: "string" },
      model: { type: "string" },
      tier: { type: "string" },
      nightly: { type: "boolean" },
      "reset-db": { type: "boolean" },
      // 값은 infra/local/shared/config.ts 가 명령 인자에서 바로 읽는다. 여기서는 받기만 한다
      slot: { type: "string" },
      help: { type: "boolean", short: "h" },
    },
  });
  if (values.help) {
    console.log(USAGE);
    return 0;
  }
  const repeatOverride =
    values.repeat === undefined ? null : Number(values.repeat);
  if (
    repeatOverride !== null &&
    (!Number.isInteger(repeatOverride) || repeatOverride < 1)
  )
    throw new RegressError("--repeat 는 1 이상의 정수다");
  if ((values.provider === undefined) !== (values.model === undefined))
    throw new RegressError("--provider 와 --model 은 함께 준다");
  const pin: ModelPin = values.model
    ? {
        model: {
          provider: values.provider!,
          model: values.model,
          reasoningEffort: null,
        },
      }
    : values.tier
      ? { tier: values.tier }
      : {};

  // 감싸면 평가 차례와 모델의 답을 기다리는 내내 무거운 자리를 쥔다
  if (process.env.HEAVY_SLOT_HELD)
    throw new RegressError(
      "orch slot heavy 로 감싸지 않고 부른다. 스택을 다시 띄우는 구간만 스스로 대기열을 거친다",
    );

  const record: RunRecord = {
    startedAt: new Date().toISOString(),
    commit: spawnSync("git", ["rev-parse", "HEAD"], {
      cwd: ROOT,
      encoding: "utf-8",
    }).stdout.trim(),
    cells: [],
    skipped: [],
  };
  const { chosen, skipped } = chooseScenarios(loadScenarios(), {
    names: values.scenario ?? null,
    changed: values.changed ? changedFiles(values.base ?? "origin/main") : null,
    withHuman: values["with-human"] ?? false,
    resetDb: values["reset-db"] ?? false,
  });
  record.skipped = skipped;

  // 사람 계정 칸은 관리자 본인 대화로 보내 평가 API 의 모델 고정이 닿지 않는다. 다른 모델의 결과를 고정한 모델의 결과로 남기지 않게 거절한다
  const pinnedHuman = chosen.filter((scenario) => scenario.human);
  if (Object.keys(pin).length > 0 && pinnedHuman.length > 0)
    throw new RegressError(
      `사람 계정 시나리오(${pinnedHuman.map((scenario) => scenario.name).join(", ")})는 관리자 본인 대화로 돌아 --provider, --model, --tier 를 적용하지 못한다. 모델 고정 없이 돌리거나 --scenario 로 사람 칸을 뺀다`,
    );
  if (chosen.length === 0)
    throw new RegressError(
      `돌릴 시나리오가 없다. 고른 조건에 맞는 시나리오가 없거나 모두 꺼져 있다(${record.skipped.map((skip) => skip.scenario).join(", ") || "없음"})`,
    );
  const health = await fetch(`${BASE_URL}/actuator/health`, {
    signal: AbortSignal.timeout(5_000),
  }).catch(() => null);
  if (!health?.ok)
    throw new RegressError(
      `슬롯 ${SLOT.name} 의 로컬 스택이 떠 있지 않다. node infra/local/local-stack.ts --slot ${SLOT.name} up 을 먼저 돌린다`,
    );
  // 시나리오 묶음이 바뀌었으면 Control Plane 이 다시 읽어야 한다. up 이 묶음을 다시 쓰고 바뀐 컨테이너만 다시 띄운다.
  // 도는 Control Plane 이 이미 같은 묶음을 읽었으면 up 을 부르지 않는다. 다른 worker 가 띄운 스택을 이 checkout 의
  // compose 설정으로 다시 만들지 않으려는 것이다
  if (!bundlesLoaded()) runStack(["up", "backend"]);
  // 고정한 모델은 바꾸지 않는다. 쓸 수 없는 provider 로 모든 칸을 실패시키기 전에 멈춘다
  const pinProblem = pinnedModelProblem(values.provider);
  if (pinProblem)
    throw new RegressError(
      `--provider ${values.provider} 를 지금 쓸 수 없다. 지금 쓰는 모델은 ${pinProblem}. 모델 고정 없이 돌리면 쓸 수 있는 provider 로 돈다`,
    );
  await clearLeftBlock(anyEvalRunning);
  await ensureModelRoute();
  const modelProblem = modelRouteProblem();
  if (modelProblem) throw new RegressError(modelProblem);
  await ensureEvaluationUser(adminToken(), false, values.provider);

  const cells = new Map<string, Cell>();
  const prompt = values["with-human"]
    ? createInterface({ input: process.stdin, output: process.stderr })
    : null;
  const streak = newStreak();
  const rounds = new Map<string, number>();
  const dir = join(RESULT_ROOT, resultDirName(record.startedAt, SLOT.name));
  const unrun: string[] = [];
  const answers: PassedAnswer[] = [];
  for (const scenario of chosen) {
    const repeat = repeatOverride ?? scenario.repeat;
    for (let round = 1; round <= repeat && !streak.stop; round++) {
      if (round > 1 && scenario.intervalMinutes > 0) {
        console.error(
          `[${scenario.name}] 실제 사이트를 거듭 열지 않게 ${scenario.intervalMinutes}분 기다린다`,
        );
        await new Promise((done) =>
          setTimeout(done, scenario.intervalMinutes * 60_000),
        );
      }
      console.error(`[${scenario.name} ${round}/${repeat}] 도는 중`);
      rounds.set(scenario.name, round);
      let left: string[] = [];
      try {
        if (scenario.human && prompt) {
          // 사람 계정 칸은 평가 사용자가 아니라 로그인한 관리자 본인 계정으로 보낸다. 본인 데이터는 지우거나 되돌리지 않는다
          unrun.push(
            ...(await runHuman(
              adminToken(),
              scenario,
              round,
              repeat,
              prompt,
              cells,
              streak,
              record,
            )),
          );
          continue;
        }
        if (scenario.freshProfile) await resetStack();
        const watcher = answerWatcher(readConversation(adminToken));
        const view = await withEvalLock(
          `${scenario.name} ${round}/${repeat}`,
          async () => {
            // 빈 DB 에서 평가 사용자와 그 profile 을 새로 만들고 기다리지 않고 곧바로 돈다. 새 사용자의 첫 대화와 같은 순서다.
            // 만든 뒤에 차례를 기다리면 그 순서가 깨지므로 잠금 안에서 만든다
            if (scenario.freshProfile)
              await ensureEvaluationUser(adminToken(), true, values.provider);
            // 차례를 오래 기다려도 만료되지 않게 토큰은 잠금을 잡은 뒤 만든다
            const detach = await attachConnectors(
              evaluationToken,
              scenario.connectors,
            );
            try {
              return await withRequestBlock(scenario, round, record, () =>
                runEval(adminToken(), scenario.bundleId!, pin, watcher.watch),
              );
            } finally {
              // 떼지 못해도 던지지 않는다. 다 돈 평가 결과나 원래 오류를 덮지 않게 한다
              left = await detach();
            }
          },
        );
        addEval(cells, scenario.name, view, streak, !!pin.model);
        answers.push(...(await watcher.passed(view, scenario.name, round)));
      } catch (error) {
        const key = `${scenario.name}/(실행)`;
        const cell = cells.get(key) ?? emptyCell(scenario.name, "(실행)");
        cell.runs += 1;
        cell.failures.push(firstLine(error));
        cells.set(key, cell);
        if (error instanceof LeftoverError || error instanceof BlockLeftError)
          streak.stop ??= error.message;
      }
      if (left.length > 0) {
        console.error(leftoverText(left));
        streak.stop ??= leftoverText(left);
      }
      writeProgress(dir, { ...record, cells: [...cells.values()] });
      writeAnswers(dir, answers);
    }
  }
  prompt?.close();
  if (streak.stop)
    record.stopped = {
      reason: streak.stop,
      unfinished: [
        ...unrun,
        ...unfinishedScenarios(chosen, rounds, repeatOverride),
      ],
    };
  // 돌았는데 판정한 칸이 하나도 없는 시나리오는 실패로 센다. 모든 문항이 건너뜀이면 아무것도 확인하지 못한 것이다
  for (const scenario of chosen)
    if (
      rounds.has(scenario.name) &&
      ![...cells.values()].some((cell) => cell.scenario === scenario.name)
    )
      cells.set(
        `${scenario.name}/(칸 없음)`,
        emptyCell(
          scenario.name,
          "(칸 없음)",
          "판정한 문항이 없다. 모든 문항이 건너뜀이다",
        ),
      );
  record.cells = [...cells.values()];

  const fresh = newFailures(record.cells, latestCells(pastRecords()));
  mkdirSync(dir, { recursive: true });
  writeFileSync(
    join(dir, "result.json"),
    JSON.stringify(record, null, 2) + "\n",
  );
  const text = render(record, fresh);
  writeFileSync(join(dir, "report.md"), text);
  console.log(text);
  console.error(`결과: ${join(dir, "report.md")}`);
  const errored = record.cells.filter((cell) => cell.errored).length;
  if (errored > 0)
    console.error(
      `실행이 실패한 칸이 ${errored}개다. 답이 틀린 것으로 세지 않았다`,
    );
  if (record.stopped) console.error(record.stopped.reason);
  if (values.nightly && (fresh.length > 0 || errored > 0 || record.stopped))
    alertNewFailures(record.startedAt, text);
  return !record.stopped &&
    record.cells.every((cell) => cell.passed === cell.runs)
    ? 0
    : 1;
}

if (import.meta.main) {
  const argv = process.argv.slice(2);
  main(argv).then(
    (code) => process.exit(code),
    (error: unknown) => {
      if (argv.includes("--nightly")) alertRunFailure(error);
      console.error(
        error instanceof RegressError
          ? `${error.message}\n\n${USAGE}`
          : error instanceof LocalApiError
            ? error.message
            : error,
      );
      process.exit(2);
    },
  );
}
