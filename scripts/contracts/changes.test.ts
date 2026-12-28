import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import {
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "node:test";
import {
  applyTree,
  check,
  ENTRY_FILE,
  fragmentOrder,
  fragmentSentence,
  KEPT_RECORDS,
  readRecordLines,
  readVersion,
  VERSION_BRANCH,
  type Tree,
} from "./changes.ts";

const ENTRY = `openapi: 3.0.3
info:
  title: Control Plane API
  version: 1.0.0
  description: |
    1.0.0 은 지금 코드에서 처음 뽑은 계약이다.
paths: {}
`;
const CHAT = "paths: {}\n";

function tree(files: Record<string, string>): Tree {
  return new Map(Object.entries(files));
}
const BASE = tree({
  [ENTRY_FILE]: ENTRY,
  "contracts/control-plane/chat/turn.yaml": CHAT,
});

test("첫 계약은 조각 없이 1.0.0 으로 들어올 수 있다", () => {
  assert.deepEqual(check({ base: tree({}), head: BASE }), []);
});

test("첫 계약의 버전이 1.0.0 이 아니면 실패한다", () => {
  const head = tree({
    [ENTRY_FILE]: ENTRY.replace("version: 1.0.0", "version: 0.1.0"),
  });
  assert.equal(check({ base: tree({}), head }).length, 1);
});

test("계약을 바꾸고 조각을 더하면 통과한다", () => {
  const head = tree({
    ...Object.fromEntries(BASE),
    "contracts/control-plane/chat/turn.yaml": "paths:\n  /x: {}\n",
    "contracts/changes/add-x.minor.md": "경로를 더했다.\n",
  });
  assert.deepEqual(check({ base: BASE, head }), []);
});

test("조각 없이 계약을 바꾸면 실패한다", () => {
  const head = tree({
    ...Object.fromEntries(BASE),
    "contracts/control-plane/chat/turn.yaml": "paths:\n  /x: {}\n",
  });
  assert.match(check({ base: BASE, head })[0], /조각을 더해야/);
});

test("영역 폴더의 README 만 바꾸면 조각이 필요 없고, 조각을 더하면 실패한다", () => {
  const files = {
    ...Object.fromEntries(BASE),
    "contracts/control-plane/chat/README.md": "응답 검사 설명\n",
  };
  assert.deepEqual(check({ base: BASE, head: tree(files) }), []);
  const withFragment = tree({
    ...files,
    "contracts/changes/add-x.minor.md": "설명\n",
  });
  assert.match(check({ base: BASE, head: withFragment })[0], /조각만 더했다/);
});

test("계약을 바꾸지 않고 조각만 더하면 실패한다", () => {
  const head = tree({
    ...Object.fromEntries(BASE),
    "contracts/changes/add-x.minor.md": "설명\n",
  });
  assert.match(check({ base: BASE, head })[0], /조각만 더했다/);
});

test("버전을 직접 올리면 실패한다", () => {
  const head = tree({
    ...Object.fromEntries(BASE),
    [ENTRY_FILE]: ENTRY.replace("version: 1.0.0", "version: 1.1.0"),
    "contracts/changes/bump.minor.md": "설명\n",
  });
  assert.ok(
    check({ base: BASE, head }).some((error) => /info\.version/.test(error)),
  );
});

test("기록 줄을 직접 더하면 실패한다", () => {
  const head = tree({
    ...Object.fromEntries(BASE),
    [ENTRY_FILE]: ENTRY.replace(
      "    1.0.0 은",
      "    1.1.0 은 x 를 더했다.\n    1.0.0 은",
    ),
    "contracts/changes/bump.minor.md": "설명\n",
  });
  assert.ok(check({ base: BASE, head }).some((error) => /기록 줄/.test(error)));
});

test("base 에 있던 조각을 지우거나 고치면 실패한다", () => {
  const base = tree({
    ...Object.fromEntries(BASE),
    "contracts/changes/old.patch.md": "옛 조각\n",
  });
  const removed = tree(Object.fromEntries(BASE));
  assert.ok(
    check({ base, head: removed }).some((error) =>
      /기존 변경 조각/.test(error),
    ),
  );
  const edited = tree({
    ...Object.fromEntries(BASE),
    "contracts/changes/old.patch.md": "바뀐 조각\n",
  });
  assert.ok(
    check({ base, head: edited }).some((error) => /기존 변경 조각/.test(error)),
  );
});

test("여러 줄 조각은 검사와 적용이 같이 거절한다", () => {
  const file = "contracts/changes/add-x.minor.md";
  const head = tree({
    ...Object.fromEntries(BASE),
    "contracts/control-plane/chat/turn.yaml": "paths:\n  /x: {}\n",
    [file]: "첫째 문장이다.\n둘째 문장이다.\n",
  });
  assert.ok(check({ base: BASE, head }).some((error) => /한 줄/.test(error)));
  const applicable = tree({
    ...Object.fromEntries(BASE),
    [file]: "첫째 문장이다.\n둘째 문장이다.\n",
  });
  assert.throws(() => applyTree(applicable, [file]), /한 줄/);
  assert.equal(fragmentSentence("  한 줄이다. \n"), "한 줄이다.");
});

test("description 자리가 바뀌면 검사와 적용이 같이 거절한다", () => {
  const file = "contracts/changes/add-x.minor.md";
  const moved = ENTRY.replace("  description: |", "  description: |-");
  const head = tree({
    ...Object.fromEntries(BASE),
    [ENTRY_FILE]: moved,
    "contracts/control-plane/chat/turn.yaml": "paths:\n  /x: {}\n",
    [file]: "경로를 더했다.\n",
  });
  assert.ok(
    check({ base: BASE, head }).some((error) => /description/.test(error)),
  );
  const applicable = tree({ [ENTRY_FILE]: moved, [file]: "경로를 더했다.\n" });
  assert.throws(() => applyTree(applicable, [file]), /기록 자리/);
});

test("조각 이름 형식이 틀리면 실패한다", () => {
  for (const name of [
    "contracts/changes/x.md",
    "contracts/changes/x.huge.md",
    "contracts/changes/sub/x.minor.md",
    "contracts/changes/X.minor.md",
  ]) {
    const head = tree({
      ...Object.fromEntries(BASE),
      "contracts/control-plane/chat/turn.yaml": "paths:\n  /x: {}\n",
      [name]: "설명\n",
    });
    assert.ok(
      check({ base: BASE, head }).some((error) => /조각 이름/.test(error)),
      name,
    );
  }
});

const BOT = "contract-bot[bot]";

function versionInput(
  base: Tree,
  head: Tree,
  order: string[],
  diffPaths?: string[],
) {
  return {
    base,
    head,
    headRef: VERSION_BRANCH,
    author: BOT,
    bot: BOT,
    fragmentOrder: order,
    diffPaths,
  };
}

test("봇이 아닌 계정의 contract-version 브랜치는 실패한다", () => {
  const errors = check({
    base: BASE,
    head: BASE,
    headRef: VERSION_BRANCH,
    author: "person",
    bot: BOT,
  });
  assert.equal(errors.length, 1);
  assert.match(errors[0], /버전 봇만 쓴다/);
});

test("버전 봇이 다른 브랜치로 PR 을 열면 실패한다", () => {
  const errors = check({
    base: BASE,
    head: BASE,
    headRef: "jon890/add-field",
    author: BOT,
    bot: BOT,
  });
  assert.match(errors[0], /브랜치로만/);
});

test("버전 봇의 plugin-version 브랜치 PR 은 계약을 바꾸지 않으면 통과하고, 바꾸면 일반 PR 처럼 막힌다", () => {
  assert.deepEqual(
    check({
      base: BASE,
      head: BASE,
      headRef: "plugin-version",
      author: BOT,
      bot: BOT,
    }),
    [],
  );
  const changed = new Map(BASE);
  changed.set(
    ENTRY_FILE,
    (BASE.get(ENTRY_FILE) ?? "").replace("version: 1.0.0", "version: 1.1.0"),
  );
  const errors = check({
    base: BASE,
    head: changed,
    headRef: "plugin-version",
    author: BOT,
    bot: BOT,
  });
  assert.ok(errors.length > 0);
});

test("apply 는 먼저 들어온 조각부터 버전을 올리고 기록 줄을 위에 쌓은 뒤 조각을 지운다", () => {
  const older = "contracts/changes/older.minor.md";
  const newer = "contracts/changes/newer.patch.md";
  const base = tree({
    ...Object.fromEntries(BASE),
    [older]: "경로를 더했다.\n",
    [newer]: "설명을 고쳤다.\n",
  });
  const applied = applyTree(base, [older, newer]);
  assert.equal(readVersion(applied.get(ENTRY_FILE) ?? ""), "1.1.1");
  assert.deepEqual(readRecordLines(applied.get(ENTRY_FILE) ?? ""), [
    "    1.1.1 은 설명을 고쳤다.",
    "    1.1.0 은 경로를 더했다.",
    "    1.0.0 은 지금 코드에서 처음 뽑은 계약이다.",
  ]);
  assert.equal(applied.has(older), false);
  assert.equal(applied.has(newer), false);
});

test("apply 는 기록 줄을 최근 다섯만 남기고 계약의 다른 줄은 그대로 둔다", () => {
  const names = Array.from(
    { length: KEPT_RECORDS + 2 },
    (_, index) => `contracts/changes/add-${index}.minor.md`,
  );
  const base = tree({
    ...Object.fromEntries(BASE),
    ...Object.fromEntries(
      names.map((file, index) => [file, `경로 ${index} 를 더했다.\n`]),
    ),
  });
  const entry = applyTree(base, names).get(ENTRY_FILE) ?? "";
  assert.equal(readVersion(entry), "1.7.0");
  assert.deepEqual(readRecordLines(entry), [
    "    1.7.0 은 경로 6 를 더했다.",
    "    1.6.0 은 경로 5 를 더했다.",
    "    1.5.0 은 경로 4 를 더했다.",
    "    1.4.0 은 경로 3 를 더했다.",
    "    1.3.0 은 경로 2 를 더했다.",
  ]);
  const others = (text: string) =>
    text.split("\n").filter((line) => !/^ {4}\d|^ {2}version:/.test(line));
  assert.deepEqual(others(entry), others(BASE.get(ENTRY_FILE) ?? ""));
});

test("major 조각은 주 버전만 올리고 나머지는 0 으로 둔다", () => {
  const file = "contracts/changes/break.major.md";
  const base = tree({
    ...Object.fromEntries(BASE),
    [file]: "필수 칸을 뺐다.\n",
  });
  const applied = applyTree(base, [file]);
  assert.equal(readVersion(applied.get(ENTRY_FILE) ?? ""), "2.0.0");
});

test("버전 PR 이 apply 결과와 같으면 통과한다", () => {
  const file = "contracts/changes/add-x.minor.md";
  const base = tree({
    ...Object.fromEntries(BASE),
    [file]: "경로를 더했다.\n",
  });
  const head = applyTree(base, [file]);
  assert.deepEqual(
    check(versionInput(base, head, [file], [ENTRY_FILE, file])),
    [],
  );
});

test("버전 PR 이 계약 본문을 함께 바꾸면 실패한다", () => {
  const file = "contracts/changes/add-x.minor.md";
  const base = tree({
    ...Object.fromEntries(BASE),
    [file]: "경로를 더했다.\n",
  });
  const head = new Map(applyTree(base, [file]));
  head.set("contracts/control-plane/chat/turn.yaml", "paths:\n  /x: {}\n");
  const errors = check(
    versionInput(
      base,
      head,
      [file],
      [ENTRY_FILE, file, "contracts/control-plane/chat/turn.yaml"],
    ),
  );
  assert.ok(errors.some((error) => /turn\.yaml/.test(error)));
});

test("버전 PR 이 계약 밖 파일을 바꾸면 실패한다", () => {
  const file = "contracts/changes/add-x.minor.md";
  const base = tree({
    ...Object.fromEntries(BASE),
    [file]: "경로를 더했다.\n",
  });
  const head = applyTree(base, [file]);
  const errors = check(
    versionInput(base, head, [file], [ENTRY_FILE, file, "README.md"]),
  );
  assert.ok(errors.some((error) => /README\.md/.test(error)));
});

test("base 에 새 조각이 들어온 버전 PR 은 apply 결과와 달라 실패한다", () => {
  const older = "contracts/changes/older.minor.md";
  const newer = "contracts/changes/newer.patch.md";
  const base = tree({
    ...Object.fromEntries(BASE),
    [older]: "경로를 더했다.\n",
    [newer]: "설명을 고쳤다.\n",
  });
  const stale = applyTree(
    tree({ ...Object.fromEntries(BASE), [older]: "경로를 더했다.\n" }),
    [older],
  );
  const head = new Map(stale);
  head.set(newer, "설명을 고쳤다.\n");
  const errors = check(
    versionInput(base, head, [older, newer], [ENTRY_FILE, older]),
  );
  assert.ok(errors.some((error) => /apply 결과와 다르다/.test(error)));
});

test("조각과 계약 밖 파일만 바꾸면 통과한다", () => {
  const head = tree({
    ...Object.fromEntries(BASE),
    "contracts/README.md": "설명\n",
  });
  assert.deepEqual(check({ base: BASE, head }), []);
});

test("버전과 기록 줄을 줄 단위로 읽는다", () => {
  assert.equal(readVersion(ENTRY), "1.0.0");
  assert.deepEqual(readRecordLines(ENTRY), [
    "    1.0.0 은 지금 코드에서 처음 뽑은 계약이다.",
  ]);
});

function gitIn(cwd: string, args: string[]): string {
  return execFileSync("git", args, {
    cwd,
    encoding: "utf8",
    env: {
      ...process.env,
      GIT_AUTHOR_NAME: "t",
      GIT_AUTHOR_EMAIL: "t@example.com",
      GIT_COMMITTER_NAME: "t",
      GIT_COMMITTER_EMAIL: "t@example.com",
    },
  });
}

/** 조각을 브랜치에서 만들고 main 에 머지한 저장소를 만든다. 돌아온 경로는 머지된 순서다. */
function repoWithMergedFragments(): { root: string; files: string[] } {
  const root = mkdtempSync(join(tmpdir(), "contract-apply-"));
  gitIn(root, ["init", "-q", "-b", "main"]);
  const entryDir = join(root, "contracts/control-plane");
  mkdirSync(entryDir, { recursive: true });
  mkdirSync(join(root, "contracts/changes"), { recursive: true });
  writeFileSync(join(root, ENTRY_FILE), ENTRY);
  gitIn(root, ["add", "."]);
  gitIn(root, ["commit", "-q", "-m", "첫 계약"]);
  const files = [
    "contracts/changes/older.minor.md",
    "contracts/changes/newer.patch.md",
  ];
  const sentences = ["경로를 더했다.\n", "설명을 고쳤다.\n"];
  for (const [index, file] of files.entries()) {
    gitIn(root, ["checkout", "-q", "-b", `add-${index}`]);
    writeFileSync(join(root, file), sentences[index]);
    gitIn(root, ["add", file]);
    gitIn(root, ["commit", "-q", "-m", `조각 ${index}`]);
    gitIn(root, ["checkout", "-q", "main"]);
    gitIn(root, [
      "merge",
      "-q",
      "--no-ff",
      `add-${index}`,
      "-m",
      `머지 ${index}`,
    ]);
  }
  return { root, files };
}

test("조각 순서는 main 의 첫 부모 이력에서 들어온 순이다", () => {
  const { root, files } = repoWithMergedFragments();
  try {
    assert.deepEqual(fragmentOrder("HEAD", [files[1], files[0]], root), files);
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
});

test("지워진 조각 이름을 다시 쓰면 가장 최근 추가 순서로 적용한다", () => {
  const root = mkdtempSync(join(tmpdir(), "contract-reuse-"));
  const entry = ENTRY.replace("version: 1.0.0", "version: 2.0.0").replace(
    "    1.0.0 은 지금 코드에서 처음 뽑은 계약이다.",
    "    2.0.0 은 큰 변경을 넣었다.",
  );
  const reused = "contracts/changes/again.minor.md";
  const fresh = "contracts/changes/fresh.patch.md";
  try {
    gitIn(root, ["init", "-q", "-b", "main"]);
    mkdirSync(join(root, "contracts/control-plane"), { recursive: true });
    mkdirSync(join(root, "contracts/changes"), { recursive: true });
    writeFileSync(join(root, ENTRY_FILE), entry);
    gitIn(root, ["add", "."]);
    gitIn(root, ["commit", "-q", "-m", "계약"]);
    const add = (branch: string, file: string, sentence: string) => {
      gitIn(root, ["checkout", "-q", "-b", branch]);
      mkdirSync(join(root, "contracts/changes"), { recursive: true });
      writeFileSync(join(root, file), sentence);
      gitIn(root, ["add", file]);
      gitIn(root, ["commit", "-q", "-m", branch]);
      gitIn(root, ["checkout", "-q", "main"]);
      gitIn(root, ["merge", "-q", "--no-ff", branch, "-m", `머지 ${branch}`]);
    };
    add("old", reused, "옛 기능이다.\n");
    gitIn(root, ["rm", "-q", reused]);
    gitIn(root, ["commit", "-q", "-m", "조각 삭제"]);
    add("fresh", fresh, "설명을 고쳤다.\n");
    add("reuse", reused, "다시 넣은 기능이다.\n");
    assert.deepEqual(fragmentOrder("HEAD", [reused, fresh], root), [
      fresh,
      reused,
    ]);
    execFileSync(
      process.execPath,
      [join(import.meta.dirname, "changes.ts"), "apply"],
      { cwd: root, encoding: "utf8" },
    );
    const applied = readFileSync(join(root, ENTRY_FILE), "utf8");
    assert.equal(readVersion(applied), "2.1.0");
    assert.equal(
      readRecordLines(applied)[0],
      "    2.1.0 은 다시 넣은 기능이다.",
    );
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
});

test("apply 명령이 작업 트리의 조각을 버전으로 바꾸고 지운다", () => {
  const { root, files } = repoWithMergedFragments();
  try {
    execFileSync(
      process.execPath,
      [join(import.meta.dirname, "changes.ts"), "apply"],
      { cwd: root, encoding: "utf8" },
    );
    const entry = readFileSync(join(root, ENTRY_FILE), "utf8");
    assert.equal(readVersion(entry), "1.1.1");
    assert.equal(readRecordLines(entry)[0], "    1.1.1 은 설명을 고쳤다.");
    for (const file of files) {
      assert.throws(() => readFileSync(join(root, file)));
    }
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
});

/**
 * PR CI 의 체크아웃을 흉내 낸다. PR 브랜치는 낡은 base(이벤트의 base.sha)에서 갈라졌고,
 * 그 뒤 main 에 계약 버전 PR 이 들어왔다. CI 는 그 main 과 브랜치를 합친 merge 커밋(첫째 부모가 main)을 받는다.
 */
function repoWithStaleBaseMerge(): string {
  const root = mkdtempSync(join(tmpdir(), "contract-stale-base-"));
  gitIn(root, ["init", "-q", "-b", "main"]);
  mkdirSync(join(root, "contracts/control-plane"), { recursive: true });
  writeFileSync(join(root, ENTRY_FILE), ENTRY);
  writeFileSync(join(root, "README.md"), "# 저장소\n");
  gitIn(root, ["add", "."]);
  gitIn(root, ["commit", "-q", "-m", "첫 계약"]);
  gitIn(root, ["branch", "stale-base"]);
  gitIn(root, ["checkout", "-q", "-b", "feature"]);
  writeFileSync(join(root, "README.md"), "# 저장소\n\n설명을 고쳤다.\n");
  gitIn(root, ["commit", "-q", "-am", "계약 밖 변경"]);
  gitIn(root, ["checkout", "-q", "main"]);
  writeFileSync(
    join(root, ENTRY_FILE),
    ENTRY.replace("version: 1.0.0", "version: 1.1.0").replace(
      "  description: |\n",
      "  description: |\n    1.1.0 은 경로를 더했다.\n",
    ),
  );
  gitIn(root, ["commit", "-q", "-am", "계약 버전 PR"]);
  gitIn(root, ["merge", "-q", "--no-ff", "feature", "-m", "merge"]);
  return root;
}

function runCheckCli(
  root: string,
  base: string,
): { code: number; output: string } {
  try {
    const output = execFileSync(
      process.execPath,
      [
        join(import.meta.dirname, "changes.ts"),
        "check",
        "--base",
        base,
        "--head",
        "HEAD",
      ],
      {
        cwd: root,
        encoding: "utf8",
        stdio: ["ignore", "pipe", "pipe"],
      },
    );
    return { code: 0, output };
  } catch (error) {
    const failed = error as { status: number; stdout: string; stderr: string };
    return { code: failed.status, output: failed.stdout + failed.stderr };
  }
}

test("낡은 base 로 비교하면 그 뒤 main 에 들어온 계약 버전 PR 의 변경을 이 PR 의 변경으로 잘못 잡는다(재현)", () => {
  const root = repoWithStaleBaseMerge();
  try {
    const result = runCheckCli(root, "stale-base");
    assert.equal(result.code, 1);
    assert.match(result.output, /info\.version 은 버전 PR 만 바꾼다/);
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
});

test("CI 가 합친 main(merge 커밋의 첫째 부모)과 비교하면 계약을 고치지 않은 PR 은 통과한다", () => {
  const root = repoWithStaleBaseMerge();
  try {
    const result = runCheckCli(root, "HEAD^1");
    assert.equal(result.code, 0, result.output);
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
});
