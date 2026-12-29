// 회귀 실행기를 명령 그대로 띄워, 고르기부터 결과 파일과 종료 코드까지 한 번에 본다. 조각마다의 테스트는 local-regress.test.ts 가 갖는다.
// Control Plane 은 이 프로세스의 가짜 서버이고, docker, git, orch, launchctl 은 가짜 명령이다. 실제 스택과 모델은 부르지 않는다.
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import {
  appendFileSync,
  chmodSync,
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  readdirSync,
  rmSync,
  statSync,
  writeFileSync,
} from "node:fs";
import { createServer } from "node:http";
import type { AddressInfo } from "node:net";
import { availableParallelism, tmpdir } from "node:os";
import { delimiter, dirname, join, resolve } from "node:path";
import nodeTest, { describe, type TestContext } from "node:test";
import { pathToFileURL } from "node:url";

const ROOT = resolve(import.meta.dirname, "../..");
const COMMIT = "c".repeat(40);

/** 띄우는 실행기가 함께 쓰는 Node 의 컴파일 캐시다. 실행마다 TypeScript 를 다시 풀지 않는다. */
const compileCache = mkdtempSync(join(tmpdir(), "regress-run-cache-"));
nodeTest.after(() => rmSync(compileCache, { recursive: true, force: true }));

/** 테스트마다 임시 폴더, 가짜 서버, 가짜 명령을 따로 두므로 모아 두었다가 파일 끝에서 함께 돌린다. */
const cases: [string, (t: TestContext) => Promise<void>][] = [];
const test = (...one: (typeof cases)[number]) => void cases.push(one);

const ask = (id: string, more: object = {}) => ({
  bundle: { id: `local-${id}`, questions: [] },
  repeat: 1,
  ...more,
});
const SCENARIOS: Record<string, object> = {
  date: ask("date", {
    paths: ["backend/date/"],
    bundle: {
      id: "local-date",
      questions: [{ id: "q", expect: { meaning: "오늘 날짜를 답한다" } }],
    },
  }),
  other: ask("other", { paths: ["web/"] }),
  off: { disabled: "사이트가 막혀 껐다" },
  fresh: ask("fresh", { freshProfile: true }),
  buy: ask("buy", { blockRequests: ["https://order.example.test/*"] }),
  mail: {
    human: true,
    repeat: 1,
    humanSteps: ["카드에 값을 넣는다"],
    bundle: {
      id: "local-mail",
      questions: ["one", "two", "three"].map((id) => ({
        id,
        turns: [{ text: `${id} 열어 줘` }],
        expect: { loginCard: "SUCCEEDED" },
      })),
    },
  },
};

type Answer = { status?: number; body: unknown };
type Request = { method: string; path: string; body: unknown };

const item = (status: string, errorCodes: string[] = []) => ({
  bundle: "b",
  question: "q",
  status,
  reasonCode: null,
  failures: status === "PASSED" || errorCodes.length > 0 ? [] : ["RULES"],
  elapsedMs: 2_000,
  usage: {
    executions: 1,
    toolCalls: 0,
    inputTokens: 10,
    outputTokens: 5,
    served: [{ provider: "p", model: "m" }],
    errorCodes,
  },
});
const evalOf = (...items: object[]): Answer => ({
  status: 202,
  body: { publicId: "e1", status: "PASSED", items },
});

/** 요청 막기와 묶음 라벨을 묻는 부름에만 답한다. */
const FAKE_DOCKER = `#!${process.execPath}
const [command, ...rest] = process.argv.slice(2);
const { appendFileSync } = require("node:fs");
if (command === "inspect") console.log(process.env.FAKE_BUNDLES);
else if (command === "exec") {
  const method = rest[5];
  appendFileSync(process.env.FAKE_CALLS, "block " + method + "\\n");
  const blocked = method === "DELETE" ? [{ path: "/cart", count: 2 }] : [];
  console.log(JSON.stringify({ status: 200, text: JSON.stringify({ owner: null, blocked, broken: [] }) }));
} else process.exit(1);
`;
const FAKE_GIT = `#!/bin/sh
case "$*" in
  *--git-common-dir*) echo "$FAKE_CHECKOUT/.git" ;;
  "rev-parse HEAD") echo ${COMMIT} ;;
  "diff --name-only release...HEAD") echo backend/date/A.java ;;
esac
`;
const FAKE_ORCH = `#!/bin/sh
[ "$3" = "--help" ] && exit 0
shift 5
echo "stack $*" >> "$FAKE_CALLS"
`;
const FAKE_LAUNCHCTL = `#!/bin/sh
echo "launchctl $1" >> "$FAKE_CALLS"
`;

