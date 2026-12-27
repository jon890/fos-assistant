// 브라우저 컨테이너 안에서 프로세스와 파일, 탭, 자원 사용량을 읽는다.

import { docker, envArgs, runModule } from "./probe-docker.ts";
import type { Browser } from "./probe-stage.ts";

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
const service = () => processes().find(item => item.cmdline.some(arg => arg.endsWith("/browser-service/server/server.ts")));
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
  // 받는 폴더는 service/act/files.ts 의 filesDirectory 다. 홈의 Downloads 에는 남지 않아야 한다
  const folder = path.join(require("os").tmpdir(), "fos-browser-files");
  const home = path.join(require("os").homedir(), "Downloads");
  out = ["probe-before.txt", "probe-after.txt"].every(name => fs.existsSync(path.join(folder, name))
    && fs.readFileSync(path.join(folder, name), "utf8") === "probe-download"
    && !fs.existsSync(path.join(home, name)));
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

export function cgroup({ identifier }: Browser): Record<string, number> {
  return JSON.parse(docker(["exec", identifier, "node", "-e", CGROUP]));
}

export function inside<Action extends keyof InsideResults>(
  { identifier }: Browser,
  action: Action,
  env: Record<string, string | number> = {},
): InsideResults[Action] {
  return JSON.parse(
    docker([
      "exec",
      ...envArgs({ PROBE_ACTION: action, ...env }),
      identifier,
      "node",
      "-e",
      INSIDE,
    ]),
  );
}

export function tabs<Action extends keyof TabsResults>(
  { identifier, chromiumEnv }: Browser,
  action: Action,
  env: Record<string, string | number> = {},
): TabsResults[Action] {
  return JSON.parse(
    runModule(
      identifier,
      { ...chromiumEnv, PROBE_ACTION: action, ...env },
      TABS,
    ),
  );
}
