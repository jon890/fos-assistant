import { SHARDS } from "../ci/ci-required.ts";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import test from "node:test";
import { mkdirSync, mkdtempSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import {
  DEFAULT_RULES,
  EXIT,
  NON_REQUIRED,
  checkRequired,
  collect,
  decide,
  execute,
  loadRules,
  remergeReasons,
} from "./merge-ready.mjs";

const REQUIRED = ["unit", "backend"];
const ok = (name: string) => ({
  name,
  state: "SUCCESS",
  startedAt: "2026-10-12T01:00:00Z",
});
const base = {
  required: REQUIRED,
  runs: [ok("unit"), ok("backend")],
  isDraft: false,
  mergeable: "MERGEABLE",
  mergeStateStatus: "CLEAN",
  unresolvedThreads: 0,
  containsMain: true,
  remergeReasons: [],
  headRefOid: "abc",
  headRecheck: "abc",
};

test("필수 검사를 이름으로 대조하고 아직 없는 검사는 도는 중으로 본다", () => {
  assert.deepEqual(checkRequired(REQUIRED, [ok("unit")]), {
    pending: ["backend"],
    failed: [],
  });
  assert.deepEqual(
    checkRequired(REQUIRED, [
      ok("unit"),
      { name: "backend", state: "IN_PROGRESS" },
    ]),
    { pending: ["backend"], failed: [] },
  );
  assert.deepEqual(
    checkRequired(REQUIRED, [
      ok("unit"),
      { name: "backend", state: "FAILURE" },
    ]),
    { pending: [], failed: ["backend(FAILURE)"] },
  );
  assert.deepEqual(
    checkRequired(REQUIRED, [
      ok("unit"),
      { name: "backend", state: "SKIPPED" },
    ]),
    { pending: [], failed: ["backend(SKIPPED)"] },
  );
});

test("같은 이름의 검사가 여러 번 있으면 성공 하나가 실패를 가리지 않는다", () => {
  const runs = [
    ok("unit"),
    ok("backend"),
    { name: "backend", state: "FAILURE" },
  ];
  assert.deepEqual(checkRequired(REQUIRED, runs).failed, ["backend(FAILURE)"]);
});

test("모든 조건이 맞으면 머지 가능이다", () => {
  assert.deepEqual(decide(base), { verdict: "머지 가능", code: EXIT.READY });
});

test("필수가 아닌 claude-review 만 실패한 UNSTABLE 은 머지할 수 있다", () => {
  const unstable = {
    ...base,
    mergeStateStatus: "UNSTABLE",
    runs: [...base.runs, { name: NON_REQUIRED, state: "FAILURE" }],
  };
  assert.equal(decide(unstable).code, EXIT.READY);
  const other = {
    ...unstable,
    runs: [
      ...base.runs,
      { name: NON_REQUIRED, state: "FAILURE" },
      { name: "lint", state: "FAILURE" },
    ],
  };
  assert.equal(decide(other).code, EXIT.BLOCKED);
  assert.match(decide(other).verdict, /lint/);
  // 실패한 검사를 하나도 찾지 못한 UNSTABLE 은 원인을 모르므로 통과시키지 않는다.
  assert.equal(
    decide({ ...base, mergeStateStatus: "UNSTABLE" }).code,
    EXIT.BLOCKED,
  );
});

test("UNSTABLE 에서 필수가 아닌 검사가 도는 중이면 대기, mergeable 계산 중이면 UNSTABLE 이어도 대기다", () => {
  const running = {
    ...base,
    mergeStateStatus: "UNSTABLE",
    runs: [...base.runs, { name: NON_REQUIRED, state: "IN_PROGRESS" }],
  };
  assert.equal(decide(running).code, EXIT.WAIT);
  const unknown = {
    ...base,
    mergeable: "UNKNOWN",
    mergeStateStatus: "UNSTABLE",
    runs: [...base.runs, { name: NON_REQUIRED, state: "FAILURE" }],
  };
  assert.equal(decide(unknown).code, EXIT.WAIT);
});

test("허용 목록에 없는 mergeStateStatus 는 막힘이다", () => {
  for (const status of ["BEHIND", "HAS_HOOKS", "DRAFT"])
    assert.equal(
      decide({ ...base, mergeStateStatus: status }).code,
      EXIT.BLOCKED,
      status,
    );
});

test("도는 중이거나 없는 필수 검사는 대기, 실패는 막힘이다", () => {
  assert.equal(decide({ ...base, runs: [ok("unit")] }).code, EXIT.WAIT);
  assert.equal(
    decide({
      ...base,
      runs: [ok("unit"), { name: "backend", state: "FAILURE" }],
    }).code,
    EXIT.BLOCKED,
  );
  assert.equal(
    decide({ ...base, mergeStateStatus: "UNKNOWN", mergeable: "UNKNOWN" }).code,
    EXIT.WAIT,
  );
});

test("Draft, 충돌, 미해결 스레드, BLOCKED 는 막힘이다", () => {
  assert.match(decide({ ...base, isDraft: true }).verdict, /^막힘\(Draft/);
  assert.equal(
    decide({ ...base, mergeable: "CONFLICTING", mergeStateStatus: "DIRTY" })
      .code,
    EXIT.BLOCKED,
  );
  assert.match(
    decide({ ...base, unresolvedThreads: 2 }).verdict,
    /미해결 리뷰 스레드 2개/,
  );
  assert.equal(
    decide({ ...base, mergeStateStatus: "BLOCKED" }).code,
    EXIT.BLOCKED,
  );
});

test("head 가 main 을 포함하지 않아도 까닭이 없으면 머지 가능, 있으면 다시 합치기다", () => {
  assert.equal(decide({ ...base, containsMain: false }).code, EXIT.READY);
  const stale = decide({
    ...base,
    containsMain: false,
    remergeReasons: ["PR 과 main 이 같은 파일을 고쳤다(a.ts)"],
  });
  assert.equal(stale.code, EXIT.REMERGE);
  assert.match(
    stale.verdict,
    /^main 다시 합치기 필요\(PR 과 main 이 같은 파일/,
  );
});

test("겹치지 않고 위험 경로도 없으면 직전 CI 를 쓴다", () => {
  assert.deepEqual(
    remergeReasons(
      ["web/src/a.ts"],
      ["backend/src/main/java/A.java", "web/src/c.ts"],
    ),
    [],
  );
});

test("같은 파일을 고쳤으면 다시 합친다", () => {
  const reasons = remergeReasons(
    ["web/src/a.ts", "web/src/b.ts"],
    ["web/src/b.ts"],
  );
  assert.equal(reasons.length, 1);
  assert.match(reasons[0], /같은 파일.*web\/src\/b\.ts/);
});

test("빌드와 의존성, CI 판정 파일은 한쪽만 건드려도 다시 합친다", () => {
  const files = [
    "backend/build.gradle.kts",
    "web/pnpm-lock.yaml",
    "backend/gradle/libs.versions.toml",
    "backend/gradle/wrapper/gradle-wrapper.properties",
    "connectors/naver-blog/scripts/test.Dockerfile",
    "connectors/gmail/package.json",
    "scripts/ci/ci-paths.mjs",
    "scripts/pr/merge-ready.mjs",
    "scripts/dev/check-local.ts",
    "scripts/dev/check-local-select.ts",
    ".github/workflows/ci.yml",
  ];
  for (const file of files) {
    const fromMain = remergeReasons(["web/src/a.ts"], [file]);
    assert.equal(fromMain.length, 1, file);
    assert.match(fromMain[0], /^main 이 공용 경로/, file);
    const fromPr = remergeReasons([file], ["web/src/x.ts"]);
    assert.match(fromPr[0], /^PR 이 공용 경로/, file);
  }
});

test("마이그레이션을 main 만 바꿨으면 다시 합치지 않는다", () => {
  const migration =
    "backend/src/main/resources/db/migration/V20261012000000__a.sql";
  assert.deepEqual(remergeReasons(["web/src/a.ts"], [migration]), []);
  assert.deepEqual(remergeReasons([migration], ["web/src/a.ts"]), []);
});

test("버전 PR 과 main 이 서로 다른 계약 파일을 바꿨으면 다시 합친다", () => {
  const versionPr = [
    "contracts/control-plane/openapi.yaml",
    "contracts/changes/old.minor.md",
  ];
  const mainFiles = [
    "contracts/control-plane/chat.yaml",
    "contracts/changes/new.minor.md",
  ];
  assert.deepEqual(remergeReasons(versionPr, ["web/src/a.ts"]), []);
  assert.deepEqual(remergeReasons(["web/src/a.ts"], mainFiles), []);
  const reasons = remergeReasons(versionPr, mainFiles);
  assert.equal(reasons.length, 1);
  assert.match(reasons[0], /둘 다 contracts 묶음/);
});

test("PR 과 main 이 둘 다 마이그레이션을 더했으면 다시 합친다", () => {
  const reasons = remergeReasons(
    ["backend/src/main/resources/db/migration/V20261012000000__a.sql"],
    ["backend/src/main/resources/db/migration/V20261013000000__b.sql"],
  );
  assert.equal(reasons.length, 1);
  assert.match(reasons[0], /둘 다 migration 묶음/);
});

test("Hermes 계약과 테스트 지원 코드도 양쪽이 바꿨을 때만 다시 합친다", () => {
  const groups: [string, string, string][] = [
    [
      "hermes/docs/contract/runs-api.md",
      "test/e2e/fake-hermes/run-routes.ts",
      "hermes_contract",
    ],
    [
      "test/resources/connector-argument-catalog.json",
      "test/support/pick-port.ts",
      "test_support",
    ],
  ];
  for (const [a, b, name] of groups) {
    assert.deepEqual(remergeReasons(["web/src/a.ts"], [a]), [], a);
    assert.match(remergeReasons([a], [b])[0] ?? "", new RegExp(name), a);
  }
});

test("설정의 규칙을 넘기면 그 규칙으로 판정한다", () => {
  const rules = { sharedPaths: ["^only-here/"], sharedGroups: {} };
  assert.match(
    remergeReasons(["a.ts"], ["only-here/x"], rules)[0],
    /공용 경로/,
  );
  assert.deepEqual(remergeReasons(["a.ts"], ["test/repo/x.ts"], rules), []);
});

test("비슷하지만 위험 경로가 아닌 파일은 직전 CI 를 쓴다", () => {
  const negatives = [
    "test/repo/doc-files.test.ts",
    "scripts/ci/ci-paths.test.ts",
    "scripts/pr/merge-ready.test.ts",
    "test/repo-foo/a.ts",
    "web/src/package.json.ts",
    "web/src/Dockerfile.md",
    "backend/src/main/resources/db/seed.sql",
    "scripts/ci-notes.md",
  ];
  for (const file of negatives) {
    assert.deepEqual(remergeReasons(["web/src/a.ts"], [file]), [], file);
  }
});

test("겹치는 파일이 넷 이상이면 앞의 셋과 나머지 개수를 적는다", () => {
  const files = ["a.ts", "b.ts", "c.ts", "d.ts", "e.ts"];
  assert.match(
    remergeReasons(files, files)[0],
    /\(a\.ts, b\.ts, c\.ts 외 2개\)/,
  );
});

// gh 와 git 호출을 흉내 낸다. 키는 명령과 인자를 공백으로 이은 앞부분이고 가장 긴 키가 이긴다.
function fakeRun(
  overrides: Record<string, { status?: number; stdout?: string }> = {},
) {
  const table: Record<string, { status?: number; stdout?: string }> = {
    "gh pr view": {
      stdout: JSON.stringify({
        isDraft: false,
        mergeable: "MERGEABLE",
        mergeStateStatus: "CLEAN",
        headRefOid: "abc",
        baseRefName: "main",
      }),
    },
    "gh repo view": {
      stdout: JSON.stringify({ owner: { login: "o" }, name: "r" }),
    },
    "gh api repos/o/r/branches": { stdout: "unit\nbackend\n" },
    "gh api repos/o/r/actions": { stdout: "2026-10-12T00:59:00Z\n" },
    "gh pr checks": {
      status: 8,
      stdout: JSON.stringify([ok("unit"), ok("backend")]),
    },
    "gh api graphql": {
      stdout: JSON.stringify({
        data: {
          repository: {
            pullRequest: {
              reviewThreads: {
                pageInfo: { hasNextPage: false },
                nodes: [{ isResolved: true }, { isResolved: false }],
              },
            },
          },
        },
      }),
    },
    "git fetch": {},
    "git merge-base --is-ancestor": {},
    "git merge-base origin/main": { stdout: "mb111\n" },
    ...overrides,
  };
  return (command: string, args: string[]) => {
    const key = [command, ...args].join(" ");
    const hit = Object.entries(table)
      .filter(([prefix]) => key.startsWith(prefix))
      .sort((a, b) => b[0].length - a[0].length)[0];
    if (!hit)
      return { status: 1, stdout: "", stderr: `대역에 없는 호출: ${key}` };
    return {
      status: hit[1].status ?? 0,
      stdout: hit[1].stdout ?? "",
      stderr: "",
    };
  };
}

test("조회한 사실을 모아 판정 입력으로 만든다", () => {
  const facts = collect("7", fakeRun());
  assert.deepEqual(facts.required, ["unit", "backend"]);
  assert.equal(facts.unresolvedThreads, 1);
  assert.equal(facts.containsMain, true);
  assert.equal(decide(facts).code, EXIT.BLOCKED);
});

test("head 가 main 을 포함하지 않으면 CI 시작 시각의 main 과 PR 파일을 비교한다", () => {
  const run = fakeRun({
    "git merge-base --is-ancestor": { status: 1 },
    "git rev-list": { stdout: "deadbeef\n" },
    "git diff --name-only --no-renames deadbeef": {
      stdout: "backend/build.gradle.kts\n",
    },
    "git diff --name-only --no-renames mb111": { stdout: "web/src/a.ts\n" },
  });
  const facts = collect("7", run);
  assert.equal(facts.containsMain, false);
  assert.match(facts.remergeReasons.join(), /main 이 공용 경로/);
});

test("조회하는 동안 head 가 바뀌었으면 대기다", () => {
  const moved = decide({ ...base, headRecheck: "def" });
  assert.equal(moved.code, EXIT.WAIT);
  assert.match(moved.verdict, /abc.*def/);
});

test("CI 기준 main 은 workflow run 생성과 검사 시작 중 이른 시각으로 정한다", () => {
  const calls: string[][] = [];
  const inner = fakeRun({
    "git merge-base --is-ancestor": { status: 1 },
    "git rev-list": { stdout: "deadbeef\n" },
    "git diff": { stdout: "" },
  });
  collect("7", (command: string, args: string[]) => {
    calls.push([command, ...args]);
    return inner(command, args);
  });
  const revList = calls.find((call) => call[1] === "rev-list");
  assert.ok(revList?.includes("--before=2026-10-12T00:59:00Z"));
});

// 실제 git 저장소로 재현한다. gh 와 git fetch 는 대역이고 나머지 git 호출은 임시 저장소에서 돈다.
test("main 이 머지 커밋으로 들인 다른 PR 브랜치 커밋은 CI 기준 main 으로 고르지 않는다", () => {
  const dir = mkdtempSync(join(tmpdir(), "merge-ready-repo-"));
  const git = (args: string[], at = "2026-10-12T00:00:00Z") => {
    const result = spawnSync("git", ["-C", dir, ...args], {
      encoding: "utf8",
      env: {
        ...process.env,
        GIT_AUTHOR_DATE: at,
        GIT_COMMITTER_DATE: at,
        GIT_AUTHOR_NAME: "t",
        GIT_AUTHOR_EMAIL: "t@example.com",
        GIT_COMMITTER_NAME: "t",
        GIT_COMMITTER_EMAIL: "t@example.com",
      },
    });
    assert.equal(result.status, 0, result.stderr);
    return result.stdout.trim();
  };
  const commit = (file: string, at: string) => {
    mkdirSync(join(dir, file, ".."), { recursive: true });
    writeFileSync(join(dir, file), at);
    git(["add", "-A"], at);
    git(["commit", "-q", "-m", file], at);
    return git(["rev-parse", "HEAD"]);
  };
  git(["init", "-q", "-b", "main"]);
  const root = commit("README.md", "2026-10-12T00:00:00Z");
  // main 이 CI 전에 공용 경로를 바꿨다. CI 는 이 커밋 위에서 돌았다.
  commit(".github/workflows/prompt.txt", "2026-10-12T00:20:00Z");
  // 다른 PR 브랜치는 그 main 변경 전에서 갈라졌고, 커밋 시각이 main 의 마지막 커밋보다 늦다.
  git(["checkout", "-q", "-b", "other", root]);
  commit("web/src/other.ts", "2026-10-12T00:30:00Z");
  // 이 PR 은 공용 경로를 건드리지 않는다.
  git(["checkout", "-q", "-b", "pr", root]);
  const head = commit("web/src/a.ts", "2026-10-12T00:40:00Z");
  // CI 가 00:59 에 시작한 뒤 main 이 다른 PR 브랜치를 머지 커밋으로 들였다.
  git(["checkout", "-q", "main"]);
  git(
    ["merge", "-q", "--no-ff", "-m", "Merge other", "other"],
    "2026-10-12T01:30:00Z",
  );
  git(["update-ref", "refs/remotes/origin/main", "main"]);

  const fake = fakeRun({
    "git fetch": {},
    "gh pr view": {
      stdout: JSON.stringify({
        isDraft: false,
        mergeable: "MERGEABLE",
        mergeStateStatus: "CLEAN",
        headRefOid: head,
        baseRefName: "main",
      }),
    },
  });
  const run = (command: string, args: string[]) => {
    if (command !== "git" || args[0] === "fetch") return fake(command, args);
    const result = spawnSync("git", ["-C", dir, ...args], { encoding: "utf8" });
    return {
      status: result.status ?? 1,
      stdout: result.stdout ?? "",
      stderr: result.stderr ?? "",
    };
  };
  const before = process.env.ORCH_DIR;
  delete process.env.ORCH_DIR;
  try {
    const facts = collect("7", run);
    assert.equal(facts.containsMain, false);
    // 첫 부모를 따라가지 않으면 다른 PR 브랜치의 00:30 커밋을 골라 main 의 00:20 공용 경로 변경까지 CI 뒤 변경으로 센다.
    assert.deepEqual(facts.remergeReasons, []);
  } finally {
    if (before !== undefined) process.env.ORCH_DIR = before;
  }
});

test("PR 쪽 변경 파일도 옛 경로까지 구해 main 의 수정과 겹침을 잡는다", () => {
  const run = fakeRun({
    "git merge-base --is-ancestor": { status: 1 },
    "git rev-list": { stdout: "deadbeef\n" },
    "git diff --name-only --no-renames deadbeef": {
      stdout: "web/src/old.ts\n",
    },
    "git diff --name-only --no-renames mb111": {
      stdout: "web/src/old.ts\nweb/src/new.ts\n",
    },
  });
  assert.match(
    collect("7", run).remergeReasons.join(),
    /같은 파일.*web\/src\/old\.ts/,
  );
});

test("필수 검사 조회가 실패하거나 0개면 판정하지 않는다", () => {
  assert.throws(
    () => collect("7", fakeRun({ "gh api repos/o/r/branches": { status: 1 } })),
    /브랜치 보호 필수 검사 조회 실패/,
  );
  assert.throws(
    () =>
      collect("7", fakeRun({ "gh api repos/o/r/branches": { stdout: "" } })),
    /0개/,
  );
});

test("gh pr checks 가 출력 없이 끝나거나 시작 시각이 없으면 판정하지 않는다", () => {
  assert.throws(
    () => collect("7", fakeRun({ "gh pr checks": { status: 2, stdout: "" } })),
    /check run 조회 실패/,
  );
  const noStart = {
    "git merge-base --is-ancestor": { status: 1 },
    "gh api repos/o/r/actions": { stdout: "" },
  };
  const zeroStart = JSON.stringify(
    [ok("unit"), ok("backend")].map((r) => ({
      ...r,
      startedAt: "0001-01-01T00:00:00Z",
    })),
  );
  assert.throws(
    () =>
      collect(
        "7",
        fakeRun({
          ...noStart,
          "gh pr checks": { status: 8, stdout: zeroStart },
        }),
      ),
    /시작 시각/,
  );
});

test("필수 검사 조회 밖의 조회 실패도 판정하지 않는다", () => {
  assert.throws(
    () => collect("7", fakeRun({ "gh pr view": { status: 1 } })),
    /PR 조회 실패/,
  );
  assert.throws(
    () => collect("7", fakeRun({ "gh api graphql": { status: 1 } })),
    /리뷰 스레드 조회 실패/,
  );
  assert.throws(
    () => collect("7", fakeRun({ "git fetch": { status: 1 } })),
    /git fetch 조회 실패/,
  );
});

test("리뷰 스레드가 여러 페이지면 모두 센다", () => {
  const page = (nodes: { isResolved: boolean }[], next: string | null) =>
    JSON.stringify({
      data: {
        repository: {
          pullRequest: {
            reviewThreads: {
              pageInfo: { hasNextPage: next !== null, endCursor: next },
              nodes,
            },
          },
        },
      },
    });
  const pages = [
    page([{ isResolved: false }], "c1"),
    page([{ isResolved: false }, { isResolved: true }], null),
  ];
  const inner = fakeRun();
  let call = 0;
  const run = (command: string, args: string[]) =>
    command === "gh" && args[1] === "graphql"
      ? { status: 0, stdout: pages[call++], stderr: "" }
      : inner(command, args);
  assert.equal(collect("7", run).unresolvedThreads, 2);
  assert.equal(call, 2);
});

test("execute 는 판정 줄과 종료 코드를 낸다", () => {
  const out: string[] = [];
  const io = {
    log: (line: string) => out.push(line),
    error: (line: string) => out.push(line),
  };
  const ready = {
    ...collect(
      "7",
      fakeRun({
        "gh api graphql": {
          stdout: JSON.stringify({
            data: {
              repository: {
                pullRequest: {
                  reviewThreads: {
                    pageInfo: { hasNextPage: false },
                    nodes: [],
                  },
                },
              },
            },
          }),
        },
      }),
    ),
  };
  assert.equal(
    execute(["7"], { ...io, collectFacts: () => ready }),
    EXIT.READY,
  );
  assert.equal(out[0], "head: abc");
  assert.equal(out.at(-1), "머지 가능");
  out.length = 0;
  assert.equal(
    execute(["7"], { ...io, collectFacts: () => collect("7", fakeRun()) }),
    EXIT.BLOCKED,
  );
  assert.match(out.at(-1) ?? "", /^막힘\(미해결 리뷰 스레드 1개\)/);
  out.length = 0;
  assert.equal(
    execute(["7"], {
      ...io,
      collectFacts: () =>
        collect("7", fakeRun({ "gh api repos/o/r/branches": { stdout: "" } })),
    }),
    EXIT.LOOKUP,
  );
  assert.match(out[0], /0개/);
});

test("PR 번호가 없거나 숫자가 아니면 종료 코드 2 로 끝난다", () => {
  const out: string[] = [];
  const io = { log: () => {}, error: (line: string) => out.push(line) };
  assert.equal(execute([], io), EXIT.LOOKUP);
  assert.equal(execute(["abc"], io), EXIT.LOOKUP);
  assert.match(out[0], /사용법/);
  const result = spawnSync("node", ["scripts/pr/merge-ready.mjs"], {
    encoding: "utf8",
  });
  assert.equal(result.status, EXIT.LOOKUP);
});

// loadRules 가 읽는 설정 위치를 임시 폴더로 바꿔 보인다. git 호출은 주 checkout 을 임시 폴더로 돌려주는 대역이다.
function rulesFrom(queue: object, where: "default" | "env") {
  const root = mkdtempSync(join(tmpdir(), "merge-ready-"));
  const dir = where === "env" ? join(root, "custom-orch") : join(root, ".orch");
  mkdirSync(dir, { recursive: true });
  writeFileSync(join(dir, "config.json"), JSON.stringify({ queue }));
  const before = process.env.ORCH_DIR;
  if (where === "env") process.env.ORCH_DIR = dir;
  else delete process.env.ORCH_DIR;
  try {
    return loadRules(() => ({
      status: 0,
      stdout: `${join(root, ".git")}\n`,
      stderr: "",
    }));
  } finally {
    if (before === undefined) delete process.env.ORCH_DIR;
    else process.env.ORCH_DIR = before;
  }
}

test("설정의 shared_paths 가 문자열이어도 읽는다", () => {
  const rules = rulesFrom({ shared_paths: "^custom/" }, "default");
  assert.match(
    remergeReasons(["a.ts"], ["custom/policy.txt"], rules)[0],
    /공용 경로/,
  );
});

test("ORCH_DIR 이 가리키는 설정을 문자열과 배열 모두 읽는다", () => {
  for (const shared_paths of ["^custom/", ["^custom/"]]) {
    const rules = rulesFrom({ shared_paths }, "env");
    assert.match(
      remergeReasons(["a.ts"], ["custom/policy.txt"], rules)[0],
      /공용 경로/,
    );
  }
});

test("설정 파일이 없으면 기본값을 쓴다", () => {
  assert.equal(
    loadRules(() => ({ status: 1, stdout: "", stderr: "" })),
    DEFAULT_RULES,
  );
});

test("마지막 head 조회에 검사:전체가 붙으면 요약 검사만 성공해도 실제 브라우저와 E2E 검사를 기다린다", () => {
  const facts = collect(
    "7",
    fakeRun({
      "git diff": { stdout: "web/src/app/page.tsx\0" },
      "gh pr view 7 --json headRefOid,labels": {
        stdout: JSON.stringify({
          headRefOid: "abc",
          labels: [{ name: "검사:전체" }],
        }),
      },
    }),
  );
  const input = {
    ...facts,
    unresolvedThreads: 0,
    runs: [
      ...base.runs,
      ok("browser-mobile"),
      ok("browser-desktop"),
      ok("e2e"),
    ],
  };
  assert.equal(decide(input).code, EXIT.WAIT);
  const jobs = [
    "e2e-tests",
    ...["desktop", "mobile"].flatMap((project) =>
      Array.from(
        { length: SHARDS },
        (_, i) => `browser-${project}-shard-${i + 1}`,
      ),
    ),
  ];
  const runs = [...input.runs, ...jobs.map(ok)];
  assert.equal(decide({ ...input, runs }).code, EXIT.READY);
  for (const name of jobs) {
    const remaining = runs.filter((run) => run.name !== name);
    assert.equal(decide({ ...input, runs: remaining }).code, EXIT.WAIT, name);
    const skipped = [...remaining, { name, state: "SKIPPED" }];
    assert.equal(decide({ ...input, runs: skipped }).code, EXIT.BLOCKED, name);
    assert.equal(
      decide({ ...input, labels: [], runs: skipped }).code,
      EXIT.READY,
      name,
    );
  }
});

test("검사:전체라도 Hermes 변경은 CI가 선택한 E2E만 요구하고 문서 변경은 둘 다 생략한다", () => {
  const input = {
    ...base,
    labels: [{ name: "검사:전체" }],
    prFiles: ["hermes/bundle.sh"],
  };
  assert.equal(decide(input).code, EXIT.WAIT);
  assert.equal(
    decide({ ...input, runs: [...base.runs, ok("e2e-tests")] }).code,
    EXIT.READY,
  );
  assert.equal(decide({ ...input, prFiles: ["docs/prd.md"] }).code, EXIT.READY);
});
