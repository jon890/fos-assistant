// 로컬 검사 실행 순서와 purge 변경 감지를 임시 checkout에서 확인한다.
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import {
  chmodSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  unlinkSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import test from "node:test";

const repo = fileURLToPath(new URL("../../", import.meta.url));
const inputs = [
  "backend/core/src/main/resources/db/migration/probe.sql",
  "backend/core/src/main/java/db/migration/Probe.java",
  "backend/core/src/testFixtures/resources/purge/tables.tsv",
];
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
  for (const file of [
    "check-local.ts",
    "check-local-actions.ts",
    "check-local-run.ts",
    "check-local-select.ts",
  ]) {
    const script = join("scripts/dev", file);
    put(script, readFileSync(join(repo, script), "utf8"));
  }
  put(
    "scripts/lib/gradle-java.ts",
    readFileSync(join(repo, "scripts/lib/gradle-java.ts"), "utf8"),
  );
  // gradlew 대역에 넘길 Java 다. 이 머신에 설치한 JDK 에 기대지 않는다.
  put(".tool-versions", "java temurin-25.0.0\n");
  put("jdk/bin/javac", "");
  put("jdk/release", 'JAVA_VERSION="25"\n');
  put(
    "scripts/ci/ci-paths.mjs",
    readFileSync(join(repo, "scripts/ci/ci-paths.mjs"), "utf8"),
  );
  // 비교 기준이 없으면 인자 카탈로그 단계가 대시보드 plugin 의 테스트 폴더를 대상으로 python3 를 부른다.
  put("hermes/plugins/dashboard-profile-api/tests/.keep", "");
  mkdirSync(join(root, "browser-image"));
  for (const name of inputs) put(name, "baseline");
  for (const name of [
    "check-public-safe",
    "quality",
    "check-mysql-migration",
    "check-connectors",
    "check-plugin-versions",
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
  git("add", ".");
  git("commit", "-m", "baseline");
  git("update-ref", "refs/remotes/origin/main", "HEAD");
  git("checkout", "-b", "topic");
  const stub = `#!${process.execPath}\nconst fs=require('node:fs'),p=require('node:path');\nfs.appendFileSync(process.env.COMMAND_LOG,p.basename(process.argv[1])+' '+process.argv.slice(2).filter((a)=>!a.startsWith('-Dorg.gradle.java.home=')).join(' ')+'\\n');\nif(p.basename(process.argv[1])==='node'&&process.argv.includes('-p'))console.log('24.0.0');\n`;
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
test("커밋·stage·수정·새 파일·삭제된 purge 입력은 대상 테스트만 돌린다", () => {
  const f = fixture();
  try {
    for (const name of inputs)
      for (const state of [
        "committed",
        "staged",
        "unstaged",
        "new",
        "deleted",
      ]) {
        f.git("reset", "--hard", "origin/main");
        const target = join(
          f.root,
          state === "new"
            ? join(dirname(name), `new-${name.split("/").at(-1)}`)
            : name,
        );
        if (state === "deleted") unlinkSync(target);
        else writeFileSync(target, "changed");
        if (["committed", "staged"].includes(state)) f.git("add", name);
        if (state === "committed") f.git("commit", "-m", "change");
        const { output, commands } = f.check("--no-ci");
        assert.ok(output.includes("purge-classification"));
        assert.deepEqual(
          commands.filter((command) => command.startsWith("gradlew test")),
          ["gradlew test --tests *PurgeClassificationTest"],
        );
        assert.ok(
          !commands.some((command) => command.startsWith("bun install")),
        );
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
