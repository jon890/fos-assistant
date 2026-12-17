import assert from "node:assert/strict";
import { existsSync } from "node:fs";
import { join } from "node:path";
import { test } from "node:test";

import { SOURCE_ROOT } from "./config.ts";

test("git 없이 쓰는 기준 root 는 infra/local 을 담은 저장소 root 다", () => {
  assert.ok(
    existsSync(join(SOURCE_ROOT, "infra/local/config.ts")),
    SOURCE_ROOT,
  );
  assert.ok(existsSync(join(SOURCE_ROOT, "AGENTS.md")), SOURCE_ROOT);
});
