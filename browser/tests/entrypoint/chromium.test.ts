// Chromium 의 실행 인자, CDP 포트가 열렸는지 보는 일, 안전하게 끄는 일을 확인한다.

import assert from "node:assert/strict";
import { once } from "node:events";
import { createServer } from "node:http";
import { type AddressInfo, connect } from "node:net";
import test from "node:test";
import {
  CDP_POLL_MS,
  CDP_TIMEOUT_MS,
  chromiumCommand,
  closeChromium,
  listening,
  RENDERER_PROCESS_LIMIT,
  stopChromium,
} from "../../entrypoint/chromium.ts";
import { WINDOW_SIZE } from "../../entrypoint/constants.ts";
import { CDP_FAILED } from "../../entrypoint.ts";
import {
  captureStderr,
  FakeChild,
  runMain,
} from "../support/entrypoint-run.ts";

test("Chromium을 한국어 화면으로 띄우고 요청 언어는 한국어 뒤에 영어를 둔다", () => {
  const args = chromiumCommand("/profile", 9222);
  assert.ok(args.includes("--lang=ko-KR"));
  assert.ok(args.includes("--accept-lang=ko-KR,ko,en-US,en"));
  assert.equal(args.at(-1), "about:blank");
  assert.ok(
    args.includes("--kiosk-printing"),
    "페이지가 부른 인쇄가 탭을 멈추지 않고 PDF 로 저장된다",
  );
});

test("Chromium 이 headless 와 User-Agent 덮어쓰기 없이 정한 창 크기로 가상 디스플레이에 뜬다", async (t) => {
  const { code, started } = await runMain(t, { chromiumExit: 0 });

  assert.equal(code, 0);
  const chrome = started.filter((item) => item.command[0] === "chromium");
  assert.equal(chrome.length, 1);
  const args = chrome[0].command;
  assert.ok(args.includes(`--window-size=${WINDOW_SIZE}`));
  assert.deepEqual(
    args.filter(
      (arg) => arg.startsWith("--headless") || arg.startsWith("--user-agent"),
    ),
    [],
  );
  assert.equal(
    args.find((arg) => arg.startsWith("--remote-debugging-port")),
    "--remote-debugging-port=40001",
  );
  assert.equal(chrome[0].env?.DISPLAY, ":5");
  assert.ok(
    args.some(
      (arg) => arg.startsWith("--user-data-dir=") && arg !== "--user-data-dir=",
    ),
  );
  assert.ok(args.includes("--enable-unsafe-swiftshader"));
});

test("복원된 탭이 많아도 렌더러 수가 상한을 넘지 않게 Chromium 에 렌더러 상한을 준다(프로세스 수 한도 512 대비)", async (t) => {
  const { started } = await runMain(t, { chromiumExit: 0 });

  const chrome = started.find(
    (item) => item.command[0] === "chromium",
  )!.command;
  assert.deepEqual(
    chrome.filter((arg) => arg.startsWith("--renderer-process-limit=")),
    [`--renderer-process-limit=${RENDERER_PROCESS_LIMIT}`],
  );
  assert.ok(RENDERER_PROCESS_LIMIT >= 1 && RENDERER_PROCESS_LIMIT <= 17);
});

test("Chromium 이 CDP 포트를 열지 못한 채 돌면 77 로 끝나고 Chromium 과 서비스, 가상 디스플레이를 끈다", async (t) => {
  const { code, cdpPorts, stopped, stderr } = await runMain(t, {
    chromiumExit: null,
    cdpOpensAfter: Infinity,
  });

  assert.equal(code, CDP_FAILED);
  assert.equal(cdpPorts[0], 40001);
  assert.equal(cdpPorts.length, CDP_TIMEOUT_MS / CDP_POLL_MS + 1);
  assert.ok(stderr.includes("browser cdp port did not open"));
  assert.deepEqual(stopped, ["chromium", "browser-service", "xvfb"]);
});

test("CDP 포트가 정한 시간 안에 늦게 열리면 끝내지 않는다", async (t) => {
  const { code, cdpPorts } = await runMain(t, {
    chromiumExit: null,
    cdpOpensAfter: 10,
    stopAfterCdpOpens: true,
  });

  assert.equal(code, 0);
  assert.equal(cdpPorts.length, 11);
});

test(
  "자기 자신에게 붙은 접속이 쥔 포트는 열리지 않은 것으로 보고, 연결을 받기 시작하면 열린 것으로 본다",
  { skip: process.platform !== "linux" && "/proc/net/tcp 가 없다" },
  async (t) => {
    const server = createServer().listen(0, "127.0.0.1");
    await once(server, "listening");
    const { port } = server.address() as AddressInfo;
    assert.equal(listening(port), true);
    server.close();
    await once(server, "close");
    assert.equal(listening(port), false);

    const own = connect({
      port,
      host: "127.0.0.1",
      localPort: port,
      localAddress: "127.0.0.1",
    });
    t.after(() => own.destroy());
    await once(own, "connect");
    assert.equal(own.remotePort, own.localPort);
    assert.equal(listening(port), false);
  },
);

test("Chromium 이 닫기 요청에 답하고도 끝나지 않으면 정한 시간 뒤 강제로 끝낸다", async () => {
  const stopped: string[] = [];
  const chromium = new FakeChild("chromium", stopped);

  await stopChromium(chromium, async () => true, 50);

  assert.equal(chromium.exitCode, -9);
  assert.deepEqual(stopped, []);
});

test("닫기 요청과 종료 신호에 모두 답이 없어도 정한 시간 뒤 강제로 끝낸다", async (t) => {
  captureStderr(t);
  const chromium = new FakeChild("chromium", []);
  chromium.terminate = () => {};

  await stopChromium(chromium, async () => false, 50);

  assert.equal(chromium.exitCode, -9);
});

test("닫기 요청은 연결을 받고 답하지 않는 Chromium 을 정한 시간까지만 기다린다", async (t) => {
  const silent = createServer(() => {}).listen(0, "127.0.0.1");
  await once(silent, "listening");
  t.after(() => {
    silent.closeAllConnections();
    silent.close();
  });
  const { port } = silent.address() as AddressInfo;

  const started = performance.now();
  assert.equal(await closeChromium(port, 100), false);
  assert.ok(performance.now() - started < 2_000);
});