/** 회귀 실행기를 띄울 자리다. `run` 을 거듭 부르면 앞 실행의 결과가 다음 실행의 비교 기준이 된다. */
async function setUp(
  t: TestContext,
  answer: (request: Request) => Answer | undefined = () => undefined,
) {
  const home = mkdtempSync(join(tmpdir(), "regress-run-"));
  const [bin, stack, checkout, results] = [
    "bin",
    "stack",
    "checkout",
    "results",
  ].map((name) => join(home, name));
  const calls = join(home, "calls");
  for (const dir of [bin, join(stack, "secrets"), checkout])
    mkdirSync(dir, { recursive: true });
  writeFileSync(calls, "");
  writeFileSync(join(stack, "secrets/jwt-secret"), "local");
  writeFileSync(
    join(home, "env"),
    "ASSISTANT_FIRST_ADMIN_EMAIL=admin@example.test\n",
  );
  for (const [name, text] of Object.entries({
    docker: FAKE_DOCKER,
    git: FAKE_GIT,
    orch: FAKE_ORCH,
    launchctl: FAKE_LAUNCHCTL,
    java: "#!/bin/sh\n",
  })) {
    writeFileSync(join(bin, name), text);
    chmodSync(join(bin, name), 0o755);
  }
  // 모델 계정을 맞추는 일과 묶음 파일만 가짜로 바꾸고, 잠금과 MCP 읽기는 실제 것을 쓴다. 평가를 다시 읽는 0.5초부터의 기다림은 짧게 줄인다
  const real = (path: string) => pathToFileURL(join(ROOT, path)).href;
  const stubs = {
    [real("infra/local/local-stack.ts")]: `
      export * from ${JSON.stringify(real("infra/local/local-stack.ts"))};
      export const ensureModelRoute = async () => {};
      export const modelRouteProblem = () => undefined;
      export const pinnedModelProblem = () => undefined;
      export const shareWithEvaluationUser = async () => {};
      export const writeBundles = () => "same";`,
    [real("infra/local/shared/quality-bundles.ts")]: `
      export * from ${JSON.stringify(real("infra/local/shared/quality-bundles.ts"))};
      const scenarios = ${JSON.stringify(SCENARIOS)};
      export const readQualityBundles = () => ({
        files: new Map([["local-date.json", JSON.stringify(scenarios.date.bundle)]]),
        scenarios: new Map(Object.entries(scenarios).map(([name, raw]) => [name, { text: JSON.stringify(raw), sources: [] }])),
      });`,
  };
  const swaps = Object.entries(stubs).map(([from, text], index) => {
    const file = join(home, `stub-${index}.mjs`);
    writeFileSync(file, text);
    return [from, pathToFileURL(file).href];
  });
  const preload = join(home, "preload.mjs");
  writeFileSync(
    preload,
    `import { registerHooks } from "node:module";
     const swaps = new Map(${JSON.stringify(swaps)});
     registerHooks({ resolve(name, context, next) {
       const found = next(name, context);
       const swap = swaps.get(found.url);
       return swap && context.parentURL !== swap ? { ...found, url: swap, format: "module" } : found;
     } });
     const later = globalThis.setTimeout;
     globalThis.setTimeout = (run, ms, ...rest) => later(run, ms >= 500 ? 10 : ms, ...rest);`,
  );

  const requests: Request[] = [];
  const defaults = ({ method, path }: Request): Answer | undefined => {
    if (path === "/actuator/health") return { body: {} };
    if (path === "/api/v1/admin/browsers") return { body: [] };
    if (path === "/api/v1/admin/quality/evaluation-user")
      return { status: 409, body: {} };
    if (path === "/api/v1/admin/quality/evals")
      return method === "GET"
        ? { body: { items: [] } }
        : evalOf(item("PASSED"));
    return undefined;
  };
  const server = createServer(async (request, response) => {
    let text = "";
    for await (const chunk of request) text += chunk;
    const got = {
      method: request.method!,
      path: request.url!,
      body: text ? JSON.parse(text) : null,
    };
    requests.push(got);
    const { status = 200, body } = answer(got) ??
      defaults(got) ?? { status: 404, body: {} };
    response.writeHead(status, { "Content-Type": "application/json" });
    response.end(JSON.stringify(body));
  });
  await new Promise<void>((done) => server.listen(0, "127.0.0.1", done));
  t.after(() => server.close());

  const run = (args: string[], env: Record<string, string> = {}) =>
    new Promise<{ code: number | null; out: string; err: string }>((done) => {
      const inherited = { ...process.env };
      delete inherited.HEAVY_SLOT_HELD;
      const child = spawn(
        process.execPath,
        [
          "--import",
          pathToFileURL(preload).href,
          join(ROOT, "scripts/dev/local-regress.ts"),
          ...args,
        ],
        {
          env: {
            ...inherited,
            PATH: `${bin}${delimiter}${process.env.PATH}`,
            HOME: home,
            NODE_COMPILE_CACHE: compileCache,
            FOS_LOCAL_SLOT: "default",
            FOS_LOCAL_STACK_HOME: stack,
            FOS_LOCAL_ENV: join(home, "env"),
            FOS_LOCAL_BACKEND_PORT: String(
              (server.address() as AddressInfo).port,
            ),
            FOS_LOCAL_REGRESS_HOME: results,
            FAKE_BUNDLES: "same",
            FAKE_CALLS: calls,
            FAKE_CHECKOUT: checkout,
            ...env,
          },
        },
      );
      t.after(() => child.kill("SIGKILL"));
      let out = "";
      let err = "";
      child.stdout.on("data", (chunk) => (out += chunk));
      // 사람 단계의 물음마다 Enter 를 누른다
      child.stderr.on("data", (chunk) => {
        err += chunk;
        if (String(chunk).includes("Enter 를 누른다")) child.stdin.write("\n");
      });
      child.on("close", (code) => done({ code, out, err }));
    });
  /** 가장 최근 결과 폴더의 파일이다. */
  const latest = (name: string) =>
    readFileSync(join(results, readdirSync(results).sort().at(-1)!, name), {
      encoding: "utf-8",
    });
  return {
    home,
    checkout,
    results,
    requests,
    run,
    latest,
    note: (line: string) => appendFileSync(calls, `${line}\n`),
    calls: () => readFileSync(calls, "utf-8").split("\n").filter(Boolean),
    started: () =>
      requests
        .filter(
          ({ method, path }) =>
            method === "POST" && path === "/api/v1/admin/quality/evals",
        )
        .map(({ body }) => body),
  };
}

