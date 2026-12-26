// 두 결과를 견준 보고와 답 고르기를 만든 결과로 본다. 명령으로 띄운 흐름은 local-regress-run.test.ts 가 갖는다.
import assert from "node:assert/strict";
import test from "node:test";

import "../../infra/local/shared/test-slot.ts";
import {
  answerWatcher,
  pickAnswers,
  readConversation,
  type Message,
  type PassedAnswer,
} from "./regress/answers.ts";
import type { Cell } from "./regress/cells.ts";
import { matchCells, renderCompare } from "./regress/compare.ts";
import { runEval } from "./regress/evaluation.ts";
import type { RunRecord } from "./regress/record.ts";
import type { EvalView } from "./run-eval.ts";

const cell = (question: string, more: Partial<Cell> = {}): Cell => ({
  scenario: "s",
  question,
  runs: 3,
  passed: 3,
  failures: [],
  elapsedMs: 30_000,
  executions: 3,
  toolCalls: 6,
  inputTokens: 0,
  outputTokens: 0,
  models: ["p/m"],
  ...more,
});
const record = (...cells: Cell[]): RunRecord => ({
  startedAt: "2026-12-26T00:00:00.000Z",
  commit: "a".repeat(40),
  cells,
  skipped: [],
});
const answer = (
  question: string,
  content: string,
  more: Partial<PassedAnswer> = {},
): PassedAnswer => ({
  scenario: "s",
  question,
  round: 1,
  messages: [
    { role: "USER", content: "물음" },
    { role: "ASSISTANT", content },
  ],
  settled: true,
  ...more,
});
const lineOf = (report: string, start: string) =>
  report.split("\n").find((line) => line.startsWith(start));

test("문항이 다른 두 결과는 양쪽에 있는 문항만 견주고, 한쪽에만 있는 문항은 따로 적고 합계에서 뺀다", () => {
  const report = renderCompare(
    record(cell("same"), cell("gone", { passed: 0, toolCalls: 90 })),
    record(
      cell("same", { passed: 1, toolCalls: 12, elapsedMs: 45_000 }),
      cell("new", { toolCalls: 90 }),
    ),
    [],
  );
  const change = "3/3 → 1/3 | -2 | 0 → 0 | 2 → 4 (+2) | 10초 → 15초 (+5)";
  assert.equal(lineOf(report, "| s/same"), `| s/same | ${change} |`);
  assert.equal(lineOf(report, "| 합계"), `| 합계 | ${change} |`);
  assert.match(
    report,
    /## 앞 실행에만 있는 문항 1개\n\n합계에 넣지 않았다\.\n\n- s\/gone: 0\/3 통과/,
  );
  assert.match(
    report,
    /## 뒤 실행에만 있는 문항 1개\n\n합계에 넣지 않았다\.\n\n- s\/new: 3\/3 통과/,
  );
});

test("이름이 같아도 시나리오가 다르면 다른 문항으로 본다", () => {
  const matched = matchCells(
    [cell("q", { scenario: "a" })],
    [cell("q", { scenario: "b" })],
  );
  assert.equal(matched.common.length, 0);
  assert.equal(matched.onlyBefore.length, 1);
  assert.equal(matched.onlyAfter.length, 1);
  assert.match(
    renderCompare(record(cell("a")), record(cell("b")), []),
    /모두 있는 문항 0개\n\n견줄 문항이 없다/,
  );
});

test("반복 횟수가 다르면 표시하고, 도구 수와 걸린 시간은 한 번 돈 평균으로 견준다", () => {
  const report = renderCompare(
    record(cell("q")),
    record(cell("q", { runs: 1, passed: 1, toolCalls: 2, elapsedMs: 10_000 })),
    [],
  );
  assert.equal(
    lineOf(report, "| s/q"),
    "| s/q | 3/3 → 1/1 | -2 (반복 수 다름) | 0 → 0 | 2 → 2 (0) | 10초 → 10초 (0) |",
  );
});

test("사용량을 남기지 않은 칸의 도구 수는 0 이 아니라 모름으로 두고, 도구 합계에서만 뺀다", () => {
  const report = renderCompare(
    record(cell("human", { executions: 0, toolCalls: 0 }), cell("q")),
    record(cell("human", { executions: 0, toolCalls: 0 }), cell("q")),
    [],
  );
  assert.match(lineOf(report, "| s/human")!, /\| - → - \|/);
  assert.match(lineOf(report, "| 합계")!, /6\/6 → 6\/6 .*\| 2 → 2 \(0\) \|/);
});

test("돌지 못한 기록은 양쪽에 있어도 문항으로 견주지 않고 까닭을 따로 적는다", () => {
  const broken = cell("(실행)", { passed: 0, failures: ["시작하지 못했다"] });
  const report = renderCompare(
    record(broken, cell("q")),
    record(broken, cell("q")),
    [],
  );
  assert.match(report, /모두 있는 문항 1개/);
  assert.match(
    report,
    /## 문항을 판정하지 못한 실행[^]*- 앞 s\/\(실행\): 시작하지 못했다\n- 뒤 s\/\(실행\)/,
  );
});

