import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import {
  chmodSync,
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import test, { type TestContext } from "node:test";
import {
  failureReason,
  INSTALLERS,
  LIBRARY_INPUTS,
  parseToolVersions,
  type Run,
  setUp,
} from "./cloud-session-setup.ts";

const ROOT = join(import.meta.dirname, "../..");
const TOOLS = "pnpm 1.2.3\npython 3.99 # 까닭\n";
const JAVA = "temurin-25.0.1+8.0.LTS";

function sandbox(t: TestContext) {
  const dir = mkdtempSync(join(tmpdir(), "cloud-session-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const calls: string[] = [];
  const envFile = join(dir, "env.sh");
  const toolsDir = join(dir, "tools");
  const gradleHome = join(dir, "gradle");
  const root = join(dir, "repo");
  for (const file of LIBRARY_INPUTS) {
    mkdirSync(dirname(join(root, file)), { recursive: true });
    writeFileSync(join(root, file), "");
  }
  writeFileSync(join(root, ".tool-versions"), TOOLS);
  const start = (remote: string | undefined, fail?: string) => {
    const run: Run = async (command) => {
      calls.push(command);
      if (command === fail) throw new Error(`${command}: 접속\n거절`);
      return "";
    };
    return setUp({
      env: { CLAUDE_CODE_REMOTE: remote, CLAUDE_ENV_FILE: envFile },
      run,
      root,
      toolsDir,
      gradleHome,
    });
  };
  /** Java 는 이미 설치된 것으로 두고, Gradle 을 부를 때마다 answers 의 다음 답을 준다. */
  const startWithJava = async (answers: (string | Error)[]) => {
    writeFileSync(join(root, ".tool-versions"), `java ${JAVA}\n`);
    const java = join(toolsDir, `java-${JAVA}`);
    mkdirSync(java, { recursive: true });
    writeFileSync(join(java, ".installed"), "");
    let count = 0;
    const notice = await setUp({
      env: { CLAUDE_CODE_REMOTE: "true", PATH: "/usr/bin" },
      run: async (command, _args, env) => {
        assert.equal(command, join(root, "backend/gradlew"));
        assert.equal(env?.JAVA_HOME, java);
        const answer = answers[count++];
        if (answer instanceof Error) throw answer;
        return answer ?? "";
      },
      root,
      toolsDir,
      gradleHome,
    });
    return { notice, count };
  };
  return {
    dir,
    root,
    calls,
    envFile,
    toolsDir,
    gradleHome,
    start,
    startWithJava,
  };
}

function sessionStartCommand(): string {
  const settings = JSON.parse(
    readFileSync(join(ROOT, ".claude/settings.json"), "utf8"),
  );
  return settings.hooks.SessionStart[0].hooks[0].command;
}

test("클라우드 세션이 아니면 명령을 실행하지 않고 파일도 만들지 않는다", async (t) => {
  const { calls, envFile, toolsDir, start } = sandbox(t);
  for (const remote of [undefined, "", "false", "1"])
    assert.equal(await start(remote), null);
  assert.deepEqual(calls, []);
  assert.equal(existsSync(envFile), false);
  assert.equal(existsSync(toolsDir), false);
});

test("settings.json 의 훅은 클라우드 세션일 때만 Node 를 부른다", (t) => {
  const { dir } = sandbox(t);
  const bin = join(dir, "bin");
  const called = join(dir, "called");
  mkdirSync(bin);
  writeFileSync(join(bin, "node"), `#!/bin/sh\necho "$@" >> "${called}"\n`);
  chmodSync(join(bin, "node"), 0o755);
  const fire = (remote: Record<string, string>) =>
    execFileSync("/bin/sh", ["-c", sessionStartCommand()], {
      env: {
        PATH: `${bin}:/usr/bin:/bin`,
        CLAUDE_PROJECT_DIR: ROOT,
        ...remote,
      },
    });
  fire({});
  fire({ CLAUDE_CODE_REMOTE: "false" });
  assert.equal(existsSync(called), false);
  fire({ CLAUDE_CODE_REMOTE: "true" });
  assert.match(readFileSync(called, "utf8"), /cloud-session-setup\.ts/);
});

test("설치한 도구의 경로를 CLAUDE_ENV_FILE 로 전하고, 다시 시작하면 또 받지 않는다", async (t) => {
  const { calls, envFile, toolsDir, start } = sandbox(t);
  assert.equal(await start("true"), null);
  assert.deepEqual(calls.sort(), ["npm", "uv"]);
  assert.equal(
    readFileSync(envFile, "utf8"),
    `export PATH="${toolsDir}/pnpm-1.2.3/bin:${toolsDir}/python-3.99/venv/bin:$PATH"\n`,
  );
  assert.equal(await start("true"), null);
  assert.equal(calls.length, 2);
});

test("도구 하나가 실패하면 한 줄로 알리고, 나머지는 설치하며, 다음에 다시 받는다", async (t) => {
  const { calls, envFile, start } = sandbox(t);
  assert.equal(
    await start("true", "uv"),
    "클라우드 세션 준비에서 받지 못한 것: python 3.99(uv: 접속 거절)",
  );
  const env = readFileSync(envFile, "utf8");
  assert.match(env, /pnpm-1\.2\.3/);
  assert.doesNotMatch(env, /python/);
  calls.length = 0;
  assert.equal(await start("true"), null);
  assert.deepEqual(calls, ["uv"]);
});

test("내려받은 파일의 SHA-256 이 배포처의 값과 다르면 압축을 풀지 않는다", async (t) => {
  const { root, toolsDir, gradleHome } = sandbox(t);
  writeFileSync(join(root, ".tool-versions"), "nodejs 9.9.9");
  const commands: string[] = [];
  const run: Run = async (command, args) => {
    commands.push(command);
    const output = args.indexOf("--output");
    if (output >= 0) writeFileSync(args[output + 1]!, "바뀐 파일");
    return `${"0".repeat(64)}  node-v9.9.9-linux-x64.tar.gz\n`;
  };
  const notice = await setUp({
    env: { CLAUDE_CODE_REMOTE: "true" },
    run,
    root,
    toolsDir,
    gradleHome,
  });
  assert.match(notice ?? "", /nodejs 9\.9\.9\(.*SHA-256 이 다르다\)/);
  assert.equal(commands.includes("tar"), false);
});

test("서버 라이브러리 받기가 끊기면 다시 받고, 다 받은 뒤에는 Gradle 을 부르지 않는다", async (t) => {
  const { root, startWithJava } = sandbox(t);
  assert.deepEqual(
    await startWithJava([new Error("끊김"), new Error("끊김"), ""]),
    { notice: null, count: 3 },
  );
  assert.deepEqual(await startWithJava([]), { notice: null, count: 0 });
  writeFileSync(join(root, "backend/gradle/libs.versions.toml"), "바뀜");
  assert.deepEqual(await startWithJava([""]), { notice: null, count: 1 });
});

test("라이브러리를 받기 전에 플러그인과 프로젝트의 저장소 맨 앞에 Maven 미러를 둔다", async (t) => {
  const { gradleHome, start, startWithJava } = sandbox(t);
  const script = join(gradleHome, "init.d/fos-assistant-maven-mirror.gradle");
  await start("true");
  assert.equal(existsSync(script), false);
  await startWithJava([""]);
  const text = readFileSync(script, "utf8");
  assert.equal(text.match(/maven-central\.storage-download/g)?.length, 2);
  assert.match(text, /maven \{.*\}\n\s+gradlePluginPortal\(\)/);
});

test("정한 횟수를 다 써도 라이브러리를 못 받으면 원인을 한 줄로 알린다", async (t) => {
  const { startWithJava } = sandbox(t);
  const failure = new Error("gradlew: org.x:a:1.0");
  assert.deepEqual(await startWithJava([failure, failure, failure, ""]), {
    notice:
      "클라우드 세션 준비에서 받지 못한 것: 서버 라이브러리(gradlew: org.x:a:1.0)",
    count: 3,
  });
});

/** Gradle 이 실패할 때 표준 오류에 내는 모양이다. 안내의 줄도 원인처럼 "> " 로 시작한다. */
const gradleFailure = (cause: string) => `
FAILURE: Build failed with an exception.

* What went wrong:
${cause}

* Try:
> Run with --stacktrace option to get the stack trace.
> Get more help at https://help.gradle.org.

BUILD FAILED in 1s
`;

test("Gradle 이 실패하면 안내 문구가 아니라 원인을 알린다", () => {
  assert.equal(
    failureReason(
      gradleFailure(
        "A problem occurred configuring root project 'backend'.\n> Could not GET 'https://plugins.example/a.pom'.\n   > Connect to 127.0.0.1:9 failed: Connection refused",
      ),
    ),
    "Connect to 127.0.0.1:9 failed: Connection refused",
  );
  // 접속을 막고 실제로 받은 출력이다. 원인 구간에 "> " 줄이 없다.
  assert.equal(
    failureReason(
      gradleFailure(
        "Plugin [id: 'org.x.boot', version: '4.0', apply: false] was not found in any of the following sources:\n\n- Plugin Repositories (could not resolve plugin artifact 'org.x.boot:org.x.boot.gradle.plugin:4.0')\n  Searched in the following repositories:\n    Gradle Central Plugin Repository",
      ),
    ),
    "Plugin [id: 'org.x.boot', version: '4.0', apply: false] was not found in any of the following sources:",
  );
});

test("Gradle 이 라이브러리를 받지 못하면 모든 실패에서 좌표를 모아 알린다", () => {
  const missing = (project: string, library: string) =>
    gradleFailure(
      `Execution failed for task ':${project}:resolveCiDependencies'.\n> Could not resolve all files for configuration ':${project}:testRuntimeClasspath'.\n   > Could not download a.jar (${library})\n      > Connection refused`,
    );
  assert.equal(
    failureReason(
      missing("core", "org.x:b:2.0") +
        missing("app", "org.x:a:1.0") +
        missing("admin", "org.x:b:2.0"),
    ),
    "org.x:a:1.0, org.x:b:2.0",
  );
});

test("Gradle wrapper 나 다른 명령이 실패하면 스택이 아니라 오류 줄을 알린다", () => {
  assert.equal(
    failureReason(
      'Exception in thread "main" java.net.ConnectException: Connection refused\n\tat a.B.c(B.java:1)\n',
    ),
    'Exception in thread "main" java.net.ConnectException: Connection refused',
  );
  assert.equal(failureReason("curl: (22) 403\n"), "curl: (22) 403");
  assert.equal(failureReason(""), "");
});
test(".tool-versions 의 도구마다 설치 방법이 있다", () => {
  const names = parseToolVersions(
    readFileSync(join(ROOT, ".tool-versions"), "utf8"),
  ).map(([name]) => name);
  assert.ok(names.length > 0);
  assert.deepEqual(
    names.filter((name) => !INSTALLERS[name]),
    [],
  );
});
