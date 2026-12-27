// 탭의 제출이 응답을 기다리는지 가짜 연결의 사건으로 확인한다. 실제 Chromium 의 동작은 late-redirect.test.ts 가 본다.

import assert from "node:assert/strict";
import { test } from "node:test";
import type { ScreenCdp } from "../../service/stream/stream-cdp.ts";
import { Submissions } from "../../service/act/submissions.ts";

function setup() {
  const sent: [string, string | undefined][] = [];
  const told: boolean[] = [];
  const cdp = {
    send: async (method: string, _params: unknown, session?: string) =>
      void sent.push([method, session]),
  } as unknown as ScreenCdp;
  const watching = new Submissions(cdp, (sending) => told.push(sending));
  const request = (
    requestId: string,
    method = "POST",
    { type = "Fetch", frameId = "A", session = "" } = {},
  ) =>
    watching.event(
      "Network.requestWillBeSent",
      { requestId, frameId, type, request: { method } },
      session,
    );
  return { watching, sent, told, request };
}

test("값을 바꾸는 요청만 응답이 올 때까지 기다리는 것으로 보고, GET 으로 넘어간 제출은 응답을 받은 것으로 본다", () => {
  const { watching, told, request } = setup();
  request("1", "GET");
  request("2", "OPTIONS");
  request("3", "POST", { type: "Ping" });
  assert.deepEqual(told, []);
  for (const end of [
    () => watching.event("Network.responseReceived", { requestId: "4" }),
    () => watching.event("Network.loadingFailed", { requestId: "4" }),
    () => request("4", "GET"),
  ]) {
    told.length = 0;
    request("4");
    request("5", "PUT");
    // 307 은 본문째 다시 보낸다
    request("4");
    end();
    assert.deepEqual(told, [true], "다른 제출이 남아 있다");
    watching.event("Network.loadingFinished", { requestId: "5" });
    assert.deepEqual(told, [true, false]);
  }
});

test("렌더러가 다른 끼운 화면도 지켜보고, 문서나 화면이 없어지면 그 제출을 잊는다", () => {
  const { watching, sent, told, request } = setup();
  watching.start();
  watching.event("Target.attachedToTarget", { sessionId: "S" });
  assert.deepEqual(sent, [
    ["Network.enable", undefined],
    ["Target.setAutoAttach", undefined],
    ["Network.enable", "S"],
    ["Target.setAutoAttach", "S"],
  ]);
  const ends = [
    ["Target.detachedFromTarget", { sessionId: "S" }],
    ["Page.frameNavigated", { frame: { id: "A" } }],
    ["Page.frameNavigated", { frame: { id: "B", parentId: "A" } }],
    ["Page.frameDetached", { frameId: "B", reason: "remove" }],
  ] as const;
  for (const [method, params] of ends) {
    told.length = 0;
    request("1", "POST", { frameId: "B", session: "S" });
    watching.event("Page.frameDetached", { frameId: "B", reason: "swap" });
    watching.event("Page.frameDetached", { frameId: "C", reason: "remove" });
    assert.deepEqual(told, [true], method);
    watching.event(method, params);
    assert.deepEqual(told, [true, false], method);
  }
});
