import assert from "node:assert/strict";
import test from "node:test";
import { browserStatusView } from "../../packages/shared/src/lib/browser-api.ts";

test("실패한 브라우저는 켜다 실패한 것과 끄다 실패한 것을 나눠 보이고 오류 코드를 보이지 않는다", () => {
  assert.equal(
    browserStatusView("FAILED", "service_failed").label,
    "켜지 못했어요",
  );
  assert.equal(
    browserStatusView("FAILED", "stop_failed").label,
    "끄지 못했어요",
  );
  assert.equal(browserStatusView("FAILED", null).label, "켜지 못했어요");
  assert.equal(browserStatusView("RUNNING", null).label, "켜져 있어요");
});
