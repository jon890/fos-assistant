import assert from "node:assert/strict";
import test from "node:test";
import {
  describeAdminError,
  describeError,
} from "../../packages/shared/src/components/error-message.ts";

test("일반 사용자에게는 서버 원문 대신 할 일을 알리는 해요체 문구를 보인다", () => {
  // 문구 전체는 표가 갖는다. 여기서는 표에 있는 코드가 원문을 숨기고 해요체로 답하는지만 본다.
  const codes = [
    "HERMES_PROFILE_KEY_MISSING",
    "HERMES_UNAVAILABLE",
    "SKILL_COMMAND_UNKNOWN",
    "ACCESS_REVOKED",
    "MEMORY_DOCUMENT_EXISTS",
    "MEMORY_REVISION_CONFLICT",
    "MEMORY_ENCRYPTION_UNAVAILABLE",
    "USER_BUSY",
    "DELIVERY_NOT_FOUND",
    "DELIVERY_NOT_RETRYABLE",
    "FOLLOW_UP_STATE_CONFLICT",
    "PAYMENT_WORK_ENDED",
    "PAYMENT_WORK_WAITING",
    "AGENT_SANDBOX_UNAVAILABLE",
    "AGENT_SKILL_REQUESTS_SECRETS",
    "MODEL_NOT_CONFIGURED",
    "BROWSER_UNAVAILABLE",
    "SHARED_QUOTA_EXHAUSTED",
  ];
  const raw = "server raw message";
  for (const code of codes) {
    const text = describeError(code, raw);
    assert.notEqual(text, raw, `${code} 가 서버 원문을 그대로 보인다`);
    assert.doesNotMatch(text, /[A-Za-z]/, `${code} 문구에 영어가 남았다`);
    assert.match(text, /요\.?$/, `${code} 문구가 해요체로 끝나지 않는다`);
  }
  assert.match(describeError("ACCESS_REVOKED", raw), /관리자/);
  assert.match(describeError("USER_BUSY", raw), /다시 보내/);
});

test("채운 모델 단계가 없으면 다른 모델을 고르라고 하지 않고 관리자가 채워야 한다고 알린다", () => {
  const text = describeError("MODEL_NOT_CONFIGURED", "x");
  assert.match(text, /관리자가 모델 설정에서 단계를 채우면/);
  assert.doesNotMatch(text, /다른 모델/);
});

test("관리 화면에는 profile과 연결 실패 원인을 구분해 알린다", () => {
  assert.match(
    describeAdminError("PERSON_PROFILE_TAKEN", "원본 오류"),
    /profile 이름/,
  );
  assert.match(
    describeAdminError("HERMES_PROFILE_EXISTS", "원본 오류"),
    /Hermes profile/,
  );
  assert.match(
    describeAdminError("HERMES_PROFILE_KEY_MISSING", "원본 오류"),
    /API key/,
  );
  assert.match(
    describeAdminError("HERMES_UNAVAILABLE", "원본 오류"),
    /Hermes 런타임/,
  );
});

test("구독 토큰을 넣다 거절되면 형식, 저장할 수 없음, 넣을 수 없음을 해요체로 알린다", () => {
  assert.match(
    describeError("SUBSCRIPTION_TOKEN_FORMAT", "x"),
    /^토큰 형식이 맞지 않아요/,
  );
  assert.match(
    describeError("SUBSCRIPTION_TOKEN_UNSTORABLE", "x"),
    /^지금은 토큰을 저장할 수 없어요/,
  );
  assert.match(
    describeError("SUBSCRIPTION_NOT_OFFERED", "x"),
    /^이 구독은 지금 넣을 수 없어요/,
  );
});
