import assert from "node:assert/strict";
import { existsSync, readFileSync } from "node:fs";
import test from "node:test";
import {
  DEFAULT_MODEL,
  RISK_MODEL,
  continues,
  lastMark,
  modelFor,
  modelsUsed,
  needsModel,
  openThreads,
} from "./claude-review.ts";

const workflow = readFileSync(".github/workflows/claude-review.yml", "utf8");
const [modelJob, publishJob] = workflow
  .split(/^ {2}model:\n/m)[1]
  .split(/^ {2}publish:\n/m);
const marked = (sha: string) =>
  `<!-- claude-review {"reviewed":"${sha.repeat(40)}","requested":"${DEFAULT_MODEL}","settled":[1]} -->`;

test("위험 라벨이 붙은 PR 만 Opus 로 리뷰한다", () => {
  assert.equal(modelFor(["검사:전체", "규모:큼"]), DEFAULT_MODEL);
  assert.equal(modelFor(["검사:전체", "위험:보안"]), RISK_MODEL);
});

test("위험 라벨이 나중에 붙으면 지난 리뷰를 이어받지 않고 전체를 다시 본다", () => {
  const last = (requested: string) => ({
    reviewed: "a".repeat(40),
    requested,
    settled: [],
  });
  assert.equal(continues(null, DEFAULT_MODEL), false);
  assert.equal(continues(last(DEFAULT_MODEL), DEFAULT_MODEL), true);
  assert.equal(continues(last(DEFAULT_MODEL), RISK_MODEL), false);
  assert.equal(continues(last(RISK_MODEL), RISK_MODEL), true);
  assert.equal(continues(last(RISK_MODEL), DEFAULT_MODEL), true);
});

test("볼 변경이 없어도 확인하지 않은 닫힌 지적이 있으면 모델을 부른다", () => {
  const thread = (resolved: boolean) => ({
    id: 1,
    url: "",
    path: "a.ts",
    line: 1,
    resolved,
    body: "",
    replies: [],
  });
  assert.equal(needsModel(0, []), false);
  assert.equal(needsModel(0, [thread(false)]), false);
  assert.equal(needsModel(0, [thread(true)]), true);
  assert.equal(needsModel(1, []), true);
});

test("지난 리뷰 기록은 우리 봇의 가장 최근 것만 믿는다", () => {
  const by = (login: string, body: string) => ({ user: { login }, body });
  const bot = "github-actions[bot]";
  assert.equal(lastMark([by("someone", marked("a"))]), null);
  assert.equal(
    lastMark([
      by(bot, marked("a")),
      by(bot, marked("b")),
      by(bot, "끝까지 못 본 리뷰"),
      by("someone", marked("c")),
    ])?.reviewed,
    "b".repeat(40),
  );
});

test("앞 지적은 우리 봇의 스레드만 보고, 닫힌 뒤 확인까지 끝난 것은 뺀다", () => {
  const node = (id: number, login: string, isResolved: boolean) => ({
    isResolved,
    path: "a.ts",
    line: 1,
    comments: {
      nodes: [
        { databaseId: id, url: "", body: "지적", author: { login } },
        { databaseId: 99, url: "", body: "답", author: null },
      ],
    },
  });
  const threads = openThreads(
    [
      node(1, "github-actions", true),
      node(2, "github-actions", true),
      node(3, "github-actions", false),
      node(4, "someone", false),
    ],
    [1, 3],
  );
  assert.deepEqual(
    threads.map(({ id }) => id),
    [2, 3],
  );
  assert.deepEqual(threads[0].replies, [{ author: "알 수 없음", body: "답" }]);
});

test("실행 기록에서 실제로 쓴 모델 이름을 읽는다", () => {
  const init = { type: "system", subtype: "init", model: "고른 모델" };
  const result = { type: "result", modelUsage: { "답한 모델": {} } };
  assert.equal(modelsUsed(JSON.stringify([init, result])), "답한 모델");
  assert.equal(modelsUsed(JSON.stringify([init])), "고른 모델");
});

test("모델을 부르는 job 에는 쓰기 권한과 명령 실행 도구가 없다", () => {
  assert.doesNotMatch(modelJob, /: write/);
  assert.match(modelJob, /--tools Read,Grep,Glob\n/);
  assert.match(modelJob, /github_token: \$\{\{ github\.token \}\}/);
  assert.doesNotMatch(publishJob, /CLAUDE_CODE_OAUTH_TOKEN/);
});

test("PR 코드와 비밀값을 함께 쓰는 이벤트를 쓰지 않고, 도구는 기본 브랜치에서 받는다", () => {
  assert.doesNotMatch(workflow, /^ {2}pull_request_target:/m);
  assert.match(
    modelJob,
    /head\.repo\.full_name == github\.repository/,
    "포크 PR 은 자동으로 돌지 않는다",
  );
  const tools = modelJob.split("- name: 리뷰 도구를 기본 브랜치에서 받기")[1];
  assert.match(
    tools.split("- uses:")[0],
    /ref: \$\{\{ github\.event\.repository\.default_branch \}\}/,
  );
  assert.doesNotMatch(publishJob, /refs\/pull/);
  assert.doesNotMatch(workflow, /node scripts\/pr\/claude-review\.ts prepare/);
});

test("리뷰 작업이 실패해도 게시 job 이 돌아 claude-review 체크를 실패로 남긴다", () => {
  assert.match(publishJob, /^ {4}name: claude-review$/m);
  assert.match(
    publishJob,
    /if: \$\{\{ !cancelled\(\) && needs\.model\.result != 'skipped' \}\}/,
  );
});

test("워크플로가 받는 도구와 지시문의 기준 문서가 저장소에 있다", () => {
  const listed = [...modelJob.matchAll(/^ {12}\/(\S+)$/gm)].map(
    (match) => match[1],
  );
  assert.ok(listed.length > 0);
  for (const file of listed) assert.ok(existsSync(file), file);
  const prompt = readFileSync(
    ".github/workflows/claude-review-prompt.txt",
    "utf8",
  );
  const guide = /`\.claude-review\/tools\/([^`]+)`/.exec(prompt)?.[1] ?? "";
  assert.ok(listed.includes(guide), guide);
});
