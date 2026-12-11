#!/usr/bin/env node
// PR 이 지금 머지할 수 있는지 한 번에 판정한다. 머지 직전에 손으로 반복하던 확인을 대신한다.
//
//   node scripts/pr/merge-ready.mjs <PR 번호>
//
// 첫 줄이 판정한 head 의 해시이고, 마지막 줄이 판정이다. 종료 코드가 같이 갈린다.
//   0   머지 가능
//   10  대기(도는 중이거나 아직 없는 필수 검사, mergeable 계산 중, 조회 중 head 변경)
//   11  main 다시 합치기 필요(까닭)
//   12  막힘(까닭): Draft, 충돌, 필수 검사 실패, 미해결 스레드, 그 밖의 UNSTABLE 과 CLEAN 이 아닌 mergeStateStatus
//   2   판정 불가: 사용법이 틀렸거나 gh, git 조회가 실패했거나 필수 검사가 0개
// 경로 목록은 orch 설정(.orch/config.json)의 queue.shared_paths 와 queue.shared_groups 를 읽고, 없으면 DEFAULT_RULES 를 쓴다.
// gh 가 로그인돼 있어야 하고, 저장소 root 의 어느 워크트리에서 돌려도 된다. 머지는 하지 않는다.
//
// 판정 규칙
//   1. 브랜치 보호의 필수 검사 이름을 읽고 현재 head 의 check run 과 이름으로 대조한다.
//      조회가 실패하거나 필수 검사가 0개면 통과와 구분되지 않아 판정하지 않는다(종료 코드 2).
//   2. 미해결 리뷰 스레드, Draft, mergeStateStatus 를 본다.
//      필수가 아닌 claude-review 만 실패해 UNSTABLE 이면 CLEAN 과 같이 본다. 필수가 아닌 검사가 도는 중이면 기다린다.
//      CLEAN 과 그 UNSTABLE 이 아닌 mergeStateStatus 는 모두 막힘이다.
//   3. head 가 origin/main 을 포함하지 않으면 다시 합쳐야 하는지 정한다.
//      CI 뒤 main 에 들어온 커밋이 아래 조건에 하나도 걸리지 않으면 직전 CI 결과를 쓴다.
//      main 이 바뀔 때마다 전체 CI 를 다시 돌리면 여러 PR 이 함께 돌 때 머지가 끝없이 밀린다.
//   4. 조회하는 동안 head 가 바뀌지 않았는지 마지막에 다시 읽는다. 바뀌었으면 대기다.
//      판정한 head 는 출력 맨 앞의 head 줄에 있고, 머지는 그 해시로 고정한다(--match-head-commit).
//
// CI 가 돈 기준 main 은 PR 의 merge 커밋 부모가 아니라 가장 이른 workflow run 생성과 검사 시작 시각의 main 으로 정한다.
// refs/pull/N/merge 는 main 이 움직이면 GitHub 가 다시 만들어 그때의 base 를 git 에서 읽을 수 없다.
import { spawnSync } from "node:child_process";
import { readFileSync, realpathSync } from "node:fs";
import { homedir } from "node:os";
import { dirname, isAbsolute, join } from "node:path";
import { pathToFileURL } from "node:url";

export const VERDICT = {
  READY: "머지 가능",
  WAIT: "대기",
  REMERGE: "main 다시 합치기 필요",
  BLOCKED: "막힘",
};
export const EXIT = { READY: 0, LOOKUP: 2, WAIT: 10, REMERGE: 11, BLOCKED: 12 };
export const NON_REQUIRED = "claude-review";

