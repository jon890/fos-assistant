#!/usr/bin/env node
// Ready 에서 다시 쓸 수 있는 결과만 GitHub API 의 실행·작업·merge commit 으로 판정한다.
// 반드시 합친 main 의 원본에서 실행한다. 외부 의존성, PR 이 쓴 증거 파일, API 쓰기를 사용하지 않는다.
import { execFileSync } from "node:child_process";
import { appendFileSync, readFileSync, realpathSync } from "node:fs";
import { pathToFileURL } from "node:url";

const CI = ".github/workflows/ci.yml";
const GROUPS = Object.freeze({
  backend: ["backend-common-chat", "backend-plugin-purchase", "backend-other"],
  hermes: ["hermes-python"],
  browser: [
    "browser-backend",
    "browser-desktop-shard-1",
    "browser-desktop-shard-2",
    "browser-mobile-shard-1",
  ],
  e2e: ["e2e-tests"],
});
const REPORTS = Object.freeze({
  browser: "browser-failures",
  e2e: "e2e-failures",
});
export const REUSABLE = Object.freeze(Object.keys(GROUPS));
const SHA = /^[0-9a-f]{40}$/;
const NAME = /^[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+$/;
const id = (value) => Number.isSafeInteger(value) && value > 0;
const equal = (a, b) => JSON.stringify(a) === JSON.stringify(b);
const none = () => ({ runId: null, groups: [] });

function associated(run, c) {
  return (
    run?.event === "pull_request" &&
    run.path === CI &&
    run.repository?.id === c.repositoryId &&
    run.head_repository?.id === c.repositoryId &&
    run.head_sha === c.head &&
    run.head_branch === c.headRef &&
    Array.isArray(run.pull_requests) &&
    run.pull_requests.length === 1 &&
    run.pull_requests[0].number === c.pr &&
    run.pull_requests[0].head?.repo?.id === c.repositoryId &&
    run.pull_requests[0].base?.repo?.id === c.repositoryId &&
    run.pull_requests[0].base?.ref === "main"
  );
}
function currentPr(pr, branch, c) {
  return (
    pr?.number === c.pr &&
    pr.state === "open" &&
    pr.draft === false &&
    pr.merge_commit_sha === c.merge &&
    pr.head?.sha === c.head &&
    pr.head?.ref === c.headRef &&
    pr.head?.repo?.id === c.repositoryId &&
    pr.base?.repo?.id === c.repositoryId &&
    pr.base?.ref === "main" &&
    pr.base?.sha === c.base &&
    branch?.name === "main" &&
    branch.commit?.sha === c.base
  );
}
function mergeMatches(commit, c) {
  return (
    commit?.sha === c.merge &&
    commit.tree?.sha === c.tree &&
    equal(
      commit.parents?.map((parent) => parent.sha),
      [c.base, c.head],
    )
  );
}
function exactReference(run, group, c) {
  const name = `${c.repository}/.github/workflows/ci-${group}.yml`;
  const references = run.referenced_workflows;
  if (!Array.isArray(references)) return false;
  const matching = references.filter(
    (reference) =>
      typeof reference?.path === "string" &&
      reference.path.split("@")[0] === name,
  );
  return (
    matching.length === 1 &&
    matching[0].path === `${name}@${c.merge}` &&
    matching[0].sha === c.merge &&
    matching[0].ref === `refs/pull/${c.pr}/merge`
  );
}
function validJobs(data, run, c) {
  if (
    !Array.isArray(data?.jobs) ||
    data.total_count !== data.jobs.length ||
    data.jobs.length > 100
  )
    return null;
  const names = new Set(),
    ids = new Set();
  for (const job of data.jobs) {
    if (
      !id(job.id) ||
      ids.has(job.id) ||
      typeof job.name !== "string" ||
      names.has(job.name) ||
      job.run_id !== run.id ||
      job.run_attempt !== 1 ||
      job.head_sha !== c.head ||
      job.status !== "completed"
    )
      return null;
    names.add(job.name);
    ids.add(job.id);
  }
  return data.jobs;
}
function passedGroup(jobs, run, group, c) {
  if (!exactReference(run, group, c)) return false;
  const prefix = `${group} / `;
  const expected = GROUPS[group].map((name) => [prefix + name, "success"]);
  if (REPORTS[group]) expected.push([prefix + REPORTS[group], "skipped"]);
  const actual = jobs.filter(
    (job) => job.name.startsWith(prefix) || job.name === group,
  );
  return (
    actual.length === expected.length &&
    expected.every(([name, conclusion]) =>
      actual.some((job) => job.name === name && job.conclusion === conclusion),
    )
  );
}
function validContext(c) {
  return (
    NAME.test(c.repository) &&
    id(c.repositoryId) &&
    id(c.pr) &&
    id(c.runId) &&
    c.attempt === 1 &&
    c.action === "ready_for_review" &&
    c.controlUnchanged === true &&
    [c.base, c.head, c.merge, c.tree].every(
      (sha) => typeof sha === "string" && SHA.test(sha),
    ) &&
    [c.base, c.head, c.merge].every(
      (sha, index, all) => all.indexOf(sha) === index,
    ) &&
    typeof c.headRef === "string" &&
    c.headRef.length > 0
  );
}

/** 동일 PR, head, merge/base/tree 와 공식 작업 결과만 확인한다. 오래된 성공을 찾아 실패한 새 실행을 건너뛰지 않는다. */
export async function findReuse(c, api, expectedRunId = null) {
  if (!validContext(c) || (expectedRunId !== null && !id(expectedRunId)))
    return none();
  const repo = `repos/${c.repository}`;
  try {
    const [current, pr, branch, merge] = await Promise.all([
      api(`${repo}/actions/runs/${c.runId}`),
      api(`${repo}/pulls/${c.pr}`),
      api(`${repo}/branches/main`),
      api(`${repo}/git/commits/${c.merge}`),
    ]);
    if (
      !associated(current, c) ||
      current.id !== c.runId ||
      current.run_attempt !== 1 ||
      !id(current.workflow_id) ||
      !currentPr(pr, branch, c) ||
      !mergeMatches(merge, c)
    )
      return none();
    const result = await api(
      `${repo}/actions/workflows/${current.workflow_id}/runs?event=pull_request&head_sha=${c.head}&per_page=100`,
    );
    if (
      !Array.isArray(result?.workflow_runs) ||
      result.total_count !== result.workflow_runs.length ||
      result.total_count > 100
    )
      return none();
    const seenRuns = new Set();
    for (const listed of result.workflow_runs) {
      if (!id(listed?.id) || seenRuns.has(listed.id)) return none();
      seenRuns.add(listed.id);
    }
    if (!seenRuns.has(current.id)) return none();
    const candidates = result.workflow_runs.filter(
      (run) =>
        associated(run, c) &&
        id(run.id) &&
        run.id < current.id &&
        run.workflow_id === current.workflow_id,
    );
    candidates.sort((a, b) => b.id - a.id);
    const newest = candidates[0];
    if (
      !newest ||
      candidates.filter((run) => run.id === newest.id).length !== 1 ||
      (expectedRunId !== null && newest.id !== expectedRunId)
    )
      return none();
    // 목록의 값만 믿지 않고 선택한 실행을 다시 읽는다.
    const prior = await api(`${repo}/actions/runs/${newest.id}`);
    if (
      !associated(prior, c) ||
      prior.id !== newest.id ||
      prior.workflow_id !== current.workflow_id ||
      prior.run_attempt !== 1 ||
      prior.status !== "completed" ||
      prior.conclusion !== "success"
    )
      return none();
    const jobs = validJobs(
      await api(
        `${repo}/actions/runs/${prior.id}/attempts/1/jobs?per_page=100`,
      ),
      prior,
      c,
    );
    if (
      !jobs ||
      !["draft-checks", "quality", "public-safe"].every((name) =>
        jobs.some((job) => job.name === name && job.conclusion === "success"),
      ) ||
      jobs.some((job) => !["success", "skipped"].includes(job.conclusion))
    )
      return none();
    const groups = REUSABLE.filter((group) =>
      passedGroup(jobs, prior, group, c),
    );
    // API 의 데이터가 바뀌었거나 조회가 늦었으면 뒷 단계에서 모두 다시 검사한다.
    const [lastPr, lastBranch] = await Promise.all([
      api(`${repo}/pulls/${c.pr}`),
      api(`${repo}/branches/main`),
    ]);
    if (!currentPr(lastPr, lastBranch, c)) return none();
    return groups.length ? { runId: prior.id, groups } : none();
  } catch {
    // 오류 본문이나 토큰을 출력하지 않는다. 검사를 건너뛰지 않는 쪽으로 간다.
    return none();
  }
}

const git = (...args) =>
  execFileSync("git", args, {
    encoding: "utf8",
    stdio: ["ignore", "pipe", "ignore"],
  }).trim();
export function contextFromRunner(env = process.env, readGit = git) {
  const event = JSON.parse(readFileSync(env.GITHUB_EVENT_PATH, "utf8"));
  const merge = readGit("rev-parse", "HEAD");
  const base = readGit("rev-parse", "HEAD^1");
  const head = readGit("rev-parse", "HEAD^2");
  const tree = readGit("rev-parse", "HEAD^{tree}");
  let controlUnchanged = false;
  try {
    // CI 판단, 검증, workflow 파일을 바꾼 PR 은 앞 실행을 이어 쓰지 않는다.
    readGit(
      "diff",
      "--quiet",
      "--no-ext-diff",
      base,
      merge,
      "--",
      ".github",
      "scripts/ci",
      "scripts/pr",
      "scripts/checks",
      ".tool-versions",
    );
    controlUnchanged =
      env.GITHUB_EVENT_NAME === "pull_request" &&
      merge === env.GITHUB_SHA &&
      event.pull_request.head.sha === head &&
      event.pull_request.base.sha === base;
  } catch {
    /* 아래에서 모두 실행한다 */
  }
  return {
    repository: env.GITHUB_REPOSITORY,
    repositoryId: Number(env.GITHUB_REPOSITORY_ID),
    pr: event.pull_request.number,
    runId: Number(env.GITHUB_RUN_ID),
    attempt: Number(env.GITHUB_RUN_ATTEMPT),
    action: event.action,
    headRef: event.pull_request.head.ref,
    base,
    head,
    merge,
    tree,
    controlUnchanged,
  };
}
function githubApi(token) {
  return async (path) => {
    const response = await fetch(`https://api.github.com/${path}`, {
      redirect: "error",
      signal: AbortSignal.timeout(10_000),
      headers: {
        Accept: "application/vnd.github+json",
        "Cache-Control": "no-cache",
        "X-GitHub-Api-Version": "2022-11-28",
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
      },
    });
    if (!response.ok) throw new Error("GitHub metadata unavailable");
    return response.json();
  };
}

async function main() {
  const mode = process.argv[2];
  let found = none();
  try {
    if (["select", "verify"].includes(mode)) {
      const expected =
        mode === "verify" ? Number(process.env.REUSE_RUN_ID) : null;
      found = await findReuse(
        contextFromRunner(),
        githubApi(mode === "verify" ? process.env.GH_TOKEN : undefined),
        expected,
      );
    }
  } catch {
    /* 모두 실행, 판정에서는 확인 실패 */
  }
  if (mode === "select") {
    const output = [
      `reuse-run-id=${found.runId ?? ""}`,
      ...REUSABLE.map(
        (group) => `reuse-${group}=${found.groups.includes(group)}`,
      ),
    ];
    appendFileSync(process.env.GITHUB_OUTPUT, output.join("\n") + "\n");
  } else if (mode === "verify") {
    // 이 파일은 같은 job 안에서 현재 base 에서 꺼낸 검증기가 방금 쓴 값이다.
    appendFileSync(
      process.env.GITHUB_OUTPUT,
      `verified-groups=${JSON.stringify(found.groups)}\n`,
    );
  } else {
    process.exitCode = 1;
  }
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href
)
  await main();
