import assert from "node:assert/strict";
import { execFileSync, spawn } from "node:child_process";
import {
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  readdirSync,
  realpathSync,
  rmSync,
  symlinkSync,
  writeFileSync,
} from "node:fs";
import { availableParallelism, tmpdir } from "node:os";
import { isAbsolute, join } from "node:path";
import nodeTest, { describe } from "node:test";

// 단독으로는 2초 안팎에 끝난다. 맥이 바쁠 때 30초를 넘긴 적이 있어 넉넉히 둔다.
const RUN_TIMEOUT_MS = 180_000;

/** 이 파일의 테스트가 함께 쓰는 폴더다. 내용이 바뀌지 않는 대역과 Node 의 컴파일 캐시를 둔다. */
const shared = realpathSync(mkdtempSync(join(tmpdir(), "check-local-shared-")));
nodeTest.after(() => rmSync(shared, { recursive: true, force: true }));

/** 테스트마다 임시 폴더와 대역 명령을 따로 두므로 모아 두었다가 파일 끝에서 함께 돌린다. */
const cases: [string, () => Promise<void>][] = [];
const test = (...one: (typeof cases)[number]) => void cases.push(one);

/**
 * 내용이 바뀌지 않는 TypeScript 대역을 한 번만 쓰고 링크로 건다. 컴파일 캐시는 실제 경로로 찾으므로,
 * 테스트마다 새 폴더에 써도 타입을 다시 걷어 내지 않는다. 테스트가 고치는 파일에는 쓰지 않는다.
 */
function linkStub(target: string, name: string, content: string) {
  const source = join(shared, name);
  if (!existsSync(source)) writeFileSync(source, content);
  symlinkSync(source, target);
}

