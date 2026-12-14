import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test, { type TestContext } from "node:test";

const runner = join(import.meta.dirname, "../browser/run.ts");

function setup(t: TestContext, cli: string) {
  const root = mkdtempSync(join(tmpdir(), "browser-run-"));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  mkdirSync(join(root, "test/browser"), { recursive: true });
  mkdirSync(join(root, "node_modules/@playwright/test"), { recursive: true });
  writeFileSync(
    join(root, "test/browser/web-server.ts"),
    `
    if (process.argv[2] !== "--build-only") process.exit(2);
    console.log("build");
  `,
  );
  writeFileSync(join(root, "node_modules/@playwright/test/cli.js"), cli);
  return root;
}

test("전체 검사에서 한 폭이 실패해도 다른 폭의 결과를 기다리고 실패로 끝난다", (t) => {
  const root = setup(
    t,
    `
    if (process.env.BROWSER_LOCAL_BUILD !== "1") process.exit(2);
    const project = process.argv.at(-1);
    console.log(project);
    if (project === "--project=mobile") process.exit(1);
  `,
  );
  const result = spawnSync(process.execPath, [runner], {
    cwd: root,
    env: { CONTROL_PLANE_SMOKE_BUNDLE: root },
    encoding: "utf8",
  });
  assert.equal(result.status, 1, result.stderr);
  const [build, ...projects] = result.stdout.trim().split("\n");
  assert.equal(build, "build");
  assert.deepEqual(projects.sort(), ["--project=desktop", "--project=mobile"]);
});

test("shard 병렬 수가 1이면 빌드와 결과 수집을 기존 Playwright 실행에 맡긴다", (t) => {
  const root = setup(t, "console.log(process.argv.slice(-2).join(' '))");
  const args = ["--project=desktop", "--reporter=list,json,junit"];
  const result = spawnSync(process.execPath, [runner, ...args], {
    cwd: root,
    env: {
      BROWSER_SHARD: "1/2",
      BROWSER_SHARD_PARALLEL: "1",
      CONTROL_PLANE_SMOKE_BUNDLE: root,
    },
    encoding: "utf8",
  });
  assert.equal(result.status, 0, result.stderr);
  assert.equal(result.stdout.trim(), args.join(" "));
});

test("기본 두 묶음 중 하나가 실패해도 한 번 빌드하고 양쪽 결과를 합친 뒤 실패한다", (t) => {
  const root = setup(
    t,
    `
    const fs = require("node:fs");
    const files = ["a.spec.ts", "b.spec.ts"];
    const suites = files.map(file => ({file, specs: [{id: file, title: file, tests: [{projectName: "desktop", results: [{}]}]}]}));
    const save = data => fs.writeFileSync(process.env.PLAYWRIGHT_JSON_OUTPUT_FILE, JSON.stringify(data));
    if (process.argv.includes("--list")) {
      save({config: {rootDir: process.cwd()}, suites});
    } else if (process.argv.includes("merge-reports")) {
      const dir = process.argv[3];
      const merged = fs.readdirSync(dir).filter(name => name.endsWith(".zip"))
        .map(name => JSON.parse(fs.readFileSync(dir + "/" + name)));
      save({suites: merged});
      console.log(merged.map(suite => suite.file).sort().join(" "));
    } else {
      const pattern = new RegExp(process.argv.at(-1));
      const suite = suites.find(item => pattern.test(process.cwd() + "/" + item.file));
      fs.writeFileSync(process.env.PLAYWRIGHT_BLOB_OUTPUT_FILE, JSON.stringify(suite));
      if (suite.file === files[0]) process.exit(1);
    }
  `,
  );
  for (const file of ["a.spec.ts", "b.spec.ts"])
    writeFileSync(join(root, file), "test(");
  const result = spawnSync(
    process.execPath,
    [runner, "--project=desktop", "--reporter=list,json,junit"],
    {
      cwd: root,
      env: {
        CI: "true",
        BROWSER_SHARD: "1/2",
        CONTROL_PLANE_SMOKE_BUNDLE: root,
      },
      encoding: "utf8",
    },
  );
  assert.equal(result.status, 1, result.stderr);
  assert.match(result.stdout, /^build\na\.spec\.ts b\.spec\.ts\n.*대조 완료/);
});
