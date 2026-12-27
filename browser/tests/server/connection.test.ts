import assert from "node:assert/strict";
import test from "node:test";
import { createServer } from "node:http";
import { createHash } from "node:crypto";
import { once } from "node:events";
import {
  BrowserConnection,
  forwardCommand,
} from "../../service/server/connection.ts";

test("새 창을 연 페이지가 서비스의 재개 명령을 기다리지 않는다", () => {
  const msg = {
    id: 7,
    sessionId: "page",
    method: "Target.setAutoAttach",
    params: { autoAttach: true, waitForDebuggerOnStart: true },
  };
  assert.deepEqual(forwardCommand(msg), {
    ...msg,
    params: {
      autoAttach: true,
      waitForDebuggerOnStart: false,
      filter: [{ type: "iframe" }, { type: "worker" }, { exclude: true }],
    },
  });
  assert.equal(
    forwardCommand({ ...msg, sessionId: undefined })?.params?.autoAttach,
    false,
  );
});

test("Playwright가 확인 창에 답하지 않고 다른 CDP 명령은 그대로 보낸다", () => {
  assert.equal(
    forwardCommand({ id: 1, method: "Page.handleJavaScriptDialog" }),
    null,
  );
  const msg = { id: 2, method: "Target.getTargets" };
  assert.equal(forwardCommand(msg), msg);
});

test("연결을 지키면 요청을 기다리지 않고 붙기 시작하고, 붙지 못하면 다시 붙어 본다", async (t) => {
  let asked = 0;
  const server = createServer((_req, res) => {
    asked++;
    res.statusCode = 500;
    res.end();
  });
  server.listen(0, "127.0.0.1");
  await once(server, "listening");
  t.after(() => server.close());
  const connection = new BrowserConnection(
    (server.address() as import("node:net").AddressInfo).port,
  );
  assert.equal(connection.attached(), false);
  connection.keep();
  const until = performance.now() + 4000;
  while (asked < 2 && performance.now() < until)
    await new Promise((resolve) => setTimeout(resolve, 50));
  assert.ok(asked >= 2, "붙지 못한 뒤 다시 붙어 보지 않았다");
  assert.equal(connection.attached(), false);
});

test("닫힌 포트, 연결 뒤 끊긴 소켓, 응답 마감은 서로 다른 실패가 된다", async (t) => {
  const server = createServer((_req, res) => {
    res.end(
      JSON.stringify({
        webSocketDebuggerUrl: `ws://127.0.0.1:${port}/devtools/browser/test`,
      }),
    );
  });
  server.listen(0, "127.0.0.1");
  await once(server, "listening");
  const port = (server.address() as import("node:net").AddressInfo).port;
  const controller = new AbortController();
  let hang = false;
  server.on("upgrade", (req, socket) => {
    const accept = createHash("sha1")
      .update(
        req.headers["sec-websocket-key"] +
          "258EAFA5-E914-47DA-95CA-C5AB0DC85B11",
      )
      .digest("base64");
    socket.write(
      "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: " +
        accept +
        "\r\n\r\n",
    );
    socket.on("data", () => {
      if (hang) controller.abort();
      socket.destroy();
    });
    socket.on("error", () => {});
  });
  t.after(() => server.close());
  const connection = new BrowserConnection(port);
  await assert.rejects(connection.get(new AbortController().signal), {
    kind: "closed",
  });
  hang = true;
  await assert.rejects(connection.get(controller.signal), {
    message: "deadline exceeded",
  });
  await new Promise<void>((resolve) => server.close(() => resolve()));
  // 앞 연결 시도는 요청의 마감과 무관하게 이어지므로 새 연결로 닫힌 포트를 본다
  await assert.rejects(
    new BrowserConnection(port).get(new AbortController().signal),
    { kind: "connect" },
  );
});