function runCheck(fail: boolean, failPublicSafe = false) {
  const directory = realpathSync(
    mkdtempSync(join(tmpdir(), "check-local-logs-")),
  );
  const checks = join(directory, "scripts/checks");
  const dev = join(directory, "scripts/dev");
  const bin = join(directory, "bin");
  const logs = join(directory, "temporary logs");
  for (const folder of [
    join(checks, "repo"),
    join(checks, "migrations"),
    join(checks, "plugins"),
    dev,
    bin,
    logs,
  ])
    mkdirSync(folder, { recursive: true });
  // 저장소의 파일을 그대로 가리킨다. check-local.ts 는 링크를 풀지 않은 경로로 임시 폴더를 root 로 본다.
  symlinkSync(
    join(import.meta.dirname, "check-local.ts"),
    join(dev, "check-local.ts"),
  );
  // gradlew 대역에 넘길 Java 다. 이 머신에 설치한 JDK 에 기대지 않는다.
  writeFileSync(join(directory, ".tool-versions"), "java temurin-25.0.0\n");
  mkdirSync(join(directory, "jdk/bin"), { recursive: true });
  writeFileSync(join(directory, "jdk/bin/javac"), "");
  writeFileSync(join(directory, "jdk/release"), 'JAVA_VERSION="25"\n');
  const stdout = Array.from(
    { length: 65 },
    (_, index) => `output-${index + 1}\n`,
  ).join("");
  const output = stdout + "stderr-output\n";
  // 검사 스크립트 대역은 check-local.ts 처럼 지금 Node 로 돈다.
  writeFileSync(
    join(checks, "repo/check-public-safe.ts"),
    `console.log("synthetic-private-marker");\nprocess.exit(${failPublicSafe ? 1 : 0});\n`,
  );
  for (const name of [
    "plugins/check-plugin-versions.ts",
    "repo/check-instruction-changes.ts",
  ])
    linkStub(join(checks, name), "pass.ts", "process.exit(0);\n");
  linkStub(
    join(checks, "repo/quality.ts"),
    `quality-${fail ? "fail" : "pass"}.ts`,
    `process.stdout.write(${JSON.stringify(stdout)});\nconsole.error("stderr-output");\nprocess.exit(${fail ? 1 : 0});\n`,
  );
  mkdirSync(join(directory, "browser"));
  for (const command of ["node", "git", "npm", "pnpm", "bun", "python3"]) {
    writeFileSync(join(bin, command), "#!/bin/bash\nexit 0\n", { mode: 0o755 });
  }
  // 맥의 실제 대기열에 줄을 서지 않게 orch 가 없는 머신처럼 만든다.
  writeFileSync(join(bin, "orch"), "#!/bin/bash\nexit 1\n", { mode: 0o755 });
  // 비교 기준을 구하지 못하면 경로 조건 단계와 구조 검사도 부른다.
  mkdirSync(join(directory, "backend"), { recursive: true });
  // 비교 기준이 없으면 인자 카탈로그 단계도 돈다. 플러그인 하나와 테스트 폴더를 둔다.
  mkdirSync(join(directory, "connectors/demo"), { recursive: true });
  writeFileSync(join(directory, "connectors/demo/assistant.json"), "{}\n");
  mkdirSync(join(directory, "hermes/plugins/dashboard-profile-api/tests"), {
    recursive: true,
  });
  writeFileSync(join(directory, "backend/gradlew"), "#!/bin/bash\nexit 0\n", {
    mode: 0o755,
  });
  const run = (
    args = ["--no-ci"],
    env: Record<string, string> = {},
    timeout = RUN_TIMEOUT_MS,
  ) =>
    new Promise<{ status: number | null; stdout: string; stderr: string }>(
      (done, fail) => {
        const child = spawn(
          process.execPath,
          [join(dev, "check-local.ts"), ...args],
          {
            cwd: directory,
            env: {
              ...process.env,
              PATH: `${bin}:${process.env.PATH}`,
              TMPDIR: "temporary logs",
              // 이 테스트가 대기열 안에서 돌아도 바깥에서 부른 것과 같게 한다.
              HEAVY_SLOT_HELD: "",
              JAVA_HOME: join(directory, "jdk"),
              NODE_COMPILE_CACHE: join(shared, "compile-cache"),
              ...env,
            },
            stdio: ["ignore", "pipe", "pipe"],
          },
        );
        let stdout = "";
        let stderr = "";
        child.stdout.setEncoding("utf8").on("data", (it) => (stdout += it));
        child.stderr.setEncoding("utf8").on("data", (it) => (stderr += it));
        // 제한에 걸린 실행은 종료 코드가 없어 아래 단언이 틀린 것처럼 보인다. 까닭을 먼저 알린다.
        const limit = setTimeout(() => {
          child.kill("SIGKILL");
          // 손자 프로세스가 출력을 쥐고 있어도 테스트가 그 끝을 기다리지 않게 한다.
          child.stdout.destroy();
          child.stderr.destroy();
          fail(
            new Error(
              `시간 제한: check-local.ts ${args.join(" ")} 가 ${timeout / 1000}초 안에 끝나지 않아 멈췄다. 단언이 틀린 것이 아니다. 맥의 부하를 확인한다.\n${stdout}${stderr}`,
            ),
          );
        }, timeout);
        child.on("error", (error) => {
          clearTimeout(limit);
          fail(error);
        });
        child.on("close", (status) => {
          clearTimeout(limit);
          done({ status, stdout, stderr });
        });
      },
    );
  return { directory, output, run, bin, logs };
}

test("사용법이나 Node 버전 오류에서는 로그 폴더를 만들지 않는다", async () => {
  const fixture = runCheck(false);
  try {
    for (const args of [
      ["--bogus"],
      ["--fast", "browser.spec.ts"],
      ["--no-ci", "browser.spec.ts"],
    ]) {
      assert.equal((await fixture.run(args)).status, 2);
      assert.deepEqual(readdirSync(fixture.logs), []);
    }
    writeFileSync(
      join(fixture.bin, "node"),
      '#!/bin/bash\nif [ "$1" = -p ]; then echo 20.0.0; else exit 1; fi\n',
      { mode: 0o755 },
    );
    assert.equal((await fixture.run()).status, 2);
    assert.deepEqual(readdirSync(fixture.logs), []);
  } finally {
    rmSync(fixture.directory, { recursive: true, force: true });
  }
});

