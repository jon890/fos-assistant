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
import { join } from "node:path";
import test, { type TestContext } from "node:test";
import {
  INSTALLERS,
  parseToolVersions,
  type Run,
  setUp,
} from "./cloud-session-setup.ts";

const ROOT = join(import.meta.dirname, "../..");
const TOOLS = "pnpm 1.2.3\npython 3.99 # 까닭\n";

function sandbox(t: TestContext) {
  const dir = mkdtempSync(join(tmpdir(), "cloud-session-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const calls: string[] = [];
  const envFile = join(dir, "env.sh");
  const toolsDir = join(dir, "tools");
  const start = (remote: string | undefined, fail?: string) => {
    const run: Run = async (command) => {
      calls.push(command);
      if (command === fail) throw new Error(`${command}: 접속\n거절`);
      return "";
    };
    return setUp({
      env: { CLAUDE_CODE_REMOTE: remote, CLAUDE_ENV_FILE: envFile },
      run,
      toolVersions: TOOLS,
      toolsDir,
    });
  };
  return { dir, calls, envFile, toolsDir, start };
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
    "클라우드 세션 준비에서 설치하지 못한 도구: python 3.99(uv: 접속 거절)",
  );
  const env = readFileSync(envFile, "utf8");
  assert.match(env, /pnpm-1\.2\.3/);
  assert.doesNotMatch(env, /python/);
  calls.length = 0;
  assert.equal(await start("true"), null);
  assert.deepEqual(calls, ["uv"]);
});

test("내려받은 파일의 SHA-256 이 배포처의 값과 다르면 압축을 풀지 않는다", async (t) => {
  const { toolsDir } = sandbox(t);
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
    toolVersions: "nodejs 9.9.9",
    toolsDir,
  });
  assert.match(notice ?? "", /nodejs 9\.9\.9\(.*SHA-256 이 다르다\)/);
  assert.equal(commands.includes("tar"), false);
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
