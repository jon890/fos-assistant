import assert from "node:assert/strict";
import test from "node:test";
import { roomResultLinkKind, roomResultOf } from "../../src/lib/room.ts";

test("결과 메시지 줄의 링크는 원문, 연결 화면, 승인 자리 세 종류만 그리고 모르는 종류는 글만 남긴다", () => {
  const line = (link: unknown) => ({ type: "FINDING", text: "제목", link }) as Parameters<typeof roomResultLinkKind>[0];
  assert.equal(roomResultLinkKind(line({ kind: "ORIGINAL", url: "https://docs.example.test/a" })), "ORIGINAL");
  assert.equal(roomResultLinkKind(line({ kind: "ORIGINAL", url: "javascript:alert(1)" })), null);
  assert.equal(roomResultLinkKind(line({ kind: "CONNECTIONS" })), "CONNECTIONS");
  assert.equal(roomResultLinkKind(line({ kind: "APPROVAL", conversationId: "4f0c8f8e-0000-4000-8000-000000000001" })), "APPROVAL");
  assert.equal(roomResultLinkKind(line({ kind: "APPROVAL" })), null);
  assert.equal(roomResultLinkKind(line({ kind: "APPROVAL", conversationId: "../admin" })), null);
  assert.equal(roomResultLinkKind(line({ kind: "MEMORY", url: "/memory?memory=1" })), null);
  assert.equal(roomResultLinkKind(line(null)), null);
});

test("모양이 틀린 줄은 빼고 나머지 줄은 읽는다", () => {
  const result = roomResultOf(
    '[결과 메시지] {"v":1,"kind":"CHECK","agent":{"name":"커리어 담당"},"lines":[{"type":"QUESTION","text":"물음"},{"type":3},"글"],"rootExecutionId":5,"detail":""}',
  );
  assert.ok(result !== null && !("unreadable" in result));
  assert.deepEqual(result.lines.map((line) => line.text), ["물음"]);
  assert.equal(result.rootExecutionId, 5);
  assert.equal(result.agent.code, null);
});
