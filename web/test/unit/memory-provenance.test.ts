import assert from "node:assert/strict";
import test from "node:test";
import {
  provenanceHref,
  provenanceKinds,
  provenanceLabel,
} from "../../src/lib/memory-provenance.ts";

test("같은 종류는 한 번만 정해진 순서로 보이고 모르는 종류는 뺀다", () => {
  assert.deepEqual(
    provenanceKinds([
      { kind: "UNATTENDED", at: "2026-12-05T00:00:00Z" },
      { kind: "EXTERNAL", at: "2026-12-05T00:00:01Z" },
      { kind: "UNATTENDED", at: "2026-12-05T00:00:02Z" },
      { kind: "LATER" as never, at: "2026-12-05T00:00:03Z" },
    ]),
    ["EXTERNAL", "UNATTENDED"],
  );
  assert.deepEqual(provenanceKinds(undefined), []);
  assert.equal(provenanceLabel("CLEANUP"), "기억 정리에서 바뀜");
});

test("대화방은 대화 화면으로, 지난 대화는 실행 기록으로 열고 열 수 없으면 링크가 없다", () => {
  const at = "2026-12-05T00:00:00Z";
  assert.equal(
    provenanceHref({ kind: "EXTERNAL", at, conversationId: "abc" }),
    "/chat/abc",
  );
  assert.equal(
    provenanceHref({ kind: "EXTERNAL", at, executionId: 42 }),
    "/executions/42",
  );
  assert.equal(provenanceHref({ kind: "UNATTENDED", at }), null);
});