// 파일이 겹치지 않아도 함께 깨질 수 있는 곳이다. 규칙은 두 종류다. orch 설정(.orch/config.json)의 queue 값과 같은 뜻이다.
//   sharedPaths  PR 이나 main 중 한쪽만 건드려도 직전 CI 결과를 믿지 않는다(빌드·의존성 파일, CI 판정 파일).
//                test/repo 와 scripts/(ci|pr) 의 테스트 파일은 언제나 도는 unit 검사가 머지 뒤 main 에서도 보므로 넣지 않는다.
//   sharedGroups 같은 묶음을 PR 과 main 이 둘 다 건드렸을 때만 믿지 않는다(마이그레이션처럼 한쪽만 바꾸면 서로 깨지지 않는 곳).
// 설정 파일은 저장소 밖 도구의 것이라 CI 나 다른 checkout 에는 없을 수 있다. 없으면 아래 기본값을 쓴다.
export const DEFAULT_RULES = {
  sharedPaths: [
    "(^|/)(build\\.gradle\\.kts|settings\\.gradle\\.kts|gradle\\.properties|package\\.json|pnpm-lock\\.yaml|pnpm-workspace\\.yaml|bun\\.lockb?|Dockerfile|[^/]*\\.Dockerfile|libs\\.versions\\.toml|gradle-wrapper\\.properties|pyproject\\.toml|requirements[^/]*\\.txt)$",
    "^(\\.github/workflows/|scripts/(ci|pr)/(?![^/]*\\.test\\.)|scripts/dev/check-local(-select)?\\.ts$)",
  ],
  sharedGroups: {
    migration:
      "^backend/(?:src/main|core/src/main)/(?:resources/db/migration/|java/db/migration/)",
    // 버전 PR 과 그 뒤 계약 PR 이 서로 다른 계약 파일을 고쳐도 이전 CI 로 머지하지 않는다.
    contracts: "^contracts/",
    hermes_contract: [
      "^hermes/docs/contract/[^/]+[.]md$",
      "^connectors/[^/]+/tests/contracts?\\.test\\.ts$",
      "^hermes/tests/(fixtures/|[^/]*contract[^/]*)",
      "^test/e2e/fake-hermes/",
    ],
    test_support: "^test/(resources|fixtures|support)/",
  },
};

/** orch 설정의 queue.shared_paths 와 queue.shared_groups 를 읽는다. 파일이 없거나 해당 값이 없으면 기본값을 쓴다. */
export function loadRules(run = realRun) {
  try {
    const common = run("git", [
      "rev-parse",
      "--path-format=absolute",
      "--git-common-dir",
    ]);
    if (common.status !== 0) return DEFAULT_RULES;
    // orch 와 같은 위치 규칙이다. ORCH_DIR 이 있으면 그곳(~ 로 시작하면 홈, 상대경로면 주 checkout 기준), 없으면 <주 checkout>/.orch.
    const root = dirname(common.stdout.trim());
    const env = process.env.ORCH_DIR;
    const expanded =
      env === "~"
        ? homedir()
        : env?.startsWith("~/")
          ? join(homedir(), env.slice(2))
          : env;
    const dir = !expanded
      ? join(root, ".orch")
      : isAbsolute(expanded)
        ? expanded
        : join(root, expanded);
    const queue =
      JSON.parse(readFileSync(join(dir, "config.json"), "utf8")).queue ?? {};
    const isRule = (value) =>
      typeof value === "string" ||
      (Array.isArray(value) && value.every((item) => typeof item === "string"));
    return {
      // shared_paths 와 shared_groups 의 값은 정규식 문자열 하나이거나 그 목록이다(orch 설정 형식).
      sharedPaths: isRule(queue.shared_paths)
        ? queue.shared_paths
        : DEFAULT_RULES.sharedPaths,
      sharedGroups:
        queue.shared_groups && typeof queue.shared_groups === "object"
          ? queue.shared_groups
          : DEFAULT_RULES.sharedGroups,
    };
  } catch {
    return DEFAULT_RULES;
  }
}

const toPatterns = (value) =>
  [].concat(value).map((source) => new RegExp(source));

/**
 * CI 뒤 main 에 들어온 파일과 PR 파일로 다시 합쳐야 하는 까닭을 모두 낸다. 비면 직전 CI 를 써도 된다.
 * 이름 변경은 옛 경로와 새 경로가 모두 들어 있어야 한다.
 */
