import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import { approvalArgs } from "../../src/lib/connector-action.ts";

/**
 * 완료한 일의 승인 묶음 대상 이름(backend `ApprovalItemLabel`)과 대화의 묶음 카드 이름(`approval-group.tsx` 의 `itemLabel`)이 같은 사례
 * 표를 맞히는지 본다. 표는 두 모듈이 함께 읽는다.
 */
type Case = { name: string; args: string | null; label: string | null };

const cases = (
  JSON.parse(
    readFileSync(
      new URL(
        "../../../test/fixtures/approval-item-label.json",
        import.meta.url,
      ),
      "utf8",
    ),
  ) as { cases: Case[] }
).cases;

test("묶음 카드의 첫 인자 값이 사례 표의 이름과 같다", () => {
  assert.ok(cases.length > 0);
  for (const row of cases) {
    const first =
      approvalArgs(row.args)?.rows.find((item) => item.core)?.value ?? null;
    assert.equal(first, row.label, row.name);
  }
});
