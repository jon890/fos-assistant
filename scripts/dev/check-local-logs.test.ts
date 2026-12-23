import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import {
  copyFileSync,
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  readdirSync,
  realpathSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { isAbsolute, join } from "node:path";
import test from "node:test";

// 단독으로는 2초 안팎에 끝난다. 맥이 바쁠 때 30초를 넘긴 적이 있어 넉넉히 둔다.
const RUN_TIMEOUT_MS = 180_000;

function runCheck(fail: boolean, failPublicSafe = false) {
  const directory = realpathSync(
    mkdtempSync(join(tmpdir(), "check-local-logs-")),
  );
  const checks = join(directory, "scripts/checks");
  const dev = join(directory, "scripts/dev");
  const bin = join(directory, "bin");
  const logs = join(directory, "temporary logs");
  for (const folder of [checks, dev, bin, logs])
    mkdirSync(folder, { recursive: true });
  for (const file of [
    "check-local.ts",
    "check-local-actions.ts",
    "check-local-run.ts",
    "check-local-select.ts",
  ]) {
    copyFileSync(new URL(`./${file}`, import.meta.url), join(dev, file));
  }
  mkdirSync(join(directory, "scripts/ci"), { recursive: true });
  copyFileSync(
    new URL("../ci/ci-paths.mjs", import.meta.url),
    join(directory, "scripts/ci/ci-paths.mjs"),
  );
  const stdout = Array.from(
    { length: 65 },
    (_, index) => `output-${index + 1}\n`,
  ).join("");
  const output = stdout + "stderr-output\n";
  // 검사 스크립트 대역은 check-local.ts 처럼 지금 Node 로 돈다.
  writeFileSync(
    join(checks, "check-public-safe.ts"),
    `console.log("synthetic-private-marker");\nprocess.exit(${failPublicSafe ? 1 : 0});\n`,
  );
  writeFileSync(join(checks, "check-plugin-versions.ts"), "process.exit(0);\n");
  writeFileSync(
    join(checks, "quality.ts"),
    `process.stdout.write(${JSON.stringify(stdout)});\nconsole.error("stderr-output");\nprocess.exit(${fail ? 1 : 0});\n`,
  );
  mkdirSync(join(directory, "browser-image"));
  for (const command of ["node", "git", "npm", "pnpm", "bun", "python3"]) {
    writeFileSync(join(bin, command), "#!/bin/bash\nexit 0\n", { mode: 0o755 });
  }
  // 비교 기준을 구하지 못하면 경로 조건 단계와 구조 검사도 부른다.
  mkdirSync(join(directory, "backend"), { recursive: true });
  // 비교 기준이 없으면 인자 카탈로그 단계도 돈다. 플러그인 하나와 테스트 폴더를 둔다.
  mkdirSync(join(directory, "connectors/demo"), { recursive: true });
  writeFileSync(join(directory, "connectors/demo/assistant.json"), "{}\n");
  mkdirSync(join(directory, "hermes/tests"), { recursive: true });
  writeFileSync(join(directory, "backend/gradlew"), "#!/bin/bash\nexit 0\n", {
    mode: 0o755,
  });
  const run = (
    args = ["--fast"],
    env: Record<string, string> = {},
    timeout = RUN_TIMEOUT_MS,
  ) => {
    const result = spawnSync(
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
          ...env,
        },
        encoding: "utf8",
        timeout,
      },
    );
    // 제한에 걸린 실행은 종료 코드가 없어 아래 단언이 틀린 것처럼 보인다. 까닭을 먼저 알린다.
    if (
      (result.error as NodeJS.ErrnoException | undefined)?.code === "ETIMEDOUT"
    )
      throw new Error(
        `시간 제한: check-local.ts ${args.join(" ")} 가 ${timeout / 1000}초 안에 끝나지 않아 멈췄다. 단언이 틀린 것이 아니다. 맥의 부하를 확인한다.\n${result.stdout}${result.stderr}`,
      );
    return result;
  };
  return { directory, output, run, bin, logs };
}

