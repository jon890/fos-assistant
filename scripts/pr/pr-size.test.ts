import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import {
  mkdtempSync,
  writeFileSync,
  renameSync,
  rmSync,
  mkdirSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import {
  GRADES,
  LAYER_MIX_LINES,
  area,
  category,
  classify,
  compare,
  countChanges,
  excluded,
  report,
} from "./pr-size.mjs";

const { production: MAX_LINES } = GRADES.D;
type Size = { production: number; total: number; files: number };

const SCRIPT = new URL("./pr-size.mjs", import.meta.url).pathname;
// 시험 자식이 CI 작업의 출력과 요약을 바꾸거나 CI 경고 주석을 내지 않게 한다.
const CLI_ENV = { ...process.env };
for (const key of ["GITHUB_OUTPUT", "GITHUB_STEP_SUMMARY", "GITHUB_ACTIONS"])
  delete CLI_ENV[key];

test("추가와 삭제를 합치고 바이너리는 줄 수에 넣지 않는다", () => {
  assert.deepEqual(countChanges("200\t201\tsrc/a.ts\0-\t-\timage.png\0"), {
    production: 401,
    tests: 0,
    docs: 0,
    ignored: 0,
  });
});

test("공백, 탭, 개행이 있는 경로와 이름 변경 기록을 읽는다", () => {
  assert.deepEqual(
    countChanges("2\t3\tsrc/a\t b\n.ts\0" + "4\t5\t\0src/old.ts\0src/new.ts\0"),
    { production: 14, tests: 0, docs: 0, ignored: 0 },
  );
});

test("생성 파일만 제외하고 소스와 직접 관리하는 설정은 센다", () => {
  const generated = [
    "web/pnpm-lock.yaml",
    "connectors/example/bun.lock",
    "bun.lockb",
    "package-lock.json",
    "web/dist/app.js",
    "web/.next/server/app.js",
    "web/build/report.json",
    "assets/app.bundle.js",
    "test/__snapshots__/a.snap",
    "web/test/browser/page.spec.ts-snapshots/page.png",
    "backend/app/config/archunit/store/stored.rules",
    "test/repo/migration-checksums.json",
  ];
  for (const file of generated) assert.equal(excluded(file), true, file);
  for (const file of [
    "src/lock.ts",
    "backend/config/checkstyle/suppressions.xml",
    "oxlint.config.ts",
    "src/build.ts",
    "scripts/pr/pr-size.test.ts",
  ]) {
    assert.equal(excluded(file), false, file);
  }
  assert.deepEqual(
    countChanges(
      generated.map((file) => `10\t20\t${file}\0`).join("") +
        "3\t4\tsrc/app.ts\0",
    ),
    { production: 7, tests: 0, docs: 0, ignored: generated.length * 30 },
  );
  assert.deepEqual(countChanges("2\t3\t\0web/dist/app.js\0src/app.js\0"), {
    production: 5,
    tests: 0,
    docs: 0,
    ignored: 0,
  });
});

test("시험과 문서는 별도로 표시하고 운영 코드만 경고 기준에 넣는다", () => {
  const tests = [
    "backend/src/test/java/A.java",
    "backend/core/src/testFixtures/java/A.java",
    "backend/core/src/testFixtures/resources/a.json",
    "web/src/a.test.ts",
    "web/src/a.spec.tsx",
    "hermes/tests/a.py",
    "connectors/sample/tests/a.ts",
    "test/e2e/a.ts",
    "e2e/a.ts",
  ];
  const docs = [
    "docs/adr/INDEX.md",
    "AGENTS.md",
    "hermes/README.md",
    "docs/contract.json",
  ];
  const production = [
    "backend/core/src/main/java/A.java",
    "web/src/app.ts",
    "hermes/plugins/a.py",
    "scripts/check.sh",
    ".github/workflows/ci.yml",
    "backend/build.gradle.kts",
  ];
  for (const file of tests) assert.equal(category(file), "tests", file);
  for (const file of docs) assert.equal(category(file), "docs", file);
  for (const file of production)
    assert.equal(category(file), "production", file);
  const counts = countChanges(
    `${MAX_LINES}\t0\tweb/src/app.ts\0` +
      "6000\t0\ttest/repo/a.test.ts\0" +
      "7000\t0\tdocs/prd.md\0",
  );
  assert.deepEqual(counts, {
    production: MAX_LINES,
    tests: 6000,
    docs: 7000,
    ignored: 0,
  });
  assert.deepEqual(countChanges("1\t2\t\0scripts/check.sh\0test/check.sh\0"), {
    production: 3,
    tests: 0,
    docs: 0,
    ignored: 0,
  });
  assert.deepEqual(
    countChanges(
      `${MAX_LINES + 1}\t0\tbackend/core/src/testFixtures/java/A.java\0`,
    ),
    { production: 0, tests: MAX_LINES + 1, docs: 0, ignored: 0 },
  );
});

const small = { production: 0, total: 0, files: 0 };
const codesOf = (verdict: { warnings: { code: string }[] }) =>
  verdict.warnings.map(({ code }) => code);

test("운영 코드 줄, 전체 줄, 파일 수를 모두 보고 A 부터 D 까지 등급을 매긴다", () => {
  const cases: [number, number, number, string][] = [
    [400, 1600, 20, "A"],
    [401, 401, 1, "B"],
    [0, 1601, 1, "C"],
    [1, 1, 21, "B"],
    [800, 1600, 40, "B"],
    [801, 801, 1, "C"],
    [401, 1601, 1, "C"],
    [1, 1, 41, "C"],
    [1600, 3000, 100, "C"],
    [1601, 1601, 1, "D"],
    [0, 3001, 1, "D"],
    [0, 0, 101, "D"],
  ];
  for (const [production, total, files, grade] of cases) {
    const verdict = classify({ production, total, files });
    assert.equal(verdict.grade, grade, `${production} ${total} ${files}`);
    assert.deepEqual(codesOf(verdict), grade === "D" ? ["over_limit"] : []);
    assert.equal(verdict.over.length, grade === "D" ? 1 : 0);
  }
  const { message } = classify({ production: 1601, total: 3001, files: 1 })
    .warnings[0];
  assert.match(message, /운영 코드 1601줄\(기준 1600줄\), 전체 3001줄/);
  assert.match(message, /크기 예외: <까닭>/);
});

test("층 섞임은 등급과 상관없이 두 층이 모두 클 때만 경고한다", () => {
  const over = LAYER_MIX_LINES + 1;
  assert.deepEqual(
    codesOf(classify(small, { server: over, web: LAYER_MIX_LINES })),
    [],
  );
  const mixed = classify(small, { server: over, web: over });
  assert.deepEqual(codesOf(mixed), ["layer_mix"]);
  assert.equal(mixed.grade, "A");
});

test("잘못된 numstat는 조용히 통과시키지 않는다", () => {
  assert.throws(() => countChanges("invalid\0"));
  assert.throws(() => countChanges("1\t2\t\0old.ts\0"));
});

test("공통 조상부터 세므로 base의 새 변경은 포함하지 않고 이동은 중복 계산하지 않는다", () => {
  const cwd = mkdtempSync(join(tmpdir(), "pr-size-"));
  const git = (...args: string[]) =>
    execFileSync("git", args, { cwd, encoding: "utf8" }).trim();
  try {
    git("init", "-q");
    git("config", "user.name", "Test");
    git("config", "user.email", "test@example.com");
    writeFileSync(join(cwd, "old.ts"), "a\nb\nc\n");
    git("add", ".");
    git("commit", "-qm", "initial");
    const ancestor = git("rev-parse", "HEAD");
    renameSync(join(cwd, "old.ts"), join(cwd, "new.ts"));
    writeFileSync(join(cwd, "app.ts"), "one\ntwo\n");
    writeFileSync(join(cwd, "pnpm-lock.yaml"), "generated\n".repeat(2000));
    writeFileSync(join(cwd, "a.test.ts"), "test\n".repeat(2000));
    writeFileSync(join(cwd, "README.md"), "document\n".repeat(2000));
    git("add", ".");
    git("commit", "-qm", "head");
    const head = git("rev-parse", "HEAD");
    git("checkout", "--detach", ancestor);
    writeFileSync(join(cwd, "base.ts"), "base\n".repeat(MAX_LINES + 1));
    git("add", ".");
    git("commit", "-qm", "base");
    assert.deepEqual(compare("HEAD", head, cwd), {
      production: 2,
      tests: 2000,
      docs: 2000,
      ignored: 2000,
    });
    const result = spawnSync("node", [SCRIPT, "HEAD", head], {
      cwd,
      encoding: "utf8",
      env: CLI_ENV,
    });
    assert.equal(result.status, 0, result.stderr);
    assert.match(
      result.stdout,
      /운영 코드 2줄\(서버 쪽 0줄, web 0줄\), 시험 2000줄, 문서 2000줄.*옮기기만 한 파일 1개/,
    );
    git("checkout", "--detach", head);
    writeFileSync(join(cwd, "large.ts"), "change\n".repeat(MAX_LINES));
    git("add", ".");
    git("commit", "-qm", "large");
    const boundary = spawnSync("node", [SCRIPT, head], {
      cwd,
      encoding: "utf8",
      env: CLI_ENV,
    });
    assert.equal(boundary.status, 0, boundary.stderr);
    assert.ok(
      boundary.stdout.includes(`운영 코드 ${MAX_LINES}줄`),
      boundary.stdout,
    );
    assert.match(boundary.stdout, /^PR 크기: C/);
    assert.doesNotMatch(boundary.stdout, /경고|나눌 경계 후보/);
    writeFileSync(join(cwd, "large.ts"), "change\n".repeat(MAX_LINES + 1));
    git("add", ".");
    git("commit", "-qm", "over-limit");
    // 기준을 넘어도 실패시키지 않고 경고만 보인다. CI 에서는 경고 주석을 남긴다.
    const over = spawnSync("node", [SCRIPT, head], {
      cwd,
      encoding: "utf8",
      env: CLI_ENV,
    });
    assert.equal(over.status, 0, over.stderr);
    assert.match(over.stdout, /^PR 크기: D/);
    assert.match(over.stdout, /^경고: PR 크기가 D 입니다: 운영 코드/m);
    // 열린 PR 을 조회할 수 없는 저장소다. 등급은 그대로 매긴다.
    assert.match(over.stderr, /먼저 머지할 PR 을 찾지 못했다/);
    assert.doesNotMatch(over.stderr, /::warning::/);
    const ci = spawnSync("node", [SCRIPT, head], {
      cwd,
      encoding: "utf8",
      env: { ...CLI_ENV, GITHUB_ACTIONS: "true" },
    });
    assert.equal(ci.status, 0, ci.stderr);
    assert.match(ci.stderr, /^::warning::PR 크기가 D 입니다/m);
  } finally {
    rmSync(cwd, { recursive: true, force: true });
  }
});

test("플러그인 스킬만 문서 분류보다 먼저 운영 코드로 센다", () => {
  const skill = "connectors/sample/skills/search/SKILL.md";
  assert.equal(category(skill), "production");
  for (const file of [
    "hermes/skills/search/SKILL.md",
    join("connectors/sample", "README.md"),
    "connectors/sample/skills/search/guide.md",
  ]) {
    assert.equal(category(file), "docs", file);
  }
  assert.deepEqual(countChanges(`4\t5\t${skill}\0`), {
    production: 9,
    tests: 0,
    docs: 0,
    ignored: 0,
  });
});

test("JSON 계약과 phase, 이동, 폴더 후보를 실제 git diff로 확인한다", () => {
  const cwd = mkdtempSync(join(tmpdir(), "pr-size-boundaries-"));
  const git = (...args: string[]) =>
    execFileSync("git", args, { cwd, encoding: "utf8" }).trim();
  const put = (file: string, content: string) => {
    mkdirSync(join(cwd, file, ".."), { recursive: true });
    writeFileSync(join(cwd, file), content);
  };
  try {
    git("init", "-q");
    git("config", "user.name", "Test");
    git("config", "user.email", "test@example.com");
    put("web/src/features/chat/old.ts", "unchanged\n");
    put(
      "tasks/plan-test/phase-01.md",
      "## 변경 파일\n| 파일 | 변경 |\n| `backend/core/src/main/java/com/bifos/assistant/chat/*.java` | 신규 |\n## 확인\n`web/src/app/page.tsx`\n",
    );
    git("add", ".");
    git("commit", "-qm", "initial");
    const base = git("rev-parse", "HEAD");
    renameSync(
      join(cwd, "web/src/features/chat/old.ts"),
      join(cwd, "web/src/features/chat/new.ts"),
    );
    put(
      "backend/core/src/main/java/com/bifos/assistant/chat/App.java",
      "code\n".repeat(MAX_LINES + 1),
    );
    put("web/src/app/page.tsx", "page\n");
    put(
      "tasks/plan-test/phase-02.md",
      "## 변경 파일\n- `web/src/app/page.tsx`\n",
    );
    put(
      "docs/features/chat/chat/tasks/plan-feature/phase-03.md",
      "## 변경 파일\n- `web/src/app/page.tsx`\n",
    );
    rmSync(join(cwd, "tasks/plan-test/phase-01.md"));
    git("add", ".");
    git("commit", "-qm", "changes");
    const result = spawnSync("node", [SCRIPT, "--json", "--offline", base], {
      cwd,
      encoding: "utf8",
      env: CLI_ENV,
    });
    assert.equal(result.status, 0, result.stderr);
    const json = report(base, "HEAD", cwd, null);
    assert.deepEqual(JSON.parse(result.stdout), json);
    assert.equal(json.schema_version, 4);
    assert.equal(json.grade, "D");
    assert.deepEqual(json.limits, GRADES);
    assert.deepEqual(json.merge_first, []);
    assert.equal(json.size.production, MAX_LINES + 2);
    // 옮기기만 한 파일은 세지 않는다. App.java, page.tsx, 계획서 셋이다.
    assert.equal(json.size.files, 5);
    assert.equal(json.moved_files, 1);
    assert.deepEqual(json.layers, { server: MAX_LINES + 1, web: 1 });
    const candidates = json.split_candidates as {
      kind: string;
      name: string;
      files: string[];
      size: Size;
    }[];
    const phase = candidates.find(
      (c) => c.name === "tasks/plan-test/phase-01.md",
    );
    assert.deepEqual(phase, {
      kind: "phase",
      name: "tasks/plan-test/phase-01.md",
      files: ["backend/core/src/main/java/com/bifos/assistant/chat/App.java"],
      size: { production: MAX_LINES + 1, total: MAX_LINES + 1, files: 1 },
    });
    assert.equal(
      candidates.find((c) => c.name === "tasks/plan-test/phase-02.md")?.size
        .production,
      1,
    );
    const featurePhase = candidates.find(
      (c) =>
        c.name === "docs/features/chat/chat/tasks/plan-feature/phase-03.md",
    );
    assert.ok(featurePhase);
    assert.equal(featurePhase.kind, "phase");
    assert.deepEqual(featurePhase.files, ["web/src/app/page.tsx"]);
    const move = candidates.find((c) => c.kind === "move");
    assert.ok(move);
    assert.deepEqual(move.files, [
      "web/src/features/chat/new.ts",
      "web/src/features/chat/old.ts",
    ]);
    assert.deepEqual(move.size, small);
    // 큰 폴더부터 보인다.
    assert.deepEqual(
      candidates.filter((c) => c.kind === "area").map((c) => c.name),
      ["backend/chat", "tasks", "docs", "web"],
    );
    const text = spawnSync("node", [SCRIPT, base], {
      cwd,
      encoding: "utf8",
      env: CLI_ENV,
    });
    for (const name of [
      "tasks/plan-test/phase-01.md (",
      "옮기기만 한 파일 1개",
      "backend/chat (",
    ])
      assert.ok(text.stdout.includes(`- ${name}`), name);
  } finally {
    rmSync(cwd, { recursive: true, force: true });
  }
});

test("파일째 지운 운영 코드는 경고 기준에서 빼고 따로 센다", () => {
  const deleted = new Set(["src/gone.ts", "test/repo/gone.test.ts"]);
  // 파일째 삭제만 있는 PR 은 경고 기준 안이다.
  assert.deepEqual(
    countChanges(`0\t${MAX_LINES * 2}\tsrc/gone.ts\0`, deleted),
    { production: 0, tests: 0, docs: 0, ignored: 0 },
  );
  // 시험 파일의 삭제는 원래 기준 밖이라 시험 칸에 남는다.
  assert.deepEqual(countChanges("0\t30\ttest/repo/gone.test.ts\0", deleted), {
    production: 0,
    tests: 30,
    docs: 0,
    ignored: 0,
  });
  // 집합에 없는 파일은 삭제가 많아도 지금처럼 센다.
  assert.deepEqual(countChanges("0\t900\tsrc/kept.ts\0", deleted), {
    production: 900,
    tests: 0,
    docs: 0,
    ignored: 0,
  });
});

test("실제 git diff 에서 파일째 삭제와 남는 파일 안의 삭제를 가르고 따로 보인다", () => {
  const cwd = mkdtempSync(join(tmpdir(), "pr-size-deleted-"));
  const git = (...args: string[]) =>
    execFileSync("git", args, { cwd, encoding: "utf8" }).trim();
  const put = (file: string, content: string) => {
    mkdirSync(join(cwd, file, ".."), { recursive: true });
    writeFileSync(join(cwd, file), content);
  };
  try {
    git("init", "-q");
    git("config", "user.name", "Test");
    git("config", "user.email", "test@example.com");
    put("src/gone.ts", "g\n".repeat(1000));
    put("src/kept.ts", "k\n".repeat(300));
    put("src/moved.ts", "m\n".repeat(50));
    git("add", ".");
    git("commit", "-qm", "initial");
    const base = git("rev-parse", "HEAD");
    rmSync(join(cwd, "src/gone.ts"));
    // 남는 파일은 큰 덩어리를 지워도 센다.
    put("src/kept.ts", "k\n".repeat(100));
    renameSync(join(cwd, "src/moved.ts"), join(cwd, "src/renamed.ts"));
    put("src/added.ts", "a\n".repeat(10));
    git("add", "-A");
    git("commit", "-qm", "changes");
    assert.deepEqual(compare(base, "HEAD", cwd), {
      production: 210,
      tests: 0,
      docs: 0,
      ignored: 0,
    });
    const json = report(base, "HEAD", cwd, null);
    assert.equal(json.deleted_lines, 1000);
    assert.equal(json.counts.production, 210);
    const text = spawnSync("node", [SCRIPT, base], {
      cwd,
      encoding: "utf8",
      env: CLI_ENV,
    });
    assert.equal(text.status, 0, text.stderr);
    assert.match(text.stdout, /운영 코드 210줄/);
    assert.match(text.stdout, /세지 않은 것: .*파일째 삭제 1000줄/);
  } finally {
    rmSync(cwd, { recursive: true, force: true });
  }
});

test("실제 git diff 에서 서버 쪽(backend, hermes, connectors)과 web 의 운영 코드만 층으로 세어 섞임을 경고한다", () => {
  const cwd = mkdtempSync(join(tmpdir(), "pr-size-layers-"));
  const git = (...args: string[]) =>
    execFileSync("git", args, { cwd, encoding: "utf8" }).trim();
  const put = (file: string, lines: number) => {
    mkdirSync(join(cwd, file, ".."), { recursive: true });
    writeFileSync(join(cwd, file), "x\n".repeat(lines));
  };
  try {
    git("init", "-q");
    git("config", "user.name", "Test");
    git("config", "user.email", "test@example.com");
    put("README.md", 1);
    git("add", ".");
    git("commit", "-qm", "initial");
    const base = git("rev-parse", "HEAD");
    // Hermes 와 플러그인은 backend 와 함께 서버 쪽으로 센다.
    put("backend/src/main/java/com/bifos/assistant/chat/App.java", 100);
    put("hermes/plugins/a.py", 100);
    put("connectors/sample/src/index.ts", LAYER_MIX_LINES + 1 - 200);
    put("web/src/app/page.tsx", LAYER_MIX_LINES);
    // 테스트, 문서, 층 밖 경로는 층 섞임에 넣지 않는다.
    put("web/src/app/page.test.tsx", 1000);
    put("web/docs/guide.md", 1000);
    put("scripts/tool.mjs", 1000);
    git("add", ".");
    git("commit", "-qm", "small-link");
    const linked = report(base, "HEAD", cwd, null);
    assert.deepEqual(linked.layers, {
      server: LAYER_MIX_LINES + 1,
      web: LAYER_MIX_LINES,
    });
    assert.doesNotMatch(codesOf(linked).join(), /layer_mix/);
    put("web/src/app/page.tsx", LAYER_MIX_LINES + 1);
    git("add", ".");
    git("commit", "-qm", "mixed");
    const mixed = spawnSync("node", [SCRIPT, base], {
      cwd,
      encoding: "utf8",
      env: CLI_ENV,
    });
    assert.equal(mixed.status, 0, mixed.stderr);
    assert.ok(
      mixed.stdout.includes(
        `서버 쪽 ${LAYER_MIX_LINES + 1}줄, web ${LAYER_MIX_LINES + 1}줄`,
      ),
      mixed.stdout,
    );
    assert.match(
      mixed.stdout,
      /경고: 서버 쪽\(backend, hermes, connectors\) 운영 코드 \d+줄과 web 운영 코드 \d+줄을 함께 바꿨습니다/,
    );
    assert.match(mixed.stdout, /나눌 경계 후보/);
  } finally {
    rmSync(cwd, { recursive: true, force: true });
  }
});

test("백엔드는 모듈과 시험을 가리지 않고 기능 패키지로, 나머지는 맨 앞 폴더로 묶는다", () => {
  const java = "java/com/bifos/assistant";
  for (const [file, name] of [
    [`backend/core/src/main/${java}/chat/dto/A.java`, "backend/chat"],
    [`backend/app/src/test/${java}/chat/ATest.java`, "backend/chat"],
    ["backend/app/src/main/resources/application.yml", "backend"],
    ["web/src/app/page.tsx", "web"],
    ["browser-image/service/a.ts", "browser-image"],
    ["hermes/plugins/a.py", "hermes"],
    ["connectors/gmail/src/a.ts", "connectors"],
    ["docs/prd.md", "docs"],
  ])
    assert.equal(area(file), name, file);
});

test("내용이 그대로이거나 package 와 import 줄만 바뀐 이동은 세지 않고, 다른 줄까지 바뀐 이동은 센다", () => {
  const cwd = mkdtempSync(join(tmpdir(), "pr-size-moves-"));
  const git = (...args: string[]) =>
    execFileSync("git", args, { cwd, encoding: "utf8" }).trim();
  const put = (file: string, content: string) => {
    mkdirSync(join(cwd, file, ".."), { recursive: true });
    writeFileSync(join(cwd, file), content);
  };
  const body = (name: string) =>
    Array.from({ length: 30 }, (_, i) => `  // ${name} ${i}\n`).join("");
  const java = (pkg: string, dep: string, name: string, extra = "") =>
    `package ${pkg};\n\nimport ${dep}.Dep;\n\nclass ${name} {\n${body(name)}${extra}}\n`;
  const ts = (from: string, call = "run()") =>
    `import {\n  run,\n} from "${from}";\n${body("ts")}${call};\n`;
  const py = (from: string) => `from ${from} import run\n${body("py")}`;
  try {
    git("init", "-q");
    git("config", "user.name", "Test");
    git("config", "user.email", "test@example.com");
    put("a/Same.java", body("same"));
    put("a/Moved.java", java("a", "a", "Moved"));
    put("a/Changed.java", java("a", "a", "Changed"));
    put("a/tool.ts", ts("./run.ts"));
    put("a/tool.py", py("a.run"));
    // 옮기지 않았지만 옮긴 것을 부른다.
    put("c/Caller.java", java("c", "a", "Caller"));
    put("c/caller.ts", ts("../a/run.ts"));
    git("add", ".");
    git("commit", "-qm", "initial");
    const base = git("rev-parse", "HEAD");
    // 이동이 없으면 import 줄만 바꿔도 센다.
    put("c/Caller.java", java("c", "z", "Caller"));
    git("commit", "-qam", "import only");
    assert.deepEqual(report(base, "HEAD", cwd, null).size, {
      production: 2,
      total: 2,
      files: 1,
    });

    mkdirSync(join(cwd, "b"));
    for (const file of ["Same.java", "Moved.java", "Changed.java"])
      renameSync(join(cwd, "a", file), join(cwd, "b", file));
    for (const file of ["tool.ts", "tool.py"])
      renameSync(join(cwd, "a", file), join(cwd, "b", file));
    put("b/Moved.java", java("b", "b", "Moved"));
    put("b/Changed.java", java("b", "a", "Changed", "  int added;\n"));
    put("b/tool.ts", ts("../a/run.ts"));
    put("b/tool.py", py("b.run"));
    put("c/Caller.java", java("c", "b", "Caller"));
    put("c/caller.ts", ts("../b/run.ts", "run(1)"));
    git("add", "-A");
    git("commit", "-qm", "move");
    const moved = report(base, "HEAD", cwd, null);
    // Changed.java 의 package 두 줄과 더한 한 줄, caller.ts 의 네 줄만 남는다.
    assert.deepEqual(moved.size, { production: 7, total: 7, files: 2 });
    assert.equal(moved.moved_files, 5);
  } finally {
    rmSync(cwd, { recursive: true, force: true });
  }
});
