import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { existsSync, readFileSync } from "node:fs";
import test from "node:test";
import { fileURLToPath } from "node:url";
import {
  commandFor,
  countTests,
  IMAGE_ONLY,
  InputError,
  parsePlan,
  type Plan,
  repositorySources,
  type Round,
  runRounds,
  summary,
} from "./pick-tests.ts";

const script = fileURLToPath(new URL("./pick-tests.ts", import.meta.url));
const workflow = readFileSync(".github/workflows/pick-tests.yml", "utf8");
const sources = {
  modules: ["core", "app"],
  serviceTests: [
    "act/acts.test.ts",
    "act/late-acts.test.ts",
    "server/shutdown.test.ts",
  ],
  specs: ["chat.spec.ts", "chat-queue.spec.ts", "my-chat.spec.ts"],
};
const backend = {
  PICK_KIND: "backend",
  PICK_MODULE: "app",
  PICK_FILTERS: "*ChatServiceTest",
  PICK_REPEAT: "1",
};
const parse = (env: Record<string, string>) =>
  parsePlan({ ...backend, ...env }, sources);
const web = (filters: string) =>
  parse({ PICK_KIND: "web", PICK_FILTERS: filters });
const passing = '<testcase name="a" classname="A" time="0.1"/>';
const failing =
  '<testcase name="b" classname="B"><failure message="x">y</failure></testcase>';

test("공백으로 나눈 필터와 반복 횟수의 양 끝을 받는다", () => {
  const plan = parse({
    PICK_FILTERS: " *ATest  com.b.BTest.a$b\n",
    PICK_REPEAT: "20",
  });
  assert.deepEqual(plan.targets, ["*ATest", "com.b.BTest.a$b"]);
  assert.equal(plan.repeat, 20);
  assert.equal(parse({ PICK_REPEAT: "1" }).repeat, 1);
});

test("브라우저 서비스 테스트는 하위 폴더에 있어도 파일 이름만으로 그 하나를 고른다", () => {
  const plan = parse({
    PICK_KIND: "browser-service",
    PICK_FILTERS: "acts.test.ts",
  });
  assert.deepEqual(plan.targets, ["act/acts.test.ts"]);
});

test("반복 횟수가 1 에서 20 까지의 정수가 아니면 거절한다", () => {
  for (const repeat of ["", "0", "21", "-1", "1.5", "1e1", "01", "3;ls", " 3"])
    assert.throws(() => parse({ PICK_REPEAT: repeat }), InputError, repeat);
});

test("모르는 종류와 저장소에 없는 Gradle 모듈은 거절한다", () => {
  assert.throws(() => parse({ PICK_KIND: "hermes" }), InputError);
  for (const module of ["", "web", "app:bootRun", "core app"])
    assert.throws(() => parse({ PICK_MODULE: module }), InputError, module);
  assert.equal(parse({ PICK_MODULE: "mysql" }).module, "mysql");
});

test("셸 글자나 옵션으로 읽힐 필터는 종류마다 거절한다", () => {
  const bad = [
    "$(id)",
    "`id`",
    "a;id",
    "a|b",
    "a&b",
    "a>b",
    "'a'",
    '"a"',
    "a\\b",
    "--init-script=x",
    "-x",
    "가",
  ];
  for (const filter of bad)
    for (const kind of ["backend", "browser-service", "web"])
      assert.throws(
        () => parse({ PICK_KIND: kind, PICK_FILTERS: `Good ${filter}` }),
        // 파일을 찾지 못한 오류가 아니라 글자 검사의 오류여야 한다.
        /쓸 수 없는 글자/,
        `${kind} ${filter}`,
      );
});

test("필터가 비면 전체를 돌리지 않고 거절한다", () => {
  for (const filters of ["", "  \n"])
    assert.throws(() => parse({ PICK_FILTERS: filters }), /필터를 하나 이상/);
});

