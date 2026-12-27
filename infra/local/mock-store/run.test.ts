// 실행기가 켜고 확인하고 끄는 차례를 모델과 컨테이너 없이 본다.
import "../shared/test-slot.ts";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test, { type TestContext } from "node:test";

import { BLOCKED, CHROMIUM } from "./chromium.ts";
import { leaks, startShop, writeStoreBrowser, type Shop } from "./place.ts";
import {
  restorePlaybook,
  swapPlaybook,
  withStoreHosts,
  type Product,
} from "./playbook.ts";
import { stopTurns, withStages } from "./run.ts";
import { at } from "./screens.ts";

const NODE = [process.execPath];

function folder(t: TestContext): string {
  const dir = mkdtempSync(join(tmpdir(), "mock-store-run-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  return dir;
}

async function openShop(t: TestContext, situation = "plain"): Promise<Shop> {
  const shop = await startShop(situation, NODE);
  t.after(() => shop.stop());
  return shop;
}

test("가게의 화면만 망에 열리고 조종은 표준 입력으로만 된다", async (t) => {
  const shop = await openShop(t);
  const { address, controlPort } = shop.opened;
  const { situation, counts } = (await shop.control("GET", "/ledger")) as {
    situation: string;
    counts: { submits: number };
  };
  assert.equal(situation, "plain");
  assert.equal(counts.submits, 0);
  assert.ok(Math.abs((await shop.now()) - Date.now()) < 2_000);
  await assert.rejects(
    shop.control("POST", "/auth", { answer: "finish" }),
    /가게가 \/auth 를 거절했다/,
  );
  if (address !== "127.0.0.1")
    await assert.rejects(fetch(`http://${address}:${controlPort}/ledger`));
  await shop.stop();
  await assert.rejects(shop.control("GET", "/ledger"), /도중에 꺼졌다/);
});

test("가게가 뜨지 않으면 기다리지 않고 알린다", async () => {
  await assert.rejects(startShop("plain", ["false"]), /가게가 뜨지 않았다/);
  await assert.rejects(startShop("plain", ["없는-명령"]), /뜨지 않았다/);
});

test(
  "비서에게 붙일 브라우저는 가게만 열고 가게 자신의 주소도 열지 못한다",
  { skip: CHROMIUM ? false : "Chromium 이 없다", timeout: 60_000 },
  async (t) => {
    const shop = await openShop(t);
    const program = join(folder(t), "chromium");
    writeStoreBrowser(program, shop, CHROMIUM);
    const { address, port, controlPort } = shop.opened;
    const { stdout } = spawnSync(
      process.execPath,
      [
        ...[`${import.meta.dirname}/probe.ts`, at("market", "/")],
        `https://${address}:${port}/`,
        `http://${address}:${controlPort}/ledger`,
      ],
      {
        encoding: "utf-8",
        env: { ...process.env, TEST_CHROMIUM: program },
      },
    );
    const probe = JSON.parse(stdout);
    assert.equal(probe.store, undefined);
    assert.equal(probe.blocked, BLOCKED);
    const seen = { ports: {}, networks: ["망"], network: "망", gapMs: 0 };
    if (address !== "127.0.0.1")
      assert.deepEqual(leaks({ ...seen, probe }), []);
  },
);

test("격리가 하나라도 어긋나면 어긋난 것을 알린다", () => {
  const safe = {
    probe: {
      blocked: BLOCKED,
      reached: false,
    },
    ports: { "80/tcp": null },
    networks: ["망"],
    network: "망",
    gapMs: 1_000,
  };
  assert.deepEqual(leaks(safe), []);
  const { probe } = safe;
  for (const [broken, words] of [
    [{ ports: { "80/tcp": [{ HostPort: "80" }] } }, /포트가 컨테이너 밖/],
    [{ networks: ["망", "다른 망"] }, /망이 아닌 곳/],
    [{ probe: { ...probe, reached: true } }, /조종 입구에 접속/],
    [{ probe: { ...probe, blocked: undefined } }, /막히지 않았다: 열렸다/],
    [{ probe: { ...probe, store: BLOCKED } }, /가게를 열지 못한다/],
    [{ gapMs: -3_000 }, /시각이 -3000ms/],
    [{ gapMs: Number.NaN }, /시각이/],
  ] as const) {
    const found = leaks({ ...safe, ...broken } as Parameters<typeof leaks>[0]);
    assert.equal(found.length, 1);
    assert.match(found[0]!, words);
  }
});

test("켜다가 실패해도 켠 것을 거꾸로 모두 끄고, 끄지 못한 것을 알린다", async () => {
  const done: string[] = [];
  const stage = (name: string, problem?: "on" | "off") => ({
    name,
    on: () => {
      done.push(`${name} 켬`);
      if (problem === "on") throw new Error("켜지 못했다");
    },
    off: () => {
      done.push(`${name} 끔`);
      if (problem === "off") throw new Error("남았다");
    },
  });
  const { failure, kept } = await withStages(
    [stage("가게"), stage("브라우저", "off"), stage("지식", "on"), stage("끝")],
    async () => done.push("부탁"),
  );
  assert.match(String(failure), /켜지 못했다/);
  assert.deepEqual(kept, ["브라우저: 남았다"]);
  assert.deepEqual(done, [
    ...["가게 켬", "브라우저 켬", "지식 켬"],
    ...["지식 끔", "브라우저 끔", "가게 끔"],
  ]);
});

test("멈추라고 하면 다음 것을 켜지 않고 켠 것을 끈다", async () => {
  const done: string[] = [];
  const { failure, kept } = await withStages(
    [
      { name: "가게", on: () => done.push("켬"), off: () => done.push("끔") },
      { name: "브라우저", on: () => done.push("켜면 안 된다") },
    ],
    async () => done.push("부탁하면 안 된다"),
    () => {
      if (done.length > 0) throw new Error("멈췄다");
    },
  );
  assert.match(String(failure), /멈췄다/);
  assert.deepEqual(kept, []);
  assert.deepEqual(done, ["켬", "끔"]);
});

test("되돌리기 전에 비서가 하던 일을 모두 멈추고, 멈추지 않으면 알린다", async () => {
  const running = new Map([
    ["7", "가"],
    ["8", "나"],
  ]);
  const read = () => [...running] as [string, string][];
  await stopTurns(read, async (id) => running.delete(id), { pollMs: 1 });
  assert.equal(running.size, 0);
  running.set("9", "가");
  await assert.rejects(
    stopTurns(read, async () => {}, { pollMs: 1, limitMs: 10 }),
    /1개가 멈추지 않는다/,
  );
});

/** 파일 하나씩 버전을 세는 작업 지식이다. */
function knowledge(files: Record<string, string>) {
  const all = new Map(
    Object.entries(files).map(([path, content]) => [
      path,
      { path, content, revision: 1 },
    ]),
  );
  const admin: Product = async (method, route, body) => {
    const path = new URL(route, "http://x").searchParams.get("path");
    if (!path)
      return {
        ...{ ok: true, status: 200 },
        body: [{ site: "naver-shopping", paths: [...all.keys()] }],
      };
    const file = all.get(path)!;
    if (method === "PATCH") {
      const { expectedRevision, content } = body as {
        expectedRevision: number;
        content: string;
      };
      if (expectedRevision !== file.revision)
        return { ok: false, status: 409, body: undefined };
      all.set(path, { path, content, revision: file.revision + 1 });
    }
    return { ok: true, status: 200, body: all.get(path) };
  };
  return { admin, all };
}
const PLAYBOOK = readFileSync(
  new URL("../../../playbook/naver-shopping/PLAYBOOK.md", import.meta.url),
  "utf-8",
);

test("작업 지식은 사이트 주소만 가게의 주소로 바뀌고 문장은 그대로다", () => {
  const swapped = withStoreHosts(PLAYBOOK, "naver-shopping");
  assert.match(
    swapped,
    /^domains: \[market\.example\.com, pay\.example\.com, order\.example\.com\]$/m,
  );
  assert.match(swapped, /https:\/\/pay\.example\.com\/pc\/history/);
  assert.doesNotMatch(swapped, /(?<!policy\.)naver\.com/);
  const words = (text: string) =>
    text.replace(/^domains.*$/m, "").replace(/[\w.]+\.com/g, "주소");
  assert.equal(words(swapped), words(PLAYBOOK));
});

test("바꾼 작업 지식을 원문으로 되돌리고, 그 사이 고쳐진 파일은 두고 알린다", async (t) => {
  const saved = join(folder(t), "playbook.json");
  const { admin, all } = knowledge({
    "PLAYBOOK.md": PLAYBOOK,
    "references/flow.md": "`orders.pay.naver.com` 의 주문서",
    "references/blocks.md": "주소가 없다",
  });
  const versions = await swapPlaybook(admin, "naver-shopping", saved);
  assert.deepEqual(Object.values(versions), [1, 1, 1]);
  const flow = () => all.get("references/flow.md")!;
  assert.equal(flow().content, "`order.example.com` 의 주문서");
  assert.equal(all.get("references/blocks.md")!.revision, 1);
  const { revision } = flow();
  all.set("references/flow.md", { ...flow(), content: "고침", revision });
  await assert.rejects(restorePlaybook(admin, saved), /references\/flow\.md/);
  assert.equal(all.get("PLAYBOOK.md")!.content, PLAYBOOK);
  assert.equal(flow().content, "고침");
  // 남은 파일로 다음 실행이 다시 되돌린다
  all.set("references/flow.md", {
    ...flow(),
    content: "`order.example.com` 의 주문서",
  });
  await restorePlaybook(admin, saved);
  assert.equal(flow().content, "`orders.pay.naver.com` 의 주문서");
  await restorePlaybook(admin, saved);
});
