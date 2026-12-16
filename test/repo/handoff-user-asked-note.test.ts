/**
 * 사용자가 넘기라고 해서 넘긴 카드는 새 종류 없이 넘기기 한 줄(`note`)의 정해 둔 글로 알아본다
 * (docs/features/browser/agent-browser/design.md 의 「사람에게 화면 넘기기」). 서버가 적는 글과 웹이 알아보는 글이 다르면
 * 카드가 사용자 요청을 알아보지 못하고 그 글을 "비서의 설명" 으로 보인다.
 */
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";
import { USER_ASKED_NOTE } from "../../web/src/lib/handoff.ts";

const ROOT = join(import.meta.dirname, "..", "..");
const APPROVALS =
  "backend/core/src/main/java/com/bifos/assistant/connector/action/application/ControlPlaneApprovals.java";

test("서버가 사용자 요청 넘기기에 적는 한 줄과 웹이 알아보는 한 줄이 같다", () => {
  const source = readFileSync(join(ROOT, APPROVALS), "utf8");
  const found = /String USER_ASKED_NOTE = "([^"]*)";/.exec(source);
  assert.ok(found, `${APPROVALS} 에 USER_ASKED_NOTE 가 없다`);
  assert.equal(found[1], USER_ASKED_NOTE);
});
