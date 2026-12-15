import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";

const runner = join(import.meta.dirname, "../browser/run.ts");

test("전체 검사에서 한 폭이 실패해도 다른 폭의 결과를 기다리고 실패로 끝난다", (t) => {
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
  writeFileSync(
    join(root, "node_modules/@playwright/test/cli.js"),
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
