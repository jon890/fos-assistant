import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { test } from "node:test";
import { fileURLToPath } from "node:url";
import {
  pickScenarios,
  requestedScenarios,
  rerunCommand,
  UsageError,
  type Scenario,
} from "../harness.ts";
import { BASE_SCENARIOS, SCENARIOS } from "../scenario-list.ts";

const scenario = (name: string, needs?: readonly Scenario[]): Scenario => ({
  name,
  needs,
  run: async () => {},
});
const login = scenario("로그인");
const register = scenario("등록");
const chat = scenario("대화");
const prepare = scenario("준비", [chat]);
const evaluate = scenario("평가", [prepare]);
const ALL = [login, register, chat, scenario("알림"), prepare, evaluate];
const BASE = [login, register];

const pick = (...names: string[]): string[] =>
  pickScenarios(ALL, BASE, names).map((item) => item.name);

test("옵션이 없으면 등록된 시나리오를 모두 그대로 돌린다", () => {
  assert.deepEqual(requestedScenarios([]), []);
  assert.equal(pickScenarios(ALL, BASE, []), ALL);
});

test("--scenario 를 여러 번 주면 이름을 모두 받고, 돌리는 순서는 등록 순서다", () => {
  const names = requestedScenarios([
    "--scenario",
    "알림",
    "--scenario=대화",
    "--scenario",
    "알림",
  ]);
  assert.deepEqual(names, ["알림", "대화", "알림"]);
  assert.deepEqual(pick(...names), ["로그인", "등록", "대화", "알림"]);
});

test("고른 시나리오가 기대는 앞 시나리오를 거슬러 올라가 함께 돌린다", () => {
  assert.deepEqual(pick("평가"), ["로그인", "등록", "대화", "준비", "평가"]);
});

test("바탕 시나리오를 고르면 그보다 앞의 바탕만 함께 돌린다", () => {
  assert.deepEqual(pick("로그인"), ["로그인"]);
  assert.deepEqual(pick("등록"), ["로그인", "등록"]);
});

test("모르는 이름이 하나라도 있으면 그 이름과 있는 이름을 보이고 실패한다", () => {
  assert.throws(
    () => pick("대화", "없는 것"),
    (error: Error) => {
      assert.ok(error instanceof UsageError);
      assert.match(error.message, /모르는 시나리오다: 없는 것\n/);
      for (const { name } of ALL)
        assert.ok(error.message.includes(`\n  ${name}`), name);
      return true;
    },
  );
});

test("값이 없는 --scenario 와 모르는 옵션, 옵션 없이 적은 이름은 전체를 돌리지 않고 실패한다", () => {
  for (const argv of [["--scenario"], ["--scenarios", "대화"], ["대화"]])
    assert.throws(() => requestedScenarios(argv), UsageError);
});

test("러너는 모르는 이름을 받으면 아무것도 띄우지 않고 종료 코드 2 로 끝난다", () => {
  const run = spawnSync(
    process.execPath,
    [
      fileURLToPath(new URL("../run.ts", import.meta.url)),
      "--scenario",
      "없는 것",
    ],
    { encoding: "utf8", timeout: 10_000 },
  );
  assert.ifError(run.error);
  assert.equal(run.status, 2);
  assert.match(run.stderr, /모르는 시나리오다: 없는 것/);
  assert.doesNotMatch(run.stdout, /기동/);
});

test("등록된 시나리오의 이름은 겹치지 않고, 기대는 시나리오는 자기보다 앞에 등록돼 있다", () => {
  assert.equal(
    new Set(SCENARIOS.map(({ name }) => name)).size,
    SCENARIOS.length,
  );
  for (const base of BASE_SCENARIOS) assert.ok(SCENARIOS.includes(base));
  for (const [index, item] of SCENARIOS.entries())
    for (const needed of item.needs ?? []) {
      const at = SCENARIOS.indexOf(needed);
      assert.ok(at >= 0 && at < index, `${item.name} → ${needed.name}`);
    }
});

test("다시 돌리는 명령을 셸에 붙여 넣으면 빈칸과 따옴표가 든 이름도 그대로 전달된다", () => {
  for (const name of [...SCENARIOS.map((item) => item.name), "it's $HOME"]) {
    const command = rerunCommand(name).replace(
      "node test/e2e/run.ts",
      "printf '%s\\n'",
    );
    const { stdout } = spawnSync("sh", ["-c", command], { encoding: "utf8" });
    assert.equal(stdout, `--scenario\n${name}\n`);
  }
});
