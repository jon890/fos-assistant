import assert from "node:assert/strict";
import test from "node:test";
import { browserStatusView } from "../../packages/shared/src/lib/browser-api.ts";

test("서비스가 거듭 죽어 꺼진 브라우저와 끄다 실패한 브라우저를 다른 말로 보인다", () => {
  assert.equal(
    browserStatusView("FAILED", "service_failed").label,
    "켜지 못했어요",
  );
  assert.equal(
    browserStatusView("FAILED", "stop_failed").label,
    "끄지 못했어요",
  );
});
