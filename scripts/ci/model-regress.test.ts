import "../../infra/local/shared/test-slot.ts";

import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";

import { readQualityBundles } from "../../infra/local/shared/quality-bundles.ts";
import { addEval, newStreak, type Cell } from "../dev/local-regress.ts";
import {
  ALLOWED_SCENARIOS,
  FAILURE_KINDS,
  STACK_STAGES,
  checkScenario,
  childEnv,
  failureKind,
  pinnedCommit,
  publicResult,
  pullNumber,
  renderPublic,
  saveToken,
  stackFailure,
} from "./model-regress.ts";

const SHA = "a".repeat(40);
const REPO = "owner/repo";
const pull = (repo: string | null, state = "open", sha: string = SHA) => ({
  state,
  head: { sha, repo: repo === null ? null : { full_name: repo } },
});

test("PR 번호는 숫자만 받는다", () => {
  assert.equal(pullNumber("2681"), "2681");
  for (const bad of ["", "0", "12a", "1/../2", "1\n2", "$(id)", "-1"])
    assert.throws(() => pullNumber(bad), /숫자만/);
});

test("이 저장소의 열린 PR 이면 확인한 커밋을 돌려주고, 포크와 닫힌 PR 은 거절한다", () => {
  assert.equal(pinnedCommit(pull(REPO), REPO), SHA);
  assert.throws(() => pinnedCommit(pull("other/repo"), REPO), /이 저장소의/);
  assert.throws(() => pinnedCommit(pull(null), REPO), /이 저장소의/);
  assert.throws(() => pinnedCommit(pull(REPO, "closed"), REPO), /열린 PR/);
  assert.throws(() => pinnedCommit(pull(REPO, "open", "main"), REPO), /커밋/);
});

const bundles = readQualityBundles();

test("허용한 시나리오는 모두 저장소의 목록에 있고, 사람이나 실제 사이트 없이 돈다", () => {
  for (const name of ALLOWED_SCENARIOS)
    assert.ok(checkScenario(name, bundles).questions.length > 0, name);
});

test("목록에 없는 이름과 허용하지 않은 시나리오는 거절한다", () => {
  assert.throws(() => checkScenario("no-such", bundles), /목록에 없다/);
  assert.throws(() => checkScenario("__proto__", bundles), /목록에 없다/);
  for (const name of bundles.scenarios.keys())
    if (!ALLOWED_SCENARIOS.includes(name))
      assert.throws(() => checkScenario(name, bundles), /돌리지 않는다/, name);
});

/** 허용한 이름의 시나리오를 PR 이 바꾼 경우다. */
const changed = (options: object, text = "안녕") => ({
  files: new Map<string, string>(),
  scenarios: new Map([
    [
      "chat-today-date",
      {
        text: JSON.stringify({
          bundle: { questions: [{ id: "q", turns: [{ text }] }] },
          ...options,
        }),
        sources: [],
      },
    ],
  ]),
});

test("PR 이 허용한 시나리오를 사람이나 실제 사이트가 필요하게 바꾸면 거절한다", () => {
  const check = (options: object, text?: string) =>
    checkScenario("chat-today-date", changed(options, text));
  assert.deepEqual(check({}), { repeat: 3, questions: ["q"] });
  assert.deepEqual(check({}, "https://shop.example.test/a 를 봐"), {
    repeat: 3,
    questions: ["q"],
  });
  for (const options of [
    { human: true },
    { disabled: "까닭" },
    { freshProfile: true },
    { intervalMinutes: 20 },
    { connectors: ["naver-mail"] },
  ])
    assert.throws(() => check(options), /돌리지 않는다|가짜 플러그인만/);
  for (const text of [
    "https://www.naver.com 을 열어",
    "https://example.com.evil.kr/ 을 열어",
    "https://example.com@evil.kr/ 을 열어",
    "내 브라우저로 열어",
  ])
    assert.throws(() => check({}, text), /돌리지 않는다/, text);
});

const PRIVATE = "모델이 쓴 비밀스러운 답";
const usage = (errorCodes: string[] = []) => ({
  errorCodes,
  executions: 1,
  toolCalls: 7,
  inputTokens: 111111,
  outputTokens: 222222,
  served: [
    { provider: "claude-subscription", model: "claude-sonnet-5-6" },
    { provider: "x", model: PRIVATE },
  ],
});