export function remergeReasons(prFiles, mainFiles, rules = DEFAULT_RULES) {
  const reasons = [];
  const mainSet = new Set(mainFiles);
  const overlap = prFiles.filter((file) => mainSet.has(file));
  if (overlap.length)
    reasons.push(
      `PR 과 main 이 같은 파일을 고쳤다(${overlap.slice(0, 3).join(", ")}${overlap.length > 3 ? ` 외 ${overlap.length - 3}개` : ""})`,
    );
  const touches = (patterns, files) =>
    files.some((file) => patterns.some((pattern) => pattern.test(file)));
  const sharedPaths = toPatterns(rules.sharedPaths);
  const side = [
    ["PR", prFiles],
    ["main", mainFiles],
  ]
    .filter(([, files]) => touches(sharedPaths, files))
    .map(([name]) => name);
  if (side.length) reasons.push(`${side.join(" 과 ")} 이 공용 경로를 건드렸다`);
  for (const [name, source] of Object.entries(rules.sharedGroups)) {
    const patterns = toPatterns(source);
    if (touches(patterns, prFiles) && touches(patterns, mainFiles))
      reasons.push(`PR 과 main 이 둘 다 ${name} 묶음을 건드렸다`);
  }
  return reasons;
}

const PENDING_STATES = new Set([
  "PENDING",
  "IN_PROGRESS",
  "QUEUED",
  "WAITING",
  "REQUESTED",
  "EXPECTED",
]);

/**
 * 필수 검사를 이름으로 대조한다. 아직 생기지 않은 검사는 도는 중으로 본다.
 * SKIPPED 는 GitHub 가 통과로 보지만 보수적으로 미통과로 둔다. 판정 job 이 건너뛰기를 통과로 보고하는 구조다.
 */
export function checkRequired(required, runs) {
  const byName = new Map();
  for (const run of runs) {
    // 같은 이름이 여러 번 있으면 가장 나쁜 쪽을 쓴다. 성공 하나가 실패를 가리지 않게 한다.
    const rank = (state) =>
      state === "SUCCESS" ? 0 : PENDING_STATES.has(state) ? 1 : 2;
    const prev = byName.get(run.name);
    if (!prev || rank(run.state) > rank(prev)) byName.set(run.name, run.state);
  }
  const pending = [];
  const failed = [];
  for (const name of required) {
    const state = byName.get(name);
    if (state === undefined || PENDING_STATES.has(state)) pending.push(name);
    else if (state !== "SUCCESS") failed.push(`${name}(${state})`);
  }
  return { pending, failed };
}

/** 필수가 아닌 검사 중 실패한 것의 이름. UNSTABLE 이 claude-review 때문인지 가린다. */
export function failedOthers(required, runs) {
  const names = new Set(required);
  return [
    ...new Set(
      runs
        .filter(
          (run) =>
            !names.has(run.name) &&
            !PENDING_STATES.has(run.state) &&
            !["SUCCESS", "SKIPPED", "NEUTRAL"].includes(run.state),
        )
        .map((run) => run.name),
    ),
  ];
}

/** 필수가 아닌 검사 중 도는 중인 것의 이름. */
export function pendingOthers(required, runs) {
  const names = new Set(required);
  return [
    ...new Set(
      runs
        .filter((run) => !names.has(run.name) && PENDING_STATES.has(run.state))
        .map((run) => run.name),
    ),
  ];
}

/**
 * 모은 사실로 판정 하나를 낸다. 순서가 곧 우선순위다.
 * input: { required, runs, isDraft, mergeable, mergeStateStatus, unresolvedThreads, containsMain, remergeReasons, headRefOid, headRecheck }
 */
