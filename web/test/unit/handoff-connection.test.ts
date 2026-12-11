import assert from "node:assert/strict";
import { test } from "node:test";
import { safeCardOAuthResult } from "../../packages/shared/src/lib/connection-oauth.ts";
import {
  cardTakesFields,
  cardUsesButton,
  safeConnectionCard,
} from "../../src/lib/handoff-connection.ts";

const field = {
  key: "github_token",
  label: "GitHub token",
  description: "프로필 저장소 하나만",
  secret: true,
  required: false,
  pattern: null,
  options: false,
  guideUrl: "https://example.com/tokens/new",
  guideText: "저장소 하나만 고른다",
};

const card = {
  connectorId: "career",
  connectorTitle: "커리어",
  status: "READY",
  saved: false,
  available: true,
  oauth: { provider: "github", ready: false, fields: ["github_token"] },
  fields: [field],
};

test("연결 카드 응답을 계약대로 읽고 연결 값 칸은 옮기지 않는다", () => {
  const read = safeConnectionCard({
    ...card,
    secretPrefixes: { github_token: "ghp_" },
  });
  assert.deepEqual(read, card);
  assert.equal(cardTakesFields(read!), true);
  assert.equal(cardUsesButton(read!), false);
  assert.equal(
    cardUsesButton({ ...read!, oauth: { ...read!.oauth!, ready: true } }),
    true,
  );
});

test("만드는 방법 주소는 https 만 받고, 아니면 링크와 글을 함께 버린다", () => {
  for (const guideUrl of [
    "http://example.com/tokens",
    "javascript:alert(1)",
    "https://u:p@example.com/",
  ]) {
    const read = safeConnectionCard({
      ...card,
      fields: [{ ...field, guideUrl }],
    });
    assert.equal(read?.fields[0].guideUrl, null, guideUrl);
    assert.equal(read?.fields[0].guideText, null, guideUrl);
  }
});

test("모양이 틀린 응답은 버리고, 선택지 칸이나 빈 칸이면 카드에서 받지 않는다", () => {
  assert.equal(safeConnectionCard({ ...card, saved: "yes" }), null);
  assert.equal(safeConnectionCard({ ...card, status: "GONE" }), null);
  assert.equal(
    safeConnectionCard({ ...card, fields: [{ ...field, key: "Bad Key" }] }),
    null,
  );
  const options = safeConnectionCard({
    ...card,
    fields: [{ ...field, options: true }],
  });
  assert.equal(cardTakesFields(options!), false);
  assert.equal(
    cardTakesFields(safeConnectionCard({ ...card, fields: [] })!),
    false,
  );
  assert.equal(
    cardTakesFields(safeConnectionCard({ ...card, available: false })!),
    false,
  );
});

test("단추 연결 창이 알리는 결과는 플러그인 번호와 결과만 읽는다", () => {
  assert.deepEqual(
    safeCardOAuthResult({
      connectorId: "career",
      outcome: "CONNECTED",
      reason: null,
      code: "secret",
    }),
    { connectorId: "career", outcome: "CONNECTED", reason: null },
  );
  assert.equal(
    safeCardOAuthResult({ connectorId: "../x", outcome: "CONNECTED" }),
    null,
  );
  assert.equal(
    safeCardOAuthResult({ connectorId: "career", outcome: "MAYBE" }),
    null,
  );
});