/** 회귀 실행기의 실제 함수로 결과를 만든다. 실패 글의 꼴이 바뀌면 이 테스트가 먼저 깨진다. */
function record(items: object[], stop?: string) {
  const cells = new Map<string, Cell>();
  const streak = newStreak();
  for (const item of items)
    addEval(
      cells,
      "chat-today-date",
      {
        items: [
          {
            question: "today-date",
            failures: [],
            reasonCode: null,
            elapsedMs: 2400,
            usage: usage(),
            answer: PRIVATE,
            ...item,
          },
        ],
      } as unknown as Parameters<typeof addEval>[2],
      streak,
    );
  const reason = stop ?? streak.stop;
  return {
    commit: SHA,
    startedAt: PRIVATE,
    cells: [...cells.values()],
    skipped: [{ scenario: PRIVATE, reason: PRIVATE }],
    ...(reason ? { stopped: { reason, unfinished: [PRIVATE] } } : {}),
  };
}
const view = (raw: unknown) =>
  publicResult(raw, "chat-today-date", ["today-date"], SHA);
const text = (raw: unknown) =>
  renderPublic(view(raw), {
    commit: SHA,
    scenario: "chat-today-date",
    repeat: 3,
  });

test("모두 통과한 결과는 커밋, 칸, 통과 횟수, 시간, 모델만 표에 남긴다", () => {
  const passed = { status: "PASSED" };
  assert.equal(
    text(record([passed, passed, passed])),
    `## 실제 모델 회귀: 통과

- 시나리오: \`chat-today-date\`
- 커밋: \`${SHA}\`
- 모델: claude-sonnet-5-6, 모름
- 정한 반복: 3번

| 칸 | 통과 | 실패 종류 | 모델 | 걸린 시간(초) |
| --- | --- | --- | --- | --- |
| chat-today-date/today-date | 3/3 | - | claude-sonnet-5-6, 모름 | 7 |
`,
  );
});

test("실패 글과 답, 도구와 토큰 수는 표에 나가지 않고 정해진 실패 종류만 남는다", () => {
  const raw = record([
    { status: "FAILED", failures: [PRIVATE] },
    { status: "FAILED", reasonCode: PRIVATE },
    { status: "PASSED" },
  ]);
  const out = text(raw);
  assert.equal(view(raw).outcome, "실패");
  assert.match(out, /\| 1\/3 \| 기준 미달 2번 \|/);
  for (const hidden of [PRIVATE, "111111", "222222", "333333"])
    assert.ok(!out.includes(hidden), hidden);
});

test("실패 글마다 정해진 종류 하나로 바꾼다", () => {
  const cases: [string, string, (typeof FAILURE_KINDS)[number]][] = [
    ["q", "실행 실패(PROVIDER_BLOCKED)", "모델 한도"],
    ["q", "실행 실패(MODEL_QUOTA_EXHAUSTED), 판정 X", "모델 한도"],
    ["q", "실행 실패(FAILED)", "실행 실패"],
    ["q", "실행 실패(TIMED_OUT)", "시간 초과"],
    ["q", "TIMED_OUT", "시간 초과"],
    ["q", "JUDGE_FAILED", "판정 실행 실패"],
    ["q", "PROVIDER_BLOCKED 라고 답했다", "기준 미달"],
    ["(실행)", "connect ECONNREFUSED", "환경 문제"],
    ["(칸 없음)", "판정한 문항이 없다", "판정한 문항 없음"],
  ];
  for (const [question, failure, kind] of cases)
    assert.equal(failureKind(question, failure), kind, failure);
});

test("모델 한도에 걸리면 실패가 아니라 멈춤이다", () => {
  const limit = {
    status: "FAILED",
    reasonCode: "RUN_FAILED",
    usage: usage(["PROVIDER_BLOCKED"]),
  };
  const raw = record([{ status: "PASSED" }, limit]);
  assert.equal(view(raw).outcome, "멈춤");
  assert.match(text(raw), /모델 한도 1번/);
  // 한도에 걸린 자식 실행이 있어도 문항이 통과할 수 있다. 남은 반복은 멈췄으므로 통과가 아니다
  assert.equal(
    view(
      record([{ status: "PASSED", usage: usage(["MODEL_QUOTA_EXHAUSTED"]) }]),
    ).outcome,
    "멈춤",
  );
});