test("모델을 고정하면 답변 기록만 있는 의미 채점 문항은 통과로 저장하지 않는다", async (t) => {
  const at = await setUp(t, ({ method, path }) => {
    if (method === "POST" && path.endsWith("/quality/evals"))
      return evalOf({
        ...item("PASSED"),
        bundle: "local-date",
        usageByModel: [
          { provider: "p", model: "m", executions: 1, judge: false },
        ],
      });
    return undefined;
  });
  const { code } = await at.run([
    "--scenario",
    "date",
    "--provider",
    "p",
    "--model",
    "m",
  ]);
  assert.equal(code, 1);
  const [result] = JSON.parse(at.latest("result.json")).cells;
  assert.equal(result.passed, 0);
  assert.equal(result.errored, 1);
  assert.deepEqual(result.failures, ["실행 실패(MODEL_MISMATCH)"]);
});

test("고른 시나리오를 준 횟수와 고정한 모델로 돌리고, 끝날 때까지 다시 읽어 결과 파일 셋을 남긴다", async (t) => {
  let polls = 0;
  const at = await setUp(t, ({ method, path }) => {
    if (method === "POST" && path.endsWith("/quality/evals"))
      return { status: 202, body: { publicId: "e1", status: "RUNNING" } };
    if (path.endsWith("/quality/evals/e1"))
      return ++polls % 2 === 0
        ? evalOf({
            ...item("PASSED"),
            bundle: "local-date",
            usageByModel: [
              { provider: "p", model: "m", executions: 1, judge: false },
              { provider: "p", model: "m", executions: 1, judge: true },
            ],
          })
        : { body: { publicId: "e1", status: "RUNNING", items: [] } };
    return undefined;
  });
  const { code, out, err } = await at.run([
    "--scenario",
    "date",
    "--repeat",
    "2",
    "--provider",
    "p",
    "--model",
    "m",
  ]);
  assert.equal(code, 0, err);
  const model = { provider: "p", model: "m", reasoningEffort: null };
  assert.deepEqual(at.started(), [
    { bundles: ["local-date"], model },
    { bundles: ["local-date"], model },
  ]);
  const record = JSON.parse(at.latest("result.json"));
  assert.equal(record.commit, COMMIT);
  assert.deepEqual(record.skipped, []);
  assert.deepEqual(record.cells, [
    {
      scenario: "date",
      question: "q",
      runs: 2,
      passed: 2,
      failures: [],
      elapsedMs: 4_000,
      executions: 2,
      toolCalls: 0,
      inputTokens: 20,
      outputTokens: 10,
      models: ["p/m"],
    },
  ]);
  assert.deepEqual(JSON.parse(at.latest("progress.json")), record);
  assert.equal(at.latest("report.md") + "\n", out);
  assert.ok(
    !existsSync(
      join(at.home, ".local/share/fos-assistant/local-regress-eval.lock"),
    ),
  );
});