test("웹 필터는 이름이 같은 파일을 먼저 고르고 없으면 이름의 일부로 찾는다", () => {
  assert.deepEqual(web("chat.spec.ts").targets, ["chat.spec.ts"]);
  assert.deepEqual(web("chat.spec.ts:12").targets, ["chat.spec.ts:12"]);
  assert.deepEqual(web("chat- my").targets, [
    "chat-queue.spec.ts",
    "my-chat.spec.ts",
  ]);
  assert.deepEqual(web("queue chat-queue").targets, ["chat-queue.spec.ts"]);
});

test("필터 여럿 가운데 하나라도 맞는 테스트 파일이 없으면 준비 전에 실패한다", () => {
  assert.throws(
    () => web("chat.spec.ts nothing"),
    /테스트 파일이 없다: nothing/,
  );
});

test("이미지 안에서만 도는 브라우저 서비스 테스트는 돌릴 곳을 알리고 거절한다", () => {
  assert.throws(
    () => parse({ PICK_KIND: "browser-service", PICK_FILTERS: "shutdown" }),
    /Browser image 워크플로/,
  );
  for (const file of IMAGE_ONLY)
    assert.ok(existsSync(`browser/tests/${file}`), file);
});

test("저장소에서 Gradle 모듈과 두 종류의 테스트 파일을 읽는다", () => {
  const found = repositorySources();
  assert.ok(found.modules.includes("core") && found.modules.includes("app"));
  assert.ok(found.serviceTests.includes("act/acts.test.ts"));
  assert.ok(found.specs.includes("chat.spec.ts"));
});

test("백엔드 명령은 필터마다 인자 하나를 만들고 회차마다 다시 돌린다", () => {
  const call = commandFor(
    parse({ PICK_FILTERS: "*A *B" }),
    sources.modules,
    "/out",
  );
  assert.deepEqual(call.args, [
    ":app:test",
    "--rerun",
    "--tests=*A",
    "--tests=*B",
  ]);
  assert.deepEqual(call.results, ["backend/app/build/test-results/test"]);
});

test("mysql 모듈은 실제 MySQL 을 띄우는 스크립트로 돌리고 모든 모듈의 결과를 읽는다", () => {
  const call = commandFor(
    parse({ PICK_MODULE: "mysql" }),
    sources.modules,
    "/out",
  );
  assert.deepEqual(call.args, [
    "../scripts/checks/migrations/check-mysql-migration.ts",
    "--tests=*ChatServiceTest",
  ]);
  assert.ok(existsSync("scripts/checks/migrations/check-mysql-migration.ts"));
  assert.deepEqual(call.results, [
    "backend/core/build/test-results/mysqlMigrationTest",
    "backend/app/build/test-results/mysqlMigrationTest",
  ]);
});

test("결과 XML 에서 돌린 것, 건너뛴 것, 실패한 것을 나눠 세고 출력에 든 태그는 세지 않는다", () => {
  const counts = countTests([
    `<testsuite name="s" tests="9">${passing}${failing}
     <testcase name="c" classname="C"><skipped/></testcase>
     <testcase name="d &lt;1&gt; > e" classname="test" file="x/d.test.ts"><error/></testcase>
     <system-out><![CDATA[${failing}]]></system-out></testsuite>`,
  ]);
  assert.deepEqual(counts, {
    ran: 3,
    skipped: 1,
    failed: ["B b", "x/d.test.ts d <1> > e"],
    suites: ["A", "B", "x/d.test.ts"],
  });
});

test("돌린 테스트가 없으면 명령이 성공해도 실패하고 더 돌리지 않는다", () => {
  for (const xmls of [
    [],
    ['<testcase name="c" classname="C"><skipped/></testcase>'],
  ]) {
    let rounds: Round[] = [];
    const passed = runRounds(
      5,
      () => ({ status: 0, xmls }),
      (now) => (rounds = [...now]),
    );
    assert.equal(passed, false);
    assert.equal(rounds.length, 1);
    assert.match(
      summary(parse({}), rounds),
      /\| 1 \| 돌린 테스트 없음 \| 0 \|/,
    );
  }
});