test("실패 단계의 마지막 줄에 절대 경로를 보이고 원본 전체를 실행별로 보존한다", async () => {
  const fixture = runCheck(true);
  try {
    const paths: string[] = [];
    for (let attempt = 0; attempt < 2; attempt++) {
      const result = await fixture.run();
      assert.equal(result.status, 1, result.stderr);
      const lines = result.stderr.trimEnd().split("\n");
      assert.equal(lines.at(-1), "실패: quality");
      const match = lines.at(-2)?.match(/^원본 로그: (.+)$/);
      assert.ok(match, result.stderr);
      const log = match[1];
      assert.ok(isAbsolute(log));
      assert.ok(
        log.startsWith(join(fixture.directory, "temporary logs") + "/"),
      );
      assert.equal(readFileSync(log, "utf8"), fixture.output);
      assert.ok(!existsSync(join(log, "../public-safe.log")));
      assert.ok(!result.stderr.includes("output-1\n"));
      assert.ok(result.stderr.includes("output-65\nstderr-output\n"));
      paths.push(log);
    }
    assert.notEqual(paths[0], paths[1]);
    assert.ok(paths.every((log) => existsSync(log)));
  } finally {
    rmSync(fixture.directory, { recursive: true, force: true });
  }
});

test("공개 정보 검사가 실패하면 출력은 보이되 원본 로그를 남기지 않는다", async () => {
  const fixture = runCheck(false, true);
  try {
    const result = await fixture.run();
    assert.equal(result.status, 1, result.stderr);
    assert.ok(result.stderr.includes("synthetic-private-marker"));
    assert.ok(
      result.stderr.includes(
        "공개 정보 검사 로그는 비공개 값이 남지 않도록 보존하지 않는다.",
      ),
    );
    assert.ok(!result.stderr.includes("원본 로그:"));
    assert.deepEqual(readdirSync(fixture.logs), []);
  } finally {
    rmSync(fixture.directory, { recursive: true, force: true });
  }
});

test("모든 단계가 성공하면 실행 로그 폴더를 지운다", async () => {
  const fixture = runCheck(false);
  try {
    const result = await fixture.run();
    assert.equal(result.status, 0, result.stderr);
    const match = result.stdout.match(/^임시 로그\(.*\): (.+)$/m);
    assert.ok(match, result.stdout);
    assert.ok(!existsSync(match[1]));
    assert.ok(result.stdout.includes("빠른 검사를 모두 통과했다."));
    assert.match(result.stdout, /plugin-catalog\s+통과/);
    // 대역 git 은 공통 조상을 내지 않으므로 계약 변경 조각 검사는 알리고 넘어간다.
    assert.match(result.stdout, /contract-fragments\s*통과/);
    assert.match(
      result.stdout,
      /알림: 공통 조상을 구할 수 없어 계약 변경 조각 검사를 건너뛴다/,
    );
  } finally {
    rmSync(fixture.directory, { recursive: true, force: true });
  }
});

test("PR 크기 스크립트가 오류로 끝나면 뒤 검사와 로그를 남긴 뒤 실패한다", async () => {
  const fixture = runCheck(false);
  try {
    writeFileSync(
      join(fixture.bin, "node"),
      '#!/bin/bash\nif [ "$1" = scripts/pr/pr-size.mjs ]; then echo "크기 판정 오류"; exit 1; fi\nexit 0\n',
      { mode: 0o755 },
    );
    const result = await fixture.run();
    assert.equal(result.status, 1, result.stderr);
    assert.match(result.stdout, /pr-size\s+실패/);
    assert.match(result.stdout, /quality\s+통과/);
    assert.match(result.stderr, /나머지 검사를 통과했다/);
    assert.equal(result.stderr.trimEnd().split("\n").at(-1), "실패: pr-size");
    const [runDirectory] = readdirSync(fixture.logs);
    assert.equal(
      readFileSync(join(fixture.logs, runDirectory, "pr-size.log"), "utf8"),
      "크기 판정 오류\n",
    );
  } finally {
    rmSync(fixture.directory, { recursive: true, force: true });
  }
});