test("통과한 답은 대화가 지워지기 전에 읽어 answers.json 에만 남기고, 보고와 화면 출력에는 넣지 않는다", async (t) => {
  const secret = "내일 일정은 치과입니다";
  let polls = 0;
  const running = {
    ...item("RUNNING"),
    conversationPublicId: "c1",
    usage: null,
  };
  const at = await setUp(t, ({ method, path }) => {
    if (method === "POST" && path.endsWith("/quality/evals"))
      return {
        status: 202,
        body: { publicId: "e1", status: "RUNNING", items: [] },
      };
    if (path.endsWith("/quality/evals/e1"))
      return ++polls === 1
        ? { body: { publicId: "e1", status: "RUNNING", items: [running] } }
        : evalOf({ ...item("PASSED"), conversationPublicId: null });
    if (path.endsWith("/quality/conversations/c1/messages"))
      return {
        body: [
          { role: "USER", content: "내일 뭐 있어?", executionId: 1 },
          { role: "ASSISTANT", content: secret, executionId: 1 },
        ],
      };
    return undefined;
  });
  const { code, out, err } = await at.run(["--scenario", "date"]);
  assert.equal(code, 0, err);
  assert.deepEqual(JSON.parse(at.latest("answers.json")), [
    {
      scenario: "date",
      question: "q",
      round: 1,
      messages: [
        { role: "USER", content: "내일 뭐 있어?" },
        { role: "ASSISTANT", content: secret },
      ],
      settled: false,
    },
  ]);
  for (const text of [
    out,
    err,
    at.latest("report.md"),
    at.latest("result.json"),
  ])
    assert.ok(!text.includes(secret));

  const [name] = readdirSync(at.results);
  const compared = await at.run(["compare", name, name]);
  assert.equal(compared.code, 0, compared.err);
  assert.ok(!compared.out.includes(secret));
  const file = compared.out.trim();
  assert.equal(dirname(file), join(at.results, "compare"));
  assert.ok(readFileSync(file, "utf-8").includes(secret));
  assert.equal(statSync(file).mode & 0o077, 0, "다른 사용자가 읽지 못한다");
  for (const args of [
    ["compare", name, name, "--slot", "default"],
    ["--slot=default", "compare", name, name],
  ]) {
    const slotted = await at.run(args);
    assert.equal(slotted.code, 0, slotted.err);
    assert.equal(slotted.out.trim(), file);
  }
});

