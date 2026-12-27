import assert from "node:assert/strict";
import { test } from "node:test";
import {
  hiddenSavedLabels,
  identityPatch,
  type MyIdentity,
} from "../../src/lib/my-identity.ts";

test("본인 정보 양식은 적은 칸만 보내고 비운 칸은 빼서 저장한 값을 지우지 않는다", () => {
  const form = new FormData();
  form.set("name", " 김합성 ");
  form.set("birth", "  ");
  form.set("carrier", "");
  form.set("gender", "");
  form.set("unknown", "보내지 않는 칸");
  assert.deepEqual(identityPatch(form), { name: "김합성" });
  form.set("gender", "FEMALE");
  assert.deepEqual(identityPatch(form), { name: "김합성", gender: "FEMALE" });
});

test("값을 보이지 않는 칸은 저장된 것만 이름으로 알린다", () => {
  const identity: MyIdentity = {
    available: true,
    enabled: true,
    name: "김합성",
    phoneLast4: "5678",
    app: "가짜톡",
    saved: ["NAME", "BIRTH", "GENDER", "PHONE", "CARRIER", "APP"],
    savedAt: "2026-12-01T00:00:00Z",
    lastUsedAt: null,
  };
  assert.deepEqual(hiddenSavedLabels(identity), ["생년월일", "성별", "통신사"]);
});