test("로컬 크기 단계는 main·공통 조상 없음만 건너뛰고 스크립트 오류를 전파한다", async () => {
  const fixture = runCheck(false);
  try {
    // 공통 조상이 없으면 purge 분류 검사도 돈다. gradlew 대역은 fixture 가 둔다.
    writeFileSync(
      join(fixture.bin, "git"),
      [
        "#!/bin/bash",
        'if [ "$3 $4" = "branch --show-current" ]; then echo "$BRANCH"; exit 0; fi',
        'if [ "$3" = merge-base ]; then exit "$ANCESTOR"; fi',
        "exit 0",
      ].join("\n"),
      { mode: 0o755 },
    );
    writeFileSync(
      join(fixture.bin, "node"),
      '#!/bin/bash\nif [ "$1" = scripts/pr/pr-size.mjs ]; then echo "나눌 경계 후보"; exit 1; fi\nexit 0\n',
      { mode: 0o755 },
    );
    for (const [branch, ancestor, expected] of [
      ["main", 0, 0],
      ["topic", 1, 0],
      ["topic", 0, 1],
    ] as const) {
      const result = await fixture.run(["--fast"], {
        BRANCH: branch,
        ANCESTOR: String(ancestor),
      });
      assert.equal(result.status, expected, result.stderr);
      if (expected) assert.match(result.stderr, /경계 후보/);
      else
        assert.match(
          result.stdout,
          /pr-size\s+통과[^\n]*\n알림: main 브랜치이거나 공통 조상을 구할 수 없어 PR 크기를 건너뛴다/,
        );
    }
  } finally {
    rmSync(fixture.directory, { recursive: true, force: true });
  }
});

test("낡은 빌드와 개발 타입을 지운 다음 현재 라우트 타입으로 검사한다", async () => {
  const fixture = runCheck(false);
  try {
    for (const types of [".next/types", ".next/dev/types"]) {
      mkdirSync(join(fixture.directory, "web", types), { recursive: true });
      writeFileSync(
        join(fixture.directory, "web", types, "stale.ts"),
        "낡은 타입",
      );
    }
    const { scripts } = JSON.parse(
      readFileSync(new URL("../../web/package.json", import.meta.url), "utf8"),
    );
    writeFileSync(
      join(fixture.bin, "next"),
      [
        "#!/bin/bash",
        'test "$1" = typegen || exit 1',
        "test ! -e .next/types/stale.ts && test ! -e .next/dev/types/stale.ts || exit 1",
        "mkdir -p .next/types && touch .next/types/current.ts",
      ].join("\n"),
      { mode: 0o755 },
    );
    writeFileSync(
      join(fixture.bin, "pnpm"),
      [
        "#!/bin/bash",
        'if [ "$3" = exec ] && [ "$4 $5" = "next typegen" ]; then exit 1; fi',
        'if [ "$3" = typecheck ]; then',
        '  cd "$2" || exit 1',
        scripts.pretypecheck + " || exit 1",
        "  test -f .next/types/current.ts",
        "fi",
      ].join("\n"),
      { mode: 0o755 },
    );
    const result = await fixture.run();
    assert.equal(result.status, 0, result.stderr);
    assert.match(result.stdout, /web-typecheck\s+통과/);
  } finally {
    rmSync(fixture.directory, { recursive: true, force: true });
  }
});

test("pnpm 이 없으면 web-install 전에 서명 확인 안내를 내고 멈춘다", async () => {
  const fixture = runCheck(false);
  try {
    writeFileSync(
      join(fixture.bin, "pnpm"),
      "#!/bin/bash\necho 'sigstore failed' >&2\nexit 1\n",
      { mode: 0o755 },
    );
    const result = await fixture.run();
    assert.equal(result.status, 1, result.stderr);
    assert.match(result.stderr, /mise 2026\.12\.2/);
    assert.match(result.stderr, /sigstore failed/);
    assert.equal(result.stderr.trimEnd().split("\n").at(-1), "실패: pnpm");
    assert.ok(!result.stdout.includes("web-install"));
    assert.ok(!result.stdout.includes("빠른 검사를 모두 통과했다"));
  } finally {
    rmSync(fixture.directory, { recursive: true, force: true });
  }
});

