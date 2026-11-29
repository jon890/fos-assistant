import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdtempSync, rmSync, symlinkSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import { trackedWorktreeFiles } from "./worktree-files.ts";

test("추적 파일 중 스테이징하지 않고 지운 파일을 건너뛴다", () => {
  const root = mkdtempSync(join(tmpdir(), "tracked-worktree-"));
  try {
    execFileSync("git", ["init", "--quiet"], { cwd: root });
    const deleted = "지운 파일.ts";
    const kept = "남은 파일.ts";
    for (const file of [deleted, kept]) writeFileSync(join(root, file), "");
    symlinkSync(kept, join(root, "link.ts"));
    execFileSync("git", ["add", "."], { cwd: root });
    rmSync(join(root, deleted));
    writeFileSync(join(root, "untracked.ts"), "");

    assert.deepEqual(trackedWorktreeFiles(root, ["*.ts"]), ["link.ts", kept]);
    assert.deepEqual(trackedWorktreeFiles(root, [], true), [kept]);
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
});