test("한 회차만 실패해도 끝까지 돌린 뒤 실패하고, 실패한 회차를 표에 남긴다", () => {
  let text = "";
  let reports = 0;
  const plan: Plan = parse({ PICK_REPEAT: "3" });
  const passed = runRounds(
    3,
    (round) =>
      round === 2
        ? { status: 1, xmls: [passing + failing] }
        : { status: 0, xmls: [passing] },
    (rounds) => {
      reports += 1;
      text = summary(plan, rounds);
    },
  );
  assert.equal(passed, false);
  assert.equal(reports, 3);
  assert.match(text, /3회 가운데 3회를 돌려 2회 통과했다/);
  assert.match(text, /^\| 1 \| 통과 \| 1 \| 0 \| 0 \|/m);
  assert.match(text, /^\| 2 \| 실패 \| 2 \| 1 \| 0 \|/m);
  assert.match(text, /^\| B b \| 2 \|$/m);
});

test("모든 회차가 통과해야 통과하고, 테스트가 통과해도 명령이 실패하면 실패한다", () => {
  const run = (status: number | null) =>
    runRounds(
      2,
      () => ({ status, xmls: [passing] }),
      () => {},
    );
  assert.equal(run(0), true);
  assert.equal(run(1), false);
  assert.equal(run(null), false);
});

test("잘못된 입력은 어떤 명령도 부르지 않고 실패로 끝난다", () => {
  for (const command of ["check", "run"]) {
    const result = spawnSync(process.execPath, [script, command], {
      encoding: "utf8",
      env: { PATH: "", ...backend, PICK_FILTERS: "$(touch x)" },
    });
    assert.equal(result.status, 2);
    assert.match(result.stderr, /쓸 수 없는 글자/);
  }
});

test("워크플로는 손으로만 부르고 읽기 권한만 가지며 비밀값을 쓰지 않는다", () => {
  assert.match(
    workflow,
    /^on:\n {2}workflow_dispatch:\n(?: {4}.*\n)+\npermissions:\n {2}contents: read\n\n/m,
  );
  assert.equal(workflow.match(/permissions:/g)?.length, 1);
  assert.doesNotMatch(workflow, /secrets|github\.token/);
  assert.match(workflow, /persist-credentials: false/);
  // 부른 브랜치의 코드를 받는다. ref 를 주면 다른 코드를 돌린다.
  assert.doesNotMatch(workflow, /^\s+ref:/m);
});

test("워크플로의 셸 명령에는 식을 넣지 않고 입력은 env 로만 넘긴다", () => {
  const runs = [
    ...workflow.matchAll(/^( +)(?:- )?run: (.*(?:\n(?:\1 {2,}.*|\s*))*)/gm),
  ];
  assert.equal(runs.length, workflow.match(/\brun: /g)?.length);
  for (const [, , body] of runs) assert.doesNotMatch(body, /\$\{\{/);
  for (const name of ["kind", "module", "filters", "repeat"])
    assert.match(
      workflow,
      new RegExp(
        `^ {6}PICK_${name.toUpperCase()}: \\$\\{\\{ inputs\\.${name} \\}\\}$`,
        "m",
      ),
    );
});

test("job 은 하나이고 이름이 필수 체크와 겹치지 않는다", () => {
  const jobs = workflow.slice(workflow.indexOf("\njobs:\n"));
  const names = [...jobs.matchAll(/^ {4}name: (.+)$/gm)].map(
    ([, name]) => name,
  );
  assert.deepEqual(names, ["pick-tests"]);
  assert.deepEqual(
    [...jobs.matchAll(/^ {2}([\w-]+):$/gm)].map(([, id]) => id),
    names,
  );
  for (const required of ["unit", "quality", "public-safe", "required"])
    assert.ok(!names.includes(required));
});
