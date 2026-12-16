import assert from "node:assert/strict";
import test from "node:test";
import { connectionErrorMessage } from "../../packages/shared/src/lib/connection.ts";

const FALLBACK = connectionErrorMessage("NO_SUCH_CODE");

test("표에 있는 연결 오류 코드는 기본 문구와 다른 서로 다른 해요체 문구다", () => {
  // 문구 전체는 표가 갖는다. 여기서는 코드마다 따로 안내하는지만 본다.
  const codes = [
    "CONNECTOR_SINGLE_BINDING",
    "AGENT_SANDBOX_UNAVAILABLE",
    "CONNECTOR_INSTALL_MISMATCH",
    "CONNECTOR_TOOLS_UNVERIFIED",
    "CONNECTOR_APPLY_SCHEDULED",
    "SECRET_STORE_UNAVAILABLE",
  ];
  const texts = codes.map((code) => connectionErrorMessage(code));
  for (const [index, text] of texts.entries()) {
    assert.notEqual(text, FALLBACK, `${codes[index]} 가 표에 없다`);
    assert.match(
      text,
      /요\.$/,
      `${codes[index]} 문구가 해요체로 끝나지 않는다`,
    );
  }
  assert.equal(new Set(texts).size, texts.length);
  assert.match(connectionErrorMessage("SECRET_STORE_UNAVAILABLE"), /관리자/);
});

test("표에 없는 코드는 기본 문구다", () => {
  assert.ok(FALLBACK.length > 0);
  assert.equal(connectionErrorMessage(""), FALLBACK);
});