test("답을 읽지 못해도 평가는 그대로 통과로 끝난다", async (t) => {
  let polls = 0;
  const at = await setUp(t, ({ method, path }) => {
    if (method === "POST" && path.endsWith("/quality/evals"))
      return {
        status: 202,
        body: { publicId: "e1", status: "RUNNING", items: [] },
      };
    if (path.endsWith("/quality/evals/e1"))
      return ++polls === 1
        ? {
            body: {
              publicId: "e1",
              status: "RUNNING",
              items: [{ ...item("RUNNING"), conversationPublicId: "c1" }],
            },
          }
        : evalOf(item("PASSED"));
    if (path.includes("/quality/conversations/"))
      return { status: 500, body: {} };
    return undefined;
  });
  const { code, err } = await at.run(["--scenario", "date"]);
  assert.equal(code, 0, err);
  assert.deepEqual(JSON.parse(at.latest("answers.json")), []);
});

test("compare 는 결과를 둘 주지 않거나 없는 결과를 주면 2 로 거절한다", async (t) => {
  const at = await setUp(t);
  for (const [args, message] of [
    [["compare", "a"], /앞 결과와 뒤 결과 둘을 준다/],
    [["compare", "a", "b"], /a: result\.json 이 없다/],
  ] as [string[], RegExp][]) {
    const { code, err } = await at.run(args);
    assert.equal(code, 2);
    assert.match(err, message);
  }
  assert.deepEqual(at.requests, []);
});

