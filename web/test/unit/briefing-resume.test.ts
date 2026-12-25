import assert from "node:assert/strict";
import test from "node:test";
import { resumeNotice } from "../../src/lib/briefing-resume.ts";

test("이미 풀린 일은 결과마다 정한 문구이고, 카드로 가거나 다시 시켰거나 모르는 결과는 문구가 없다", () => {
  assert.equal(resumeNotice("ALREADY_RUNNING"), "이미 이어 가고 있어요");
  assert.equal(resumeNotice("STOPPED"), "그만둔 일이에요");
  assert.equal(resumeNotice("FINISHED"), "이미 끝난 일이에요");
  assert.equal(
    resumeNotice("REQUEST_GONE"),
    "처음 부탁한 메시지가 없어 이어서 하지 못해요. 무엇을 할지 대화에 다시 말해 주세요",
  );
  assert.equal(resumeNotice("LIVE"), null);
  assert.equal(resumeNotice("RESUMED"), null);
  assert.equal(resumeNotice("SOMETHING_NEW"), null);
});
