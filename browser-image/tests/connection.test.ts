import assert from "node:assert/strict";
import test from "node:test";
import { forwardCommand } from "../service/connection.ts";

test("새 창을 연 페이지가 서비스의 재개 명령을 기다리지 않는다", () => {
  const msg = { id: 7, sessionId: "page", method: "Target.setAutoAttach", params: { autoAttach: true, waitForDebuggerOnStart: true } };
  assert.deepEqual(forwardCommand(msg), { ...msg, params: { autoAttach: true, waitForDebuggerOnStart: false, filter: [{ type: "iframe" }, { type: "worker" }, { exclude: true }] } });
  assert.equal(forwardCommand({ ...msg, sessionId: undefined })?.params?.autoAttach, false);
});

test("Playwright가 확인 창에 답하지 않고 다른 CDP 명령은 그대로 보낸다", () => {
  assert.equal(forwardCommand({ id: 1, method: "Page.handleJavaScriptDialog" }), null);
  const msg = { id: 2, method: "Target.getTargets" };
  assert.equal(forwardCommand(msg), msg);
});