test("밤 실행은 앞 실행에서 통과한 칸이 틀리면 원래 checkout 에 알림을 남기고 1 로 끝난다", async (t) => {
  let status = "PASSED";
  const at = await setUp(t, ({ method, path }) =>
    method === "POST" && path.endsWith("/quality/evals")
      ? evalOf(item(status))
      : undefined,
  );
  const alerts = join(at.checkout, ".orch/local-regress");
  const args = ["--scenario", "date", "--nightly"];
  assert.equal((await at.run(args)).code, 0);
  assert.ok(!existsSync(alerts), "모두 통과하면 알림이 없다");
  status = "FAILED";
  const { code, out } = await at.run(args);
  assert.equal(code, 1);
  assert.match(out, /## 새로 실패한 칸 1개\n\n- date\/q: 0\/1 통과. RULES/);
  const [file] = readdirSync(alerts);
  assert.match(file, /^new-failures-\d{4}-\d\d-\d\d\.md$/);
  assert.equal(readFileSync(join(alerts, file), "utf-8") + "\n", out);
});

test("돌지 못한 밤 실행은 까닭을 알림에 남기고 2 로 끝나며, 낮 실행은 알림을 남기지 않는다", async (t) => {
  const at = await setUp(t, ({ path }) =>
    path === "/actuator/health" ? { status: 503, body: {} } : undefined,
  );
  const alerts = join(at.checkout, ".orch/local-regress");
  const day = await at.run([]);
  assert.equal(day.code, 2);
  assert.match(day.err, /로컬 스택이 떠 있지 않다[^\n]*\n\n사용법: /);
  assert.ok(!existsSync(alerts));
  assert.equal((await at.run(["--nightly"])).code, 2);
  const [file] = readdirSync(alerts);
  assert.match(file, /^run-failed-\d{4}-\d\d-\d\d\.md$/);
  assert.match(
    readFileSync(join(alerts, file), "utf-8"),
    /^# 로컬 회귀 밤 실행이 돌지 못했다\n\n슬롯 default 의 로컬 스택이 떠 있지 않다/,
  );
});

test("옵션 없이 돌면 꺼진 칸, 사람 칸, DB 를 비우는 칸을 까닭과 함께 건너뛰고 나머지를 이름순으로 돈다", async (t) => {
  const at = await setUp(t);
  assert.equal((await at.run([])).code, 0);
  assert.deepEqual(
    at.started().map((body) => (body as { bundles: string[] }).bundles[0]),
    ["local-buy", "local-date", "local-other"],
  );
  assert.deepEqual(JSON.parse(at.latest("result.json")).skipped, [
    {
      scenario: "fresh",
      reason: "반복마다 로컬 DB 와 profile 을 비우므로 --reset-db 일 때만 돈다",
    },
    { scenario: "mail", reason: "사람 계정 칸이라 --with-human 일 때만 돈다" },
    { scenario: "off", reason: "사이트가 막혀 껐다" },
  ]);
});

test("--changed 는 준 브랜치와 견줘 바뀐 파일에 걸린 시나리오만 돈다", async (t) => {
  const at = await setUp(t);
  assert.equal((await at.run(["--changed", "--base", "release"])).code, 0);
  assert.deepEqual(at.started(), [{ bundles: ["local-date"] }]);
  const none = await at.run(["--changed"]);
  assert.equal(none.code, 2);
  assert.match(none.err, /돌릴 시나리오가 없다.*\(없음\)/);
});

test("잘못 준 옵션과 모델을 고정할 수 없는 사람 칸은 스택을 부르기 전에 2 로 거절한다", async (t) => {
  const at = await setUp(t);
  const cases: [string[], RegExp][] = [
    [["--repeat", "0"], /--repeat 는 1 이상의 정수다/],
    [["--provider", "p"], /--provider 와 --model 은 함께 준다/],
    [["--scenario", "off"], /돌릴 시나리오가 없다.*\(off\)/],
    [["--with-human", "--tier", "HIGH"], /사람 계정 시나리오\(mail\)는/],
    [["schedule"], /schedule install 이나 schedule remove 다/],
  ];
  for (const [args, message] of cases) {
    const { code, err } = await at.run(args);
    assert.equal(code, 2, args.join(" "));
    assert.match(err, message);
  }
  assert.deepEqual(at.requests, []);
});

test("평가를 시작하지 못하거나 모든 문항을 건너뛰면 실패한 칸으로 남긴다", async (t) => {
  const at = await setUp(t, ({ method, path, body }) => {
    if (method !== "POST" || !path.endsWith("/quality/evals")) return undefined;
    return (body as { bundles: string[] }).bundles[0] === "local-date"
      ? { status: 409, body: { code: "EVAL_RUNNING" } }
      : evalOf(item("SKIPPED"));
  });
  const args = ["--scenario", "date", "--scenario", "other"];
  assert.equal((await at.run(args)).code, 1);
  const { cells } = JSON.parse(at.latest("result.json"));
  assert.deepEqual(
    cells.map(({ question, failures }: Record<string, unknown>) => [
      question,
      failures,
    ]),
    [
      ["(실행)", ["평가를 시작하지 못했다: HTTP 409 EVAL_RUNNING"]],
      ["(칸 없음)", ["판정한 문항이 없다. 모든 문항이 건너뜀이다"]],
    ],
  );
});

test("제공자 한도로 멈추면 남은 반복과 시나리오를 돌지 않고 돌지 못한 것을 적는다", async (t) => {
  const at = await setUp(t, ({ method, path }) =>
    method === "POST" && path.endsWith("/quality/evals")
      ? evalOf(item("FAILED", ["MODEL_QUOTA_EXHAUSTED"]))
      : undefined,
  );
  const args = ["--scenario", "date", "--scenario", "other", "--repeat", "2"];
  assert.equal((await at.run(args)).code, 1);
  assert.equal(at.started().length, 1);
  assert.deepEqual(JSON.parse(at.latest("result.json")).stopped.unfinished, [
    "date: 반복 1/2",
    "other: 반복 0/2",
  ]);
});

test("막을 주소를 적은 시나리오는 남은 막기를 본 뒤 막기를 켜고 평가하고, 브라우저를 끈 다음 막기를 끈다", async (t) => {
  // 가짜 중계와 같은 파일에 적어, 두 프로세스가 받은 일의 앞뒤를 본다
  const at = await setUp(t, ({ method, path }) => {
    const route = `${method} ${path.replace("/api/v1/admin/", "")}`;
    if (route === "POST quality/evals" || route === "GET browsers")
      at.note(route);
    return undefined;
  });
  assert.equal((await at.run(["--scenario", "buy"])).code, 0);
  assert.deepEqual(at.calls(), [
    "block GET",
    "block PUT",
    "POST quality/evals",
    "GET browsers",
    "block DELETE",
  ]);
  assert.deepEqual(JSON.parse(at.latest("result.json")).blocks, [
    {
      scenario: "buy",
      round: 1,
      blocked: [{ path: "/cart", count: 2 }],
      broken: [],
    },
  ]);
});

test("묶음이 바뀌었으면 Control Plane 을 다시 띄우고, DB 를 비우는 시나리오는 비운 뒤 평가 사용자를 새로 만든다", async (t) => {
  const at = await setUp(t);
  const { code, err } = await at.run(["--reset-db", "--scenario", "fresh"], {
    FAKE_BUNDLES: "old",
  });
  assert.equal(code, 0, err);
  assert.deepEqual(at.calls(), [
    "stack --slot default up backend",
    "block GET",
    "stack --slot default reset-db",
  ]);
  assert.deepEqual(
    at.requests
      .filter(({ method }) => method === "POST")
      .map(({ path }) => path.split("/").at(-1)),
    ["evaluation-user", "evaluation-user", "evals"],
  );
});

test("사람 계정 칸은 본인 대화로 보내 본인 판정으로 세고, 제공자가 막히면 남은 문항을 돌지 않는다", async (t) => {
  const at = await setUp(t, ({ path, body }) => {
    if (path.endsWith("/chat/messages"))
      return (body as { text: string }).text.startsWith("two")
        ? { status: 503, body: { code: "PROVIDER_BLOCKED" } }
        : { body: { conversationId: "c1" } };
    if (path.endsWith("/quality/self-judge"))
      return { body: { passed: true, failures: [] } };
    return undefined;
  });
  const { code, err } = await at.run(["--with-human", "--scenario", "mail"]);
  assert.equal(code, 1, err);
  assert.match(err, /사람이 할 단계:\n {2}- 카드에 값을 넣는다/);
  assert.deepEqual(at.started(), []);
  const judged = at.requests.filter(({ path }) => path.endsWith("self-judge"));
  assert.equal(judged.length, 1);
  const { conversation, expect } = judged[0].body as Record<string, unknown>;
  assert.deepEqual([conversation, expect], ["c1", { loginCard: "SUCCEEDED" }]);
  const record = JSON.parse(at.latest("result.json"));
  assert.deepEqual(
    record.cells.map((it: Record<string, unknown>) => [
      it.question,
      it.passed,
      it.errored ?? 0,
      it.failures,
    ]),
    [
      ["one", 1, 0, []],
      ["two", 0, 1, ["실행 실패(PROVIDER_BLOCKED)"]],
    ],
  );
  assert.deepEqual(record.stopped.unfinished, [
    "mail/three: 1번째 반복을 못 돌았다",
  ]);
});

test("밤 실행 예약은 원래 checkout 에서만 하고, 걸면 예약 파일을 쓰고 지우면 없앤다", async (t) => {
  const at = await setUp(t);
  const file = join(
    at.home,
    "Library/LaunchAgents/com.fos-assistant.local-regress.plist",
  );
  const elsewhere = await at.run(["schedule", "install"]);
  assert.equal(elsewhere.code, 2);
  assert.match(elsewhere.err, /밤 실행은 원래 checkout/);
  assert.ok(!existsSync(file));
  const here = { FAKE_CHECKOUT: ROOT };
  assert.equal((await at.run(["schedule", "install"], here)).code, 0);
  const text = readFileSync(file, "utf-8");
  assert.ok(
    text.includes(
      `<string>${join(ROOT, "scripts/dev/local-regress.ts")}</string><string>--nightly</string>`,
    ),
  );
  assert.ok(text.includes(`<string>${at.results}/nightly.log</string>`));
  assert.ok(
    text.includes(
      `<string>${dirname(process.execPath)}:${join(at.home, "bin")}:`,
    ),
  );
  assert.equal((await at.run(["schedule", "remove"], here)).code, 0);
  assert.ok(!existsSync(file));
  assert.deepEqual(at.calls(), [
    "launchctl unload",
    "launchctl load",
    "launchctl unload",
  ]);
});

describe(
  "회귀 실행기",
  { concurrency: Math.min(4, availableParallelism()) },
  () => {
    for (const [name, run] of cases) nodeTest(name, run);
  },
);
