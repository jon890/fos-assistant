// 이미지의 시작 스크립트로 실제 Chromium 을 켜고 끄며 로그인 쿠키가 다음 기동에 남는지 본다.
// 시작 스크립트와 Xvfb 가 이미지 안에만 있어 browser-image workflow 가 컨테이너에서 돌린다. TEST_CHROMIUM 이 없으면 건너뛴다.

import assert from "node:assert/strict";
import { type ChildProcess, spawn } from "node:child_process";
import { randomInt } from "node:crypto";
import { once } from "node:events";
import {
  mkdirSync,
  mkdtempSync,
  readdirSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { createServer } from "node:http";
import { type AddressInfo, createServer as createTcp } from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { describe, type TestContext, test } from "node:test";
import { lastWords, until } from "../support/live-browser.ts";

const ENTRYPOINT = "/usr/local/bin/browser-entrypoint.ts";
// Control Plane 이 컨테이너를 멈출 때 주는 시간이다. 이보다 늦으면 Docker 가 컨테이너째 강제로 끝낸다
const CONTAINER_STOP_MS = 10_000;

/** Control Plane 이 새로 만드는 것과 같은 프로필이다. 이전 세션을 이어서 열어 세션 쿠키도 돌아온다. */
function newProfile(t: TestContext): string {
  const profile = mkdtempSync(join(tmpdir(), "browser-shutdown-"));
  t.after(() => rmSync(profile, { recursive: true, force: true }));
  mkdirSync(join(profile, "Default"));
  writeFileSync(
    join(profile, "Default", "Preferences"),
    '{"session":{"restore_on_startup":1}}',
  );
  return profile;
}

interface Browser {
  entrypoint: ChildProcess;
  cdp: string;
}

/** 그 포트에서 지금 받을 수 있는가. */
async function vacant(port: number): Promise<boolean> {
  const server = createTcp();
  const free = await new Promise<boolean>((resolve) => {
    server.once("error", () => resolve(false));
    server.listen(port, "127.0.0.1", () => resolve(true));
  });
  if (free) await new Promise((resolve) => server.close(resolve));
  return free;
}

/**
 * 시작 스크립트에 줄 기준 포트다. Chromium 은 다음 포트, 서비스는 그 다음 포트에서 받는다.
 * 커널이 연결의 출발 포트로 나눠 주는 범위보다 아래에서 고른다. 범위 안이면 뜨기를 기다리며 되풀이하는 접속이 그 포트를
 * 출발 포트로 받아 자기 자신에게 붙을 수 있다. 그러면 Chromium 은 CDP 포트를 열지 못하고도 끝나지 않는다.
 * 아래 끝은 Node 의 fetch 가 접속을 거부하는 포트(가장 큰 것이 10080) 위로 둔다.
 */
async function basePort(): Promise<number> {
  const range = readFileSync("/proc/sys/net/ipv4/ip_local_port_range", "utf8");
  const lowest = Number(range.trim().split(/\s+/)[0]);
  for (;;) {
    const port = randomInt(10080, lowest - 2);
    if ((await vacant(port + 1)) && (await vacant(port + 2))) return port;
  }
}

async function startBrowser(t: TestContext, profile: string): Promise<Browser> {
  const port = await basePort();
  const entrypoint = spawn(process.execPath, [ENTRYPOINT], {
    env: {
      ...process.env,
      BROWSER_PROFILE_DIR: profile,
      BROWSER_CDP_PORT: String(port),
      BROWSER_BACKEND_ADDRESS: "127.0.0.1",
    },
    stdio: ["ignore", "pipe", "pipe"],
  });
  let output = "";
  for (const stream of [entrypoint.stdout, entrypoint.stderr])
    stream.on("data", (chunk) => (output += chunk));
  const state = () =>
    `시작 프로세스의 종료 코드 ${entrypoint.exitCode}, 신호 ${entrypoint.signalCode}, 출력:\n${lastWords(output)}\n`;
  const cdp = `http://127.0.0.1:${port + 1}`;
  // SIGKILL 이면 Chromium 과 서비스가 남아 출력 pipe 를 잡고 테스트가 끝나지 않는다. 시작 스크립트가 함께 끄게 한다
  t.after(async () => {
    if (entrypoint.exitCode === null && entrypoint.signalCode === null)
      await stopBrowser({ entrypoint, cdp });
  });
  await until(
    async () => {
      if (entrypoint.exitCode !== null || entrypoint.signalCode !== null)
        throw new Error(`Chromium 이 켜지기 전에 끝났다. ${state()}`);
      return fetch(`${cdp}/json/version`).then(
        (response) => response.ok,
        () => false,
      );
    },
    30_000,
    () => `${state()}Chromium 이 켜지는 것`,
  );
  return { entrypoint, cdp };
}

/** 컨테이너를 멈출 때처럼 SIGTERM 을 보내고 종료 코드와 걸린 시간을 돌려준다. */
async function stopBrowser({ entrypoint }: Browser) {
  const started = performance.now();
  const exited = once(entrypoint, "exit");
  entrypoint.kill("SIGTERM");
  const [code] = (await exited) as [number | null];
  return { code, ms: performance.now() - started };
}

/** 브라우저에 있는 127.0.0.1 쿠키의 이름이다. */
async function cookieNames({ cdp }: Browser): Promise<string[]> {
  const version = (await (await fetch(`${cdp}/json/version`)).json()) as {
    webSocketDebuggerUrl: string;
  };
  const socket = new WebSocket(version.webSocketDebuggerUrl);
  try {
    await once(socket, "open");
    socket.send(JSON.stringify({ id: 1, method: "Storage.getCookies" }));
    const [message] = (await once(socket, "message")) as [MessageEvent];
    const { result } = JSON.parse(String(message.data)) as {
      result: { cookies: { name: string; domain: string }[] };
    };
    return result.cookies
      .filter(({ domain }) => domain === "127.0.0.1")
      .map(({ name }) => name)
      .sort();
  } finally {
    socket.close();
  }
}

/** 이 프로필을 쓰는 Chromium 의 본체 프로세스다. 렌더러 같은 자식은 --type 인자를 갖는다. */
function chromiumPid(profile: string): number {
  const pid = readdirSync("/proc").find((name) => {
    if (!/^\d+$/.test(name)) return false;
    try {
      const args = readFileSync(`/proc/${name}/cmdline`, "utf8").split("\0");
      return (
        args.includes(`--user-data-dir=${profile}`) &&
        !args.some((arg) => arg.startsWith("--type="))
      );
    } catch {
      return false;
    }
  });
  assert.ok(pid, "Chromium 본체 프로세스를 찾지 못했다");
  return Number(pid);
}

describe(
  "이미지의 Chromium 끄기",
  { skip: !process.env.TEST_CHROMIUM, timeout: 90_000 },
  () => {
    test("로그인 쿠키를 받은 직후 브라우저를 꺼도 다시 켜면 유지 쿠키와 세션 쿠키가 남아 있다", async (t) => {
      const site = createServer((_, response) => {
        response.setHeader("Set-Cookie", [
          "keep=1; Max-Age=86400; Path=/",
          "session=1; Path=/",
        ]);
        response.end("<title>login</title>");
      }).listen(0, "127.0.0.1");
      await once(site, "listening");
      t.after(() => {
        site.closeAllConnections();
        site.close();
      });
      const { port } = site.address() as AddressInfo;
      const profile = newProfile(t);
      const first = await startBrowser(t, profile);
      await fetch(
        `${first.cdp}/json/new?${encodeURIComponent(`http://127.0.0.1:${port}/`)}`,
        { method: "PUT" },
      );
      await until(
        async () => (await cookieNames(first)).length === 2,
        10_000,
        "로그인 쿠키",
      );

      assert.equal((await stopBrowser(first)).code, 0);
      // 다시 켠 브라우저가 이전 탭을 열며 쿠키를 새로 받지 않게 사이트를 먼저 닫는다
      site.closeAllConnections();
      site.close();
      const second = await startBrowser(t, profile);

      assert.deepEqual(await cookieNames(second), ["keep", "session"]);
      await stopBrowser(second);
    });

    test("Chromium 이 멈춰 닫기 요청에 답하지 않아도 컨테이너를 멈추는 시간 안에 모두 꺼진다", async (t) => {
      const profile = newProfile(t);
      const browser = await startBrowser(t, profile);
      const pid = chromiumPid(profile);
      process.kill(pid, "SIGSTOP");

      const { code, ms } = await stopBrowser(browser);

      assert.equal(code, 0);
      assert.ok(ms < CONTAINER_STOP_MS, `끄는 데 ${Math.round(ms)}ms 걸렸다`);
      assert.throws(() => process.kill(pid, 0), { code: "ESRCH" });
    });
  },
);
