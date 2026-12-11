// 실제 TCP에서 CDP 중계의 출발 주소 검사와 양방향 전달을 확인한다.

import assert from "node:assert/strict";
import { once } from "node:events";
import {
  connect,
  createServer,
  type AddressInfo,
  type Server,
  type Socket,
} from "node:net";
import test from "node:test";
import { CHROME_CONNECT_FAILED, CloseLog, relay } from "../cdp-relay.ts";

/** 중계가 받을 손님 연결 한 쌍을 만든다. client 는 손님 쪽, accepted 는 중계가 받은 쪽이다. */
async function clientPair(): Promise<{ client: Socket; accepted: Socket }> {
  const listener = createServer({ allowHalfOpen: true });
  listener.listen(0, "127.0.0.1");
  await once(listener, "listening");
  const acceptedPromise = once(listener, "connection") as Promise<[Socket]>;
  const client = connect({
    host: "127.0.0.1",
    port: (listener.address() as AddressInfo).port,
    allowHalfOpen: true,
  });
  const [accepted] = await acceptedPromise;
  listener.close();
  return { client, accepted };
}

/** Chrome 자리의 대역 서버를 띄운다. */
async function fakeChrome(): Promise<{ server: Server; port: number }> {
  const server = createServer({ allowHalfOpen: true });
  server.listen(0, "127.0.0.1");
  await once(server, "listening");
  return { server, port: (server.address() as AddressInfo).port };
}

/** 소켓에서 한 번 읽는다. 상대가 끝을 알리면 빈 문자열이다. */
function readOnce(socket: Socket): Promise<string> {
  return new Promise((resolve) => {
    const onData = (chunk: Buffer) => {
      socket.off("end", onEnd);
      socket.pause();
      resolve(chunk.toString("latin1"));
    };
    const onEnd = () => {
      socket.off("data", onData);
      resolve("");
    };
    socket.once("data", onData);
    socket.once("end", onEnd);
    socket.resume();
  });
}

/** 상대가 보내기를 마칠 때까지 받은 것을 모은다. */
async function readToEnd(socket: Socket): Promise<string> {
  let data = "";
  socket.on("data", (chunk) => (data += chunk.toString("latin1")));
  socket.on("error", () => {});
  await once(socket, "end");
  return data;
}

function quietLog(lines: string[] = []): CloseLog {
  return new CloseLog(undefined, undefined, (line) => lines.push(line));
}

test("허용 IP의 HTTP Upgrade와 뒤따르는 양방향 데이터를 내용을 바꾸지 않고 연결한다", async () => {
  const { server, port } = await fakeChrome();
  const chromePromise = once(server, "connection") as Promise<[Socket]>;
  const { client, accepted } = await clientPair();
  const done = relay(accepted, "127.0.0.1", port, quietLog());
  const [chrome] = await chromePromise;
  try {
    const request =
      "GET /devtools/page/fixture HTTP/1.1\r\nHost: localhost\r\nUpgrade: websocket\r\n\r\n";
    client.write(request);
    assert.equal(await readOnce(chrome), request);
    const response =
      "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\n\r\nfixture-frame";
    chrome.write(response);
    assert.equal(await readOnce(client), response);
    client.write("fixture-input");
    assert.equal(await readOnce(chrome), "fixture-input");
    client.end();
    assert.equal(await readOnce(chrome), "");
    chrome.end();
    assert.equal(await readOnce(client), "");
    await done;
  } finally {
    client.destroy();
    chrome.destroy();
    server.close();
  }
});

test("backend IP와 다른 출발 주소는 중계를 닫고 Chrome으로 연결하지 않는다", async () => {
  const { server, port } = await fakeChrome();
  let contacted = false;
  server.on("connection", (socket) => {
    contacted = true;
    socket.destroy();
  });
  const { client, accepted } = await clientPair();
  try {
    const received = readToEnd(client);
    await relay(accepted, "127.0.0.2", port, quietLog());
    assert.equal(await received, "");
    await new Promise((resolve) => setTimeout(resolve, 200));
    assert.equal(contacted, false);
  } finally {
    client.destroy();
    server.close();
  }
});

test("Chrome 에 붙지 못하면 연결을 닫고 그 까닭의 종류만 남긴다. 주소는 남기지 않는다", async () => {
  const { server, port } = await fakeChrome();
  server.close();
  await once(server, "close");
  const lines: string[] = [];
  const { client, accepted } = await clientPair();
  try {
    const received = readToEnd(client);
    await relay(accepted, "127.0.0.1", port, quietLog(lines));
    assert.equal(await received, "");
  } finally {
    client.destroy();
  }
  assert.equal(lines.length, 1);
  assert.match(lines[0], new RegExp(`reason=${CHROME_CONNECT_FAILED}`));
  assert.match(lines[0], /kind=ECONNREFUSED/);
  assert.doesNotMatch(lines[0], /127\.0\.0\.1/);
  assert.doesNotMatch(lines[0], new RegExp(String(port)));
});

test("같은 까닭이 간격 안에 되풀이되면 한 줄로 묶고, 간격이 지나면 그 사이 수와 함께 한 줄을 남긴다", () => {
  let now = 0;
  const lines: string[] = [];
  const closes = new CloseLog(
    10,
    () => now,
    (line) => lines.push(line),
  );
  const refused = Object.assign(new Error("refused"), { code: "ECONNREFUSED" });

  closes.closed(CHROME_CONNECT_FAILED, refused);
  now = 1;
  closes.closed(CHROME_CONNECT_FAILED, refused);
  closes.closed(CHROME_CONNECT_FAILED, refused);
  now = 11;
  closes.closed(CHROME_CONNECT_FAILED, refused);

  assert.equal(lines.length, 2);
  assert.ok(lines[0].endsWith("count=1"), lines[0]);
  assert.ok(lines[1].endsWith("count=3"), lines[1]);
});
