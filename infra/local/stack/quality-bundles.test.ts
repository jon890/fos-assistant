import assert from "node:assert/strict";
import { mkdtempSync, readFileSync, readdirSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "node:test";

import "../shared/test-slot.ts";
import { writeBundles } from "./quality-bundles.ts";

test("슬롯의 묶음과 문항마다 준비한 때의 rev 를 적고, 바뀐 묶음을 견주는 값은 rev 가 달라도 같다", () => {
  const dir = join(mkdtempSync(join(tmpdir(), "quality-bundles-")), "bundles");
  const hash = writeBundles(dir, 100);
  const files = readdirSync(dir);
  assert.ok(files.length > 0);
  for (const file of files) {
    const bundle = JSON.parse(readFileSync(join(dir, file), "utf8")) as {
      rev: number;
      questions: { rev: number }[];
    };
    assert.equal(bundle.rev, 100, file);
    assert.ok(
      bundle.questions.every(({ rev }) => rev === 100),
      file,
    );
  }
  assert.equal(writeBundles(dir, 200), hash);
});
