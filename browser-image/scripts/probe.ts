// 브라우저 이미지를 합성 망과 빈 프로필로 띄워 CDP 와 화면, 접속 제한, 자원 사용량, 브라우저 서비스를 확인하고 모두 지운다.
//
// 컨테이너를 세 번 띄운다. 열쇠 파일 없이 한 번(지금 검사와 앞 Control Plane 의 쓰임), 합성 열쇠 파일을 두고 한 번
// (서명, 열쇠 파일 지우기, 서비스만 다시 띄우기, 기록, 프로세스 수와 서비스 메모리), 같은 프로필로 다시 한 번(앞 기록이 남는지)이다.
//
// CI 의 이미지 검사와 사람이 하는 로컬 측정이 함께 쓴다. 우리 환경의 값은 받지 않는다.
// 이미지는 --backend-address, --cdp-port, --profile-dir 을 빌드 인자로 넣어 만든 것이어야 한다.
//
//   node browser-image/scripts/probe.ts --image <태그> --subnet <망> --backend-address <망 안 주소> --cdp-port <포트> \
//       --profile-dir <컨테이너 안 프로필 경로> \
//       [--url <주소> ...] [--settle 초] [--idle 초] [--shm-mb MB] [--memory-mb MB] [--pids-limit 수] [--renderer-limit 수]
//
// 출력은 JSON 줄이다. 확인이 실패하면 종료 코드 1 이다. 열어 본 화면의 글자는 내지 않고 제목과 상태 코드만 낸다.

