// 브라우저 이미지를 합성 망과 빈 프로필로 띄워 CDP 와 화면, 접속 제한, 자원 사용량을 확인하고 모두 지운다.
//
// CI 의 이미지 검사와 사람이 하는 로컬 측정이 함께 쓴다. 우리 환경의 값은 받지 않는다.
// 이미지는 --backend-address, --cdp-port, --profile-dir 을 빌드 인자로 넣어 만든 것이어야 한다.
//
//   node browser-image/scripts/probe.ts --image <태그> --subnet <망> --backend-address <망 안 주소> --cdp-port <포트> \
//       --profile-dir <컨테이너 안 프로필 경로> \
//       [--url <주소> ...] [--settle 초] [--idle 초] [--shm-mb MB] [--memory-mb MB]
//
// 출력은 JSON 줄이다. 확인이 실패하면 종료 코드 1 이다. 열어 본 화면의 글자는 내지 않고 제목과 상태 코드만 낸다.

import { execFileSync, spawnSync } from "node:child_process";
import { randomBytes } from "node:crypto";
import { mkdtempSync, rmdirSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { parseArgs } from "node:util";

// 이미지 안의 node 로 돌리는 CDP 손님이다. backend 자리(허용 주소)에서 브라우저에 붙는다.
const CLIENT = String.raw`
const address = process.env.PROBE_ADDRESS, port = Number(process.env.PROBE_PORT);
const urls = JSON.parse(process.env.PROBE_URLS), settle = Number(process.env.PROBE_SETTLE) * 1000;
const base = "http://" + address + ":" + port;
async function get(path) {
  const response = await fetch(base + path, { signal: AbortSignal.timeout(5000) });
  if (response.status !== 200) throw new Error("status " + response.status);
  return response.json();
}
const version = await get("/json/version");
const target = (await get("/json/list")).find(item => item.type === "page");
const socket = new WebSocket("ws://" + address + ":" + port + "/devtools/page/" + target.id);
await new Promise((resolve, reject) => { socket.onopen = resolve; socket.onerror = () => reject(new Error("websocket failed")); });
let nextId = 0;
const waiting = new Map();
let events = [];
socket.onmessage = message => {
  const data = JSON.parse(message.data);
  const resolve = data.id !== undefined && waiting.get(data.id);
  if (resolve) { waiting.delete(data.id); resolve(data); } else events.push(data);
};
// 연결이 끊기면 기다리던 명령을 모두 실패로 끝낸다
socket.onclose = () => { for (const resolve of waiting.values()) resolve({ error: "socket closed" }); waiting.clear(); };
// 명령마다 응답을 기다리는 시간이다. 옮기기 전 Python 의 소켓 timeout 과 같다. 지나면 소켓을 닫고 오류로 끝내 정리 절차가 돈다
const COMMAND_TIMEOUT_MS = 30000;
async function send(method, params = {}) {
  const id = ++nextId;
  let timer;
  const reply = await new Promise(resolve => {
    waiting.set(id, resolve);
    timer = setTimeout(() => { waiting.delete(id); resolve({ error: "timeout " + method }); socket.close(); }, COMMAND_TIMEOUT_MS);
    socket.send(JSON.stringify({ id, method, params }));
  });
  clearTimeout(timer);
  if (reply.error) throw new Error(JSON.stringify(reply.error));
  return reply.result;
}
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));
async function waitEvent(method, ms) {
  const deadline = Date.now() + ms;
  while (Date.now() < deadline) {
    const index = events.findIndex(event => event.method === method);
    if (index >= 0) return events.splice(index, 1)[0];
    await sleep(50);
  }
  return null;
}
async function evaluate(expression) {
  return (await send("Runtime.evaluate", { expression, returnByValue: true })).result.value;
}
// 화면 안에서 돌릴 식이다. node 에서 부르지 않고 함수의 소스만 보낸다
const identityExpression = "(" + (() => JSON.stringify({
  userAgent: navigator.userAgent, webdriver: navigator.webdriver, platform: navigator.platform,
  brands: (navigator.userAgentData && navigator.userAgentData.brands || []).map(b => b.brand),
  screen: [screen.width, screen.height], inner: [innerWidth, innerHeight], outer: [outerWidth, outerHeight],
  renderer: (() => { try { const gl = document.createElement("canvas").getContext("webgl");
    const ext = gl && gl.getExtension("WEBGL_debug_renderer_info");
    return ext ? gl.getParameter(ext.UNMASKED_RENDERER_WEBGL) : (gl ? "webgl" : null); } catch (e) { return null; } })(),
})).toString() + ")()";
const identity = await evaluate(identityExpression);
const result = { browser: version.Browser, identity: JSON.parse(identity) };
result.screenshot_bytes = Buffer.from((await send("Page.captureScreenshot", { format: "png" })).data, "base64").length;
await send("Page.enable");
await send("Page.startScreencast", { format: "jpeg", quality: 60, everyNthFrame: 1 });
await evaluate("document.body && (document.body.style.background = '#'+Math.floor(Math.random()*16777215).toString(16)), 1");
const frame = await waitEvent("Page.screencastFrame", 10000);
if (frame) {
  await send("Page.screencastFrameAck", { sessionId: frame.params.sessionId });
  const metadata = frame.params.metadata;
  result.screencast = { bytes: Buffer.from(frame.params.data, "base64").length, device: [metadata.deviceWidth, metadata.deviceHeight] };
} else {
  result.screencast = null;
}
await send("Page.stopScreencast");
await send("Network.enable");
const pages = [];
for (const url of urls) {
  events = [];
  const frameId = (await send("Page.navigate", { url })).frameId;
  await sleep(settle);
  const documents = events.filter(event => event.method === "Network.responseReceived" && event.params.type === "Document");
  const document = documents.find(event => event.params.frameId === frameId)?.params.response;
  const headers = Object.fromEntries(Object.entries(document?.headers ?? {}).map(([key, value]) => [key.toLowerCase(), value]));
  const failedFrames = documents.filter(event => event.params.frameId !== frameId && event.params.response.status >= 400).length;
  pages.push({ url, status: document ? document.status : null, server: headers.server ?? null, failed_frames: failedFrames,
    title: ((await evaluate("document.title")) || "").slice(0, 80),
    brands: await evaluate("navigator.userAgentData ? navigator.userAgentData.brands.map(b => b.brand) : null") });
}
result.pages = pages;
console.log(JSON.stringify(result));
socket.close();
`;

// 허용 주소가 아닌 자리에서 중계와 Chrome 의 loopback 포트에 닿아 본다. 둘 다 거절돼야 한다.
const DENIED = String.raw`
import net from "node:net";
const address = process.env.PROBE_ADDRESS, port = Number(process.env.PROBE_PORT);
let peerAccepted = true;
try {
  await fetch("http://" + address + ":" + port + "/json/version", { signal: AbortSignal.timeout(3000) });
} catch {
  peerAccepted = false;
}
if (peerAccepted) throw new Error("peer CDP was accepted");
console.log("peer_cdp: rejected");
const accepted = await new Promise(resolve => {
  const socket = net.connect({ host: address, port: port + 1, timeout: 2000 });
  socket.once("connect", () => { socket.destroy(); resolve(true); });
  socket.once("error", () => resolve(false));
  socket.once("timeout", () => { socket.destroy(); resolve(false); });
});
if (accepted) throw new Error("loopback CDP was exposed");
console.log("direct_chrome_cdp: rejected");
`;

// 이미지 안의 node 로 받는 쪽이 준비됐는지 본다.
const READY = "const r = await fetch('http://' + process.env.PROBE_ADDRESS + ':' + process.env.PROBE_PORT + '/json/version', { signal: AbortSignal.timeout(2000) }); if (r.status !== 200) process.exit(1);";

// 컨테이너 cgroup 의 메모리, 프로세스 수, CPU 누적 사용 시간을 읽는다.
const CGROUP = "const fs = require('fs'); const r = k => fs.readFileSync('/sys/fs/cgroup/' + k, 'utf8').trim();"
  + "const cpu = Object.fromEntries(r('cpu.stat').split('\\n').map(line => line.split(' ')));"
  + "console.log(JSON.stringify({ memory_current: Number(r('memory.current')), memory_peak: Number(r('memory.peak')),"
  + "pids_current: Number(r('pids.current')), cpu_usec: Number(cpu.usage_usec) }));";

// 측정 컨테이너의 로그는 남기지 않는다.
const QUIET = ["--log-driver", "none"];

function docker(args: string[], options: { input?: string; quiet?: boolean } = {}): string {
  return execFileSync("docker", args, {
    encoding: "utf8", input: options.input, stdio: ["pipe", "pipe", options.quiet ? "ignore" : "inherit"],
  }).trim();
}

function emit(value: unknown): void {
  console.log(JSON.stringify(value));
}

/** IPv4 주소를 32비트 정수로 바꾼다. */
export function ipv4ToNumber(text: string): number {
  const parts = text.split(".");
  if (parts.length !== 4 || parts.some(part => !/^\d{1,3}$/.test(part) || Number(part) > 255)) throw new Error(`IPv4 주소가 아니다: ${text}`);
  return parts.reduce((value, part) => value * 256 + Number(part), 0);
}

export function numberToIpv4(value: number): string {
  return [24, 16, 8, 0].map(shift => Math.floor(value / 2 ** shift) % 256).join(".");
}

/** `a.b.c.d/n` 망 안에 주소가 있는지 본다. */
export function inSubnet(address: string, subnet: string): boolean {
  const [network, bits] = subnet.split("/");
  const prefix = Number(bits);
  if (!Number.isInteger(prefix) || prefix < 0 || prefix > 32) throw new Error(`망 표기가 아니다: ${subnet}`);
  const size = 2 ** (32 - prefix);
  const start = ipv4ToNumber(network);
  if (start % size !== 0) throw new Error(`망 주소에 호스트 비트가 있다: ${subnet}`);
  const value = ipv4ToNumber(address);
  return value >= start && value < start + size;
}

function cgroup(identifier: string): Record<string, number> {
  return JSON.parse(docker(["exec", identifier, "node", "-e", CGROUP]));
}

function main(): number {
  const { values } = parseArgs({
    options: {
      image: { type: "string" }, subnet: { type: "string" }, "backend-address": { type: "string" },
      "cdp-port": { type: "string" }, "profile-dir": { type: "string" }, url: { type: "string", multiple: true, default: [] },
      // 주소마다 열고 기다리는 초
      settle: { type: "string", default: "8" },
      // 다 연 뒤 CPU 사용률을 재는 초
      idle: { type: "string", default: "10" },
      "shm-mb": { type: "string" }, "memory-mb": { type: "string" },
    },
  });
  const { image, subnet } = values;
  const backendAddress = values["backend-address"];
  const profileDir = values["profile-dir"];
  const cdpPort = Number(values["cdp-port"]);
  if (!image || !subnet || !backendAddress || !profileDir || !Number.isInteger(cdpPort)) {
    console.error("--image, --subnet, --backend-address, --cdp-port, --profile-dir 이 필요하다");
    return 2;
  }
  const settle = Number(values.settle);
  const idle = Number(values.idle);
  const browserAddress = numberToIpv4(ipv4ToNumber(backendAddress) + 1);
  const peerAddress = numberToIpv4(ipv4ToNumber(backendAddress) + 2);
  if (!inSubnet(peerAddress, subnet)) {
    console.error("backend address must leave two addresses in the subnet");
    return 2;
  }
  const network = "browser-probe-" + randomBytes(6).toString("hex");
  let identifier: string | null = null;
  const directory = mkdtempSync(join(tmpdir(), "browser-probe-"));
  docker(["network", "create", "--subnet", subnet, network]);
  try {
    // 프로필 디렉터리를 이미지의 browser 사용자에게 준다. UID 는 이미지에 들어 있어 여기서 알 필요가 없다.
    const mount = `${directory}:${profileDir}`;
    docker(["run", "--rm", ...QUIET, "--user", "0", "--entrypoint", "chown", "-v", mount, image, "browser:browser", profileDir]);
    const limits: string[] = [];
    if (values["shm-mb"]) limits.push("--shm-size", `${values["shm-mb"]}m`);
    if (values["memory-mb"]) limits.push("--memory", `${values["memory-mb"]}m`, "--memory-swap", `${values["memory-mb"]}m`);
    const started = performance.now();
    // proxy 가 강제하는 격리(init, capability 없음, no-new-privileges, 재시작 없음)와 같게 띄운다.
    identifier = docker(["run", "-d", ...QUIET, "--init", "--network", network, "--ip", browserAddress,
      "--cap-drop", "ALL", "--security-opt", "no-new-privileges", "--restart", "no",
      ...limits, "-v", `${mount}:rw`, image]);
    const clientEnv = ["-e", `PROBE_ADDRESS=${browserAddress}`, "-e", `PROBE_PORT=${cdpPort}`];
    const asBackend = ["run", "--rm", "-i", ...QUIET, "--network", network, "--ip", backendAddress, "--entrypoint", "node", ...clientEnv];
    let ready = false;
    while (performance.now() - started < 30_000 && !ready) {
      const result = spawnSync("docker", [...asBackend, image, "--input-type=module", "-e", READY], { stdio: "ignore" });
      ready = result.status === 0;
      if (!ready) Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, 500);
    }
    if (!ready) throw new Error("CDP did not answer within 30 seconds");
    emit({ ready_seconds: Math.round((performance.now() - started) / 10) / 100 });
    emit({ after_start: cgroup(identifier) });
    const result = JSON.parse(docker([...asBackend, "-e", `PROBE_URLS=${JSON.stringify(values.url)}`, "-e", `PROBE_SETTLE=${settle}`,
      image, "--input-type=module", "-"], { input: CLIENT }));
    emit(result);
    const before = cgroup(identifier);
    Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, idle * 1000);
    const after = cgroup(identifier);
    emit({ after_pages: after, idle_cpu_percent: Math.round((after.cpu_usec - before.cpu_usec) / (idle * 10 ** 4) * 10) / 10 });
    emit({ rejections: docker(["run", "--rm", "-i", ...QUIET, "--network", network, "--ip", peerAddress, "--cap-drop", "ALL",
      "--security-opt", "no-new-privileges", "--entrypoint", "node", ...clientEnv, image, "--input-type=module", "-"], { input: DENIED }).split("\n") });
    const identity = result.identity;
    const problems: string[] = [];
    const brands: string[] = [...identity.brands, ...result.pages.flatMap((item: { brands: string[] | null }) => item.brands ?? [])];
    if (identity.userAgent.includes("Headless") || brands.some(brand => brand.includes("Headless"))) problems.push("headless marker in user agent");
    if (identity.webdriver !== false) problems.push("navigator.webdriver is not false");
    if (!result.screenshot_bytes) problems.push("empty screenshot");
    if (!result.screencast) problems.push("no screencast frame");
    if (problems.length) {
      emit({ problems });
      return 1;
    }
    return 0;
  } finally {
    if (identifier) docker(["rm", "-f", identifier]);
    // 이미지 사용자 소유로 남은 프로필 파일은 호스트 사용자가 지우지 못할 수 있어 컨테이너 안에서 지운다.
    // 폴더 자체도 호스트 사용자에게 돌려준다. Linux 의 /tmp 는 sticky 라 주인만 폴더를 지울 수 있다.
    const mountBack = ["run", "--rm", ...QUIET, "--user", "0", "-v", `${directory}:${profileDir}`];
    spawnSync("docker", [...mountBack, "--entrypoint", "find", image, profileDir, "-mindepth", "1", "-delete"], { stdio: "inherit" });
    spawnSync("docker", [...mountBack, "--entrypoint", "chown", image, `${process.getuid!()}:${process.getgid!()}`, profileDir], { stdio: "inherit" });
    try {
      rmdirSync(directory);
    } finally {
      docker(["network", "rm", network]);
    }
  }
}

if (import.meta.main) process.exitCode = main();
