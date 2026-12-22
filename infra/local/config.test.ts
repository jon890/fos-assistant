import assert from "node:assert/strict";
import { existsSync, mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "node:test";

import { claimSlotIndex, SOURCE_ROOT } from "./config.ts";

test("git 없이 쓰는 기준 root 는 infra/local 을 담은 저장소 root 다", () => {
  assert.ok(
    existsSync(join(SOURCE_ROOT, "infra/local/config.ts")),
    SOURCE_ROOT,
  );
  assert.ok(existsSync(join(SOURCE_ROOT, "AGENTS.md")), SOURCE_ROOT);
});

test("새 슬롯 번호는 Docker 에 남은 망과 대역이 겹치는 번호를 건너뛴다", (t) => {
  const root = mkdtempSync(join(tmpdir(), "slots-subnet-"));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  const used = () => [
    { network: "old-a", subnet: "10.247.74.0/24" },
    { network: "old-b", subnet: "10.247.75.0/24" },
    // 더 넓은 대역도 겹친다. 3번과 4번(76, 77)을 덮는다
    { network: "old-c", subnet: "10.247.76.0/23" },
    { network: "other", subnet: "172.18.0.0/16" },
  ];
  assert.equal(claimSlotIndex("a", root, used), 5);
});

test("이미 잡은 번호는 대역이 겹쳐도 바꾸지 않고, 자기 이름의 망은 겹침으로 보지 않는다", (t) => {
  const root = mkdtempSync(join(tmpdir(), "slots-own-"));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  const own = () => [{ network: "fos-local-a", subnet: "10.247.74.0/24" }];
  assert.equal(claimSlotIndex("a", root, own), 1);
  const other = () => [{ network: "x", subnet: "10.247.74.0/24" }];
  assert.equal(claimSlotIndex("a", root, other), 1);
});