import { spawnSync } from "node:child_process";
import { randomBytes } from "node:crypto";
import { mkdtempSync, readFileSync, rmdirSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { parseArgs } from "node:util";
import { SERVICE_HEAP_MB } from "../entrypoint.ts";
import { FIELDS } from "../service/action-log.ts";
import { probeTls } from "./probe-tls.ts";
import { loginScreen } from "../service/login-screen.ts";
import { pageExpression } from "../service/page-read.ts";
import { OPERATIONS } from "../service/protocol.ts";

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
// 확인 창이 Chromium 에 그대로 남는지 본다
events = [];
await evaluate("setTimeout(() => alert('probe'), 0), 1");
const dialog = await waitEvent("Page.javascriptDialogOpening", 5000);
result.dialog_seen = dialog !== null;
if (dialog) await send("Page.handleJavaScriptDialog", { accept: true });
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

// 기존 중계 포트와 Chromium 은 밖에서 연결할 수 없다. 서비스는 backend 주소에서만 받는다.
const DENIED = String.raw`
import net from "node:net";
const address = process.env.PROBE_ADDRESS, port = Number(process.env.PROBE_PORT);
for (const target of [port,port+1]) {
  const accepted = await new Promise(resolve => {
    const socket = net.connect({ host: address, port: target, timeout: 2000 });
    socket.once("connect", () => { socket.destroy(); resolve(true); });
    socket.once("error", () => resolve(false));
    socket.once("timeout", () => { socket.destroy(); resolve(false); });
  });
  if (accepted) throw new Error("CDP was exposed");
}
console.log("external_cdp: rejected");
if (process.env.PROBE_BACKEND) process.exit(0);
let serviceAccepted = true;
try {
  await fetch("http://" + address + ":" + (port + 2) + "/v1/ready", { signal: AbortSignal.timeout(3000) });
} catch {
  serviceAccepted = false;
}
if (serviceAccepted) throw new Error("peer service was accepted");
console.log("peer_service: rejected");
`;

// 이미지 안의 node 로 받는 쪽이 준비됐는지 본다.
const READY =
  "const r = await fetch('http://' + process.env.PROBE_ADDRESS + ':' + process.env.PROBE_PORT + '/json/version', { signal: AbortSignal.timeout(2000) }); if (r.status !== 200) process.exit(1);";

// 컨테이너 cgroup 의 메모리, 프로세스 수, CPU 누적 사용 시간을 읽는다.
const CGROUP =
  "const fs = require('fs'); const r = k => fs.readFileSync('/sys/fs/cgroup/' + k, 'utf8').trim();" +
  "const cpu = Object.fromEntries(r('cpu.stat').split('\\n').map(line => line.split(' ')));" +
  "console.log(JSON.stringify({ memory_current: Number(r('memory.current')), memory_peak: Number(r('memory.peak'))," +
  "pids_current: Number(r('pids.current')), cpu_usec: Number(cpu.usage_usec) }));";

type ServiceProcess = {
  pid: number;
  rss_kb: number;
  hwm_kb: number;
  threads: number;
  heap: Heap;
};
type Heap = { live: number; used: number; settled: number | null };
/** INSIDE 가 동작마다 내는 값이다. */
type InsideResults = {
  downloads: boolean;
  heap: Heap;
  heap_settled: number;
  key_present: boolean;
  listeners: string[];
  log: string[];
  processes: number;
  renderer_limit: string | null;
  service: ServiceProcess | null;
  stream_leak: boolean;
};
/** TABS 가 동작마다 내는 값이다. */
type TabsResults = {
  list: { id: string; url: string }[];
  open: string[];
  cookies: { name: string; value: string; domain: string }[];
};
/** 서비스 동작마다 이 검사가 읽는 결과 칸이다. */
type ServiceResults = {
  ready: { chromium: boolean; operations: string[] };
  "startup.trim": { closed: number };
  "screen.tabs": { currentTabId?: string };
  "screen.read": { documentUrl: string; page?: { url?: string } };
  "screen.screenshot": { imageBase64?: string };
};
/** SERVICE_CALL 의 출력이다. 닿지 못하면 error 만 있다. */
type ServiceAnswer<Result> = {
  status?: number;
  body?: { code?: string; result?: Result };
  signed?: boolean;
  verified?: boolean;
  error?: string;
};

// 측정 컨테이너의 로그는 남기지 않는다.
const QUIET = ["--log-driver", "none"];

function docker(
  args: string[],
  options: { input?: string; quiet?: boolean } = {},
): string {
  const run = spawnSync("docker", args, {
    encoding: "utf8",
    input: options.input,
    stdio: ["pipe", "pipe", options.quiet ? "ignore" : "inherit"],
    maxBuffer: 8 * 1024 * 1024,
  });
  if (run.status !== 0)
    throw new Error(
      "docker " +
        args[0] +
        " 실패: " +
        (run.status ?? run.error?.name ?? "signal"),
    );
  return run.stdout.trim();
}

function emit(value: unknown): void {
  console.log(JSON.stringify(value));
}

/** IPv4 주소를 32비트 정수로 바꾼다. */
export function ipv4ToNumber(text: string): number {
  const parts = text.split(".");
  if (
    parts.length !== 4 ||
    parts.some((part) => !/^\d{1,3}$/.test(part) || Number(part) > 255)
  )
    throw new Error(`IPv4 주소가 아니다: ${text}`);
  return parts.reduce((value, part) => value * 256 + Number(part), 0);
}

export function numberToIpv4(value: number): string {
  return [24, 16, 8, 0]
    .map((shift) => Math.floor(value / 2 ** shift) % 256)
    .join(".");
}

/** `a.b.c.d/n` 망 안에 주소가 있는지 본다. */
export function inSubnet(address: string, subnet: string): boolean {
  const [network, bits] = subnet.split("/");
  const prefix = Number(bits);
  if (!Number.isInteger(prefix) || prefix < 0 || prefix > 32)
    throw new Error(`망 표기가 아니다: ${subnet}`);
  const size = 2 ** (32 - prefix);
  const start = ipv4ToNumber(network);
  if (start % size !== 0)
    throw new Error(`망 주소에 호스트 비트가 있다: ${subnet}`);
  const value = ipv4ToNumber(address);
  return value >= start && value < start + size;
}

function cgroup(identifier: string): Record<string, number> {
  return JSON.parse(docker(["exec", identifier, "node", "-e", CGROUP]));
}

// 브라우저 서비스를 backend 자리에서 부른다. 서명은 이미지 안의 서비스 원본(protocol.ts)으로 만든다.
// PROBE_MODE 가 signed 면 맞는 열쇠, wrong_key 면 다른 열쇠, unsigned 면 서명 머리 없이 보낸다.
// 응답 서명은 늘 맞는 열쇠로 확인한다.
const SERVICE_CALL = String.raw`
const { HEADERS, authKey, signRequest, signResponse } = await import("/usr/local/lib/browser-service/protocol.ts");
const { randomBytes } = await import("node:crypto");
const address = process.env.PROBE_ADDRESS, port = Number(process.env.PROBE_PORT) + 2;
const op = process.env.PROBE_OP, method = process.env.PROBE_METHOD, mode = process.env.PROBE_MODE;
const realKey = Buffer.from(process.env.PROBE_KEY || "", "base64");
const key = mode === "wrong_key" ? randomBytes(32) : realKey;
const path = "/v1/" + op, body = method === "GET" ? "" : process.env.PROBE_BODY ?? "{}";
const parts = { method, path, caller: "system", time: String(Date.now()), deadline: "10000", nonce: randomBytes(12).toString("base64url"), body };
const headers = mode === "unsigned" ? {} : {
  [HEADERS.time]: parts.time, [HEADERS.nonce]: parts.nonce, [HEADERS.caller]: parts.caller, [HEADERS.deadline]: parts.deadline,
  [HEADERS.signature]: signRequest(authKey(key), parts),
};
try {
  const response = await fetch("http://" + address + ":" + port + path, { method, headers, body: method === "GET" ? undefined : body, signal: AbortSignal.timeout(15000) });
  const text = await response.text();
  const signature = response.headers.get(HEADERS.signature);
  const verified = signature !== null && realKey.length === 32 && signResponse(authKey(realKey), parts.nonce, response.status, text) === signature;
  console.log(JSON.stringify({ status: response.status, body: JSON.parse(text), signed: signature !== null, verified }));
} catch (error) {
  console.log(JSON.stringify({ error: error.cause?.code ?? error.name }));
}
`;

// 컨테이너 안에서 탭 목록을 읽고, 탭을 열고, 합성 쿠키를 읽는다. PROBE_ACTION 이 list, open, cookies 중 하나다.
const TABS = String.raw`
const address = process.env.PROBE_ADDRESS, port = Number(process.env.PROBE_PORT), action = process.env.PROBE_ACTION;
const base = "http://" + address + ":" + port;
async function call(path, method = "GET") {
  const response = await fetch(base + path, { method, signal: AbortSignal.timeout(10000) });
  if (response.status !== 200) throw new Error("status " + response.status);
  return response.json();
}
if (action === "list") {
  const pages = (await call("/json/list")).filter(item => item.type === "page").map(item => ({ id: item.id, url: item.url }));
  console.log(JSON.stringify(pages));
} else if (action === "open") {
  const ids = [];
  for (const url of JSON.parse(process.env.PROBE_URLS)) ids.push((await call("/json/new?" + encodeURIComponent(url), "PUT")).id);
  console.log(JSON.stringify(ids));
} else {
  const path = new URL((await call("/json/version")).webSocketDebuggerUrl).pathname;
  const socket = new WebSocket("ws://" + address + ":" + port + path);
  await new Promise((resolve, reject) => { socket.onopen = resolve; socket.onerror = () => reject(new Error("websocket failed")); });
  const reply = await new Promise(resolve => {
    socket.onmessage = message => resolve(JSON.parse(message.data));
    socket.send(JSON.stringify({ id: 1, method: "Storage.getCookies" }));
  });
  socket.close();
  console.log(JSON.stringify((reply.result?.cookies ?? []).filter(cookie => cookie.name.startsWith("probe"))
    .map(cookie => ({ name: cookie.name, value: cookie.value, domain: cookie.domain }))));
}
`;

// 브라우저 컨테이너 안에서 이미지 사용자로 돈다. PROBE_ACTION 에 따라 서비스 프로세스, 열쇠 파일, 기록, Chromium 인자를 본다.
const INSIDE = String.raw`
const fs = require("fs"), path = require("path");
const profile = process.env.BROWSER_PROFILE_DIR, action = process.env.PROBE_ACTION;
function processes() {
  return fs.readdirSync("/proc").filter(name => /^\d+$/.test(name)).map(pid => {
    try { return { pid: Number(pid), cmdline: fs.readFileSync("/proc/" + pid + "/cmdline", "utf8").split("\0").filter(Boolean) }; } catch { return null; }
  }).filter(Boolean);
}
const heap = pid => JSON.parse(fs.readFileSync("/tmp/probe-heap-" + pid, "utf8"));
const service = () => processes().find(item => item.cmdline.some(arg => arg.endsWith("/browser-service/server.ts")));
function status(pid) {
  const text = fs.readFileSync("/proc/" + pid + "/status", "utf8");
  const field = name => Number((text.match(new RegExp("^" + name + ":\\s+(\\d+)", "m")) || [])[1]);
  return { rss_kb: field("VmRSS"), hwm_kb: field("VmHWM"), threads: field("Threads"),
    heap: heap(pid) };
}
let out;
if (action === "key_present") out = fs.existsSync(path.join(profile, ".fos-service", "key"));
else if (action === "service") { const item = service(); out = item ? { pid: item.pid, ...status(item.pid) } : null; }
else if (action === "heap") out = heap(Number(process.env.PROBE_SERVICE_PID));
else if (action === "heap_settled") {
  // probe-heap.mjs 가 신호를 받아 GC 하고 남은 힙을 적을 때까지 기다린다
  const pid = service().pid, end = Date.now() + 10000;
  process.kill(pid, "SIGUSR2");
  while (heap(pid).settled === null) {
    if (Date.now() > end) throw new Error("남은 힙을 재지 못했다");
    Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, 50);
  }
  out = heap(pid).settled;
}
else if (action === "stream_leak") out = fs.existsSync("/tmp/probe-stream-leak");
else if (action === "signal") { const item = service(); if (item) process.kill(item.pid, process.env.PROBE_SIGNAL); out = item ? item.pid : null; }
else if (action === "listeners") {
  out = ["tcp", "tcp6"].flatMap(file => fs.readFileSync("/proc/net/" + file, "utf8").trim().split("\n").slice(1)
    .map(row => row.trim().split(/\s+/)).filter(row => row[3] === "0A").map(row => row[1])).sort();
} else if (action === "downloads") {
  const folder = path.join(require("os").homedir(), "Downloads");
  out = ["probe-before.txt", "probe-after.txt"].every(name => fs.existsSync(path.join(folder, name))
    && fs.readFileSync(path.join(folder, name), "utf8") === "probe-download");
} else if (action === "processes") out = processes().length;
else if (action === "renderer_limit") {
  const main = processes().find(item => item.cmdline[0]?.endsWith("chromium") && item.cmdline.some(arg => arg.startsWith("--user-data-dir=")) && !item.cmdline.some(arg => arg.startsWith("--type=")));
  out = main ? (main.cmdline.find(arg => arg.startsWith("--renderer-process-limit=")) || "").split("=")[1] ?? null : null;
} else if (action === "log") {
  const folder = path.join(profile, ".fos-service", "log");
  const names = fs.existsSync(folder) ? fs.readdirSync(folder).filter(name => name.endsWith(".jsonl")).sort() : [];
  out = names.flatMap(name => fs.readFileSync(path.join(folder, name), "utf8").split("\n").filter(Boolean));
}
console.log(JSON.stringify(out));
`;

// 서로 다른 사이트의 탭을 만들 작은 웹 서버다. 호스트 이름마다 다른 사이트가 된다. /set-cookie 는 합성 쿠키를 남긴다.
// /entry- 로 시작하는 주소는 여는 항목 검사(tests/entry-image.mjs)가 쓴다. 받은 주소를 기억해 끊은 이동의 요청이 오지 않았는지 보게 한다.
const WEB = String.raw`
const entrySeen = [];
require("http").createServer((request, response) => {
  if (request.url === "/entry-seen") {
    response.writeHead(200, { "content-type": "application/json" });
    return response.end(JSON.stringify(entrySeen));
  }
  if (request.url.startsWith("/entry-")) entrySeen.push(request.url);
  if (request.url === "/entry-hop") {
    response.writeHead(302, { location: "/entry-oauth?client_id=probe&response_type=code" });
    return response.end();
  }
  if (request.url === "/entry-slow") {
    return void setTimeout(() => {
      response.writeHead(302, { location: "http://site2.test:8080/entry-far" });
      response.end();
    }, 1500);
  }
  if (["/probe-before.txt", "/probe-after.txt"].includes(request.url)) {
    response.writeHead(200, { "content-type": "text/plain", "content-disposition": "attachment; filename=" + request.url.slice(1) });
    return response.end("probe-download");
  }
  const headers = { "content-type": "text/html" };
  if (request.url === "/set-cookie") headers["set-cookie"] = "probe_cookie=" + process.env.PROBE_COOKIE + "; Max-Age=86400; Path=/";
  response.writeHead(200, headers);
  response.end("<!doctype html><title>probe " + (request.headers.host || "") + "</title><p>probe</p>");
}).listen(8080, "0.0.0.0");
`;

// 문서 읽기 검사의 첫 응답과 뒤따르는 요청을 구분한다. TLS 인증서는 이 검사에서만 신뢰한다.
const SECURE_WEB = String.raw`
const fs = require("node:fs");
const credentials = JSON.parse(fs.readFileSync("/tmp/probe-server.json", "utf8"));
fs.unlinkSync("/tmp/probe-server.json");
let followed = 0;
let displayIcons = 0;
let displayFrames = 0;
require("node:https").createServer(credentials, (request, response) => {
  if (request.url === "/site-display") {
    response.setHeader("content-type", "text/html; charset=utf-8");
    return response.end('<!doctype html><head><title>probe-display-title</title><meta property="og:site_name" content="probe-display-name"><link rel="icon" href="/display-icon" media="not all"></head><body><iframe src="/display-frame"></iframe><input type="password"></body>');
  }
  if (request.url === "/display-count") {
    response.setHeader("content-type", "application/json");
    return response.end(JSON.stringify({ icons: displayIcons, frames: displayFrames }));
  }
  if (request.url === "/display-icon") {
    displayIcons++;
    response.writeHead(204);
    return response.end();
  }
  if (request.url === "/display-frame") {
    displayFrames++;
    response.setHeader("content-type", "text/html; charset=utf-8");
    return response.end('<title>probe-display-child</title><meta property="og:site_name" content="probe-display-child">');
  }
  if (request.url === "/delayed") return;
  if (request.url === "/redirect") {
    response.writeHead(302, { location: "/followed" });
    return response.end();
  }
  if (request.url === "/followed") followed++;
  response.setHeader("content-type", "text/html");
  response.end(request.url === "/oversize" ? "x".repeat(2_000_001) : request.url === "/largest" ? "x".repeat(2_000_000) : "probe-private-html:" + followed);
}).listen(443);
`;

// 웹 서버가 받는 포트다. 이미지 사용자로 돌아 1024 아래 포트를 쓰지 않는다.
const WEB_PORT = 8080;

/** 서로 다른 사이트의 주소를 만든다. .test 는 공개 접미사 목록에 없어 호스트 이름마다 다른 사이트다. 첫 주소가 합성 쿠키를 남긴다. */
export function siteUrls(count: number): string[] {
  return Array.from(
    { length: count },
    (_, index) =>
      `http://site${index + 1}.test:${WEB_PORT}/${index === 0 ? "set-cookie" : ""}`,
  );
}

export function siteHosts(count: number): string[] {
  return Array.from({ length: count }, (_, index) => `site${index + 1}.test`);
}

/** 기록 줄마다 정한 칸 밖의 칸이 있거나 JSON 이 아닌 줄을 찾는다. */
export function logLineProblems(
  lines: string[],
  fields: readonly string[],
): string[] {
  const problems: string[] = [];
  for (const [index, line] of lines.entries()) {
    let parsed: unknown;
    try {
      parsed = JSON.parse(line);
    } catch {
      problems.push(`log line ${index} is not json`);
      continue;
    }
    const extra = Object.keys(parsed as object).filter(
      (name) => !fields.includes(name),
    );
    if (extra.length)
      problems.push(`log line ${index} has fields ${extra.join(",")}`);
  }
  return problems;
}

// 뜬 직후보다 GC 뒤에 남은 힙이 늘어도 되는 크기다. 처음 쓰는 코드와 연결 상태, 다루는 중인 응답이 차지하는 몫에 여유를 더했다.
// 측정값은 docs/features/browser/browser-service/design.md 의 "검증 전략" 이 갖는다.
export const HEAP_GROWTH_MB = 8;

/** GC 뒤에 남은 힙의 최대(live)로 상한의 여유를, 뜬 직후(start)와의 차이로 새는 메모리를 본다. 값은 바이트다. */
export function heapProblems(live: number, start: number): string[] {
  const problems: string[] = [];
  if (!(live > 0 && live * 2 <= SERVICE_HEAP_MB * 1024 ** 2))
    problems.push("서비스 힙 상한이 GC 뒤에 남은 최대 힙의 두 배보다 작다");
  if (!(start > 0 && live - start <= HEAP_GROWTH_MB * 1024 ** 2))
    problems.push("GC 뒤에 남은 힙이 뜬 직후보다 허용 넘게 늘었다");
  return problems;
}

/** 열쇠 글이 출력에 있는지 본다. base64 와 hex 둘 다 찾는다. */
export function leaksKey(text: string, key: Buffer): boolean {
  return (
    text.includes(key.toString("base64")) || text.includes(key.toString("hex"))
  );
}

/** 앞 목록의 탭이 모두 같은 번호와 주소로 뒤 목록에 남아 있는지 본다. */
export function tabsKept(
  before: { id: string; url: string }[],
  after: { id: string; url: string }[],
): boolean {
  return before.every((tab) =>
    after.some((item) => item.id === tab.id && item.url === tab.url),
  );
}

function sleepMs(ms: number): void {
  Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, ms);
}

