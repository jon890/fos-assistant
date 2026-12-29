import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import {
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { delimiter, join, resolve } from "node:path";
import test, { type TestContext } from "node:test";
import {
  REVIEW_MODEL,
  continuesFrom,
  isRisky,
  lastMark,
  measureSize,
  modelsUsed,
  needsModel,
  openThreads,
  sizeLabelChange,
  updateSizeLabel,
  outputsOf,
  partInputs,
  reviewPrompt,
  skipReason,
} from "./claude-review.ts";

const workflow = readFileSync(".github/workflows/claude-review.yml", "utf8");
const [prepareJob, modelJob, publishJob] = workflow
  .split(/^ {2}(?:prepare|model|publish):\n/m)
  .slice(1);
const marked = (sha: string) =>
  `<!-- claude-review {"reviewed":"${sha.repeat(40)}","requested":"${REVIEW_MODEL}","settled":[1]} -->`;

test("위험 라벨이 없는 PR 도 Opus 로 리뷰한다", () => {
  assert.equal(REVIEW_MODEL, "claude-opus-5-6");
  assert.equal(isRisky(["검사:전체"]), false);
  assert.equal(isRisky(["검사:전체", "위험:보안"]), true);
});

test("위험 라벨이 나중에 붙거나 다른 모델이 본 리뷰면 이어받지 않고 전체를 다시 본다", () => {
  const reviewed = "a".repeat(40);
  const last = { reviewed, requested: REVIEW_MODEL, settled: [] };
  const risky = { ...last, risk: true as const };
  assert.equal(continuesFrom(null, false), null);
  assert.equal(continuesFrom(last, false), reviewed);
  assert.equal(continuesFrom(last, true), null);
  assert.equal(continuesFrom(risky, true), reviewed);
  assert.equal(continuesFrom(risky, false), reviewed);
  assert.equal(
    continuesFrom({ ...risky, requested: "claude-sonnet-5-6" }, true),
    null,
  );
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

test("앞 지적은 우리 봇의 스레드만 보고(이름이 같은 사용자는 제외), 닫힌 뒤 확인까지 끝난 것은 뺀다", () => {
  const comment = (
    id: number,
    login: string,
    authorAssociation: string,
    __typename = "User",
  ) => ({
    databaseId: id,
    url: "",
    body: "글",
    author: { login, __typename },
    authorAssociation,
  });
  const node = (
    id: number,
    login: string,
    isResolved: boolean,
    type = "Bot",
  ) => ({
    isResolved,
    path: "a.ts",
    line: 1,
    comments: {
      nodes: [
        comment(id, login, "NONE", type),
        comment(90, "owner", "OWNER"),
        comment(91, "stranger", "NONE"),
        comment(93, "github-actions", "NONE"),
        comment(92, "stranger", "CONTRIBUTOR"),
      ],
    },
  });
  const advice = node(6, "github-actions", true);
  advice.comments.nodes[0].body = "**🟡 P3 - 반영해 주세요 (반영 후 머지)**";
  const threads = openThreads(
    [
      advice,
      node(1, "github-actions", true),
      node(2, "github-actions", true),
      node(3, "github-actions", false),
      node(4, "someone", false),
      node(5, "github-actions", false, "User"),
    ],
    [1, 3],
  );
  assert.deepEqual(
    threads.map(({ id }) => id),
    [2, 3],
  );
  assert.deepEqual(
    threads[0].replies,
    [{ author: "owner", body: "글" }],
    "저장소에 쓸 수 없는 사람의 답글은 모델에 주지 않는다",
  );
});

test("모델을 부르지 않은 까닭에 생성 파일뿐인 PR 을 리뷰했다고 적지 않는다", () => {
  assert.match(skipReason("incremental", 0), /앞 결과를 이어받는다/);
  assert.match(skipReason("incremental", 1), /생성 파일뿐이라 .*이어받는다/);
  assert.match(skipReason("full", 1), /생성 파일뿐이라 리뷰하지 않았다/);
});

test("Draft 라 건너뛸 실행은 돌고 있는 리뷰를 취소하지 않고, 새 커밋의 리뷰는 앞 리뷰를 취소한다", () => {
  const group = /^ {2}group: (.+)$/m.exec(workflow)![1];
  const key = (draft: boolean) =>
    group.replace(/\$\{\{ (.+?) \}\}/g, (_, expression) =>
      new Function("github", "inputs", `return ${expression};`)(
        { event: { pull_request: { number: 7, draft } } },
        {},
      ),
    );
  assert.equal(key(false), "claude-review-7");
  assert.equal(key(true), "claude-review-7-draft");
  assert.match(workflow, /^ {2}cancel-in-progress: true$/m);
});

const changed = (path: string, size: number) => ({
  path,
  hunks: [[{ kind: "+" as const, old: 0, now: 1, text: "가".repeat(size) }]],
});

test("나눈 부분은 자기 파일의 diff 와 지적만 받고 나머지 파일은 이름만 안다", () => {
  const thread = (id: number, path: string) => ({
    id,
    url: "",
    path,
    line: 1,
    resolved: false,
    body: "",
    replies: [],
  });
  const parts = partInputs(
    [changed("a.ts", 100), changed("b.ts", 100), changed("pnpm-lock.yaml", 9)],
    [thread(1, "a.ts"), thread(2, "b.ts"), thread(3, "이제 없는 파일.ts")],
    400,
  );
  assert.deepEqual(
    parts.map(({ threads }) => threads),
    [[1, 3], [2]],
  );
  assert.deepEqual(parts[1].files, ["b.ts"]);
  assert.match(parts[1].diff, /^=== b\.ts\n/);
  assert.doesNotMatch(parts[1].diff, /a\.ts/);
  assert.match(
    parts[1].index,
    /^- b\.ts: diff\.txt 1~3줄\n- a\.ts: 다른 부분이 본다\n/,
  );
  assert.match(parts[1].index, /pnpm-lock\.yaml: 도구가 만든 파일/);
});

test("작은 PR 과 볼 파일이 없는 PR 은 한 번만 부른다", () => {
  for (const paths of [["a.ts", "b.ts"], []]) {
    const parts = partInputs(
      paths.map((path) => changed(path, 1)),
      [],
    );
    assert.deepEqual(
      parts.map(({ files }) => files),
      [paths],
    );
  }
});

test("다시 돌린 실행은 앞 준비에서 나온 부분의 결과를 쓰지 않는다", () => {
  const record = (key: string, number: number, used: string) => ({
    key,
    number,
    result: `${key}${number}`,
    files: [],
    used,
  });
  const records = [
    record("새", 1, "b, a"),
    record("새", 2, "a"),
    record("옛", 3, "c"),
  ];
  const { results, used } = outputsOf(records, "새");
  assert.deepEqual(
    [...results].map(([number, { result }]) => [number, result]),
    [
      [1, "새1"],
      [2, "새2"],
    ],
  );
  assert.equal(used, "a, b");
  assert.equal(outputsOf([record("", 1, "a")], "").results.size, 0);
});

test("워크플로가 부르는 명령과 읽는 출력을 도구가 모두 갖는다", () => {
  const source = readFileSync("scripts/pr/claude-review.ts", "utf8");
  const calls = [...workflow.matchAll(/claude-review\.ts (\w+)/g)].map(
    (match) => match[1],
  );
  for (const command of [...calls, "record"])
    assert.match(source, new RegExp(`command === "${command}"`), command);
  for (const [, name] of workflow.matchAll(/steps\.prepare\.outputs\.(\w+)/g))
    assert.match(source, new RegExp(`^ {4}${name}(?:,|:)`, "m"), name);
});

test("한 부분이 실패해도 나머지 부분을 멈추지 않고, 모든 부분이 준비한 커밋을 읽는다", () => {
  assert.match(modelJob, /fail-fast: false/);
  assert.match(modelJob, /ref: \$\{\{ needs\.prepare\.outputs\.head \}\}/);
});

test("버전만 올리는 봇이 연 PR 에는 돌지 않는다", () => {
  assert.match(prepareJob, /pull_request\.user\.type != 'Bot'/);
});

test("비밀값을 쓰는 workflow 의 action 은 커밋 SHA 로 고정한다", () => {
  const audit = readFileSync(
    ".github/workflows/claude-architecture-audit.yml",
    "utf8",
  );
  for (const [, ref] of `${workflow}${audit}`.matchAll(/uses: \S+@(\S+)/g))
    assert.match(ref, /^[0-9a-f]{40}$/);
});

test("실행 기록에서 실제로 쓴 모델 이름을 읽는다", () => {
  const init = { type: "system", subtype: "init", model: "고른 모델" };
  const result = { type: "result", modelUsage: { "답한 모델": {} } };
  assert.equal(modelsUsed(JSON.stringify([init, result])), "답한 모델");
  assert.equal(modelsUsed(JSON.stringify([init])), "고른 모델");
  const helped = { type: "result", modelUsage: { 보조: {}, "고른 모델": {} } };
  assert.equal(modelsUsed(JSON.stringify([init, helped])), "고른 모델");
});

test("답하는 중에 모델이 바뀌면 답한 모델을 모두 적고, 보조 호출과 만들어 낸 글은 뺀다", () => {
  const init = { type: "system", subtype: "init", model: "고른 모델" };
  const answer = (model: string) => ({ type: "assistant", message: { model } });
  const result = {
    type: "result",
    modelUsage: { 보조: {}, "고른 모델": {}, "이어 답한 모델": {} },
  };
  const used = (...models: string[]) =>
    modelsUsed(JSON.stringify([init, ...models.map(answer), result]));
  assert.equal(used("고른 모델", "고른 모델"), "고른 모델");
  assert.equal(
    used("고른 모델", "<synthetic>", "이어 답한 모델"),
    "고른 모델, 이어 답한 모델",
  );
});

test("모델을 부르는 job 에는 쓰기 권한과 명령 실행 도구가 없다", () => {
  assert.doesNotMatch(prepareJob, /: write|CLAUDE_CODE_OAUTH_TOKEN/);
  assert.doesNotMatch(modelJob, /: write/);
  assert.match(modelJob, /--tools Read,Grep,Glob\n/);
  assert.match(modelJob, /github_token: \$\{\{ github\.token \}\}/);
  assert.doesNotMatch(publishJob, /CLAUDE_CODE_OAUTH_TOKEN/);
});

test("PR 코드와 비밀값을 함께 쓰는 이벤트를 쓰지 않고, 도구는 기본 브랜치에서 받는다", () => {
  assert.doesNotMatch(workflow, /^ {2}pull_request_target:/m);
  assert.match(
    prepareJob,
    /head\.repo\.full_name == github\.repository/,
    "포크 PR 은 자동으로 돌지 않는다",
  );
  for (const job of [prepareJob, modelJob]) {
    const tools = job.split("- name: 리뷰 도구를 기본 브랜치에서 받기")[1];
    assert.match(
      tools.split("- uses:")[0],
      /ref: \$\{\{ github\.event\.repository\.default_branch \}\}/,
    );
  }
  assert.doesNotMatch(publishJob, /refs\/pull/);
  assert.doesNotMatch(
    workflow,
    /node scripts\/pr\/claude-review\.ts (?:prepare|record)/,
  );
});

test("리뷰 작업이 실패해도 게시 job 이 돌아 claude-review 체크를 실패로 남긴다", () => {
  assert.match(publishJob, /^ {4}name: claude-review$/m);
  assert.match(
    publishJob,
    /if: \$\{\{ !cancelled\(\) && needs\.prepare\.result != 'skipped' \}\}/,
  );
});

test("옛 workflow 가 지시문을 작업 폴더에 받지 않았어도 기본 브랜치 커밋에서 읽는다", () => {
  const origin = mkdtempSync(join(tmpdir(), "review-origin-"));
  const tools = mkdtempSync(join(tmpdir(), "review-tools-"));
  const git = (cwd: string, ...args: string[]) =>
    execFileSync(
      "git",
      ["-c", "user.name=t", "-c", "user.email=t@example.invalid", ...args],
      { cwd, stdio: "pipe" },
    );
  try {
    git(origin, "init", "-q");
    mkdirSync(join(origin, ".github/prompts"), { recursive: true });
    mkdirSync(join(origin, "scripts/pr"), { recursive: true });
    writeFileSync(join(origin, ".github/prompts/claude-review.md"), "지시문\n");
    writeFileSync(join(origin, "scripts/pr/a.ts"), "\n");
    git(origin, "add", "-A");
    git(origin, "commit", "-qm", "main");
    git(tools, "clone", "-q", "--no-checkout", origin, ".");
    git(tools, "sparse-checkout", "set", "--no-cone", "/scripts/pr/");
    git(tools, "checkout", "-q");
    assert.ok(!existsSync(join(tools, ".github")));
    assert.equal(reviewPrompt(tools), "지시문\n");
  } finally {
    rmSync(origin, { recursive: true, force: true });
    rmSync(tools, { recursive: true, force: true });
  }
});

test("워크플로가 받는 도구와 지시문의 기준 문서가 저장소에 있다", () => {
  const listed = [...modelJob.matchAll(/^ {12}\/(\S+)$/gm)].map(
    (match) => match[1],
  );
  assert.ok(listed.length > 0);
  for (const file of listed) assert.ok(existsSync(file), file);
  const prompt = readFileSync(".github/prompts/claude-review.md", "utf8");
  const guide = /`\.claude-review\/tools\/([^`]+)`/.exec(prompt)?.[1] ?? "";
  assert.ok(listed.includes(guide), guide);
});

test("크기를 재지 못해도 리뷰 게시를 멈추지 않는다", (t) => {
  t.mock.method(console, "error", () => {});
  assert.equal(
    measureSize("main", "HEAD", () => {
      throw new Error("git 실패");
    }),
    null,
  );
});

test("크기 라벨은 등급이 달라질 때만 바꾸고 앞 등급과 옛 라벨을 뗀다", () => {
  const same = { add: [], remove: [] };
  assert.deepEqual(sizeLabelChange(["검사:전체"], "D"), {
    add: ["size/D"],
    remove: [],
  });
  assert.deepEqual(sizeLabelChange(["size/C", "검사:전체"], "B"), {
    add: ["size/B"],
    remove: ["size/C"],
  });
  assert.deepEqual(sizeLabelChange(["규모:큼", "size/D"], "D"), {
    add: [],
    remove: ["규모:큼"],
  });
  assert.deepEqual(sizeLabelChange(["size/D"], "D"), same);
  assert.deepEqual(sizeLabelChange(["size/A"], undefined), same);
});

test("라벨을 바꾸지 못해도 리뷰 게시를 멈추지 않는다", (t) => {
  t.mock.method(console, "error", () => {});
  const calls: string[] = [];
  updateSizeLabel("labels", ["size/A"], "B", (args) => {
    calls.push(args.join(" "));
    return "";
  });
  assert.deepEqual(calls, [
    "api labels --method POST --silent --input -",
    "api labels/size%2FA --method DELETE --silent",
  ]);
  assert.doesNotThrow(() =>
    updateSizeLabel("labels", [], "B", () => {
      throw new Error("API 실패");
    }),
  );
});

test("크기 라벨을 다는 게시 job 은 기본 브랜치의 코드만 받고, 모델 결과를 보기 전에 라벨을 맞춘다", () => {
  assert.match(publishJob, /^ {6}pull-requests: write$/m);
  assert.deepEqual(
    [...publishJob.matchAll(/^ {10}ref: (.+)$/gm)].map(([, ref]) => ref),
    ["${{ github.event.repository.default_branch }}"],
  );
  const script = readFileSync("scripts/pr/claude-review.ts", "utf8");
  const publish = script.slice(script.indexOf("function publish("));
  const labeled = publish.indexOf("updateSizeLabel(");
  assert.ok(labeled > 0);
  assert.ok(labeled < publish.indexOf('REVIEW_NEEDED === "false"'));
  assert.ok(labeled < publish.indexOf("readParts("));
});

/** 모델을 부르지 않은 실행의 게시 단계만 돌린다. gh 는 정한 응답을 돌려주는 가짜로 바꾼다. */
function publishSkipped(t: TestContext, settled: number[], thread: object) {
  const cwd = mkdtempSync(join(tmpdir(), "review-publish-"));
  t.after(() => rmSync(cwd, { recursive: true, force: true }));
  const git = (...args: string[]) =>
    execFileSync(
      "git",
      ["-c", "user.name=t", "-c", "user.email=t@example.invalid", ...args],
      { cwd, encoding: "utf8", stdio: "pipe" },
    ).trim();
  git("init", "-q");
  git("remote", "add", "origin", cwd);
  git("commit", "-q", "--allow-empty", "-m", "처음");
  const head = git("rev-parse", "HEAD");
  const mark = { reviewed: head, requested: REVIEW_MODEL, settled };
  const answers = {
    pull: {
      title: "",
      body: "",
      labels: [],
      head: { sha: head },
      base: { sha: head },
    },
    reviews: [
      [
        {
          user: { login: "github-actions[bot]" },
          body: `<!-- claude-review ${JSON.stringify(mark)} -->`,
        },
      ],
    ],
    threads: [
      {
        data: {
          repository: { pullRequest: { reviewThreads: { nodes: [thread] } } },
        },
      },
    ],
  };
  writeFileSync(
    join(cwd, "gh"),
    `#!/usr/bin/env node
const args = process.argv.slice(2).join(" ");
const answers = ${JSON.stringify(answers)};
const name = args.includes("graphql") ? "threads" : args.includes("/reviews?") ? "reviews" : /pulls\\/7$/.test(args) ? "pull" : "";
console.log(JSON.stringify(answers[name] ?? {}));
`,
    { mode: 0o755 },
  );
  const run = spawnSync(
    process.execPath,
    [resolve("scripts/pr/claude-review.ts"), "publish", "result"],
    {
      cwd,
      encoding: "utf8",
      env: {
        ...process.env,
        PATH: `${cwd}${delimiter}${process.env.PATH}`,
        GITHUB_REPOSITORY: "o/r",
        GITHUB_STEP_SUMMARY: "",
        PR_NUMBER: "7",
        REVIEW_PREPARE: "success",
        REVIEW_NEEDED: "false",
        REVIEW_SKIPPED: "새로 볼 변경이 없다",
        REVIEW_HEAD: head,
      },
    },
  );
  return { code: run.status, log: run.stdout };
}

test("모델을 부르지 않은 실행의 게시 단계만 다시 돌리면, 확인하지 않고 닫은 막는 지적이 있을 때 체크가 실패한다", (t) => {
  const thread = (isResolved: boolean, first: string) => ({
    isResolved,
    path: "a.ts",
    line: 1,
    comments: {
      nodes: [
        {
          databaseId: 9,
          url: "",
          body: first,
          author: { login: "github-actions", __typename: "Bot" },
          authorAssociation: "NONE",
        },
      ],
    },
  });
  const p2 = "**🟠 P2 - 적극적으로 고려해주세요 (머지 전 반영 권장)**";
  const p3 = "**🟡 P3 - 반영해 주세요 (반영 후 머지)**";
  const unchecked = publishSkipped(t, [], thread(true, p2));
  assert.equal(unchecked.code, 1, unchecked.log);
  assert.match(unchecked.log, /확인하지 않은 지적이 1건.*실행 전체를 다시/);
  for (const [name, settled, node] of [
    ["확인이 끝난 지적", [9], thread(true, p2)],
    ["닫힌 P3", [], thread(true, p3)],
    ["열린 지적은 스레드가 머지를 막는다", [], thread(false, p2)],
  ] as const) {
    const { code, log } = publishSkipped(t, [...settled], node);
    assert.equal(code, 0, `${name}: ${log}`);
  }
});
