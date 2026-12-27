import assert from "node:assert/strict";
import { mkdtempSync, readFileSync, readdirSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "node:test";

import "../shared/test-slot.ts";
import { restRemoved, writeBundles } from "./quality-bundles.ts";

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

test("앞서 준비한 묶음과 문항이 사라지면 쉬는 것으로 남기고, 되살아나면 다시 돈다", () => {
  const text = (...ids: string[]) =>
    JSON.stringify({ id: "demo", questions: ids.map((id) => ({ id })) });
  const old = restRemoved(
    new Map(),
    new Map([
      ["demo.json", text("a", "b")],
      ["gone.json", text("x")],
    ]),
  );
  const next = restRemoved(old, new Map([["demo.json", text("a", "c")]]));
  assert.deepEqual(next.get("demo.json")!.questions, [
    { id: "a" },
    { id: "c" },
    { id: "b", resting: true },
  ]);
  assert.deepEqual(next.get("gone.json"), {
    id: "demo",
    resting: true,
    questions: [{ id: "x", resting: true }],
  });
  assert.deepEqual(
    restRemoved(next, new Map([["demo.json", text("a", "b")]])).get(
      "demo.json",
    )!.questions,
    [{ id: "a" }, { id: "b" }, { id: "c", resting: true }],
  );
});

test("사라진 문항이 쉬어도 바뀐 묶음을 견주는 값은 그대로다", () => {
  const dir = join(mkdtempSync(join(tmpdir(), "quality-bundles-")), "bundles");
  const hash = writeBundles(dir, 100);
  writeFileSync(
    join(dir, "gone.json"),
    JSON.stringify({ id: "gone", questions: [{ id: "x" }] }),
  );
  assert.equal(writeBundles(dir, 200), hash);
  assert.deepEqual(JSON.parse(readFileSync(join(dir, "gone.json"), "utf8")), {
    id: "gone",
    resting: true,
    rev: 200,
    questions: [{ id: "x", resting: true, rev: 200 }],
  });
});
