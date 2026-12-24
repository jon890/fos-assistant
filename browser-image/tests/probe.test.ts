// 이미지 검사(probe.ts)가 판정에 쓰는 함수가 맞게 판정하는지 확인한다. 컨테이너를 띄우는 부분은 browser-image workflow 가 돌린다.

import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { randomBytes } from "node:crypto";
import { once } from "node:events";
import {
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import { setTimeout as delay } from "node:timers/promises";
import { fileURLToPath } from "node:url";
import { SERVICE_HEAP_MB } from "../entrypoint.ts";
import { FIELDS } from "../service/action-log.ts";
import {
  HEAP_GROWTH_MB,
  heapProblems,
  inSubnet,
  leaksKey,
  logLineProblems,
  siteHosts,
  siteUrls,
  tabsKept,
} from "../scripts/probe.ts";

test("다른 사이트 주소는 호스트 이름이 모두 다르고 첫 주소만 합성 쿠키를 남긴다", () => {
  const urls = siteUrls(8);
  assert.equal(new Set(urls.map((url) => new URL(url).hostname)).size, 8);
  assert.deepEqual(
    urls.map((url) => new URL(url).hostname),
    siteHosts(8),
  );
  assert.equal(new URL(urls[0]).pathname, "/set-cookie");
  assert.ok(urls.slice(1).every((url) => new URL(url).pathname === "/"));
});

test("기록 줄에 정한 칸 밖의 칸이 있거나 JSON 이 아니면 문제로 잡는다", () => {
  assert.deepEqual(
    logLineProblems(
      ['{"at":"x","op":"ready","caller":"system","ms":1,"result":"ok"}'],
      FIELDS,
    ),
    [],
  );
  assert.deepEqual(
    logLineProblems(
      ['{"op":"ready","url":"https://a.example/?q=1"}', "not json"],
      FIELDS,
    ),
    ["log line 0 has fields url", "log line 1 is not json"],
  );
});

test("열쇠가 base64 나 hex 로 출력에 있으면 샌 것으로 본다", () => {
  const key = randomBytes(32);
  assert.equal(leaksKey(`"Env": ["KEY=${key.toString("base64")}"]`, key), true);
  assert.equal(leaksKey(`arg ${key.toString("hex")}`, key), true);
  assert.equal(leaksKey(`"Env": ["BROWSER_CDP_PORT=1"]`, key), false);
});

test("서비스를 다시 띄운 뒤 앞 탭이 같은 번호와 주소로 남아 있어야 그대로다", () => {
  const before = [
    { id: "A", url: "http://site1.test:8080/set-cookie" },
    { id: "B", url: "http://site2.test:8080/" },
  ];
  assert.equal(
    tabsKept(before, [
      ...before,
      { id: "C", url: "about:blank#service-stopped" },
    ]),
    true,
  );
  assert.equal(tabsKept(before, [before[0]]), false);
  assert.equal(
    tabsKept(before, [before[0], { id: "B", url: "about:blank" }]),
    false,
  );
});

test("웹 서버 주소까지 셋을 망 안에 둘 수 있는지 본다", () => {
  assert.equal(inSubnet("198.18.100.5", "198.18.100.0/24"), true);
  assert.equal(inSubnet("198.18.101.1", "198.18.100.0/24"), false);
});

const MIB = 1024 ** 2;

// 512KiB 배열을 만든다. keep 개까지 붙잡고 나머지는 버린다. 버린 것은 GC 전까지 사용 힙에 남는다.
const ALLOCATOR = `
const kept = (globalThis.kept = []);
process.stdin.once("data", async () => {
  for (let i = 0; i < 200; i++) {
    const block = Array.from({ length: 65536 }, (_, n) => n + 0.5);
    if (kept.length < Number(process.env.KEEP)) kept.push(block);
    if (i % 10 === 9) await new Promise((resolve) => setTimeout(resolve, 5));
  }
  console.log("done");
});
`;

/** 이미지 검사의 측정기를 넣은 프로세스가 할당하기 전과 뒤에 GC 하고 남은 힙을 잰다. */
async function measureHeap(keep: number) {
  const folder = mkdtempSync(join(tmpdir(), "probe-heap-test-"));
  const script = join(folder, "browser-service", "server.ts");
  mkdirSync(join(folder, "browser-service"));
  writeFileSync(script, ALLOCATOR);
  const child = spawn(
    process.execPath,
    [
      "--require",
      fileURLToPath(new URL("../scripts/probe-heap.cjs", import.meta.url)),
      script,
    ],
    {
      env: { ...process.env, KEEP: String(keep) },
      stdio: ["pipe", "pipe", "inherit"],
    },
  );
  const file = `/tmp/probe-heap-${child.pid}`;
  const read = () => JSON.parse(readFileSync(file, "utf8"));
  const until = async (ready: () => boolean) => {
    const end = Date.now() + 10_000;
    while (!ready()) {
      assert.ok(Date.now() < end, "힙 측정을 기다리다 마감이 지났다");
      await delay(10);
    }
  };
  const settle = async (count: number) => {
    child.kill("SIGUSR2");
    await until(() => read().settled.length === count);
  };
  try {
    await until(() => existsSync(file));
    await settle(1);
    child.stdin.write("go");
    await once(child.stdout, "data", { signal: AbortSignal.timeout(20_000) });
    await settle(2);
    const heap = read();
    return { live: heap.live, before: heap.settled[0], after: heap.settled[1] };
  } finally {
    child.kill("SIGKILL");
    rmSync(folder, { recursive: true, force: true });
    rmSync(file, { force: true });
  }
}

test("치우지 않은 쓰레기가 100MiB 쌓여도 남은 힙으로 재어 문제로 잡지 않는다", async () => {
  const { live, before, after } = await measureHeap(0);
  // 표본 시각에 막 만들던 배열 하나는 살아 있을 수 있다
  assert.ok(live - before < 2 * MIB, `최대 ${live}, 처음 ${before}`);
  assert.ok(after - before < 2 * MIB, `나중 ${after}, 처음 ${before}`);
  assert.deepEqual(heapProblems(live, before, after), []);
});

test("허용을 1MiB 넘게 붙잡고 놓지 않으면 새는 메모리로 잡는다", async () => {
  const { live, before, after } = await measureHeap((HEAP_GROWTH_MB + 1) * 2);
  assert.deepEqual(heapProblems(live, before, after), [
    "검사 동작 뒤 GC 해도 남은 힙이 허용보다 늘었다",
  ]);
});

test("남은 최대 힙의 두 배가 상한을 넘거나 재지 못하면 문제로 잡는다", () => {
  const half = (SERVICE_HEAP_MB / 2) * MIB;
  assert.deepEqual(heapProblems(half, MIB, MIB), []);
  assert.deepEqual(heapProblems(half + 1, MIB, MIB), [
    "서비스 힙 상한이 GC 뒤에 남은 최대 힙의 두 배보다 작다",
  ]);
  assert.equal(heapProblems(NaN, NaN, NaN).length, 2);
});