test("한도 전에 판정에서 떨어졌으면 멈춤으로 가리지 않고 실패로 적는다", () => {
  const raw = record([
    { status: "FAILED", failures: ["EXPECTED_TEXT"] },
    {
      status: "FAILED",
      reasonCode: "RUN_FAILED",
      usage: usage(["PROVIDER_BLOCKED"]),
    },
  ]);
  assert.equal(view(raw).outcome, "실패");
});

test("한도인지 알 수 없는 연속 실행 실패는 실패다", () => {
  const failed = {
    status: "FAILED",
    reasonCode: "RUN_FAILED",
    usage: usage(["FAILED"]),
  };
  assert.equal(view(record([failed, failed, failed])).outcome, "실패");
});

test("결과가 없거나, 다른 커밋의 것이거나, 칸이 비었으면 통과로 적지 않는다", () => {
  const passed = record([{ status: "PASSED" }]);
  for (const raw of [
    undefined,
    null,
    {},
    { ...passed, commit: "b".repeat(40) },
    { ...passed, cells: [] },
    { ...passed, stopped: { reason: PRIVATE, unfinished: [] } },
  ]) {
    assert.equal(view(raw).outcome, "실패");
    assert.ok(!text(raw).includes(PRIVATE));
  }
});

test("모르는 칸 이름은 내보내지 않고 멈춘다", () => {
  const raw = record([{ status: "PASSED", question: PRIVATE }]);
  assert.throws(
    () => view(raw),
    (error: Error) => !error.message.includes(PRIVATE),
  );
});

test("띄우기가 실패하면 기록 대신 단계 이름과 디스크 부족만 알린다", () => {
  assert.equal(
    stackFailure(
      `build-images 실패 (exit 1)\n${PRIVATE}\nno space left on device`,
    ),
    "스택을 띄우지 못했다(build-images, 디스크 부족)",
  );
  assert.equal(stackFailure(PRIVATE), "스택을 띄우지 못했다(단계 모름)");
  const stack = readFileSync("infra/local/local-stack.ts", "utf8");
  // 이미지를 하나씩 만드는 단계의 이름은 `build-${서비스}` 다
  assert.ok(stack.includes("`build-${service}`"));
  for (const stage of STACK_STAGES)
    assert.ok(
      stack.includes(`"${stage}"`) ||
        stack.includes(`"${stage.replace(/^build-/, "")}"`),
      `${stage} 단계가 없어졌다`,
    );
});

test("스택과 회귀 실행기에는 토큰과 workflow 의 명령 파일 자리를 넘기지 않는다", () => {
  assert.deepEqual(
    childEnv({
      PATH: "/bin",
      JAVA_HOME: "/jdk",
      FOS_LOCAL_SLOT: "default",
      GH_TOKEN: "x",
      GITHUB_STEP_SUMMARY: "x",
      ACTIONS_RUNTIME_TOKEN: "x",
      RUNNER_TEMP: "x",
      CLAUDE_CODE_OAUTH_TOKEN: "x",
    }),
    { PATH: "/bin", JAVA_HOME: "/jdk", FOS_LOCAL_SLOT: "default" },
  );
});

test("토큰은 요청 본문으로만 넣고, Claude 범주가 켜지기 전의 409 는 다시 한다", async () => {
  const sent: unknown[][] = [];
  const statuses = [409, 409, 200];
  await saveToken(
    "secret-value",
    "claude-subscription",
    () => "admin",
    async (...args) => {
      sent.push(args);
      return new Response(null, { status: statuses[sent.length - 1] });
    },
    async () => undefined,
  );
  assert.equal(sent.length, 3);
  assert.deepEqual(sent[2], [
    "admin",
    "PUT",
    "/ai-subscriptions/claude-subscription",
    { value: "secret-value" },
  ]);
});

test("토큰을 거절당하면 다시 하지 않고, 오류에 토큰을 적지 않는다", async () => {
  let calls = 0;
  await assert.rejects(
    saveToken(
      "secret-value",
      "claude-subscription",
      () => "admin",
      async () => {
        calls += 1;
        return new Response("secret-value", { status: 400 });
      },
    ),
    (error: Error) => error.message === "토큰을 저장하지 못했다 (HTTP 400)",
  );
  assert.equal(calls, 1);
});