test("통과한 답은 문항마다 하나를 전체로 싣고, 답의 코드 울타리와 제목이 보고를 깨지 않는다", () => {
  const long = `# 제목\n\`\`\`js\n코드\n\`\`\`\n${"긴 답 ".repeat(2_000)}끝`;
  const report = renderCompare(
    record(cell("q")),
    record(cell("q"), cell("none"), cell("wrong", { passed: 0 })),
    [answer("q", long)],
  );
  assert.ok(report.includes(`답:\n\n\`\`\`\`text\n${long}\n\`\`\`\``));
  assert.match(report, /답을 모으지 못한 문항이다[^]*- s\/none$/m);
  assert.ok(
    !report.includes("- s/wrong\n"),
    "통과하지 않은 문항은 찾지 않는다",
  );
});

test("같은 답들이면 적힌 차례와 상관없이 같은 답을 고르고, 끝난 뒤 읽은 답을 먼저 고른다", () => {
  const answers = [1, 2, 3, 4, 5].map((round) =>
    answer("q", `답 ${round}`, { round }),
  );
  const first = pickAnswers(answers).get("s/q");
  assert.ok(first);
  for (let turn = 1; turn < answers.length; turn++)
    assert.deepEqual(
      pickAnswers([...answers.slice(turn), ...answers.slice(0, turn)]).get(
        "s/q",
      ),
      first,
    );
  assert.deepEqual(pickAnswers(answers.toReversed()).get("s/q"), first);
  const settled = answer("q", "남은 답", { round: 9 });
  const unsettled = answers.map((it) => ({ ...it, settled: false }));
  assert.equal(pickAnswers([...unsettled, settled]).get("s/q"), settled);
});

test("도는 동안 읽은 글이 비서의 답으로 끝날 때만 답으로 남기고, 남아 있는 대화는 끝난 뒤 다시 읽는다", async () => {
  type Item = EvalView["items"][number];
  const item = (
    question: string,
    status: string,
    conversation: string | null,
  ) =>
    ({
      bundle: "b",
      question,
      status,
      conversationPublicId: conversation,
    }) as Item;
  const user: Message = { role: "USER", content: "물음" };
  const notice: Message = { role: "SYSTEM", content: "알림" };
  const said = (content: string): Message => ({ role: "ASSISTANT", content });
  let done = false;
  const watcher = answerWatcher(async (conversation) => {
    if (conversation === "halfway") return [user, said("앞 답"), user];
    if (conversation === "delivering")
      return done ? null : [user, said("중간 답"), notice];
    if (conversation === "deleted") return done ? null : [user, said("답")];
    if (conversation === "kept")
      return done ? [user, said("앞 답"), user, said("끝 답"), notice] : [user];
    return [user, said("틀린 답")];
  });
  const items = (status: string) => [
    item("halfway", status, "halfway"),
    item("delivering", status, "delivering"),
    item("deleted", status, "deleted"),
    item("kept", status, "kept"),
  ];
  await watcher.watch({
    items: [...items("RUNNING"), item("wrong", "RUNNING", "wrong")],
  });
  done = true;
  const answers = await watcher.passed(
    {
      items: [
        item("halfway", "PASSED", null),
        item("delivering", "PASSED", null),
        item("deleted", "PASSED", null),
        item("kept", "PASSED", "kept"),
        item("wrong", "FAILED", "wrong"),
      ],
    },
    "s",
    2,
  );
  assert.deepEqual(
    answers.map((it) => [
      it.question,
      it.round,
      it.messages.findLast(({ role }) => role === "ASSISTANT")!.content,
      it.settled,
    ]),
    [
      ["deleted", 2, "답", false],
      ["kept", 2, "끝 답", true],
    ],
  );
});

test("답이 저장된 뒤 1초 만에 대화가 지워져도 그 답을 모은다", async (t) => {
  const started = Date.now();
  const deleted = () => Date.now() - started > 1_600;
  t.mock.method(globalThis, "fetch", async (input: string | URL | Request) => {
    const url = String(input instanceof Request ? input.url : input);
    if (url.endsWith("/messages"))
      return deleted()
        ? new Response("{}", { status: 404 })
        : Response.json([
            { role: "USER", content: "물음" },
            ...(Date.now() - started > 600
              ? [{ role: "ASSISTANT", content: "금방 지워질 답" }]
              : []),
          ]);
    return Response.json(
      {
        publicId: "e1",
        status: deleted() ? "PASSED" : "RUNNING",
        items: [
          {
            bundle: "b",
            question: "q",
            status: deleted() ? "PASSED" : "RUNNING",
            conversationPublicId: deleted() ? null : "c1",
          },
        ],
      },
      { status: 202 },
    );
  });
  const watcher = answerWatcher(readConversation(() => "token"));
  const view = await runEval("token", "b", {}, watcher.watch);
  const [found] = await watcher.passed(view, "s", 1);
  assert.equal(found?.messages.at(-1)?.content, "금방 지워질 답");
});

test("서버가 대화에 적은 알림은 사람의 질문과 가려 적는다", () => {
  const messages = [
    { role: "USER", content: "물음" },
    { role: "SYSTEM", content: "일이 끝났다" },
    { role: "ASSISTANT", content: "답" },
  ];
  const report = renderCompare(record(cell("q")), record(cell("q")), [
    answer("q", "", { messages }),
  ]);
  assert.match(report, /질문:[^]*물음[^]*알림:[^]*일이 끝났다[^]*답:/);
});
