/**
 * 플러그인 스킬이 없어진 기억 도구 인자를 시키지 않는지 본다(ADR-20261204 / memory-auto-save).
 *
 * 기억 도구의 제안만 모드(`propose_only`)는 없어졌다. 도구는 그 인자를 받고 버리므로, 스킬이 그 인자로 "확인 뒤 저장" 을 기대하면 묻지 않고 바로 저장된다.
 * 저장 전에 사용자 확인이 필요한 스킬은 결과에 저장할 내용을 적고 비서가 선택 카드로 묻게 한다.
 */
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";
import { trackedWorktreeFiles } from "./worktree-files.ts";

const ROOT = join(import.meta.dirname, "../..");

test("플러그인 스킬은 없어진 기억 도구 인자 propose_only 를 쓰지 않는다", () => {
  const skills = trackedWorktreeFiles(ROOT, ["connectors"]).filter((file) =>
    /^connectors\/[^/]+\/skills\/.+\.md$/.test(file),
  );
  assert.ok(skills.length > 0, "플러그인 스킬 문서를 찾지 못했다");
  const offending = skills.filter((file) =>
    readFileSync(join(ROOT, file), "utf8").includes("propose_only"),
  );
  assert.deepEqual(offending, []);
});