test("추적하지 않는 Markdown 만 경고하고 빠른 검사는 계속한다", async () => {
  const fixture = runCheck(false);
  try {
    execFileSync("git", ["init", "--quiet", fixture.directory]);
    writeFileSync(join(fixture.directory, ".gitignore"), "ignored.md\n");
    writeFileSync(join(fixture.directory, "tracked.md"), "추적한 문서\n");
    execFileSync("git", ["-C", fixture.directory, "add", "tracked.md"]);
    for (const file of ["new document.md", "ignored.md", "code.ts"]) {
      writeFileSync(join(fixture.directory, file), "검사 표본\n");
    }
    // 파일 목록은 실제 Git 으로 확인하고, 나머지 검사 의존성은 기존 대역을 쓴다.
    const git = execFileSync("which", ["git"], { encoding: "utf8" }).trim();
    writeFileSync(
      join(fixture.bin, "git"),
      `#!/bin/bash\nif [ "\${3}" = ls-files ]; then exec '${git}' "$@"; fi\nexit 0\n`,
      { mode: 0o755 },
    );
    const result = await fixture.run();
    assert.equal(result.status, 0, result.stderr);
    assert.match(result.stdout, /알림: 추적하지 않는 Markdown 파일/);
    assert.ok(result.stdout.includes("new document.md"));
    for (const file of ["tracked.md", "ignored.md", "code.ts"])
      assert.ok(!result.stdout.includes(file));
    assert.ok(result.stdout.includes("빠른 검사를 모두 통과했다."));
    assert.match(result.stdout, /plugin-catalog\s+통과/);
    rmSync(join(fixture.directory, "new document.md"));
    const withoutNewDocs = await fixture.run(["--fast"]);
    assert.equal(withoutNewDocs.status, 0, withoutNewDocs.stderr);
    assert.ok(
      !withoutNewDocs.stdout.includes("알림: 추적하지 않는 Markdown 파일"),
    );
  } finally {
    rmSync(fixture.directory, { recursive: true, force: true });
  }
});

/** 돈 단계 이름. 결과 줄은 `이름 통과 (N초)` 꼴이다. */
const stepNames = (stdout: string) =>
  [...stdout.matchAll(/^([a-z0-9-]+)\s*(?:통과|실패) \(\d+초\)$/gm)].map(
    (match) => match[1],
  );

/** 부른 인자를 적고 감싼 명령을 자리를 쥔 채 돌리는 orch 대역을 둔다. before 는 명령을 돌리기 전에 할 셸 명령이다. */
function putOrch(fixture: ReturnType<typeof runCheck>, before = ":") {
  const calls = join(fixture.directory, "orch-calls");
  writeFileSync(
    join(fixture.bin, "orch"),
    [
      "#!/bin/bash",
      '[ "$3" = --help ] && exit 0',
      `echo "$@" >> '${calls}'`,
      before,
      "shift 3",
      'HEAVY_SLOT_HELD=1 exec "$@"',
    ].join("\n"),
    { mode: 0o755 },
  );
  return () =>
    existsSync(calls) ? readFileSync(calls, "utf8").trim().split("\n") : [];
}

test("가벼운 단계가 실패하면 대기열에 줄을 서지 않는다", async () => {
  for (const failed of ["public-safe", "pr-size"]) {
    const fixture = runCheck(false, failed === "public-safe");
    try {
      const calls = putOrch(fixture);
      if (failed === "pr-size") {
        writeFileSync(
          join(fixture.bin, "node"),
          '#!/bin/bash\n[ "$1" != scripts/pr/pr-size.mjs ]\n',
          { mode: 0o755 },
        );
      }
      const result = await fixture.run();
      assert.equal(result.status, 1, result.stderr);
      assert.equal(
        result.stderr.trimEnd().split("\n").at(-1),
        `실패: ${failed}`,
      );
      assert.deepEqual(calls(), []);
      assert.ok(!stepNames(result.stdout).includes("unit"));
    } finally {
      rmSync(fixture.directory, { recursive: true, force: true });
    }
  }
});

