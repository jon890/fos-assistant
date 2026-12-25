// Chromium 이 사람이 쓰는 브라우저처럼 보이고 CDP 로 화면을 내는지 확인한다.

import { runModule, sleepMs } from "./probe-docker.ts";
import { cgroup } from "./probe-inside.ts";
import { emit } from "./probe-output.ts";
import type { Browser } from "./probe-stage.ts";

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

/** CLIENT 의 출력 가운데 판정에 쓰는 칸이다. */
interface ChromiumView {
  identity: { userAgent: string; webdriver: boolean; brands: string[] };
  screenshot_bytes: number;
  screencast: object | null;
  dialog_seen: boolean;
  pages: { brands: string[] | null }[];
}

/** 주소마다 settle 초씩 열어 보고, 다 연 뒤 idle 초 동안 CPU 사용률을 잰다. */
export function checkChromium(
  browser: Browser,
  { urls, settle, idle }: { urls: string[]; settle: number; idle: number },
): string[] {
  const view: ChromiumView = JSON.parse(
    runModule(
      browser.identifier,
      {
        ...browser.chromiumEnv,
        PROBE_URLS: JSON.stringify(urls),
        PROBE_SETTLE: settle,
      },
      CLIENT,
    ),
  );
  emit(view);
  const before = cgroup(browser);
  sleepMs(idle * 1000);
  const after = cgroup(browser);
  emit({
    after_pages: after,
    idle_cpu_percent:
      Math.round(((after.cpu_usec - before.cpu_usec) / (idle * 10 ** 4)) * 10) /
      10,
  });

  const problems: string[] = [];
  const { identity } = view;
  const brands = [
    ...identity.brands,
    ...view.pages.flatMap((page) => page.brands ?? []),
  ];
  if (
    identity.userAgent.includes("Headless") ||
    brands.some((brand) => brand.includes("Headless"))
  )
    problems.push("headless marker in user agent");
  if (identity.webdriver !== false)
    problems.push("navigator.webdriver is not false");
  if (!view.screenshot_bytes) problems.push("empty screenshot");
  if (!view.screencast) problems.push("no screencast frame");
  if (!view.dialog_seen) problems.push("dialog was not seen in Chromium");
  return problems;
}
