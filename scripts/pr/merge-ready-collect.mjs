import { FULL_LABEL } from "../ci/ci-paths.mjs";
import { spawnSync } from "node:child_process";

export function realRun(command, args) {
  const result = spawnSync(command, args, {
    encoding: "utf8",
    maxBuffer: 64 * 1024 * 1024,
  });
  return {
    status: result.status ?? 1,
    stdout: result.stdout ?? "",
    stderr: result.stderr ?? "",
  };
}

export class LookupError extends Error {}

function must(run, command, args, what) {
  const result = run(command, args);
  if (result.status !== 0)
    throw new LookupError(
      `${what} 조회 실패: ${(result.stderr || "").trim().split("\n")[0] || `종료 코드 ${result.status}`}`,
    );
  return result.stdout;
}

const lines = (text) =>
  text
    .split("\n")
    .map((line) => line.trim())
    .filter(Boolean);

const THREADS_QUERY = `query($owner:String!,$repo:String!,$number:Int!,$after:String){repository(owner:$owner,name:$repo){pullRequest(number:$number){reviewThreads(first:100,after:$after){pageInfo{hasNextPage endCursor} nodes{isResolved}}}}}`;

/** 판정에 필요한 사실을 모은다. 조회가 하나라도 실패하면 LookupError 로 끝낸다. */
export function collectFacts(pr, run, findRemergeReasons) {
  const view = JSON.parse(
    must(
      run,
      "gh",
      [
        "pr",
        "view",
        pr,
        "--json",
        "isDraft,mergeable,mergeStateStatus,headRefOid,baseRefName",
      ],
      "PR",
    ),
  );
  const repo = JSON.parse(
    must(run, "gh", ["repo", "view", "--json", "owner,name"], "저장소"),
  );
  const slug = `${repo.owner.login}/${repo.name}`;
  const required = lines(
    must(
      run,
      "gh",
      [
        "api",
        `repos/${slug}/branches/${view.baseRefName}/protection/required_status_checks`,
        "--jq",
        ".contexts[]",
      ],
      "브랜치 보호 필수 검사",
    ),
  );
  if (required.length === 0)
    throw new LookupError(
      "브랜치 보호 필수 검사가 0개로 나왔다. 통과와 구분되지 않아 판정하지 않는다",
    );
  // 아직 도는 검사가 있으면 gh pr checks 가 8 로 끝나므로 출력이 있으면 읽는다.
  const checks = run("gh", [
    "pr",
    "checks",
    pr,
    "--json",
    "name,state,startedAt",
  ]);
  if (!checks.stdout.trim())
    throw new LookupError(
      `check run 조회 실패: ${(checks.stderr || "").trim().split("\n")[0] || `종료 코드 ${checks.status}`}`,
    );
  const runs = JSON.parse(checks.stdout);

  let unresolvedThreads = 0;
  let after = "";
  for (;;) {
    const args = [
      "api",
      "graphql",
      "-f",
      `query=${THREADS_QUERY}`,
      "-F",
      `owner=${repo.owner.login}`,
      "-F",
      `repo=${repo.name}`,
      "-F",
      `number=${pr}`,
    ];
    if (after) args.push("-f", `after=${after}`);
    const page = JSON.parse(must(run, "gh", args, "리뷰 스레드")).data
      .repository.pullRequest.reviewThreads;
    unresolvedThreads += page.nodes.filter((node) => !node.isResolved).length;
    if (!page.pageInfo.hasNextPage) break;
    after = page.pageInfo.endCursor;
  }

  must(
    run,
    "git",
    ["fetch", "--quiet", "origin", view.baseRefName, `refs/pull/${pr}/head`],
    "git fetch",
  );
  const base = `origin/${view.baseRefName}`;
  const containsMain =
    run("git", ["merge-base", "--is-ancestor", base, view.headRefOid])
      .status === 0;
  let reasons = [];
  let prFiles;
  if (!containsMain) {
    // 전체 재실행은 check 의 startedAt 을 재실행 시각으로 바꾸므로 workflow run 의 created_at 도 함께 본다.
    // run 의 created_at 은 처음 만들어진 시각이라 더 이르다. 이른 쪽을 쓰면 더 많은 main 커밋을 살피는 쪽이라 안전하다.
    const created = lines(
      must(
        run,
        "gh",
        [
          "api",
          `repos/${slug}/actions/runs?head_sha=${view.headRefOid}&event=pull_request&per_page=100`,
          "--jq",
          ".workflow_runs[].created_at",
        ],
        "workflow run",
      ),
    );
    const started = [...runs.map((r) => r.startedAt), ...created]
      .filter((t) => t && !t.startsWith("0001"))
      .sort()[0];
    if (!started)
      throw new LookupError(
        "검사 시작 시각을 찾지 못해 CI 가 돈 기준 main 을 정할 수 없다",
      );
    // main 의 첫 부모만 따라간다. 머지 커밋으로 들어온 다른 PR 브랜치의 커밋은 main 에 있던 적이 없는데,
    // 커밋 시각이 CI 시작보다 이르면 그 커밋을 CI 기준으로 골라 CI 가 이미 본 main 변경까지 다시 센다.
    const ciBase = lines(
      must(
        run,
        "git",
        ["rev-list", "-1", "--first-parent", `--before=${started}`, base],
        "CI 기준 main",
      ),
    )[0];
    if (!ciBase) throw new LookupError("CI 시작 시각 이전의 main 커밋이 없다");
    const mainFiles = must(
      run,
      "git",
      ["diff", "--name-only", "--no-renames", ciBase, base],
      "main 변경 파일",
    )
      .split("\n")
      .filter(Boolean);
    // gh pr diff 는 이름이 바뀐 파일의 새 경로만 내므로 main 쪽과 같이 --no-renames 로 옛 경로까지 구한다.
    const mergeBase = lines(
      must(run, "git", ["merge-base", base, view.headRefOid], "merge-base"),
    )[0];
    prFiles = must(
      run,
      "git",
      ["diff", "--name-only", "--no-renames", mergeBase, view.headRefOid],
      "PR 변경 파일",
    )
      .split("\n")
      .filter(Boolean);
    reasons = findRemergeReasons(prFiles, mainFiles);
  }
  const latest = JSON.parse(
    must(
      run,
      "gh",
      ["pr", "view", pr, "--json", "headRefOid,labels"],
      "PR head 재확인",
    ),
  );
  if (
    containsMain &&
    latest.labels?.some((label) => label.name === FULL_LABEL)
  ) {
    prFiles = must(
      run,
      "git",
      ["diff", "--name-only", "--no-renames", "-z", base, view.headRefOid],
      "PR 변경 파일",
    )
      .split("\0")
      .filter(Boolean);
  }
  return {
    prFiles,
    ...view,
    required,
    runs,
    unresolvedThreads,
    containsMain,
    remergeReasons: reasons,
    headRecheck: latest.headRefOid,
    labels: latest.labels,
  };
}
