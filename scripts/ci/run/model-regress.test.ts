import "../../../infra/local/shared/test-slot.ts";

import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import {
  cpSync,
  mkdirSync,
  mkdtempSync,
  readdirSync,
  readFileSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";

import { readQualityBundles } from "../../../infra/local/shared/quality-bundles.ts";
import { addEval, newStreak, type Cell } from "../../dev/regress/cells.ts";
import { writeProgress } from "../../dev/regress/record.ts";
import {
  ALLOWED_SCENARIOS,
  FAILURE_KINDS,
  MISSED_RULES,
  STACK_STAGES,
  checkScenario,
  childEnv,
  failureKind,
  isPause,
  mainCommit,
  mainResult,
  missedRules,
  assistantAnswers,
  pinnedCommit,
  publicQuestion,
  publicResult,
  publicStop,
  pullNumber,
  questionPublic,
  readFailure,
  renderPublic,
  saveToken,
  showAsData,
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

test("이 저장소의 열린 PR 이면 사람이 읽은 커밋을 돌려주고, 포크와 닫힌 PR 은 거절한다", () => {
  const pin = (view: ReturnType<typeof pull>) => pinnedCommit(view, REPO, SHA);
  assert.equal(pin(pull(REPO)), SHA);
  assert.throws(() => pin(pull("other/repo")), /이 저장소의/);
  assert.throws(() => pin(pull(null)), /이 저장소의/);
  assert.throws(() => pin(pull(REPO, "closed")), /열린 PR/);
  assert.throws(() => pin(pull(REPO, "open", "main")), /커밋/);
});

test("사람이 읽은 커밋을 40자리로 적지 않았거나 PR 이 그 뒤에 바뀌었으면 거절한다", () => {
  for (const bad of ["", "main", SHA.slice(0, 7), `${SHA}\n`, "A".repeat(40)])
    assert.throws(() => pinnedCommit(pull(REPO), REPO, bad), /40자리/);
  assert.throws(
    () => pinnedCommit(pull(REPO, "open", "b".repeat(40)), REPO, SHA),
    /읽은 커밋과 다르다/,
  );
});

test("저절로 시작한 실행은 main 의 커밋만 받는다", () => {
  const main = { GITHUB_REF: "refs/heads/main", GITHUB_SHA: SHA };
  assert.equal(mainCommit(main), SHA);
  for (const env of [
    { ...main, GITHUB_REF: "refs/heads/feature" },
    { ...main, GITHUB_REF: "refs/pull/1/merge" },
    { ...main, GITHUB_SHA: "main" },
    {},
  ])
    assert.throws(() => mainCommit(env), /main 의 커밋만/);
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
  assert.ok(check({}, "eval-shop-done.sh 와 penguin-log.txt 를 읽어"));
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
    "www.naver.com 을 열어",
    "CGV(cgv.co.kr)에서 상영 시간을 찾아 줘",
    "줄을 바꿔\nnaver.com",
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
const view = (raw: unknown, repeat = 3, questions = ["today-date"]) =>
  publicResult(raw, { scenario: "chat-today-date", questions, repeat }, SHA);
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
  assert.match(out, /\| 1\/3 \| 기준 미달 2번\(그 밖 2번\) \|/);
  for (const hidden of [PRIVATE, "111111", "222222", "333333"])
    assert.ok(!out.includes(hidden), hidden);
});

test("실패 글마다 정해진 종류 하나로 바꾼다", () => {
  const cases: [string, string, (typeof FAILURE_KINDS)[number]][] = [
    ["q", "실행 실패(PROVIDER_BLOCKED)", "모델 한도"],
    ["q", "실행 실패(MODEL_QUOTA_EXHAUSTED), 판정 X", "기준 미달"],
    ["q", "실행 실패(FAILED), 판정 X", "기준 미달"],
    ["q", "실행 실패(FAILED)", "실행 실패"],
    ["q", "실행 실패(TIMED_OUT)", "시간 초과"],
    ["q", "TIMED_OUT", "시간 초과"],
    ["q", "JUDGE_FAILED", "판정 실행 실패"],
    ["q", "ENVIRONMENT", "환경 문제"],
    ["q", "NOT_RUN", "못 돌림"],
    ["q", "CARD_FAILED", "실행 실패"],
    ["q", "NO_ANSWER", "기준 미달"],
    ["q", "NOT_RUNNING 이라고 답했다", "기준 미달"],
    ["q", "PROVIDER_BLOCKED 라고 답했다", "기준 미달"],
    ["(실행)", "connect ECONNREFUSED", "환경 문제"],
    ["(칸 없음)", "판정한 문항이 없다", "판정한 문항 없음"],
  ];
  for (const [question, failure, kind] of cases)
    assert.equal(failureKind(question, failure), kind, failure);
});

test("기준 미달은 어긴 기준의 정해진 이름만 남기고, 목록에 없으면 그 밖으로 적는다", () => {
  const cases: [string, (typeof MISSED_RULES)[number][]][] = [
    ["MISSING_WORD:12,000|12000|1만 2", ["빠진 말"]],
    ["FORBIDDEN_WORD:예산", ["쓰면 안 되는 말"]],
    [
      "TOOL_NOT_SUCCEEDED:lastTurn:memory_read, MISSING_WORD:예산, MISSING_WORD:4만 8",
      ["성공한 도구 호출 없음", "빠진 말"],
    ],
    ["MISSING_TOOL:lastTurn:memory_read", ["도구를 부르지 않음"]],
    ["TOO_FEW_CALLS:lastTurn:agent_delegate:1/2", ["도구 성공 횟수 부족"]],
    ["FORBIDDEN_TOOL:memory_read", ["부르면 안 되는 도구"]],
    ["TOOL_MAX_CALLS:agent_delegate:3/2", ["도구 호출 횟수 초과"]],
    ["NO_ASK:-", ["묻지 않음"]],
    ["NO_ANSWER", ["답 없음"]],
    [`MEANING:${PRIVATE}, FORBIDDEN_WORD:예산`, ["뜻이 다름"]],
    ["실행 실패(FAILED), 판정 NO_ASK:-", ["묻지 않음"]],
    ["NO_ASK:-, 실행 오류(TIMED_OUT)", ["묻지 않음"]],
    [`BRAND_NEW_CODE:${PRIVATE}`, ["그 밖"]],
    [PRIVATE, ["그 밖"]],
  ];
  for (const [failure, rules] of cases)
    assert.deepEqual(missedRules(failure), rules, failure);
});

test("실행 오류가 여러 개여도 채점 기준에 섞어 세지 않는다", () => {
  assert.deepEqual(missedRules("NO_ASK:-, 실행 오류(A, B, C)"), ["묻지 않음"]);
});

test("기준 미달 표에는 횟수만 남고, 도구 이름과 실패 이유는 표 아래에 데이터로 남긴다", () => {
  const raw = record([
    {
      status: "FAILED",
      failures: [
        "TOOL_NOT_SUCCEEDED:lastTurn:secret_tool",
        "MISSING_WORD:숨긴말",
      ],
    },
    { status: "FAILED", failures: [`MEANING:${PRIVATE}`] },
    { status: "FAILED", failures: [`BRAND_NEW_CODE:${PRIVATE}`] },
  ]);
  const out = text(raw);
  assert.match(
    out,
    /\| 0\/3 \| 기준 미달 3번\(빠진 말 1번, 성공한 도구 호출 없음 1번, 뜻이 다름 1번, 그 밖 1번\) \|/,
  );
  assert.match(out, /실패 도구: secret_tool/);
  assert.match(out, /실패 이유: .*빠진 말: 숨긴말/);
  assert.match(out, new RegExp(`뜻이 다름: ${PRIVATE}`));
  for (const hidden of ["BRAND_NEW_CODE", "MISSING_WORD", "111111", "222222"])
    assert.ok(!out.includes(hidden), hidden);
});

test("모델이 쓴 글은 워크플로 명령, 멘션, HTML 로 읽히지 않고 길면 자른다", () => {
  const raw = "::warning::안녕 @alice <b>굵게</b> ##[error]";
  const shown = showAsData(raw);
  assert.ok(shown);
  assert.equal(shown.includes("::"), false);
  assert.equal(shown.includes("@alice"), false);
  assert.equal(shown.includes("<b>"), false);
  assert.equal(shown.includes("##["), false);
  assert.match(shown, /안녕/);
  assert.match(shown, /&lt;b&gt;/);
  const long = showAsData("가".repeat(900));
  assert.ok(long?.endsWith("…(잘림)"));
  assert.equal([...long!.replace("…(잘림)", "")].length, 800);
  assert.equal(showAsData("  "), null);
  assert.equal(showAsData(12), null);
  assert.equal(showAsData(raw, 0), null);
});

test("질문과 답 원문은 근거가 있을 때만 적고, 시스템 글과 도구 인자는 빠진다", () => {
  const parsed = publicQuestion({
    turns: [{ text: "오늘 날짜 알려 줘", system: "시스템 비밀" }],
    expect: {
      meaning: "날짜를 말한다",
      tools: ["memory_read"],
      toolsSucceeded: ['memory_read {"path":"/secret"}'],
      note: "로그인 토큰",
    },
  });
  assert.equal(parsed.text, "오늘 날짜 알려 줘");
  assert.equal(parsed.meaning, "날짜를 말한다");
  assert.deepEqual(parsed.tools, ["memory_read"]);
  assert.equal(JSON.stringify(parsed).includes("시스템 비밀"), false);
  assert.equal(JSON.stringify(parsed).includes("로그인 토큰"), false);
  assert.equal(JSON.stringify(parsed).includes("/secret"), false);

  const detail = readFailure(
    'MISSING_TOOL:lastTurn:memory_read {"path":"/secret"}',
  );
  assert.deepEqual(detail.tools, ["memory_read"]);
  assert.equal(detail.reason?.includes("/secret"), false);
  assert.deepEqual(readFailure(`BRAND_NEW_CODE:${PRIVATE}`), {
    tools: [],
    reason: null,
  });

  const hostile = `::set-output name=x::\n@octocat\n<script>alert(1)</script>`;
  const raw = record([{ status: "FAILED", failures: [`MEANING:${hostile}`] }]);
  const out = renderPublic(
    publicResult(
      raw,
      { scenario: "chat-today-date", questions: ["today-date"], repeat: 1 },
      SHA,
      {
        questions: new Map([
          [
            "today-date",
            {
              text: "오늘 날짜 알려 줘",
              meaning: "날짜를 말한다",
              tools: ["memory_read"],
            },
          ],
        ]),
        answers: [
          {
            question: "today-date",
            round: 1,
            messages: [
              { role: "SYSTEM", content: "시스템 비밀" },
              { role: "TOOL", content: '{"path":"/secret"}' },
              { role: "ASSISTANT", content: "오늘은 12월 29일입니다" },
            ],
          },
        ],
      },
    ),
    { commit: SHA, scenario: "chat-today-date", repeat: 1 },
  );
  assert.match(out, /질문: 오늘 날짜 알려 줘/);
  assert.match(out, /답 기준: 날짜를 말한다/);
  assert.match(out, /답 1회: 오늘은 12월 29일입니다/);
  assert.match(out, /도구: memory_read/);
  assert.equal(out.includes("시스템 비밀"), false);
  assert.equal(out.includes("/secret"), false);
  assert.equal(out.includes("::"), false);
  assert.equal(out.includes("@octocat"), false);
  assert.equal(out.includes("<script>"), false);

  const missing = renderPublic(
    publicResult(
      record([{ status: "PASSED" }]),
      { scenario: "chat-today-date", questions: ["today-date"], repeat: 3 },
      SHA,
      { questions: new Map(), answers: [] },
    ),
    { commit: SHA, scenario: "chat-today-date", repeat: 3 },
  );
  assert.match(missing, /질문: 원문 없음/);
  assert.match(missing, /답: 원문 없음/);
  assert.equal(missing.includes("만들어 둔 답"), false);
});

test("답 파일을 읽다 실패해도 원문을 만들지 않고, 허용한 문항의 질문만 고른다", () => {
  const boom = new Proxy(
    {},
    {
      get() {
        throw new Error("boom");
      },
    },
  );
  assert.deepEqual(assistantAnswers([boom]), []);
  assert.deepEqual(publicQuestion(boom), {
    text: null,
    meaning: null,
    tools: [],
  });
  for (const name of ALLOWED_SCENARIOS) {
    const found = questionPublic(name, bundles);
    const { questions } = checkScenario(name, bundles);
    assert.equal(found.size, questions.length, name);
    for (const id of questions) assert.ok(found.get(id)?.text, `${name}/${id}`);
  }
  const blocked = [...bundles.scenarios.keys()].find(
    (name) => !ALLOWED_SCENARIOS.includes(name),
  );
  assert.ok(blocked);
  assert.equal(questionPublic(blocked!, bundles).size, 0);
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

test("평가 환경이 끊겨 실패한 문항과 보내지 못한 문항은 기준 미달로 적지 않는다", () => {
  const raw = record([
    { status: "FAILED", reasonCode: "ENVIRONMENT" },
    { status: "FAILED", reasonCode: "NOT_RUN" },
    { status: "PASSED" },
  ]);
  assert.equal(view(raw).outcome, "실패");
  assert.match(text(raw), /\| 1\/3 \| 환경 문제 1번, 못 돌림 1번 \|/);
});

test("환경이 끊긴 문항에 실행 오류나 한도 코드가 함께 있어도 환경 문제로 적고 멈춤으로 바꾸지 않는다", () => {
  for (const code of ["FAILED", "PROVIDER_BLOCKED"]) {
    const raw = record([
      {
        status: "FAILED",
        reasonCode: "ENVIRONMENT",
        usage: usage([code]),
      },
    ]);
    assert.deepEqual(view(raw).cells[0].failures, { "환경 문제": 1 }, code);
    assert.equal(view(raw).outcome, "실패", code);
  }
});

test("판정 모델이 답하지 못한 까닭은 실행 오류 코드와 함께 있어도 남고, 한도 코드면 한도로 적는다", () => {
  const kinds = (code: string) =>
    view(
      record([
        {
          status: "FAILED",
          reasonCode: "JUDGE_FAILED",
          usage: usage([code]),
        },
      ]),
    ).cells[0].failures;
  assert.deepEqual(kinds("FAILED"), { "판정 실행 실패": 1 });
  assert.deepEqual(kinds("PROVIDER_BLOCKED"), { "모델 한도": 1 });
});

test("시간 상한에 끊겨도 끝난 반복의 칸과 모자란 횟수를 적고 실패로 끝낸다", () => {
  const work = mkdtempSync(join(tmpdir(), "fos-model-regress-"));
  const summary = join(work, "summary.md");
  const passed = { status: "PASSED" };
  writeProgress(
    join(work, "regress/chat-today-date/2026"),
    record([passed, passed]) as unknown as Parameters<typeof writeProgress>[1],
  );
  writeFileSync(
    join(work, "stopped.txt"),
    "run 단계가 시간 상한 90분을 넘었다",
  );
  const { status } = spawnSync(
    process.execPath,
    ["scripts/ci/run/model-regress.ts", "report"],
    {
      env: {
        ...process.env,
        TARGET_SHA: SHA,
        SCENARIO: "chat-today-date",
        MODEL_REGRESS_TARGET: process.cwd(),
        MODEL_REGRESS_WORK: work,
        FOS_LOCAL_REGRESS_HOME: join(work, "regress"),
        GITHUB_STEP_SUMMARY: summary,
      },
    },
  );
  const out = readFileSync(summary, "utf8");
  assert.equal(status, 1);
  assert.match(out, /회귀: 실패\n/);
  assert.match(out, /까닭: run 단계가 시간 상한 90분을 넘었다/);
  assert.match(out, /못 돌린 문항: chat-today-date\/today-date: 2\/3/);
  assert.match(out, /\| chat-today-date\/today-date \| 2\/2 \|/);
});

test("건너뛴 문항이 있으면 통과가 아니고 못 돌린 문항을 적는다", () => {
  const passed = { status: "PASSED" };
  const skipped = { status: "SKIPPED", question: "other" };
  const raw = record([passed, skipped, passed, skipped, passed, skipped]);
  const result = view(raw, 3, ["today-date", "other"]);
  assert.equal(result.outcome, "실패");
  assert.deepEqual(result.missing, ["chat-today-date/other: 0/3"]);
  assert.match(
    renderPublic(result, { commit: SHA, scenario: "s", repeat: 3 }),
    /- 못 돌린 문항: chat-today-date\/other: 0\/3\n/,
  );
});

test("실제 횟수가 정한 반복과 다르면 모두 통과했어도 통과가 아니다", () => {
  const passed = { status: "PASSED" };
  const short = view(record([passed, passed]));
  assert.equal(short.outcome, "실패");
  assert.deepEqual(short.missing, ["chat-today-date/today-date: 2/3"]);
  assert.equal(view(record([passed, passed, passed, passed])).outcome, "실패");
  assert.equal(view(record([passed, passed, passed])).outcome, "통과");
});

test("멈춤은 요약 첫 줄에 통과가 아니라고 적고 못 돌린 반복을 보인다", () => {
  const out = text(
    record([
      { status: "PASSED" },
      {
        status: "FAILED",
        reasonCode: "RUN_FAILED",
        usage: usage(["PROVIDER_BLOCKED"]),
      },
    ]),
  );
  assert.equal(
    out.split("\n")[0],
    "## 실제 모델 회귀: 멈춤(통과가 아니다. 끝까지 돌지 못했다)",
  );
  assert.match(out, /못 돌린 문항: chat-today-date\/today-date: 2\/3/);
});

test("한도에 걸린 반복에서도 판정까지 간 실패는 멈춤으로 바꾸지 않는다", () => {
  const raw = record([
    {
      status: "FAILED",
      failures: ["EXPECTED_TEXT"],
      usage: usage(["PROVIDER_BLOCKED"]),
    },
  ]);
  assert.equal(view(raw).outcome, "실패");
  assert.match(text(raw), /기준 미달 1번/);
  assert.match(text(raw), /모델 한도에도 걸려/);
});

test("멈춘 까닭은 정해 둔 글만 공개한다", () => {
  for (const reason of [
    stackFailure("build-images 실패 (exit 1)\nno space left on device"),
    stackFailure(""),
    "토큰을 저장하지 못했다 (HTTP 409)",
    "저장한 토큰이 스택에 반영되지 않았다",
    "run 단계가 시간 상한 90분을 넘었다",
    "회귀 실행기가 돌지 못했다",
  ])
    assert.equal(publicStop(reason), reason);
  for (const forged of [PRIVATE, "", `회귀 실행기가 돌지 못했다\n${PRIVATE}`])
    assert.equal(publicStop(forged), "앞 단계가 멈췄다(까닭 모름)");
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
  const stack = readdirSync("infra/local/stack")
    .filter((name) => name.endsWith(".ts") && !name.endsWith(".test.ts"))
    .map((name) => readFileSync(join("infra/local/stack", name), "utf8"))
    .join("\n");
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

/** 저절로 시작한 실행이 도는 순서다. 문항 이름은 모두 `today-date` 로 둔다. */
const QUEUE = ["first", "second", "third"];
const settled = (records: Record<string, object>, stop?: string) =>
  mainResult(
    new Map(QUEUE.map((name) => [name, { repeat: 1, questions: ["q"] }])),
    (name) => records[name],
    SHA,
    stop,
  );
const ran = (scenario: string, item: object, stop?: string) => {
  const made = record([{ question: "q", ...item }], stop);
  return { ...made, cells: made.cells.map((cell) => ({ ...cell, scenario })) };
};
const PASSED = { status: "PASSED" };
const WRONG = { status: "FAILED", failures: [PRIVATE] };
const LIMITED = {
  status: "FAILED",
  reasonCode: "RUN_FAILED",
  usage: usage(["PROVIDER_BLOCKED"]),
};

test("저절로 돈 결과는 끝난 시나리오와 틀린 시나리오를 가르고, 틀려도 다음 시나리오로 간다", () => {
  const { finished, passed, failures, stopped } = settled({
    first: ran("first", WRONG),
    second: ran("second", PASSED),
    third: ran("third", PASSED),
  });
  assert.deepEqual(finished, QUEUE);
  assert.equal(stopped, undefined);
  // 틀린 시나리오는 통과로 적지 않는다
  assert.deepEqual(
    passed,
    ["second", "third"].map((scenario) => ({
      scenario,
      models: ["claude-sonnet-5-6", "모름"],
      count: 1,
    })),
  );
  assert.deepEqual(failures, [
    {
      scenario: "first",
      lines: [
        "- first/q: 통과 0/1, 기준 미달 1번(그 밖 1번) (claude-sonnet-5-6, 모름)",
      ],
    },
  ]);
});

test("모델 한도로 멈춘 시나리오는 틀린 것으로 적지 않고 남긴다", () => {
  const { finished, passed, failures, stopped } = settled({
    first: ran("first", PASSED),
    second: ran("second", LIMITED),
  });
  assert.deepEqual(finished, ["first"]);
  assert.deepEqual(
    passed.map(({ scenario }) => scenario),
    ["first"],
  );
  assert.deepEqual(failures, []);
  assert.ok(isPause(stopped!));
});

test("한도에 걸리기 전에 판정에서 떨어진 문항은 알리되 한도로 실패한 문항은 적지 않는다", () => {
  const made = record([
    { ...WRONG, question: "q" },
    { ...LIMITED, question: "r" },
  ]);
  const { finished, failures, stopped } = mainResult(
    new Map([["chat-today-date", { repeat: 1, questions: ["q", "r"] }]]),
    () => made,
    SHA,
  );
  assert.deepEqual(finished, ["chat-today-date"]);
  assert.equal(failures[0].lines.length, 1);
  assert.match(failures[0].lines[0], /^- chat-today-date\/q: .*기준 미달 1번/);
  assert.ok(isPause(stopped!));
});

test("한도인지 모르는 연이은 실행 실패는 시나리오의 결함이 아니라 실행의 멈춤으로 알린다", () => {
  const { finished, failures, stopped } = settled({
    first: ran(
      "first",
      { status: "FAILED", reasonCode: "RUN_FAILED", usage: usage(["FAILED"]) },
      PRIVATE,
    ),
  });
  assert.deepEqual([finished, failures], [[], []]);
  assert.equal(isPause(stopped!), false);
  assert.equal(publicStop(stopped!), stopped);
});

test("답을 판정하지 못한 실패뿐인 시나리오는 끝난 것으로 적지 않고 다음 시나리오로 간다", () => {
  const failed = {
    status: "FAILED",
    reasonCode: "RUN_FAILED",
    usage: usage(["FAILED"]),
  };
  const last = (item: object) => {
    const made = record([
      { ...PASSED, question: "q" },
      { ...PASSED, question: "q" },
      { ...item, question: "q" },
    ]);
    return {
      ...made,
      cells: made.cells.map((cell) => ({ ...cell, scenario: "first" })),
    };
  };
  for (const [item, kind, byLimit] of [
    [failed, "실행 실패", true],
    [{ status: "FAILED", reasonCode: "JUDGE_FAILED" }, "판정 실행 실패", true],
    [{ status: "FAILED", reasonCode: "ENVIRONMENT" }, "환경 문제", false],
    [{ status: "FAILED", reasonCode: "NOT_RUN" }, "못 돌림", false],
  ] as const) {
    const records = { first: last(item), second: ran("second", PASSED) };
    const done = settled({ ...records, third: ran("third", PASSED) });
    assert.deepEqual(done.finished, ["second", "third"], kind);
    assert.ok(!done.passed.some(({ scenario }) => scenario === "first"));
    assert.deepEqual(done.failures, [], kind);
    assert.ok(done.unjudged.some((line) => line.includes(`${kind} 1번`)));
    assert.equal(done.stopped, undefined);
    // 뒤에서 한도가 확인되면 앞의 실행 실패도 한도 때문일 수 있어 알리지 않는다. 환경 문제는 알린다
    const limited = settled({ ...records, third: ran("third", LIMITED) });
    assert.deepEqual(limited.finished, ["second"]);
    assert.equal(limited.unjudged.length, byLimit ? 0 : 1, kind);
  }
  // 판정에서 떨어진 답이 하나라도 있으면 틀린 것이다
  assert.deepEqual(settled({ first: ran("first", WRONG) }).finished, ["first"]);
});

test("시간 상한에 걸리면 끝난 시나리오까지만 적고, 까닭 없이 끊긴 실행은 멈춤으로 알린다", () => {
  const records = { first: ran("first", PASSED) };
  const cut = settled(records, "run 단계가 시간 상한 90분을 넘었다");
  assert.deepEqual(cut.finished, ["first"]);
  assert.deepEqual(cut.failures, []);
  assert.ok(isPause(cut.stopped!));
  const broken = settled(records);
  assert.equal(broken.stopped, "앞 단계가 멈췄다(까닭 모름)");
  assert.equal(isPause(broken.stopped!), false);
});

/** 회귀 실행기 대신 정한 결과를 남기는 저장소를 만들어 run 과 report 를 실제로 부른다. */
function runMain(cells: Record<string, "PASSED" | "WRONG" | "LIMITED">) {
  const work = mkdtempSync(join(tmpdir(), "fos-model-regress-"));
  const target = join(work, "target");
  mkdirSync(join(target, "scripts/dev"), { recursive: true });
  const bundleDir = "backend/quality/src/main/resources/quality/bundles";
  mkdirSync(join(target, bundleDir), { recursive: true });
  cpSync(bundleDir, join(target, bundleDir), { recursive: true });
  const results = Object.fromEntries(
    Object.entries(cells).map(([name, kind]) => {
      const { repeat, questions } = checkScenario(name, bundles);
      const item = { PASSED, WRONG, LIMITED }[kind];
      const made = record(
        Array.from({ length: repeat }, () =>
          questions.map((question) => ({ ...item, question })),
        ).flat(),
      );
      return [
        name,
        { ...made, cells: made.cells.map((it) => ({ ...it, scenario: name })) },
      ];
    }),
  );
  writeFileSync(join(target, "results.json"), JSON.stringify(results));
  writeFileSync(
    join(target, "scripts/dev/local-regress.ts"),
    `import { appendFileSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
const name = process.argv[3];
const dir = process.env.FOS_LOCAL_REGRESS_HOME + "/2026";
mkdirSync(dir, { recursive: true });
appendFileSync("order.txt", name + " ");
const result = JSON.parse(readFileSync("results.json", "utf8"))[name];
writeFileSync(dir + "/result.json", JSON.stringify(result));
console.log(${JSON.stringify(PRIVATE)});
`,
  );
  const env = {
    ...process.env,
    GITHUB_EVENT_NAME: "workflow_run",
    GITHUB_OUTPUT: join(work, "output"),
    GITHUB_STEP_SUMMARY: join(work, "summary.md"),
    QUEUE: Object.keys(cells).join(" "),
    TARGET_SHA: SHA,
    MODEL_REGRESS_TARGET: target,
    MODEL_REGRESS_WORK: join(work, "work"),
    FOS_LOCAL_REGRESS_HOME: join(work, "regress"),
  };
  const step = (name: string) =>
    spawnSync(process.execPath, ["scripts/ci/run/model-regress.ts", name], {
      env,
      encoding: "utf8",
    });
  const run = step("run");
  assert.equal(run.status, 0, run.stderr);
  const reported = step("report");
  const output = readFileSync(join(work, "output"), "utf8");
  return {
    order: readFileSync(join(target, "order.txt"), "utf8").trim().split(" "),
    status: reported.status,
    summary: readFileSync(join(work, "summary.md"), "utf8"),
    shown: run.stdout + reported.stdout + output,
    result: JSON.parse(output.replace(/^result=/, "")),
  };
}

test("저절로 시작한 실행은 순서대로 돌고, 한도에 걸리면 남은 시나리오를 시작하지 않고 초록으로 끝난다", () => {
  const done = runMain({
    "memory-save-result": "PASSED",
    "chat-today-date": "LIMITED",
    "connected-facts": "PASSED",
  });
  assert.deepEqual(done.order, ["memory-save-result", "chat-today-date"]);
  assert.equal(done.status, 0);
  assert.deepEqual(done.result, {
    finished: ["memory-save-result"],
    passed: [
      {
        scenario: "memory-save-result",
        models: ["claude-sonnet-5-6", "모름"],
        count: 3,
      },
    ],
    failures: [],
    unjudged: [],
    stopped: "모델 한도에 걸려 멈췄다",
  });
  assert.match(
    done.summary,
    /다음 실행이 이어서 돌 시나리오: chat-today-date, connected-facts\n/,
  );
});

test("저절로 시작한 실행에서 틀린 시나리오가 있으면 실패로 끝나고 모델의 답은 나가지 않는다", () => {
  const done = runMain({
    "chat-today-date": "WRONG",
    "memory-save-result": "PASSED",
  });
  assert.equal(done.status, 1);
  assert.deepEqual(done.result.finished, [
    "chat-today-date",
    "memory-save-result",
  ]);
  assert.equal(done.result.failures[0].scenario, "chat-today-date");
  assert.ok(!(done.shown + done.summary).includes(PRIVATE));
});
