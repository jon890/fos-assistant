// 리뷰 기준 문서와 리뷰 게시 코드가 같은 등급 표시를 쓰는지 본다. 문서만 바꾼 PR 에서도 돌도록 여기에 둔다.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import { BADGES, SEVERITIES } from "../../scripts/pr/review-report.ts";

test("리뷰 게시 코드의 등급 표시는 리뷰 기준 문서가 정한 것과 같다", () => {
  const guide = readFileSync(
    new URL("../../docs/code-review.md", import.meta.url),
    "utf8",
  );
  const badges = SEVERITIES.map((grade) => `\`${BADGES[grade]}\``).join(", ");
  assert.ok(guide.includes(`표시는 ${badges} 이다.`), badges);
});
