import assert from "node:assert/strict";
import test from "node:test";
import { findReuse, REUSABLE, contextFromRunner } from "./ci-ready-reuse.mjs";
import { execFileSync } from "node:child_process";
import { mkdtempSync, mkdirSync, writeFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";

const base = "a".repeat(40),
  head = "b".repeat(40),
  merge = "c".repeat(40),
  tree = "d".repeat(40);
const c = {
  repository: "fixture/assistant",
  repositoryId: 1,
  pr: 2,
  runId: 10,
  attempt: 1,
  action: "ready_for_review",
  controlUnchanged: true,
  headRef: "fix",
  base,
  head,
  merge,
  tree,
};
const names = [
  "backend / backend-common-chat",
  "backend / backend-plugin-purchase",
  "backend / backend-other",
  "hermes / hermes-python",
  "browser / browser-backend",
  "browser / browser-desktop-shard-1",
  "browser / browser-desktop-shard-2",
  "browser / browser-mobile-shard-1",
  "e2e / e2e-tests",
  "browser / browser-failures",
  "e2e / e2e-failures",
  "draft-checks",
  "quality",
  "public-safe",
];
const none = { runId: null, groups: [] };
const all = { runId: 9, groups: REUSABLE };
function fixture() {
  const repo = { id: 1 };
  const association = {
    number: 2,
    head: { repo, sha: "e".repeat(40) },
    base: { repo, ref: "main", sha: "f".repeat(40) },
  };
  const common = {
    event: "pull_request",
    path: ".github/workflows/ci.yml",
    repository: repo,
    head_repository: repo,
    head_sha: head,
    head_branch: "fix",
    pull_requests: [association],
    workflow_id: 42,
    run_attempt: 1,
  };
  const current = { ...common, id: 10 };
  const prior = {
    ...common,
    id: 9,
    status: "completed",
    conclusion: "success",
    referenced_workflows: REUSABLE.map((group) => ({
      path: `fixture/assistant/.github/workflows/ci-${group}.yml@${merge}`,
      sha: merge,
      ref: "refs/pull/2/merge",
    })),
  };
  const jobs = names.map((name, index) => ({
    id: 100 + index,
    name,
    run_id: 9,
    run_attempt: 1,
    head_sha: head,
    status: "completed",
    conclusion: name.endsWith("-failures") ? "skipped" : "success",
  }));
  const pr = {
    number: 2,
    state: "open",
    draft: false,
    merge_commit_sha: merge,
    head: { repo, sha: head, ref: "fix" },
    base: { repo, ref: "main", sha: base },
  };
  const branch = { name: "main", commit: { sha: base } };
  const commit = {
    sha: merge,
    tree: { sha: tree },
    parents: [{ sha: base }, { sha: head }],
  };
  const data = {
    current,
    prior,
    jobs: { jobs, total_count: jobs.length },
    pr,
    branch,
    commit,
    runs: { workflow_runs: [current, prior], total_count: 2 },
  };
  const calls = [];
  const api = async (path) => {
    calls.push(path);
    const p = path.replace("repos/fixture/assistant/", "");
    switch (p) {
      case "actions/runs/10":
        return data.current;
      case "actions/runs/9":
        return data.prior;
      case "actions/runs/9/attempts/1/jobs?per_page=100":
        return data.jobs;
      case `actions/workflows/42/runs?event=pull_request&head_sha=${head}&per_page=100`:
        return data.runs;
      case "pulls/2":
        return data.pr;
      case "branches/main":
        return data.branch;
      case `git/commits/${merge}`:
        return data.commit;
      default:
        throw new Error("unexpected path");
    }
  };
  return { data, api, calls };
}

test("같은 PR·merge 의 새 조회에서 검증한 모든 무거운 작업만 이어 쓴다", async () => {
  const f = fixture();
  // GitHub association 의 오래된 head/base 필드는 근거로 보지 않는다.
  assert.deepEqual(await findReuse(c, f.api), all);
  assert.deepEqual(await findReuse(c, f.api, 9), all);
  assert.equal(
    f.calls.filter((path) => path.endsWith("branches/main")).length,
    4,
  );
});

for (const [name, changed] of Object.entries({
  "Ready 외 사건": { action: "synchronize" },
  "다시 실행": { attempt: 2 },
  "CI 변경": { controlUnchanged: false },
  "잘못된 SHA": { tree: "bad" },
}))
  test(name + " 은 조회 없이 모두 실행한다", async () => {
    const f = fixture();
    assert.deepEqual(await findReuse({ ...c, ...changed }, f.api), none);
    assert.equal(f.calls.length, 0);
  });

for (const [name, mutate] of Object.entries({
  "main 변경": (d) => {
    d.branch.commit.sha = head;
  },
  "현재 merge 부모 base 변경": (d) => {
    d.commit.parents[0].sha = head;
  },
  "현재 merge 부모 head 변경": (d) => {
    d.commit.parents[1].sha = base;
  },
  "현재 merge tree 변경": (d) => {
    d.commit.tree.sha = head;
  },
  "현재 PR head 변경": (d) => {
    d.pr.head.sha = base;
  },
  "현재 PR Draft": (d) => {
    d.pr.draft = true;
  },
  "현재 PR merge 변경": (d) => {
    d.pr.merge_commit_sha = base;
  },
  "현재 PR merge 없음": (d) => {
    d.pr.merge_commit_sha = null;
  },
  "다른 저장소의 PR": (d) => {
    d.pr.head.repo = { id: 2 };
  },
  "다른 workflow": (d) => {
    d.prior.workflow_id = 99;
  },
  "다른 workflow 경로": (d) => {
    d.prior.path = ".github/workflows/other.yml";
  },
  "다른 PR": (d) => {
    d.prior.pull_requests = [{ number: 4 }];
  },
  "다른 head": (d) => {
    d.prior.head_sha = base;
  },
  실패: (d) => {
    d.prior.conclusion = "failure";
  },
  취소: (d) => {
    d.prior.conclusion = "cancelled";
  },
  미완료: (d) => {
    d.prior.status = "in_progress";
  },
  "과거 attempt": (d) => {
    d.prior.run_attempt = 2;
  },
  "목록 페이지 미완료": (d) => {
    d.runs.total_count++;
  },
  "작업 페이지 미완료": (d) => {
    d.jobs.total_count++;
  },
  "다른 실행의 작업": (d) => {
    d.jobs.jobs[0].run_id = 8;
  },
  "다른 attempt 작업": (d) => {
    d.jobs.jobs[0].run_attempt = 2;
  },
  "다른 head 작업": (d) => {
    d.jobs.jobs[0].head_sha = base;
  },
  "작업 중": (d) => {
    d.jobs.jobs[0].status = "in_progress";
  },
  "작업 실패": (d) => {
    d.jobs.jobs[0].conclusion = "failure";
  },
  "작업 취소": (d) => {
    d.jobs.jobs[0].conclusion = "cancelled";
  },
  "중복 작업 이름": (d) => {
    d.jobs.jobs[0].name = d.jobs.jobs[1].name;
  },
  "중복 작업 ID": (d) => {
    d.jobs.jobs[0].id = d.jobs.jobs[1].id;
  },
  "Draft 확인 없음": (d) => {
    d.jobs.jobs.find((j) => j.name === "draft-checks").name = "required";
  },
  "앞의 quality 생략": (d) => {
    d.jobs.jobs.find((j) => j.name === "quality").conclusion = "skipped";
  },
  "앞의 public-safe 생략": (d) => {
    d.jobs.jobs.find((j) => j.name === "public-safe").conclusion = "skipped";
  },
  "새 실패 실행 뒤 옛 성공": (d) => {
    d.runs.workflow_runs.push({ ...d.prior, id: 9, conclusion: "failure" });
    d.runs.total_count++;
  },
  "merge ref 누락": (d) => {
    d.prior.referenced_workflows = [];
  },
}))
  test(name + " 은 이어 쓰지 않는다", async () => {
    const f = fixture();
    mutate(f.data);
    assert.deepEqual(await findReuse(c, f.api), none);
  });

test("앞에 돌지 않은 묶음, 하나라도 다른 merge 의 묶음, 추가 shard 는 다시 돈다", async () => {
  const f = fixture();
  f.data.jobs.jobs[0].conclusion = "skipped";
  f.data.prior.referenced_workflows.find((r) =>
    r.path.includes("ci-hermes"),
  ).sha = base;
  f.data.jobs.jobs.push({
    ...f.data.jobs.jobs[1],
    id: 999,
    name: "browser / browser-desktop-shard-3",
  });
  f.data.jobs.total_count++;
  assert.deepEqual(await findReuse(c, f.api), { runId: 9, groups: ["e2e"] });
});

test("실행 ID 조작과 API 실패는 이어 쓴 판정이 아니다", async () => {
  const f = fixture();
  assert.deepEqual(await findReuse(c, f.api, 8), none);
  assert.deepEqual(
    await findReuse(c, async () => {
      throw new Error("offline");
    }),
    none,
  );
});
test("마지막 확인 중 base 가 바뀌면 앞 결과를 잊는다", async () => {
  const f = fixture();
  let branchCalls = 0;
  assert.deepEqual(
    await findReuse(c, async (path) => {
      if (path.endsWith("branches/main") && ++branchCalls === 2)
        f.data.branch.commit.sha = head;
      return f.api(path);
    }),
    none,
  );
});

test("실제 Git merge 의 두 부모를 읽고 CI 파일의 수정은 다시 쓸 수 없다고 판단한다", () => {
  const cwd = mkdtempSync(join(tmpdir(), "reuse-ci-"));
  const readGit = (...args: string[]) =>
    execFileSync("git", args, {
      cwd,
      encoding: "utf8",
      stdio: ["ignore", "pipe", "ignore"],
    }).trim();
  try {
    readGit("init", "-b", "main");
    readGit("config", "user.name", "Synthetic");
    readGit("config", "user.email", "synthetic@example.test");
    mkdirSync(join(cwd, "scripts/ci"), { recursive: true });
    writeFileSync(join(cwd, "scripts/ci/verifier.mjs"), "base");
    readGit("add", ".");
    readGit("commit", "-m", "base");
    const base = readGit("rev-parse", "HEAD");
    readGit("checkout", "-b", "feature");
    writeFileSync(join(cwd, "payload"), "content");
    readGit("add", "payload");
    readGit("commit", "-m", "feature");
    let head = readGit("rev-parse", "HEAD");
    readGit("checkout", "main");
    readGit("merge", "--no-ff", "feature", "-m", "merge");
    let merge = readGit("rev-parse", "HEAD");
    const eventFile = join(cwd, "event.json");
    const envFor = () => {
      writeFileSync(
        eventFile,
        JSON.stringify({
          action: "ready_for_review",
          pull_request: {
            number: 2,
            head: { sha: head, ref: "feature" },
            base: { sha: base },
          },
        }),
      );
      return {
        GITHUB_EVENT_PATH: eventFile,
        GITHUB_EVENT_NAME: "pull_request",
        GITHUB_SHA: merge,
        GITHUB_REPOSITORY: "fixture/assistant",
        GITHUB_REPOSITORY_ID: "1",
        GITHUB_RUN_ID: "10",
        GITHUB_RUN_ATTEMPT: "1",
      };
    };
    const first = contextFromRunner(envFor(), readGit);
    assert.equal(first.controlUnchanged, true);
    assert.equal(first.head, head);
    assert.equal(first.base, base);
    assert.equal(first.merge, merge);
    assert.equal(first.tree, readGit("rev-parse", "HEAD^{tree}"));
    readGit("reset", "--hard", base);
    readGit("checkout", "feature");
    writeFileSync(join(cwd, "scripts/ci/verifier.mjs"), "changed");
    readGit("add", "scripts/ci/verifier.mjs");
    readGit("commit", "-m", "change verifier");
    head = readGit("rev-parse", "HEAD");
    readGit("checkout", "main");
    readGit("merge", "--no-ff", "feature", "-m", "merge modified");
    merge = readGit("rev-parse", "HEAD");
    assert.equal(contextFromRunner(envFor(), readGit).controlUnchanged, false);
  } finally {
    rmSync(cwd, { recursive: true, force: true });
  }
});