test("대기열에 넘기든, 이미 자리를 쥐었든, orch 가 없든 같은 단계를 한 번씩 돈다", async () => {
  // 대역 git 은 비교 기준을 내지 않으므로 --all 을 준 두 꼴도 --no-ci 와 같은 단계를 돈다.
  // 줄을 서지 않는 실행은 단계 구성마다 한 번만 보고, 대기열에 넘기는 인자는 꼴마다 본다.
  const shapes: { direct: string[]; forms: string[][] }[] = [
    {
      direct: ["--no-ci"],
      forms: [["--no-ci"], ["--no-ci", "--all"], ["--fast", "--all"]],
    },
    { direct: ["--skip-browser"], forms: [["--skip-browser"]] },
    { direct: [], forms: [[]] },
  ];
  // 꼴마다 폴더가 따로라 함께 돈다.
  await Promise.all(
    shapes.map(async ({ direct, forms }) => {
      const fixture = runCheck(false);
      try {
        for (const name of [
          "migrations/check-mysql-migration",
          "plugins/check-connectors",
        ])
          linkStub(
            join(fixture.directory, `scripts/checks/${name}.ts`),
            "pass.ts",
            "process.exit(0);\n",
          );
        const plain = await fixture.run(direct);
        assert.equal(plain.status, 0, plain.stderr);
        const steps = stepNames(plain.stdout);
        assert.ok(steps.includes("public-safe") && steps.includes("unit"));
        assert.equal(new Set(steps).size, steps.length);

        const calls = putOrch(fixture);
        const held = await fixture.run(direct, { HEAVY_SLOT_HELD: "1" });
        assert.equal(held.status, 0, held.stderr);
        assert.deepEqual(stepNames(held.stdout), steps);
        assert.deepEqual(
          calls(),
          [],
          "자리를 쥔 채 부르면 다시 줄을 서지 않는다",
        );

        for (const [index, args] of forms.entries()) {
          const queued = await fixture.run(args);
          assert.equal(queued.status, 0, queued.stderr);
          assert.deepEqual(stepNames(queued.stdout), steps);
          assert.equal(calls().length, index + 1);
          // 대기열이 명령줄의 옵션으로 전체 검사와 나머지를 나누므로 인자를 바꾸지 않고 넘긴다.
          assert.ok(
            calls()[index].endsWith(["check-local.ts", ...args].join(" ")),
            calls()[index],
          );
          const [light, heavy] = queued.stdout.split(
            "나머지 단계는 대기열에서 돈다.",
          );
          assert.ok(stepNames(light).includes("public-safe"));
          assert.ok(stepNames(heavy).includes("unit"));
          assert.ok(!stepNames(heavy).includes("public-safe"));
          assert.deepEqual(readdirSync(fixture.logs), []);
        }
      } finally {
        rmSync(fixture.directory, { recursive: true, force: true });
      }
    }),
  );
});

test("대기열에서 단계가 실패하면 그 이름을, 대기열 자체가 실패하면 종료 코드를 마지막 줄에 보인다", async () => {
  const fixture = runCheck(true);
  try {
    putOrch(fixture);
    const step = await fixture.run();
    assert.equal(step.status, 1, step.stderr);
    const lines = step.stderr.trimEnd().split("\n");
    assert.equal(lines.at(-1), "실패: quality");
    const log = lines.at(-2)?.match(/^원본 로그: (.+)$/)?.[1];
    assert.ok(log, step.stderr);
    assert.equal(readFileSync(log, "utf8"), fixture.output);

    putOrch(fixture, "exit 124");
    const queue = await fixture.run();
    assert.equal(queue.status, 1, queue.stderr);
    assert.equal(
      queue.stderr.trimEnd().split("\n").at(-1),
      "실패: 대기열(종료 코드 124)",
    );
  } finally {
    rmSync(fixture.directory, { recursive: true, force: true });
  }
});

test("대기하는 사이 파일이 바뀌면 끝에 공개 정보 검사를 다시 돌려 새 위반을 잡는다", async () => {
  const fixture = runCheck(false);
  try {
    // 실제 Git 으로 변경을 본다. 공통 조상은 없으므로 모든 단계가 돈다.
    rmSync(join(fixture.bin, "git"));
    const git = (...args: string[]) =>
      execFileSync("git", ["-C", fixture.directory, ...args]);
    writeFileSync(
      join(fixture.directory, ".gitignore"),
      "temporary logs/\norch-calls\n",
    );
    git("init", "--quiet");
    git("config", "user.email", "test@example.test");
    git("config", "user.name", "검사");
    git("config", "commit.gpgsign", "false");
    git("add", ".");
    git("commit", "--quiet", "-m", "baseline");
    const target = join(
      fixture.directory,
      "scripts/checks/repo/check-public-safe.ts",
    );
    putOrch(fixture, `echo 'process.exit(1);' > '${target}'`);
    const result = await fixture.run();
    assert.equal(result.status, 1, result.stderr);
    assert.match(result.stdout, /알림: 검사하는 사이 파일이 바뀌어/);
    assert.deepEqual(
      [...result.stdout.matchAll(/^public-safe\s+(통과|실패)/gm)].map(
        (match) => match[1],
      ),
      ["통과", "실패"],
    );
    assert.equal(
      result.stderr.trimEnd().split("\n").at(-1),
      "실패: public-safe",
    );
  } finally {
    rmSync(fixture.directory, { recursive: true, force: true });
  }
});

