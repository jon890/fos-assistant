import assert from "node:assert/strict";
import test from "node:test";
import {
  browserCanStart,
  browserFailureNote,
  browserStatusView,
} from "../../packages/shared/src/lib/browser-api.ts";

test("서비스가 거듭 죽어 꺼진 브라우저는 켜기를 두고 까닭을 문장으로 보인다", () => {
  assert.equal(browserCanStart("FAILED"), true);
  assert.equal(
    browserFailureNote("FAILED", "service_failed"),
    "브라우저 서비스가 여러 번 멈춰 꺼졌어요. 다시 켜 주세요.",
  );
  assert.equal(
    browserStatusView("FAILED", "service_failed").label,
    "켜지 못했어요",
  );
  assert.equal(
    browserFailureNote("FAILED", "service_failed")?.includes("service_failed"),
    false,
  );
});

test("끄다 실패한 브라우저와 그 밖의 켜기 실패는 하던 안내를 유지한다", () => {
  assert.equal(
    browserFailureNote("FAILED", "stop_failed"),
    "잠시 뒤 다시 꺼 주세요.",
  );
  assert.equal(
    browserStatusView("FAILED", "stop_failed").label,
    "끄지 못했어요",
  );
  assert.equal(
    browserFailureNote("FAILED", "start_failed"),
    "잠시 뒤 다시 켜 주세요.",
  );
  assert.equal(browserFailureNote("FAILED", null), "잠시 뒤 다시 켜 주세요.");
  assert.equal(browserCanStart("FAILED"), true);
});

test("꺼져 있으면 켜고, 켜져 있거나 바뀌는 중이면 켜기 안내를 두지 않는다", () => {
  assert.equal(browserCanStart("STOPPED"), true);
  assert.equal(browserFailureNote("STOPPED", null), null);
  assert.equal(browserCanStart("RUNNING"), false);
  assert.equal(browserCanStart("STARTING"), false);
  assert.equal(browserCanStart("STOPPING"), false);
  assert.equal(browserFailureNote("RUNNING", "service_failed"), null);
});