function main(): number {
  const { values } = parseArgs({
    options: {
      image: { type: "string" },
      subnet: { type: "string" },
      "backend-address": { type: "string" },
      "cdp-port": { type: "string" },
      "profile-dir": { type: "string" },
      url: { type: "string", multiple: true, default: [] },
      // 주소마다 열고 기다리는 초
      settle: { type: "string", default: "8" },
      // 다 연 뒤 CPU 사용률을 재는 초
      idle: { type: "string", default: "10" },
      "shm-mb": { type: "string" },
      "memory-mb": { type: "string" },
      // 컨테이너의 프로세스(스레드 포함) 수 한도다. 주면 컨테이너에 걸고, 렌더러 상한만큼 탭을 연 뒤 그보다 작은지 본다
      "pids-limit": { type: "string" },
      // 이미지가 Chromium 에 주어야 하는 렌더러 상한이다. 주면 실제 인자와 같은지 보고 그만큼 다른 사이트의 탭을 연다
      "renderer-limit": { type: "string" },
    },
  });
  const { image, subnet } = values;
  const backendAddress = values["backend-address"];
  const profileDir = values["profile-dir"];
  const cdpPort = Number(values["cdp-port"]);
  if (
    !image ||
    !subnet ||
    !backendAddress ||
    !profileDir ||
    !Number.isInteger(cdpPort)
  ) {
    console.error(
      "--image, --subnet, --backend-address, --cdp-port, --profile-dir 이 필요하다",
    );
    return 2;
  }
  const settle = Number(values.settle);
  const idle = Number(values.idle);
  const pidsLimit = values["pids-limit"] ? Number(values["pids-limit"]) : null;
  const rendererLimit = values["renderer-limit"]
    ? Number(values["renderer-limit"])
    : null;
  const browserAddress = numberToIpv4(ipv4ToNumber(backendAddress) + 1);
  const peerAddress = numberToIpv4(ipv4ToNumber(backendAddress) + 2);
  const webAddress = numberToIpv4(ipv4ToNumber(backendAddress) + 3);
  if (!inSubnet(webAddress, subnet)) {
    console.error("backend address must leave three addresses in the subnet");
    return 2;
  }
  const network = "browser-probe-" + randomBytes(6).toString("hex");
  const containers: string[] = [];
  const problems: string[] = [];
  const directory = mkdtempSync(join(tmpdir(), "browser-probe-"));
  const mount = `${directory}:${profileDir}`;
  const clientEnv = [
    "-e",
    `PROBE_ADDRESS=${browserAddress}`,
    "-e",
    `PROBE_PORT=${cdpPort}`,
  ];
  // 합성 검사만 브라우저 안에서 Chromium 을 관찰한다. 서명 요청은 허용한 backend 주소를 거쳐 서비스 포트로만 보낸다.
  const internal = [
    "exec",
    "-i",
    "-e",
    "PROBE_ADDRESS=127.0.0.1",
    "-e",
    `PROBE_PORT=${cdpPort + 1}`,
  ];
  const mixed = [
    "exec",
    "-i",
    "-e",
    `PROBE_ADDRESS=${backendAddress}`,
    "-e",
    `PROBE_PORT=${cdpPort}`,
  ];
  let backend: string;
  let identifier: string;
  const limits: string[] = [];
  if (values["shm-mb"]) limits.push("--shm-size", `${values["shm-mb"]}m`);
  if (values["memory-mb"])
    limits.push(
      "--memory",
      `${values["memory-mb"]}m`,
      "--memory-swap",
      `${values["memory-mb"]}m`,
    );
  if (pidsLimit !== null) limits.push("--pids-limit", String(pidsLimit));

  // proxy 가 강제하는 격리(init, capability 없음, no-new-privileges, 재시작 없음)와 같게 띄운다.
  const tls = probeTls();
  const startBrowser = (): string => {
    const identifier = docker([
      "create",
      ...QUIET,
      "--init",
      "--network",
      network,
      "--ip",
      browserAddress,
      "-e",
      `NODE_OPTIONS=--import=${profileDir}/probe-heap.mjs`,
      "--cap-drop",
      "ALL",
      "--security-opt",
      "no-new-privileges",
      "--restart",
      "no",
      ...limits,
      "-v",
      `${mount}:rw`,
      image,
    ]);
    containers.push(identifier);
    docker([
      "cp",
      tls.policy,
      identifier + ":/etc/chromium/policies/managed/probe-ca.json",
    ]);
    docker(["start", identifier]);
    return identifier;
  };
  const stopBrowser = (identifier: string): void => {
    docker(["rm", "-f", identifier], { quiet: true });
    containers.splice(containers.indexOf(identifier), 1);
  };
  const waitCdp = (started: number): boolean => {
    while (performance.now() - started < 30_000) {
      if (
        spawnSync(
          "docker",
          [...internal, identifier, "node", "--input-type=module", "-e", READY],
          { stdio: "ignore" },
        ).status === 0
      )
        return true;
      sleepMs(500);
    }
    return false;
  };
  const inside = <Action extends keyof InsideResults>(
    identifier: string,
    action: Action,
    extra: string[] = [],
  ): InsideResults[Action] =>
    JSON.parse(
      docker([
        "exec",
        "-e",
        `PROBE_ACTION=${action}`,
        ...extra,
        identifier,
        "node",
        "-e",
        INSIDE,
      ]),
    );
  const tabs = <Action extends keyof TabsResults>(
    action: Action,
    extra: string[] = [],
  ): TabsResults[Action] =>
    JSON.parse(
      docker(
        [
          ...internal,
          "-e",
          `PROBE_ACTION=${action}`,
          ...extra,
          identifier,
          "node",
          "--input-type=module",
          "-",
        ],
        { input: TABS },
      ),
    );
  const callService = <Op extends keyof ServiceResults>(
    op: Op,
    method: string,
    mode: string,
    key: string,
    body = {},
  ): ServiceAnswer<ServiceResults[Op]> =>
    JSON.parse(
      docker(
        [
          "exec",
          "-i",
          "-e",
          `PROBE_OP=${op}`,
          "-e",
          `PROBE_METHOD=${method}`,
          "-e",
          `PROBE_MODE=${mode}`,
          "-e",
          `PROBE_KEY=${key}`,
          "-e",
          `PROBE_BODY=${JSON.stringify(body)}`,
          backend,
          "node",
          "--input-type=module",
          "-",
        ],
        { input: SERVICE_CALL },
      ),
    );
  const waitService = (
    key: string,
    ms: number,
  ): ServiceAnswer<ServiceResults["ready"]> | null => {
    const started = performance.now();
    let answer: ServiceAnswer<ServiceResults["ready"]> | null = null;
    while (performance.now() - started < ms) {
      answer = callService("ready", "GET", "signed", key);
      if (answer.status === 200 && answer.verified) return answer;
      sleepMs(500);
    }
    return answer;
  };
  // 열쇠 파일은 Control Plane 처럼 켜기 전에 프로필 폴더에 쓴다. 주인은 프로필 폴더의 주인(이미지 사용자)이다.
  const writeKey = (key: string): void => {
    const script =
      "const fs=require('fs'),p=require('path');const d=p.join(process.argv[1],'.fos-service');" +
      "fs.mkdirSync(d,{recursive:true,mode:0o700});const f=p.join(d,'key');fs.writeFileSync(f,fs.readFileSync(0),{mode:0o600});" +
      "const s=fs.statSync(process.argv[1]);fs.chownSync(d,s.uid,s.gid);fs.chownSync(f,s.uid,s.gid);";
    docker(
      [
        "run",
        "--rm",
        "-i",
        ...QUIET,
        "--user",
        "0",
        "--entrypoint",
        "node",
        "-v",
        mount,
        image,
        "-e",
        script,
        profileDir,
      ],
      { input: key },
    );
  };

  docker(["network", "create", "--subnet", subnet, network]);
  try {
    backend = docker([
      "run",
      "-d",
      ...QUIET,
      "--network",
      network,
      "--ip",
      backendAddress,
      "--entrypoint",
      "node",
      ...clientEnv,
      image,
      "-e",
      String.raw`
      const net = require("node:net");
      const host = process.env.PROBE_ADDRESS;
      const port = Number(process.env.PROBE_PORT) + 2;
      net.createServer(client => {
        if (client.remoteAddress !== host) return client.destroy();
        const service = net.connect({host,port});
        client.on("error", () => service.destroy()).on("close", () => service.destroy());
        service.on("error", () => client.destroy()).on("close", () => client.destroy());
        client.pipe(service).pipe(client);
      }).listen(port, "0.0.0.0");
    `,
    ]);
    containers.push(backend);
    // 프로필 디렉터리를 이미지의 browser 사용자에게 준다. UID 는 이미지에 들어 있어 여기서 알 필요가 없다.
    docker([
      "run",
      "--rm",
      ...QUIET,
      "--user",
      "0",
      "--entrypoint",
      "chown",
      "-v",
      mount,
      image,
      "browser:browser",
      profileDir,
    ]);

    // 이미지 검사의 서비스만 힙을 잰다. 운영 이미지에는 측정 경로나 포트를 더하지 않는다.
    docker(
      [
        "run",
        "--rm",
        "-i",
        ...QUIET,
        "--entrypoint",
        "node",
        "-v",
        mount,
        image,
        "-e",
        "require('fs').writeFileSync(process.argv[1],require('fs').readFileSync(0))",
        profileDir + "/probe-heap.mjs",
      ],
      {
        input: readFileSync(new URL("probe-heap.mjs", import.meta.url), "utf8"),
      },
    );

    // 1. 열쇠 파일이 없을 때 서비스가 요청을 거절하는지 본다.
    let started = performance.now();
    identifier = startBrowser();
    if (!waitCdp(started))
      throw new Error("CDP did not answer within 30 seconds");
    emit({
      ready_seconds: Math.round((performance.now() - started) / 10) / 100,
    });
    emit({ after_start: cgroup(identifier) });
    const result = JSON.parse(
      docker(
        [
          ...internal,
          "-e",
          `PROBE_URLS=${JSON.stringify(values.url)}`,
          "-e",
          `PROBE_SETTLE=${settle}`,
          identifier,
          "node",
          "--input-type=module",
          "-",
        ],
        { input: CLIENT },
      ),
    );
    emit(result);
    const before = cgroup(identifier);
    sleepMs(idle * 1000);
    const after = cgroup(identifier);
    emit({
      after_pages: after,
      idle_cpu_percent:
        Math.round(
          ((after.cpu_usec - before.cpu_usec) / (idle * 10 ** 4)) * 10,
        ) / 10,
    });
    emit({
      backend_rejections: docker(
        [
          "exec",
          "-i",
          "-e",
          "PROBE_BACKEND=1",
          backend,
          "node",
          "--input-type=module",
          "-",
        ],
        { input: DENIED },
      ),
    });
    emit({
      rejections: docker(
        [
          "run",
          "--rm",
          "-i",
          ...QUIET,
          "--network",
          network,
          "--ip",
          peerAddress,
          "--cap-drop",
          "ALL",
          "--security-opt",
          "no-new-privileges",
          "--entrypoint",
          "node",
          ...clientEnv,
          image,
          "--input-type=module",
          "-",
        ],
        { input: DENIED },
      ).split("\n"),
    });
    const identity = result.identity;
    const brands: string[] = [
      ...identity.brands,
      ...result.pages.flatMap(
        (item: { brands: string[] | null }) => item.brands ?? [],
      ),
    ];
    if (
      identity.userAgent.includes("Headless") ||
      brands.some((brand) => brand.includes("Headless"))
    )
      problems.push("headless marker in user agent");
    if (identity.webdriver !== false)
      problems.push("navigator.webdriver is not false");
    if (!result.screenshot_bytes) problems.push("empty screenshot");
    if (!result.screencast) problems.push("no screencast frame");
    if (!result.dialog_seen) problems.push("dialog was not seen in Chromium");
    const keyless = callService(
      "ready",
      "GET",
      "signed",
      randomBytes(32).toString("base64"),
    );
    emit({ keyless_service: keyless });
    if (
      keyless.status !== 503 ||
      keyless.body?.code !== "no_key" ||
      keyless.signed
    )
      problems.push("service without key did not answer no_key");
    if (rendererLimit !== null) {
      const actual = inside(identifier, "renderer_limit");
      emit({ renderer_process_limit: actual });
      if (Number(actual) !== rendererLimit)
        problems.push(
          `renderer process limit is ${actual}, expected ${rendererLimit}`,
        );
    }
    stopBrowser(identifier);

    // 2. 열쇠 파일을 두고 띄운다(REQ9, REQ10, REQ11, REQ15).
    const cookie = randomBytes(8).toString("hex");
    const tabCount = rendererLimit ?? 8;
    const web = docker([
      "run",
      "-d",
      ...QUIET,
      "--network",
      network,
      "--ip",
      webAddress,
      ...siteHosts(tabCount).flatMap((host) => ["--network-alias", host]),
      "-e",
      `PROBE_COOKIE=${cookie}`,
      "--cap-drop",
      "ALL",
      "--security-opt",
      "no-new-privileges",
      "--entrypoint",
      "node",
      image,
      "-e",
      WEB,
    ]);
    containers.push(web);
    docker(
      [
        "exec",
        "-i",
        web,
        "node",
        "-e",
        "require('fs').writeFileSync('/tmp/probe-server.json',require('fs').readFileSync(0),{mode:0o600})",
      ],
      { input: tls.credentials },
    );
    docker(["exec", "-d", web, "node", "-e", SECURE_WEB]);
    const key = randomBytes(32).toString("base64");
    writeKey(key);
    started = performance.now();
    identifier = startBrowser();
    if (!waitCdp(started))
      throw new Error("CDP did not answer within 30 seconds with key");
    const readyAnswer = waitService(key, 15_000);
    emit({ service_ready: readyAnswer });
    if (
      readyAnswer?.status !== 200 ||
      !readyAnswer.verified ||
      readyAnswer.body?.result?.chromium !== true
    )
      problems.push("signed ready did not succeed");
    else if (
      JSON.stringify(readyAnswer.body.result.operations) !==
      JSON.stringify(Object.keys(OPERATIONS))
    )
      problems.push("ready operations differ from the source");
    const keyPresent = inside(identifier, "key_present");
    emit({ key_file_after_start: keyPresent });
    if (keyPresent !== false) problems.push("key file remains in the profile");
    const config = [
      docker(["inspect", identifier], { quiet: true }),
      docker(["image", "inspect", image], { quiet: true }),
      docker(["history", "--no-trunc", image], { quiet: true }),
    ].join("\n");
    if (leaksKey(config, Buffer.from(key, "base64")))
      problems.push("key appears in container or image metadata");
    const unsigned = callService("ready", "GET", "unsigned", key);
    const wrong = callService("startup.trim", "POST", "wrong_key", key);
    emit({ unsigned, wrong_key: wrong });
    if (
      unsigned.status !== 401 ||
      unsigned.body?.code !== "bad_auth" ||
      unsigned.signed
    )
      problems.push("unsigned request was not rejected");
    if (wrong.status !== 401 || wrong.body?.code !== "bad_auth" || wrong.signed)
      problems.push("wrong key request was not rejected");
    const trim = callService("startup.trim", "POST", "signed", key);
    emit({ startup_trim: trim });
    if (
      trim.status !== 200 ||
      !trim.verified ||
      typeof trim.body?.result?.closed !== "number"
    )
      problems.push("signed startup.trim did not succeed");
    const heapStart: number = inside(identifier, "heap_settled");
    const serviceAtStart = inside(identifier, "service");
    emit({
      service_after_start: serviceAtStart,
      processes_after_start: inside(identifier, "processes"),
      after_start_with_service: cgroup(identifier),
    });
    if (serviceAtStart === null)
      problems.push("service process was not found after start");

    const loginScript = `(${loginScreen.toString()})(__COMMAND__)`;
    const loginProbe = readFileSync(
      new URL("../tests/login-screen.mjs", import.meta.url),
      "utf8",
    ).replace('"__LOGIN_SCRIPT__"', () => JSON.stringify(loginScript));
    emit(
      JSON.parse(
        docker(
          [
            ...internal,
            "-e",
            `PROBE_SITE=${new URL("/", siteUrls(1)[0]).href}`,
            identifier,
            "node",
            "--input-type=module",
            "-",
          ],
          { input: loginProbe },
        ),
      ),
    );

    // 서로 다른 사이트의 탭을 렌더러 상한만큼 열고 프로세스 수와 서비스 메모리를 잰다(REQ15).
    tabs("open", ["-e", `PROBE_URLS=${JSON.stringify(siteUrls(tabCount))}`]);
    sleepMs(settle * 1000);
    const loaded = cgroup(identifier);
    const serviceLoaded = inside(identifier, "service");
    emit({
      after_site_tabs: loaded,
      processes: inside(identifier, "processes"),
      service_after_tabs: serviceLoaded,
    });
    if (serviceLoaded === null)
      problems.push("service process was not found after opening tabs");
    if (pidsLimit !== null && loaded.pids_current >= pidsLimit)
      problems.push(`pids ${loaded.pids_current} reached limit ${pidsLimit}`);

    const selectedProbe = readFileSync(
      new URL("../tests/selected-page.mjs", import.meta.url),
      "utf8",
    );
    emit(
      JSON.parse(
        docker(
          [
            "exec",
            "-i",
            "-e",
            `PROBE_PORT=${cdpPort + 1}`,
            "-e",
            `PROBE_SITE=${new URL("/", siteUrls(1)[0]).href}`,
            identifier,
            "node",
            "--input-type=module",
            "-",
          ],
          { input: selectedProbe },
        ),
      ),
    );
    // 격리된 선택자 엔진이 기존 CDP 연결에서 도는지 본다(설계 "Playwright 로 요소를 다루는 방법" 의 "이미지 PR 이 먼저 확인할 것").
    const engineProbe = readFileSync(
      new URL("../tests/engine-image.mjs", import.meta.url),
      "utf8",
    );
    emit(
      JSON.parse(
        docker(
          [
            "exec",
            "-i",
            "-e",
            `PROBE_PORT=${cdpPort + 1}`,
            "-e",
            `PROBE_SITE=${new URL("/", siteUrls(1)[0]).href}`,
            identifier,
            "node",
            "--input-type=module",
            "-",
          ],
          { input: engineProbe },
        ),
      ),
    );
    const health = docker([
      "inspect",
      "-f",
      "{{.State.Health.Status}}",
      identifier,
    ]);
    emit({ service_health: health });
    if (health !== "healthy")
      problems.push("browser service health check failed");
    const listening = inside(identifier, "listeners");
    const client = readFileSync(
      new URL("../tests/image-client.mjs", import.meta.url),
      "utf8",
    );
    const siteDisplayProbe =
      client +
      readFileSync(
        new URL("../tests/login-site-display-image.mjs", import.meta.url),
        "utf8",
      );
    const siteDisplay = JSON.parse(
      docker(
        [
          ...mixed,
          "-e",
          `PROBE_KEY=${key}`,
          identifier,
          "node",
          "--input-type=module",
          "-",
        ],
        { input: siteDisplayProbe },
      ),
    );
    if (siteDisplay.login_site_display !== true)
      problems.push("login site display did not run");
    emit(siteDisplay);
    const reference = pageExpression({ op: "read", fieldValues: true });
    // 읽기 스크립트는 Linux 가 인자와 환경 변수 하나에 허용하는 길이(128KiB)를 넘으므로 표준 입력의 상수로 넘긴다
    const readingProbe =
      client +
      `const PROBE_REFERENCE = ${JSON.stringify(reference)};\n` +
      readFileSync(
        new URL("../tests/reading-image.mjs", import.meta.url),
        "utf8",
      );
    const reading = JSON.parse(
      docker(
        [
          ...mixed,
          "-e",
          `PROBE_KEY=${key}`,
          "-e",
          `PROBE_SITE=${new URL("/", siteUrls(1)[0]).href}`,
          identifier,
          "node",
          "--input-type=module",
          "-",
        ],
        { input: readingProbe },
      ),
    );
    emit({
      large_photo_bytes: reading.large_photo_bytes,
      read_bytes: reading.read_bytes,
      password_masked: reading.password_masked,
      dialogs: reading.dialogs,
      frame_width: reading.frame_width,
      windows_closed: reading.windows_closed,
      blank_screen: reading.blank_screen,
    });
    if (
      JSON.stringify(inside(identifier, "listeners")) !==
      JSON.stringify(listening)
    )
      problems.push("연결 뒤 대기 포트가 달라졌다");
    if (!inside(identifier, "downloads"))
      problems.push("연결 전후 내려받은 파일의 위치나 내용이 달라졌다");
    const attached = callService("screen.tabs", "POST", "signed", key, {
      pluginTabs: [],
    });
    if (!attached.verified || !attached.body?.result?.currentTabId)
      throw new Error("창 목록 연결 실패: " + attached.body?.code);
    const afterAttach = inside(identifier, "service");
    emit({
      service_after_attach: afterAttach,
      processes_after_attach: inside(identifier, "processes"),
      attached: cgroup(identifier),
    });
    const rules = {
      pluginTabs: [],
      ownedSites: [],
      excludedTabIds: [],
      busyRootTabIds: { relay: [], login: [] },
    };
    const current = callService("screen.read", "POST", "signed", key, rules);
    if (!current.verified || !current.body?.result?.page?.url)
      throw new Error("화면 읽기 실패: " + current.body?.code);
    const shot = callService("screen.screenshot", "POST", "signed", key, rules);
    if (!shot.verified || !shot.body?.result?.imageBase64)
      throw new Error("화면 사진 실패: " + shot.body?.code);
    emit({
      read_site: new URL(current.body.result.documentUrl).hostname,
      screenshot_bytes: Buffer.from(shot.body.result.imageBase64, "base64")
        .length,
    });

    // 주소로 가기, 누르기, 묶음 조작, 멈춤을 합성 페이지에서 본다(스펙 REQ3). 동작마다 10번 잰 중앙값도 낸다.
    const actingProbe =
      client +
      readFileSync(
        new URL("../tests/acting-image.mjs", import.meta.url),
        "utf8",
      );
    emit(
      JSON.parse(
        docker(
          [
            ...mixed,
            "-e",
            `PROBE_KEY=${key}`,
            "-e",
            `PROBE_SITE=${new URL("/", siteUrls(1)[0]).href}`,
            identifier,
            "node",
            "--input-type=module",
            "-",
          ],
          { input: actingProbe },
        ),
      ),
    );
    // 간편인증 여는 항목 누르기를 합성 페이지에서 본다. 확인한 요소만 누르고, 승인 주소와 다른 사이트로 가는 이동과 새 창을 끊는다.
    const entryProbe =
      client +
      readFileSync(
        new URL("../tests/entry-image.mjs", import.meta.url),
        "utf8",
      );
    emit(
      JSON.parse(
        docker(
          [
            ...mixed,
            "-e",
            `PROBE_KEY=${key}`,
            "-e",
            `PROBE_SITE=${new URL("/", siteUrls(1)[0]).href}`,
            identifier,
            "node",
            "--input-type=module",
            "-",
          ],
          { input: entryProbe },
        ),
      ),
    );
    emit({
      service_after_acts: inside(identifier, "service"),
      processes_after_acts: inside(identifier, "processes"),
      after_acts: cgroup(identifier),
    });

    const tabsBefore = tabs("list");
    const cookiesBefore = tabs("cookies");
    const killed = inside(identifier, "service")!.pid;
    const reconnect =
      client +
      readFileSync(
        new URL("../tests/stream-image.mjs", import.meta.url),
        "utf8",
      ) +
      readFileSync(
        new URL("../tests/reconnect-image.mjs", import.meta.url),
        "utf8",
      );
    // 이 검사에서 만든 서비스에만 신호를 보낸다. 브라우저는 계속 실행한다.
    const reconnected = JSON.parse(
      docker(
        [
          ...mixed,
          "-e",
          `PROBE_SERVICE_PID=${killed}`,
          "-e",
          `PROBE_KEY=${key}`,
          "-e",
          `PROBE_SITE=${new URL("/", siteUrls(1)[0]).href}`,
          identifier,
          "node",
          "--input-type=module",
          "-",
        ],
        { input: reconnect },
      ),
    );
    emit(reconnected);
    const heap = inside(identifier, "heap", [
      "-e",
      `PROBE_SERVICE_PID=${killed}`,
    ]);
    emit({
      heap_live_peak_bytes: heap.live,
      heap_used_peak_bytes: heap.used,
      heap_start_bytes: heapStart,
      heap_limit_mib: SERVICE_HEAP_MB,
    });
    problems.push(...heapProblems(heap.live, heapStart));
    const restarted = waitService(key, 15_000);
    const serviceAfter = inside(identifier, "service");
    const tabsAfter = tabs("list");
    const cookiesAfter = tabs("cookies");
    emit({
      service_restart: {
        killed: killed !== null,
        answered: restarted?.status === 200,
        new_pid: serviceAfter?.pid !== killed,
      },
      tabs_before: tabsBefore.length,
      tabs_after: tabsAfter.length,
      cookies: cookiesBefore.length,
    });
    if (killed === null) problems.push("service process was not found to kill");
    if (serviceAfter === null || serviceAfter.pid === killed)
      problems.push("service did not restart as a new process");
    if (restarted?.status !== 200 || !restarted.verified)
      problems.push("service did not come back after it was killed");
    if (!tabsKept(tabsBefore, tabsAfter))
      problems.push("tabs changed after the service restarted");
    if (
      cookiesBefore.length === 0 ||
      JSON.stringify(cookiesBefore) !== JSON.stringify(cookiesAfter)
    )
      problems.push("synthetic cookie changed after the service restarted");
    if (containerExited(identifier))
      problems.push("browser container exited while the service restarted");

    // 기록에는 정한 칸만 있다(REQ11).
    const linesBefore: string[] = inside(identifier, "log");
    if (inside(identifier, "stream_leak"))
      problems.push("서비스 출력에 입력이나 확인 창 본문이 남았다");
    emit({ log_lines: linesBefore.length });
    for (const marker of [
      "probe-private-screen",
      "probe-private-query",
      "probe-private-html",
      "probe-private-text",
      "probe-private-secret",
      "probe-private-dialog",
      "probe-private-prompt-default",
      "probe-display-name",
      "probe-display-title",
      "probe-display-child",
      "probe-dialog",
      "Backspace",
      reading.image_prefix,
    ]) {
      if (linesBefore.some((line) => line.includes(marker)))
        problems.push("동작 기록에 문서 내용이 남았다");
    }
    const records = linesBefore.map((line) => JSON.parse(line));
    const handoffDialogSessions = reconnected.handoff_dialog_sessions;
    if (
      !Number.isSafeInteger(handoffDialogSessions) ||
      handoffDialogSessions < 1 ||
      records
        .filter((row) => row.op === "screen.stream")
        .map((row) => row.kind)
        .join(",") !==
        "open,stopped,".repeat(handoffDialogSessions) +
          "open,stopped,open,open,stopped"
    )
      problems.push("원격 화면의 열기와 닫기 기록이 다르다");
    if (
      !records.some(
        (row) =>
          row.op === "screen.read" &&
          row.site === new URL(siteUrls(1)[0]).hostname,
      )
    )
      problems.push("화면 읽기 기록에 사이트가 없다");
    for (const code of ["secret_visible", "too_large"]) {
      if (
        !records.some(
          (row) =>
            row.code === code && row.site === new URL(siteUrls(1)[0]).hostname,
        )
      )
        problems.push("실패 기록에 사이트가 없다: " + code);
    }
    if (
      records.some((row) => row.op === "screen.tabs" && row.caller === "screen")
    )
      problems.push("원격 화면 목록이 기록에 남았다");
    if (
      !records.some(
        (row) =>
          row.op === "screen.act" &&
          row.steps === 5 &&
          row.site === new URL(siteUrls(1)[0]).hostname,
      )
    )
      problems.push("조작 기록에 단계 수와 사이트가 없다");
    if (
      !records.some(
        (row) =>
          row.op === "screen.entry" &&
          row.steps === 1 &&
          row.site === new URL(siteUrls(1)[0]).hostname,
      ) ||
      !records.some((row) => row.op === "screen.entry" && row.steps === 0)
    )
      problems.push("여는 항목 기록에 누른 수와 사이트가 없다");
    if (
      !records.some(
        (row) =>
          row.op === "screen.navigate" &&
          ["page_unreachable", "navigation_retryable"].includes(row.code ?? ""),
      )
    )
      problems.push("닿지 못한 주소로 가기의 기록이 없다");
    problems.push(...logLineProblems(linesBefore, FIELDS));
    if (!linesBefore.some((line) => line.includes('"op":"startup.trim"')))
      problems.push("startup.trim was not logged");
    stopBrowser(identifier);

    // 3. 같은 프로필로 다시 띄워도 앞 기록이 남는다(REQ11).
    const nextKey = randomBytes(32).toString("base64");
    writeKey(nextKey);
    started = performance.now();
    identifier = startBrowser();
    if (!waitCdp(started))
      throw new Error("CDP did not answer within 30 seconds after restart");
    if (waitService(nextKey, 15_000)?.status !== 200)
      problems.push("signed ready did not succeed after container restart");
    // 켠 직후의 첫 주소로 가기와 읽기가 성공하는지 본다. 이 서비스는 아직 화면 동작을 받은 적이 없다(설계 DECISION23).
    const startupProbe =
      client +
      readFileSync(
        new URL("../tests/startup-image.mjs", import.meta.url),
        "utf8",
      );
    emit(
      JSON.parse(
        docker(
          [
            ...mixed,
            "-e",
            `PROBE_KEY=${nextKey}`,
            "-e",
            `PROBE_SITE=${new URL("/", siteUrls(1)[0]).href}`,
            identifier,
            "node",
            "--input-type=module",
            "-",
          ],
          { input: startupProbe },
        ),
      ),
    );
    const crashProbe =
      client +
      readFileSync(
        new URL("../tests/crash-image.mjs", import.meta.url),
        "utf8",
      );
    emit(
      JSON.parse(
        docker(
          [
            ...mixed,
            "-e",
            `PROBE_KEY=${nextKey}`,
            "-e",
            `PROBE_SITE=${new URL("/", siteUrls(1)[0]).href}`,
            identifier,
            "node",
            "--input-type=module",
            "-",
          ],
          { input: crashProbe },
        ),
      ),
    );
    const linesAfter: string[] = inside(identifier, "log");
    emit({ log_lines_after_restart: linesAfter.length });
    if (
      !linesBefore.every((line) => linesAfter.includes(line)) ||
      linesAfter.length <= linesBefore.length
    )
      problems.push("log lines were lost across container restart");

    if (problems.length) {
      emit({ problems });
      return 1;
    }
    return 0;
  } finally {
    tls.cleanup();
    for (const identifier of [...containers])
      docker(["rm", "-f", identifier], { quiet: true });
    // 이미지 사용자 소유로 남은 프로필 파일은 호스트 사용자가 지우지 못할 수 있어 컨테이너 안에서 지운다.
    // 폴더 자체도 호스트 사용자에게 돌려준다. Linux 의 /tmp 는 sticky 라 주인만 폴더를 지울 수 있다.
    const mountBack = [
      "run",
      "--rm",
      ...QUIET,
      "--user",
      "0",
      "-v",
      `${directory}:${profileDir}`,
    ];
    spawnSync(
      "docker",
      [
        ...mountBack,
        "--entrypoint",
        "find",
        image,
        profileDir,
        "-mindepth",
        "1",
        "-delete",
      ],
      { stdio: "inherit" },
    );
    spawnSync(
      "docker",
      [
        ...mountBack,
        "--entrypoint",
        "chown",
        image,
        `${process.getuid!()}:${process.getgid!()}`,
        profileDir,
      ],
      { stdio: "inherit" },
    );
    try {
      rmdirSync(directory);
    } finally {
      docker(["network", "rm", network]);
    }
  }
}

/** 컨테이너가 끝났는지 본다. */
function containerExited(identifier: string): boolean {
  return (
    docker(["inspect", "-f", "{{.State.Running}}", identifier], {
      quiet: true,
    }) !== "true"
  );
}

if (import.meta.main) process.exitCode = main();