test("시간 제한에 걸리면 단언 실패가 아니라 제한에 걸렸다고 알린다", async () => {
  const fixture = runCheck(false);
  try {
    writeFileSync(join(fixture.bin, "node"), "#!/bin/bash\nexec sleep 5\n", {
      mode: 0o755,
    });
    await assert.rejects(
      () => fixture.run(["--fast"], {}, 300),
      /^Error: 시간 제한: .*단언이 틀린 것이 아니다/,
    );
  } finally {
    rmSync(fixture.directory, { recursive: true, force: true });
  }
});

test("--fast 는 가벼운 단계만 돌고 대기열, 의존성 설치, 무거운 단계를 부르지 않는다", async () => {
  const fixture = runCheck(false);
  try {
    const calls = putOrch(fixture);
    // 부르면 안 되는 도구는 부른 기록을 남기고 실패한다.
    const used = join(fixture.directory, "heavy-tools");
    const forbidden = `#!/bin/bash\necho "$0 $@" >> '${used}'\nexit 1\n`;
    for (const tool of ["pnpm", "npm", "bun", "python3"])
      writeFileSync(join(fixture.bin, tool), forbidden, { mode: 0o755 });
    writeFileSync(join(fixture.directory, "backend/gradlew"), forbidden, {
      mode: 0o755,
    });
    const result = await fixture.run(["--fast"]);
    assert.equal(result.status, 0, result.stderr);
    assert.equal(stepNames(result.stdout)[0], "public-safe");
    assert.ok(!stepNames(result.stdout).includes("unit"));
    // 대역 git 은 공통 조상을 내지 않는다. 빠른 검사까지 돈 것처럼 알리지 않는다.
    assert.match(result.stdout, /가벼운 단계를 모두 돌린다/);
    assert.ok(!result.stdout.includes("빠른 검사를 모두 돌린다"));
    assert.ok(!existsSync(used), "무거운 단계의 도구를 불렀다");
    assert.deepEqual(calls(), []);
    assert.match(
      result.stdout.trimEnd().split("\n").at(-1) ?? "",
      /나머지는 push 뒤 PR CI 가 확인한다/,
    );
    assert.deepEqual(readdirSync(fixture.logs), []);
  } finally {
    rmSync(fixture.directory, { recursive: true, force: true });
  }
});

test("--fast 의 단계는 --no-ci 가 대기열 앞에서 도는 단계와 같다", async () => {
  const fixture = runCheck(false);
  try {
    const light = await fixture.run(["--fast"]);
    assert.equal(light.status, 0, light.stderr);
    putOrch(fixture);
    const queued = await fixture.run(["--no-ci"]);
    assert.equal(queued.status, 0, queued.stderr);
    const [before] = queued.stdout.split("나머지 단계는 대기열에서 돈다.");
    assert.deepEqual(stepNames(light.stdout), stepNames(before));
  } finally {
    rmSync(fixture.directory, { recursive: true, force: true });
  }
});

test("--fast 의 가벼운 단계가 실패하면 그 단계 이름과 함께 실패로 끝난다", async () => {
  for (const failed of ["public-safe", "pr-size", "doc-length"]) {
    const fixture = runCheck(false, failed === "public-safe");
    try {
      const script = {
        "public-safe": "",
        "pr-size": "*pr-size.mjs",
        "doc-length": "*check-doc-length.mjs",
      }[failed];
      if (script)
        writeFileSync(
          join(fixture.bin, "node"),
          `#!/bin/bash\n[[ "$1" != ${script} ]]\n`,
          { mode: 0o755 },
        );
      const result = await fixture.run(["--fast"]);
      assert.equal(result.status, 1, result.stderr);
      assert.equal(
        result.stderr.trimEnd().split("\n").at(-1),
        `실패: ${failed}`,
      );
      assert.ok(!result.stdout.includes("가벼운 검사를 통과했다"));
    } finally {
      rmSync(fixture.directory, { recursive: true, force: true });
    }
  }
});

describe(
  "check-local 의 로그와 단계",
  { concurrency: Math.min(4, availableParallelism()) },
  () => {
    for (const [name, run] of cases) nodeTest(name, run);
  },
);