export function decide(input) {
  const {
    required,
    runs,
    isDraft,
    mergeable,
    mergeStateStatus,
    unresolvedThreads,
    containsMain,
  } = input;
  const blocked = (why) => ({
    verdict: `${VERDICT.BLOCKED}(${why})`,
    code: EXIT.BLOCKED,
  });
  if (input.headRecheck !== input.headRefOid)
    return {
      verdict: `${VERDICT.WAIT}(조회하는 동안 head 가 ${input.headRefOid} 에서 ${input.headRecheck} 로 바뀌었다. 다시 실행한다)`,
      code: EXIT.WAIT,
    };
  if (isDraft) return blocked("Draft 상태라 gh pr ready 가 먼저다");
  if (mergeable === "CONFLICTING" || mergeStateStatus === "DIRTY")
    return blocked("main 과 충돌한다");
  const { pending, failed } = checkRequired(required, runs);
  if (failed.length) return blocked(`필수 검사 실패: ${failed.join(", ")}`);
  if (pending.length)
    return {
      verdict: `${VERDICT.WAIT}(도는 중이거나 아직 없는 필수 검사: ${pending.join(", ")})`,
      code: EXIT.WAIT,
    };
  if (unresolvedThreads > 0)
    return blocked(`미해결 리뷰 스레드 ${unresolvedThreads}개`);
  // 허용하는 상태만 통과시킨다. 목록에 없는 mergeStateStatus 는 막힘이다.
  if (mergeStateStatus === "UNKNOWN" || mergeable === "UNKNOWN") {
    return {
      verdict: `${VERDICT.WAIT}(GitHub 가 mergeable 을 아직 계산하지 못했다)`,
      code: EXIT.WAIT,
    };
  }
  if (mergeStateStatus === "UNSTABLE") {
    const failed = failedOthers(required, runs);
    if (failed.some((name) => name !== NON_REQUIRED))
      return blocked(
        `UNSTABLE 이고 ${NON_REQUIRED} 밖의 검사가 실패했다(${failed.join(", ")})`,
      );
    // 필수가 아닌 검사가 도는 중이면 UNSTABLE 의 까닭이 아직 정해지지 않았다. 기다린다.
    const running = pendingOthers(required, runs);
    if (running.length)
      return {
        verdict: `${VERDICT.WAIT}(필수가 아닌 검사가 도는 중: ${running.join(", ")})`,
        code: EXIT.WAIT,
      };
    if (failed.length === 0)
      return blocked("UNSTABLE 인데 실패한 검사를 찾지 못했다");
  } else if (mergeStateStatus !== "CLEAN") {
    return blocked(
      `mergeStateStatus 가 ${mergeStateStatus} 다(승인 요구나 브랜치 보호 규칙을 확인한다)`,
    );
  }
  if (!containsMain) {
    const reasons = input.remergeReasons;
    if (reasons.length)
      return {
        verdict: `${VERDICT.REMERGE}(${reasons.join("; ")})`,
        code: EXIT.REMERGE,
      };
  }
  return { verdict: VERDICT.READY, code: EXIT.READY };
}

// ---- 조회. gh 와 git 호출은 run 으로 주입해 대역으로 바꾼다 ----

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
export function collect(pr, run = realRun) {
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
    const prFiles = must(
      run,
      "git",
      ["diff", "--name-only", "--no-renames", mergeBase, view.headRefOid],
      "PR 변경 파일",
    )
      .split("\n")
      .filter(Boolean);
    reasons = remergeReasons(prFiles, mainFiles, loadRules(run));
  }
  const headRecheck = JSON.parse(
    must(
      run,
      "gh",
      ["pr", "view", pr, "--json", "headRefOid"],
      "PR head 재확인",
    ),
  ).headRefOid;
  return {
    ...view,
    required,
    runs,
    unresolvedThreads,
    containsMain,
    remergeReasons: reasons,
    headRecheck,
  };
}

/** 인자를 받아 판정을 출력하고 종료 코드를 돌려준다. 조회와 출력은 주입해 단위 테스트가 종료 코드를 확인한다. */
export function execute(
  argv,
  { collectFacts = collect, log = console.log, error = console.error } = {},
) {
  const pr = argv[0];
  if (!pr || !/^\d+$/.test(pr)) {
    error("사용법: node scripts/pr/merge-ready.mjs <PR 번호>");
    return EXIT.LOOKUP;
  }
  let facts;
  try {
    facts = collectFacts(pr);
  } catch (caught) {
    if (!(caught instanceof LookupError)) throw caught;
    error(caught.message);
    return EXIT.LOOKUP;
  }
  const { pending, failed } = checkRequired(facts.required, facts.runs);
  log(`head: ${facts.headRefOid}`);
  log(
    `필수 검사 ${facts.required.length}개: 통과 ${facts.required.length - pending.length - failed.length}, 도는 중 ${pending.length}, 실패 ${failed.length}`,
  );
  log(
    `Draft: ${facts.isDraft ? "예" : "아니오"}, mergeable: ${facts.mergeable}, mergeStateStatus: ${facts.mergeStateStatus}`,
  );
  log(`미해결 리뷰 스레드: ${facts.unresolvedThreads}개`);
  log(
    `head 가 origin/${facts.baseRefName} 를 포함: ${facts.containsMain ? "예" : "아니오"}`,
  );
  const { verdict, code } = decide(facts);
  log(verdict);
  return code;
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href
)
  process.exit(execute(process.argv.slice(2)));
