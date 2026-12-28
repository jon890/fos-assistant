import assert from "node:assert/strict";
import { spawn, type ChildProcess } from "node:child_process";
import { once } from "node:events";
import {
  existsSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { createServer, type Server } from "node:http";
import type { AddressInfo } from "node:net";
import { availableParallelism, tmpdir } from "node:os";
import { join } from "node:path";
import type { Duplex } from "node:stream";
import {
  describe,
  test as nodeTest,
  type TestContext,
  type TestOptions,
} from "node:test";
import { setTimeout as pause } from "node:timers/promises";

import { createProxy } from "./docker-proxy.ts";
import { RequestBlock, type BlockReport } from "./request-block.ts";

const CHROMIUM = [
  process.env.TEST_CHROMIUM ?? "",
  "/opt/pw-browsers/chromium",
  "/usr/bin/google-chrome",
  "/usr/bin/chromium",
  "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
].find((file) => existsSync(file));
if (process.env.CI && !CHROMIUM)
  throw new Error("CI 머신에 Chromium 이 없어 요청 막기를 확인하지 못한다");
const live = { skip: CHROMIUM ? false : "Chromium 이 없다", timeout: 60_000 };

// 테스트마다 가게와 중계, 브라우저를 따로 띄워 함께 돌린다. 모아 두었다가 이 파일 끝의 describe 가 부른다.
type Run = (t: TestContext) => Promise<void>;
const cases: [string, TestOptions, Run][] = [];
const test = (name: string, ...rest: [Run] | [TestOptions, Run]) =>
  void cases.push(rest.length === 1 ? [name, {}, rest[0]] : [name, ...rest]);

const NETWORK = "fos-local-test";
const PATTERNS = ["http://*/cart/add*", "http://*/order/*"];

const listen = async (server: Server) => {
  server.listen(0, "127.0.0.1");
  await once(server, "listening");
  return (server.address() as AddressInfo).port;
};

/** 화면과 워커, 새 창이 저마다 장바구니와 구매 요청을 보내는 가짜 가게다. 받은 요청을 적는다. */
async function fakeShop(t: TestContext) {
  const hits: string[] = [];
  const tell = (via: string, to: string) =>
    `fetch("/cart/add?via=${via}",{method:"POST"}).then(()=>"보냄",()=>"막힘").then(r=>${to})`;
  const files: Record<string, [string, string]> = {
    "/product": ["text/html", "<body>상품</body>"],
    "/worker.js": ["text/javascript", tell("worker", "postMessage(r)")],
    "/shared.js": [
      "text/javascript",
      `onconnect=e=>${tell("shared-worker", "e.ports[0].postMessage(r)")}`,
    ],
    "/sw.js": [
      "text/javascript",
      `onactivate=e=>e.waitUntil(clients.claim());onmessage=e=>${tell("service-worker", "e.source.postMessage(r)")}`,
    ],
    "/frame": [
      "text/html",
      `<script>${tell("frame", 'parent.postMessage(r,"*")')}</script>`,
    ],
    "/popup": [
      "text/html",
      `<script>${tell("popup", 'opener.postMessage(r,"*")')}</script>`,
    ],
  };
  const server = createServer((incoming, outgoing) => {
    hits.push(`${incoming.method} ${incoming.url}`);
    const path = incoming.url!.split("?")[0];
    if (path === "/moved")
      return outgoing.writeHead(307, { location: "/order/submit" }).end();
    const [type, body] = files[path] ?? ["text/plain", "받음"];
    outgoing.writeHead(200, { "content-type": `${type}; charset=utf-8` });
    outgoing.end(body);
  });
  const port = await listen(server);
  t.after(() => {
    server.close();
    server.closeAllConnections();
  });
  return { hits, origin: `http://localhost:${port}`, port };
}

/** 화면에서 보내는 길마다 요청 하나씩이다. 답은 화면이 본 결과다. */
const pressEverything = (port: number) => `(async () => {
  const send = (url, options) =>
    fetch(url, { method: "POST", ...options }).then(() => "보냄", () => "막힘");
  const heard = (from) => new Promise((done) =>
    from.addEventListener("message", (e) => done(e.data), { once: true }));
  const seen = {};
  seen.재고 = await send("/stock?option=1");
  seen.장바구니 = await send("/cart/add?via=page&option=secret");
  seen.떠나며보내기 = await send("/cart/add?via=keepalive", { keepalive: true });
  seen.넘겨진구매 = await send("/moved");
  navigator.sendBeacon("/cart/add?via=beacon", "1");
  seen.워커 = await heard(new Worker("/worker.js"));
  const shared = new SharedWorker("/shared.js");
  shared.port.start();
  seen.공유워커 = await heard(shared.port);
  await navigator.serviceWorker.register("/sw.js");
  (await navigator.serviceWorker.ready).active.postMessage(1);
  navigator.serviceWorker.startMessages();
  seen.서비스워커 = await heard(navigator.serviceWorker);
  const frame = document.createElement("iframe");
  frame.src = "http://127.0.0.1:${port}/frame";
  document.body.append(frame);
  seen.끼운화면 = await heard(window);
  open("/popup");
  seen.새창 = await heard(window);
  const form = document.createElement("form");
  form.method = "post";
  form.action = "/order/form;jsessionid=secret";
  document.body.append(form);
  setTimeout(() => form.submit(), 100);
  return seen;
})()`;

type Container = { cdp: number; running: boolean; chrome?: ChildProcess };

/** Docker 가 하는 일을 이 프로세스에서 하는 대역이다. 브라우저 컨테이너 하나를 실제 Chromium 으로 띄운다. */
async function fakeDocker(
  t: TestContext,
  exec?: (stream: Duplex) => void,
): Promise<{ socket: string; box: Container; streams: Duplex[] }> {
  const box: Container = { cdp: 0, running: false };
  const folders = [mkdtempSync(join(tmpdir(), "fos-block-"))];
  const streams: Duplex[] = [];
  let command: string[] = [];
  const end = async (signal: NodeJS.Signals) => {
    if (box.chrome && box.chrome.exitCode === null && !box.chrome.signalCode) {
      const exited = once(box.chrome, "exit");
      box.chrome.kill(signal);
      await exited;
    }
    box.running = false;
  };
  /** CDP 가 열린 뒤에 끝난다. 포트를 미리 골라 넘기면 함께 도는 테스트가 먼저 쓸 수 있어 Chromium 이 고르게 한다. */
  const start = async () => {
    box.running = true;
    if (exec) return;
    const profile = mkdtempSync(join(tmpdir(), "fos-block-profile-"));
    folders.push(profile);
    const chrome = spawn(
      CHROMIUM!,
      [
        "--headless=new",
        "--no-sandbox",
        "--no-first-run",
        "--disable-background-networking",
        "--disable-popup-blocking",
        // 새 창에 가린 화면의 타이머를 1초 단위로 늦추지 않게 한다
        "--disable-background-timer-throttling",
        "--site-per-process",
        "--remote-debugging-port=0",
        `--user-data-dir=${profile}`,
        "about:blank",
      ],
      {
        stdio: "ignore",
        // 리눅스의 Chromium 은 끝나도 임시 폴더를 남겨 프로필과 함께 지운다. macOS 는 이 자리에 두면 소켓 경로가 길이 상한을 넘을 수 있다
        env:
          process.platform === "linux"
            ? { ...process.env, TMPDIR: profile }
            : process.env,
      },
    );
    box.chrome = chrome;
    chrome.once("exit", () => (box.running = false));
    // Chromium 이 고른 포트를 첫 줄에 적는 파일이다. 쓰는 도중이면 비어 있을 수 있다
    const chosen = join(profile, "DevToolsActivePort");
    const port = () =>
      existsSync(chosen)
        ? Number(readFileSync(chosen, "utf-8").split("\n")[0])
        : 0;
    while (port() === 0) {
      if (!box.running) throw new Error("Chromium 이 CDP 를 열기 전에 끝났다");
      await pause(50);
    }
    box.cdp = port();
  };
  const server = createServer(async (incoming, outgoing) => {
    const body = (await incoming.toArray()).join("");
    const route = `${incoming.method} ${incoming.url!.split("?")[0]}`;
    const reply = (status: number, value?: unknown) =>
      outgoing.writeHead(status).end(value ? JSON.stringify(value) : "");
    if (route === "GET /containers/json")
      reply(200, box.running ? [{ Id: "shop" }] : []);
    else if (route === "GET /containers/shop/json")
      reply(200, { NetworkSettings: { Networks: { [NETWORK]: {} } } });
    else if (route === "POST /containers/shop/start") {
      await start().then(
        () => reply(204),
        (error: Error) => reply(500, { message: error.message }),
      );
    } else if (route === "POST /containers/shop/exec") {
      command = JSON.parse(body).Cmd;
      reply(201, { Id: "guard" });
    } else if (/^POST \/containers\/shop\/(kill|stop)$/.test(route)) {
      const { running } = box;
      await end(route.endsWith("kill") ? "SIGKILL" : "SIGTERM");
      reply(running ? 204 : 409);
    } else reply(404);
  });
  server.on("upgrade", (_incoming, stream: Duplex) => {
    streams.push(stream);
    stream.on("error", () => {});
    stream.write(
      "HTTP/1.1 101 UPGRADED\r\nConnection: Upgrade\r\nUpgrade: tcp\r\n\r\n",
    );
    if (exec) return exec(stream);
    const guard = spawn(process.execPath, command.slice(1), {
      env: { ...process.env, BROWSER_CDP_PORT: String(box.cdp - 1) },
      stdio: ["pipe", "pipe", "inherit"],
    });
    guard.stdout.on("data", (chunk: Buffer) => stream.write(frame(chunk)));
    guard.once("exit", () => stream.end());
    stream.once("close", () => guard.stdin.end());
    stream.resume();
  });
  const socket = join(folders[0], "docker.sock");
  server.listen(socket);
  await once(server, "listening");
  t.after(async () => {
    await end("SIGKILL");
    server.close();
    server.closeAllConnections();
    for (const stream of streams) stream.destroy();
    // 끝나는 중인 Chromium 의 자식이 파일을 더 쓸 수 있어 다시 해 본다
    for (const folder of folders)
      rmSync(folder, { recursive: true, force: true, maxRetries: 10 });
  });
  return { socket, box, streams };
}

/** Docker 가 표준 출력에 붙이는 머리다. */
function frame(chunk: Buffer): Buffer {
  const head = Buffer.alloc(8);
  head[0] = 1;
  head.writeUInt32BE(chunk.length, 4);
  return Buffer.concat([head, chunk]);
}

const READY = frame(Buffer.from('{"event":"ready"}\n'));

function stateFile(t: TestContext): string {
  const folder = mkdtempSync(join(tmpdir(), "fos-block-state-"));
  t.after(() => rmSync(folder, { recursive: true, force: true }));
  return join(folder, "block.json");
}

/** 회귀 실행기와 Control Plane 이 부르는 중계다. */
async function proxyOver(t: TestContext, socket: string, file = stateFile(t)) {
  const policy = { imagePrefix: "x", network: NETWORK, bindRoot: "/x" };
  const server = createProxy(
    socket,
    policy,
    "",
    new RequestBlock(socket, NETWORK, file),
  );
  const port = await listen(server);
  t.after(() => {
    server.close();
    server.closeAllConnections();
  });
  return async (method: string, path: string, body?: unknown) => {
    const answer = await fetch(`http://127.0.0.1:${port}${path}`, {
      method,
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    const text = await answer.text();
    return {
      status: answer.status,
      body: (text ? JSON.parse(text) : null) as BlockReport,
    };
  };
}

const PUT = { patterns: PATTERNS, owner: 7 };

/** 비서가 하듯 새 탭을 열고 그 화면에서 스크립트를 돌린다. */
async function press(cdp: number, address: string, script: string) {
  const opened = await fetch(`http://127.0.0.1:${cdp}/json/new?${address}`, {
    method: "PUT",
  });
  const { webSocketDebuggerUrl } = (await opened.json()) as {
    webSocketDebuggerUrl: string;
  };
  const socket = new WebSocket(webSocketDebuggerUrl);
  await once(socket, "open");
  let id = 0;
  const evaluate = async (expression: string) => {
    const mine = ++id;
    const answer = new Promise<unknown>((done) => {
      const heard = ({ data }: MessageEvent) => {
        const message = JSON.parse(String(data));
        if (message.id !== mine) return;
        socket.removeEventListener("message", heard);
        done(message.result?.result?.value);
      };
      socket.addEventListener("message", heard);
    });
    const params = {
      expression,
      awaitPromise: true,
      returnByValue: true,
      userGesture: true,
    };
    socket.send(
      JSON.stringify({ id: mine, method: "Runtime.evaluate", params }),
    );
    return answer;
  };
  while (
    (await evaluate(
      "location.pathname === '/product' && document.readyState",
    )) !== "complete"
  )
    await pause(50);
  const seen = await evaluate(script);
  socket.close();
  return seen;
}

const reached = (hits: string[]) =>
  hits.filter((hit) => /\/(cart|order)\//.test(hit));

test(
  "막기를 켠 뒤 켜진 브라우저의 장바구니와 구매 요청은 어느 길로 보내도 가게에 닿지 않고, 막은 경로와 횟수만 남는다",
  live,
  async (t) => {
    const shop = await fakeShop(t);
    const docker = await fakeDocker(t);
    const ask = await proxyOver(t, docker.socket);
    assert.equal((await ask("PUT", "/request-block", PUT)).status, 200);
    assert.equal((await ask("POST", "/containers/shop/start")).status, 204);

    const seen = await press(
      docker.box.cdp,
      `${shop.origin}/product`,
      pressEverything(shop.port),
    );
    assert.deepEqual(seen, {
      재고: "보냄",
      장바구니: "막힘",
      떠나며보내기: "막힘",
      넘겨진구매: "막힘",
      워커: "막힘",
      공유워커: "막힘",
      서비스워커: "막힘",
      끼운화면: "막힘",
      새창: "막힘",
    });
    // 폼은 답을 돌려준 뒤에 보내므로, 막히거나 새어 나갈 때까지 기다린다
    const formDone = async () =>
      reached(shop.hits).length > 0 ||
      (await ask("GET", "/request-block")).body.blocked.some(
        ({ path }) => path === "/order/form",
      );
    while (!(await formDone())) await pause(50);
    assert.deepEqual(reached(shop.hits), []);
    assert.ok(shop.hits.includes("POST /stock?option=1"));
    assert.ok(shop.hits.includes("POST /moved"));

    const { body } = await ask("DELETE", "/request-block");
    assert.deepEqual(
      body.blocked.sort((a, b) => a.path.localeCompare(b.path)),
      [
        { path: "/cart/add", count: 8 },
        { path: "/order/form", count: 1 },
        { path: "/order/submit", count: 1 },
      ],
    );
    assert.deepEqual(body.broken, []);
    // 열린 화면이 다시 보내지 못하게 브라우저도 끈다
    assert.equal(docker.box.running, false);
  },
);

test(
  "이미 켜진 브라우저에도 막기를 붙이고, 막기를 켜기 전과 끈 뒤의 브라우저는 요청을 그대로 보낸다",
  live,
  async (t) => {
    const shop = await fakeShop(t);
    const docker = await fakeDocker(t);
    const ask = await proxyOver(t, docker.socket);
    const add = `fetch("/cart/add", { method: "POST" }).then(() => "보냄", () => "막힘")`;
    const run = () => press(docker.box.cdp, `${shop.origin}/product`, add);
    assert.equal((await ask("POST", "/containers/shop/start")).status, 204);
    assert.equal(await run(), "보냄");
    assert.equal((await ask("PUT", "/request-block", PUT)).status, 200);
    assert.equal(await run(), "막힘");
    await ask("DELETE", "/request-block");
    assert.equal((await ask("POST", "/containers/shop/start")).status, 204);
    assert.equal(await run(), "보냄");
    assert.equal(reached(shop.hits).length, 2);
  },
);

test(
  "브라우저 중계가 끝나 막는 쪽이 사라지면 브라우저도 닫힌다",
  live,
  async (t) => {
    const docker = await fakeDocker(t);
    const ask = await proxyOver(t, docker.socket);
    await ask("PUT", "/request-block", PUT);
    // 켜기가 실패하면 브라우저가 이미 끝나 있어, 종료를 기다리기 전에 확인한다
    assert.equal((await ask("POST", "/containers/shop/start")).status, 204);
    const exited = once(docker.box.chrome!, "exit");
    docker.streams[0].destroy();
    await exited;
  },
);

test("켜진 브라우저에 막기를 붙이지 못하면 켜기가 실패하고 막기도 그 브라우저도 남지 않는다", async (t) => {
  const docker = await fakeDocker(t, (stream) => stream.end());
  const ask = await proxyOver(t, docker.socket);
  await ask("POST", "/containers/shop/start");
  assert.equal((await ask("PUT", "/request-block", PUT)).status, 500);
  assert.equal(docker.box.running, false);
  assert.equal((await ask("GET", "/request-block")).body.owner, null);
});

test("도는 동안 켜진 브라우저에 막기를 붙이지 못하면 그 브라우저를 끄고 켜기를 실패로 답한다", async (t) => {
  const docker = await fakeDocker(t, (stream) => stream.end());
  const ask = await proxyOver(t, docker.socket);
  await ask("PUT", "/request-block", PUT);
  assert.equal((await ask("POST", "/containers/shop/start")).status, 500);
  assert.equal(docker.box.running, false);
  assert.equal((await ask("GET", "/request-block")).body.broken.length, 1);
});

test("Control Plane 이 멈춘 브라우저의 막기가 끊긴 것은 실패로 남기지 않고, 다시 켜면 다시 붙는다", async (t) => {
  const docker = await fakeDocker(t, (stream) => stream.write(READY));
  const ask = await proxyOver(t, docker.socket);
  await ask("PUT", "/request-block", PUT);
  await ask("POST", "/containers/shop/start");
  await ask("POST", "/containers/shop/stop");
  docker.streams[0].end();
  await ask("POST", "/containers/shop/start");
  assert.equal(docker.streams.length, 2);
  assert.deepEqual((await ask("DELETE", "/request-block")).body.broken, []);
});

test("새 창에 막기를 켜지 못했다고 알리면 브라우저를 강제로 끄고 까닭을 남긴다", async (t) => {
  const docker = await fakeDocker(t, (stream) => {
    // 머리와 글이 나뉘어 와도 읽는다
    stream.write(READY.subarray(0, 5));
    setTimeout(() => stream.write(READY.subarray(5)), 20);
  });
  const ask = await proxyOver(t, docker.socket);
  await ask("PUT", "/request-block", PUT);
  assert.equal((await ask("POST", "/containers/shop/start")).status, 204);
  docker.streams[0].write(
    frame(Buffer.from('{"event":"failed","reason":"까닭"}\n')),
  );
  while (docker.box.running) await pause(10);
  const { broken } = (await ask("DELETE", "/request-block")).body;
  assert.deepEqual(broken, ["새 창에 막기를 켜지 못했다(까닭)"]);
});

test("중계가 다시 떠도 막기가 이어지고, 앞의 횟수를 잃은 것을 알린다", async (t) => {
  const docker = await fakeDocker(t, (stream) => stream.write(READY));
  const file = stateFile(t);
  writeFileSync(file, JSON.stringify(PUT));
  const ask = await proxyOver(t, docker.socket, file);
  await ask("POST", "/containers/shop/start");
  assert.equal(docker.streams.length, 1);
  const { owner, broken } = (await ask("GET", "/request-block")).body;
  assert.equal(owner, 7);
  assert.equal(broken.length, 1);
  await ask("DELETE", "/request-block");
  assert.equal(existsSync(file), false);
});

describe(
  "요청 막기",
  { concurrency: Math.min(4, availableParallelism()) },
  () => {
    for (const [name, options, run] of cases) nodeTest(name, options, run);
  },
);
