// 로컬 검사 실행 순서와 purge 변경 감지를 임시 checkout에서 확인한다.
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import {
  chmodSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  symlinkSync,
  unlinkSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import test from "node:test";
import { fastPlan } from "./check-local/check-local-select.ts";

const repo = fileURLToPath(new URL("../../", import.meta.url));
const inputs = [
  "backend/core/src/main/resources/db/migration/probe.sql",
  "backend/core/src/main/java/db/migration/Probe.java",
  "backend/core/src/testFixtures/resources/purge/tables.tsv",
];
const compileCache = mkdtempSync(join(tmpdir(), "fos-local-check-cache-"));
test.after(() => rmSync(compileCache, { recursive: true, force: true }));

/** 같은 폴더에 새로 더한 파일의 경로다. */
const added = (name: string) =>
  join(dirname(name), `new-${name.split("/").at(-1)}`);

function fixture() {
  const root = mkdtempSync(join(tmpdir(), "fos-local-check-"));
  // 저장소의 새 파일로 보이면 검사하는 사이 파일이 바뀐 것이 되어 가벼운 단계가 두 번 돈다.
  const log = join(root, ".git/commands.log");
  function put(name: string, content: string, executable = false) {
    const target = join(root, name);
    mkdirSync(dirname(target), { recursive: true });
    writeFileSync(target, content);
    if (executable) chmodSync(target, 0o755);
  }
  // 저장소의 파일을 그대로 가리켜 컴파일 캐시를 함께 쓴다. check-local.ts 는 링크를 풀지 않은 경로로 임시 폴더를 root 로 본다.
  mkdirSync(join(root, "scripts/dev"), { recursive: true });
  // --fast 의 lint 테스트가 바뀐 파일을 두고, oxlint 대역이 저장소 root 에서 불렸는지 보는 폴더다.
  mkdirSync(join(root, "scripts/ci"));
  symlinkSync(
    join(repo, "scripts/dev/check-local.ts"),
    join(root, "scripts/dev/check-local.ts"),
  );
  // gradlew 대역에 넘길 Java 다. 이 머신에 설치한 JDK 에 기대지 않는다.
  put(".tool-versions", "java temurin-25.0.0\n");
  put("jdk/bin/javac", "");
  put("jdk/release", 'JAVA_VERSION="25"\n');
  // 비교 기준이 없으면 인자 카탈로그 단계가 대시보드 plugin 의 테스트 폴더를 대상으로 python3 를 부른다.
  put("hermes/plugins/dashboard-profile-api/tests/.keep", "");
  mkdirSync(join(root, "browser"));
  for (const name of inputs) put(name, "baseline");
  for (const name of [
    "repo/check-public-safe",
    "repo/check-instruction-changes",
    "repo/quality",
    "migrations/check-mysql-migration",
    "plugins/check-connectors",
    "plugins/check-plugin-versions",
  ])
    put(`scripts/checks/${name}.ts`, "process.exit(0);\n");
  function git(...args: string[]) {
    const result = spawnSync("git", ["-C", root, ...args], {
      encoding: "utf8",
    });
    assert.equal(result.status, 0, result.stderr);
  }
  git("init", "-b", "main");
  git("config", "user.email", "test@example.test");
  git("config", "user.name", "검사");
  git("config", "commit.gpgsign", "false");
  git("add", ".");
  git("commit", "-m", "baseline");
  git("update-ref", "refs/remotes/origin/main", "HEAD");
  git("checkout", "-b", "topic");
  // 한 번 검사할 때 스무 번 남짓 부르므로 Node 보다 훨씬 빨리 뜨는 bash 로 적는다.
  const stub = `#!/bin/bash
line="\${0##*/}"
for arg in "$@"; do
  case "$arg" in -Dorg.gradle.java.home=*) ;; *) line="$line $arg" ;; esac
done
printf '%s\\n' "$line" >> "$COMMAND_LOG"
if [ "\${0##*/}" = node ] && [ "$1" = -p ]; then echo 24.0.0; fi
`;
  for (const name of ["node", "npm", "pnpm", "bun", "python3", "gradlew"])
    put(name === "gradlew" ? "backend/gradlew" : `bin/${name}`, stub, true);
  // 맥의 실제 대기열에 줄을 서지 않게 orch 가 없는 머신처럼 만든다.
  put("bin/orch", "#!/bin/sh\nexit 1\n", true);
  function check(...args: string[]) {
    rmSync(log, { force: true });
    const result = spawnSync(
      process.execPath,
      [join(root, "scripts/dev/check-local.ts"), ...args],
      {
        encoding: "utf8",
        env: {
          ...process.env,
          PATH: `${join(root, "bin")}:${process.env.PATH}`,
          COMMAND_LOG: log,
          NODE_COMPILE_CACHE: compileCache,
          JAVA_HOME: join(root, "jdk"),
        },
      },
    );
    assert.equal(result.status, 0, result.stdout + result.stderr);
    return {
      output: result.stdout,
      commands: readFileSync(log, "utf8").trim().split("\n"),
    };
  }
  return {
    root,
    git,
    check,
    close: () => rmSync(root, { recursive: true, force: true }),
  };
}

test("빠른 검사는 변경이 없으면 purge와 커넥터 설치를 건너뛰고 가벼운 단계를 한 번만 돈다", () => {
  const f = fixture();
  try {
    const { output, commands } = f.check("--no-ci");
    assert.ok(output.includes("purge-classification: 변경이 없어 건너뛴다."));
    assert.ok(!output.includes("검사하는 사이 파일이 바뀌어"));
    assert.equal(output.match(/^public-safe/gm)?.length, 1);
    assert.ok(
      !commands.some((command) => /^(gradlew test|bun install)/.test(command)),
    );
  } finally {
    f.close();
  }
});
test("purge 입력 셋은 있던 파일이든 새 파일이든 저마다 purge 검사만 고른다", () => {
  for (const name of inputs)
    for (const file of [name, added(name)])
      assert.deepEqual(fastPlan([file]).tests, ["purge-classification"], file);
});
test("커밋·stage·수정·새 파일·삭제된 purge 입력은 대상 테스트만 돌린다", () => {
  const f = fixture();
  try {
    // 어느 경로가 purge 입력인지는 위 테스트가 모두 본다. 여기서는 상태마다 실제 Git 으로 바뀐 파일을 찾는지 본다.
    for (const [index, state] of [
      "committed",
      "staged",
      "unstaged",
      "new",
      "deleted",
    ].entries()) {
      const name = inputs[index % inputs.length];
      f.git("reset", "--hard", "origin/main");
      const target = join(f.root, state === "new" ? added(name) : name);
      if (state === "deleted") unlinkSync(target);
      else writeFileSync(target, "changed");
      if (["committed", "staged"].includes(state)) f.git("add", name);
      if (state === "committed") f.git("commit", "-m", "change");
      const { output, commands } = f.check("--no-ci");
      assert.ok(output.includes("purge-classification"));
      assert.deepEqual(
        commands.filter((command) => command.startsWith("gradlew test")),
        ["gradlew test --tests *PurgeClassificationTest"],
        `${state} ${name}`,
      );
      assert.ok(!commands.some((command) => command.startsWith("bun install")));
      if (state === "new") unlinkSync(target);
    }
  } finally {
    f.close();
  }
});
test("비교 기준이 없으면 purge 검사를 보수적으로 돌린다", () => {
  const f = fixture();
  try {
    f.git("update-ref", "-d", "refs/remotes/origin/main");
    const { output, commands } = f.check("--no-ci");
    assert.ok(output.includes("비교 기준을 구할 수 없어"));
    assert.ok(
      commands.includes("gradlew test --tests *PurgeClassificationTest"),
    );
  } finally {
    f.close();
  }
});
test("전체 검사는 backend와 E2E 전에 커넥터를 설치한다", () => {
  const f = fixture();
  try {
    const { commands } = f.check("--skip-browser");
    const install = commands.indexOf(
      `bun install --frozen-lockfile --cwd ${join(f.root, "connectors/tossinvest")}`,
    );
    assert.ok(install >= 0 && install < commands.indexOf("gradlew test"));
    assert.ok(
      install <
        commands.findIndex((command) => command.includes("test/e2e/run.ts")),
    );
  } finally {
    f.close();
  }
});

test("--fast 는 CI 가 lint 를 돌릴 변경이면 저장소 전체 lint 를 돌고 실패를 드러낸다", () => {
  const f = fixture();
  try {
    const linted = () => {
      const { commands } = f.check("--fast");
      // pnpm 은 lint 앞에서 설치를 돌릴 수 있어 부르지 않는다.
      assert.ok(!commands.some((c) => c.startsWith("pnpm ")));
      return commands.some((c) => c.startsWith("oxlint"));
    };
    const probe = join(f.root, "scripts/ci/probe.test.ts");
    // 명령 대역과 의존성이 바뀐 파일로 보이면 경로와 상관없이 모든 검사를 고른다.
    writeFileSync(
      join(f.root, ".git/info/exclude"),
      "/bin/\n/backend/gradlew\nnode_modules/\n",
    );
    writeFileSync(probe, "검사 표본\n");
    // 의존성이 없으면 설치하지 않고 건너뛴 것을 알린다.
    const skipped = f.check("--fast");
    assert.match(skipped.output, /알림: web 의존성이 없어 lint 를 건너뛴다/);
    assert.ok(!skipped.commands.some((c) => c.startsWith("pnpm ")));

    const bin = join(f.root, "web/node_modules/.bin");
    mkdirSync(bin, { recursive: true });
    // 명령 대역처럼 부른 기록을 남기고, 저장소 root 가 아닌 곳에서 부르면 실패한다.
    writeFileSync(
      join(bin, "oxlint"),
      '#!/bin/sh\n[ -d scripts/ci ] || exit 1\necho oxlint >> "$COMMAND_LOG"\n',
      { mode: 0o755 },
    );
    assert.ok(linted(), "scripts/ci 의 테스트만 바뀌어도 돈다");
    unlinkSync(probe);
    mkdirSync(join(f.root, "docs"));
    writeFileSync(join(f.root, "docs/glossary.md"), "문서\n");
    assert.ok(!linted(), "CI 가 lint 를 돌리지 않을 변경이면 돌지 않는다");

    writeFileSync(probe, "검사 표본\n");
    writeFileSync(join(bin, "oxlint"), "#!/bin/sh\nexit 1\n");
    assert.throws(() => f.check("--fast"), /실패: lint/);
  } finally {
    f.close();
  }
});

test("--fast 는 백엔드의 타입 없는 Map 과 글자 비교 수를 기준과 견준다", () => {
  const f = fixture();
  try {
    assert.ok(
      f
        .check("--fast")
        .commands.includes(
          `node ${join(f.root, "scripts/checks/check-untyped-code.ts")} check`,
        ),
    );
  } finally {
    f.close();
  }
});

test("--fast 는 합치면서 충돌 없이 겹친 import 를 파일과 줄 번호로 알리고 실패한다", () => {
  const f = fixture();
  try {
    const name = "backend/core/src/main/java/demo/Merged.java";
    const target = join(f.root, name);
    const lines = ["package demo;", "", "import demo.A;", "import demo.D;"];
    const rest = ["import demo.G;", "import demo.K;"];
    const added = "import demo.Same;";
    const write = (...content: string[]) => {
      writeFileSync(target, [...content, "", "class Merged {}", ""].join("\n"));
      f.git("add", name);
    };
    mkdirSync(dirname(target), { recursive: true });
    f.git("checkout", "main");
    write(...lines, ...rest);
    f.git("commit", "-m", "파일");
    f.git("checkout", "-B", "topic");
    write(...lines.slice(0, 3), added, ...lines.slice(3), ...rest);
    f.git("commit", "-m", "브랜치가 앞쪽에 더한다");
    f.git("checkout", "main");
    write(...lines, ...rest, added);
    f.git("commit", "-m", "main 이 뒤쪽에 더한다");
    f.git("update-ref", "refs/remotes/origin/main", "HEAD");
    f.git("checkout", "topic");
    assert.match(f.check("--fast").output, /java-imports\s+통과/);

    f.git("merge", "--no-edit", "main");
    assert.throws(
      () => f.check("--fast"),
      (error: Error) => {
        assert.ok(
          error.message.includes(`${name}:8: ${added} (4번째 줄과 같다`),
          error.message,
        );
        assert.match(error.message, /실패: java-imports/);
        return true;
      },
    );

    // 지운 파일은 바뀐 목록에 있어도 읽지 않는다.
    unlinkSync(target);
    assert.match(f.check("--fast").output, /java-imports\s+통과/);
  } finally {
    f.close();
  }
});
