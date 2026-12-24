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
  LAYER_MIX_LINES,
  MAX_LINES,
  category,
  classify,
  compare,
  countChanges,
  excluded,
  report,
} from "./pr-size.mjs";

type Counts = Record<"production" | "tests" | "docs" | "ignored", number>;
// `--json` 출력에서 이 검사가 읽는 칸이다.
type SizeReport = {
  schema_version: number;
  total_lines: number;
  counts: Counts;
  layers: Record<string, number>;
  max_lines: number;
  layer_mix_lines: number;
  large: boolean;
  warnings: { code: string }[];
  split_candidates: {
    kind: string;
    name: string;
    files: string[];
    counts: Counts;
  }[];
};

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
    "backend/config/checkstyle/baseline.xml",
    "oxlint-suppressions.json",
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
  assert.deepEqual(classify(counts.production), { large: false, warnings: [] });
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

test("경고 기준 초과와 층 섞임을 경고로만 판정한다", () => {
  assert.ok(Number.isSafeInteger(LAYER_MIX_LINES) && LAYER_MIX_LINES > 0);
  assert.ok(Number.isSafeInteger(MAX_LINES) && MAX_LINES > LAYER_MIX_LINES);
  const codes = (
    production: number,
    layers?: { server: number; web: number },
  ) =>
    classify(production, layers).warnings.map(
      (warning: { code: string }) => warning.code,
    );
  assert.deepEqual(classify(0), { large: false, warnings: [] });
  assert.deepEqual(classify(MAX_LINES), { large: false, warnings: [] });
  assert.equal(classify(MAX_LINES + 1).large, true);
  assert.deepEqual(codes(MAX_LINES + 1), ["over_limit"]);
  assert.match(classify(MAX_LINES + 1).warnings[0].message, /PR 본문에 까닭/);
  // 한쪽이 작은 연결이면 층 섞임이 아니다.
  assert.deepEqual(
    codes(MAX_LINES, {
      server: MAX_LINES - LAYER_MIX_LINES,
      web: LAYER_MIX_LINES,
    }),
    [],
  );
  assert.deepEqual(
    codes(2 * LAYER_MIX_LINES + 2, {
      server: LAYER_MIX_LINES + 1,
      web: LAYER_MIX_LINES + 1,
    }),
    ["layer_mix"],
  );
  assert.deepEqual(
    codes(MAX_LINES + 1, {
      server: MAX_LINES - LAYER_MIX_LINES,
      web: LAYER_MIX_LINES + 1,
    }),
    ["over_limit", "layer_mix"],
  );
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
      /운영 코드 2줄\(서버 쪽 0줄, web 0줄\), 시험 2000줄, 문서 2000줄/,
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
    assert.ok(
      boundary.stdout.includes(
        `경고 기준 ${MAX_LINES}줄, 파일째 삭제 0줄(기준 제외), 경고 없음`,
      ),
      boundary.stdout,
    );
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
    assert.match(over.stdout, /경고 1건\n경고: 운영 코드 변경이/);
    assert.doesNotMatch(over.stderr, /::warning::/);
    const ci = spawnSync("node", [SCRIPT, head], {
      cwd,
      encoding: "utf8",
      env: { ...CLI_ENV, GITHUB_ACTIONS: "true" },
    });
    assert.equal(ci.status, 0, ci.stderr);
    assert.match(ci.stderr, /^::warning::운영 코드 변경이/m);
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

test("JSON 계약과 phase·순수 이동·기능 영역 후보를 실제 git diff로 확인한다", () => {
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
    const result = spawnSync("node", [SCRIPT, "--json", base], {
      cwd,
      encoding: "utf8",
      env: CLI_ENV,
    });
    assert.equal(result.status, 0, result.stderr);
    const json: SizeReport = JSON.parse(result.stdout);
    assert.deepEqual(json, report(base, "HEAD", cwd));
    assert.deepEqual(
      Object.keys(json).sort(),
      [
        "schema_version",
        "total_lines",
        "counts",
        "layers",
        "deleted_lines",
        "max_lines",
        "layer_mix_lines",
        "large",
        "warnings",
        "split_candidates",
      ].sort(),
    );
    assert.equal(json.schema_version, 2);
    assert.equal(json.max_lines, MAX_LINES);
    assert.equal(json.layer_mix_lines, LAYER_MIX_LINES);
    assert.equal(
      json.total_lines,
      Object.values(json.counts).reduce((sum, value) => sum + value, 0),
    );
    assert.deepEqual(json.layers, { server: MAX_LINES + 1, web: 1 });
    assert.equal(json.large, true);
    assert.deepEqual(
      json.warnings.map((warning) => warning.code),
      ["over_limit"],
    );
    const phase = json.split_candidates.find(
      (c) => c.name === "tasks/plan-test/phase-01.md",
    );
    assert.deepEqual(phase, {
      kind: "phase",
      name: "tasks/plan-test/phase-01.md",
      files: ["backend/core/src/main/java/com/bifos/assistant/chat/App.java"],
      counts: { production: MAX_LINES + 1, tests: 0, docs: 0, ignored: 0 },
    });
    assert.equal(
      json.split_candidates.find(
        (c) => c.name === "tasks/plan-test/phase-02.md",
      )?.counts.production,
      1,
    );
    const featurePhase = json.split_candidates.find(
      (c) =>
        c.name === "docs/features/chat/chat/tasks/plan-feature/phase-03.md",
    );
    assert.ok(featurePhase);
    assert.equal(featurePhase.kind, "phase");
    assert.deepEqual(featurePhase.files, ["web/src/app/page.tsx"]);
    const move = json.split_candidates.find((c) => c.kind === "move");
    assert.ok(move);
    assert.deepEqual(move.files, [
      "web/src/features/chat/new.ts",
      "web/src/features/chat/old.ts",
    ]);
    assert.deepEqual(move.counts, {
      production: 0,
      tests: 0,
      docs: 0,
      ignored: 0,
    });
    assert.ok(
      json.split_candidates.some(
        (c) =>
          c.kind === "area" &&
          c.name === "backend/core/src/main/java/com/bifos/assistant/chat",
      ),
    );
    const text = spawnSync("node", [SCRIPT, base], {
      cwd,
      encoding: "utf8",
      env: CLI_ENV,
    });
    for (const kind of ["phase", "move", "area"])
      assert.ok(text.stdout.includes(`- ${kind}:`));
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
    const json = report(base, "HEAD", cwd);
    assert.equal(json.deleted_lines, 1000);
    assert.equal(json.counts.production, 210);
    const text = spawnSync("node", [SCRIPT, base], {
      cwd,
      encoding: "utf8",
      env: CLI_ENV,
    });
    assert.equal(text.status, 0, text.stderr);
    assert.match(text.stdout, /운영 코드 210줄/);
    assert.match(text.stdout, /파일째 삭제 1000줄\(기준 제외\)/);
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
    const small = report(base, "HEAD", cwd);
    assert.deepEqual(small.layers, {
      server: LAYER_MIX_LINES + 1,
      web: LAYER_MIX_LINES,
    });
    assert.deepEqual(small.warnings, []);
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
