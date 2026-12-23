import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import {
  copyFileSync,
  mkdirSync,
  mkdtempSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";

test("공개 정보 검사는 Git에 추가한 공용 playbook 이력 사본도 검사한다", (t) => {
  const repo = mkdtempSync(join(tmpdir(), "public-playbook-history-"));
  t.after(() => rmSync(repo, { recursive: true, force: true }));
  const checks = join(repo, "scripts/checks");
  const site = join(repo, "playbook-history/example-org");
  mkdirSync(checks, { recursive: true });
  mkdirSync(site, { recursive: true });
  const script = join(checks, "check-public-safe.ts");
  copyFileSync(join(import.meta.dirname, "check-public-safe.ts"), script);
  const denylist = join(repo, "denylist.txt");
  const file = "playbook-history/example-org/PLAYBOOK.md";
  writeFileSync(denylist, "fixture-only-node\n");
  writeFileSync(join(repo, file), "# 요령\nfixture-only-node\n");
  execFileSync("git", ["init", "-q"], { cwd: repo });
  execFileSync("git", ["add", "--", file], { cwd: repo });
  const result = spawnSync(process.execPath, [script], {
    cwd: repo,
    env: { ...process.env, PUBLIC_REPO_DENYLIST: denylist },
    encoding: "utf8",
  });
  assert.equal(result.status, 1);
  assert.ok(result.stdout.includes(file));
});