test("사용법이나 Node 버전 오류에서는 로그 폴더를 만들지 않는다", () => {
  const fixture = runCheck(false);
  try {
    for (const args of [["--bogus"], ["--fast", "browser.spec.ts"]]) {
      assert.equal(fixture.run(args).status, 2);
      assert.deepEqual(readdirSync(fixture.logs), []);
    }
    writeFileSync(
      join(fixture.bin, "node"),
      '#!/bin/bash\nif [ "$1" = -p ]; then echo 20.0.0; else exit 1; fi\n',
      { mode: 0o755 },
    );
    assert.equal(fixture.run().status, 2);
    assert.deepEqual(readdirSync(fixture.logs), []);
  } finally {
    rmSync(fixture.directory, { recursive: true, force: true });
  }
});

test("실패 단계의 마지막 줄에 절대 경로를 보이고 원본 전체를 실행별로 보존한다", () => {
  const fixture = runCheck(true);
  try {
    const paths: string[] = [];
    for (let attempt = 0; attempt < 2; attempt++) {
      const result = fixture.run();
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

test("공개 정보 검사가 실패하면 출력은 보이되 원본 로그를 남기지 않는다", () => {
  const fixture = runCheck(false, true);
  try {
    const result = fixture.run();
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

test("모든 단계가 성공하면 실행 로그 폴더를 지운다", () => {
  const fixture = runCheck(false);
  try {
    const result = fixture.run();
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

test("PR 크기 스크립트가 오류로 끝나면 뒤 검사와 로그를 남긴 뒤 실패한다", () => {
  const fixture = runCheck(false);
  try {
    writeFileSync(
      join(fixture.bin, "node"),
      '#!/bin/bash\nif [ "$1" = scripts/pr/pr-size.mjs ]; then echo "크기 판정 오류"; exit 1; fi\nexit 0\n',
      { mode: 0o755 },
    );
    const result = fixture.run();
    assert.equal(result.status, 1, result.stderr);
    assert.match(result.stdout, /pr-size\s+실패/);
    assert.match(result.stdout, /quality\s+통과/);
    assert.match(result.stderr, /나머지 빠른 검사를 통과했다/);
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

test("로컬 크기 단계는 main·공통 조상 없음만 건너뛰고 스크립트 오류를 전파한다", () => {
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
      const result = fixture.run(["--fast"], {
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

test("낡은 빌드와 개발 타입을 지운 다음 현재 라우트 타입으로 검사한다", () => {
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
    const result = fixture.run();
    assert.equal(result.status, 0, result.stderr);
    assert.match(result.stdout, /web-typecheck\s+통과/);
  } finally {
    rmSync(fixture.directory, { recursive: true, force: true });
  }
});

test("pnpm 이 없으면 web-install 전에 서명 확인 안내를 내고 멈춘다", () => {
  const fixture = runCheck(false);
  try {
    writeFileSync(
      join(fixture.bin, "pnpm"),
      "#!/bin/bash\necho 'sigstore failed' >&2\nexit 1\n",
      { mode: 0o755 },
    );
    const result = fixture.run();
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

test("추적하지 않는 Markdown 만 경고하고 빠른 검사는 계속한다", () => {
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
    const result = fixture.run();
    assert.equal(result.status, 0, result.stderr);
    assert.match(result.stdout, /알림: 추적하지 않는 Markdown 파일/);
    assert.ok(result.stdout.includes("new document.md"));
    for (const file of ["tracked.md", "ignored.md", "code.ts"])
      assert.ok(!result.stdout.includes(file));
    assert.ok(result.stdout.includes("빠른 검사를 모두 통과했다."));
    assert.match(result.stdout, /plugin-catalog\s+통과/);
    rmSync(join(fixture.directory, "new document.md"));
    const withoutNewDocs = fixture.run();
    assert.equal(withoutNewDocs.status, 0, withoutNewDocs.stderr);
    assert.ok(
      !withoutNewDocs.stdout.includes("알림: 추적하지 않는 Markdown 파일"),
    );
  } finally {
    rmSync(fixture.directory, { recursive: true, force: true });
  }
});

test("시간 제한에 걸리면 단언 실패가 아니라 제한에 걸렸다고 알린다", () => {
  const fixture = runCheck(false);
  try {
    writeFileSync(join(fixture.bin, "node"), "#!/bin/bash\nexec sleep 5\n", {
      mode: 0o755,
    });
    assert.throws(
      () => fixture.run(["--fast"], {}, 1_000),
      /^Error: 시간 제한: .*단언이 틀린 것이 아니다/,
    );
  } finally {
    rmSync(fixture.directory, { recursive: true, force: true });
  }
});
