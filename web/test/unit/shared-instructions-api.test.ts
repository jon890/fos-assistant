import assert from "node:assert/strict";
import test from "node:test";
import {
  SECTION_KEY,
  savedByLabel,
  scopeLabel,
  sectionDescription,
  stateLabel,
} from "../../packages/admin/src/lib/shared-instructions-api.ts";

test("넣는 실행은 스펙 REQ8 의 세 문구로 보인다", () => {
  assert.equal(
    scopeLabel(["CONVERSATION", "SCHEDULED", "PROACTIVE"]),
    "모든 실행",
  );
  assert.equal(scopeLabel(["CONVERSATION"]), "대화 실행");
  assert.equal(
    scopeLabel(["CONVERSATION", "SCHEDULED"]),
    "대화와 예약 작업 실행",
  );
});

test("상태는 기본값, 고침, 기본값이 바뀜으로 보인다", () => {
  assert.equal(stateLabel("DEFAULT"), "기본값");
  assert.equal(stateLabel("MODIFIED"), "고침");
  assert.equal(stateLabel("DEFAULT_CHANGED"), "기본값이 바뀜");
});

test("절 화면의 설명은 고친 글이 그룹에 적용되는지 모두에게 적용되는지 알린다", () => {
  assert.equal(
    sectionDescription("SERVICE_CONCEPTS", ["CONVERSATION"]),
    "대화 실행에 들어가요. 고치면 이 그룹에 적용돼요.",
  );
  assert.equal(
    sectionDescription("CONNECTED_FACTS", ["CONVERSATION"]),
    "대화 실행에 들어가요. 고치면 이 그룹만이 아니라 모두에게 적용돼요.",
  );
});

test("마지막으로 고친 사람은 배포, 지운 사용자, 고친 적 없음을 나눈다", () => {
  const at = "2026-12-04T01:00:00Z";
  assert.equal(savedByLabel("관리자", at, null), "관리자");
  assert.equal(savedByLabel(null, at, null), "지운 사용자");
  assert.equal(
    savedByLabel(null, at, "DEFAULT_CAUGHT_UP"),
    "배포로 기본값과 같아짐",
  );
  assert.equal(savedByLabel(null, at, "SEED"), "첫 채우기");
  assert.equal(savedByLabel(null, at, "CHANGE"), "배포로 바뀜");
  assert.equal(savedByLabel(null, null, null), "-");
});

test("절 열쇠는 대문자와 밑줄만 받는다", () => {
  assert.ok(SECTION_KEY.test("SERVICE_CONCEPTS"));
  for (const key of ["../x", "service_concepts", "", "A".repeat(33)]) {
    assert.ok(!SECTION_KEY.test(key), key);
  }
});
