import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { mkdtempSync, rmSync, writeFileSync, statSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { once } from "node:events";
import type { AddressInfo } from "node:net";
import test from "node:test";
import { startSyntheticRuntime } from "./fake-runtime.ts";
import {
  syntheticReceiptServer,
  startSyntheticReceiptRuntime,
  readSyntheticReceiptUrl,
} from "./fake-receipt-server.ts";
import { cleanedReceipt } from "./topology.ts";

test("기존 Hermes 대역에 합성 세대 profile 만 만들고 실제 모델을 부르지 않는다", async () => {
  const generation = randomUUID();
  const runtime = await startSyntheticRuntime(generation);
  try {
    assert.deepEqual(runtime.profiles(), ["fixture-" + generation]);
    assert.equal(runtime.runInputs().length, 0);
  } finally {
    await runtime.close();
  }
});

test("합성 HTTP 접수 응답이 끊겨도 늦은 정확한 조회로만 끝남을 증명한다", async () => {
  const generation = randomUUID();
  const server = syntheticReceiptServer(generation, 10);
  server.listen(0, "127.0.0.1");
  await once(server, "listening");
  const base = "http://127.0.0.1:" + (server.address() as AddressInfo).port;
  try {
    const post = (requestId: string) =>
      fetch(base + "/start", {
        method: "POST",
        body: JSON.stringify({ requestId }),
      });
    assert.equal((await post(randomUUID())).status, 409);
    await assert.rejects(post(generation));
    assert.equal((await fetch(base + "/receipt/" + generation)).status, 404);
    assert.equal((await post(generation)).status, 409);
    assert.equal((await fetch(base + "/receipt/" + randomUUID())).status, 404);
    let proof;
    for (let attempt = 0; attempt < 20; attempt++) {
      const response = await fetch(base + "/receipt/" + generation);
      proof = cleanedReceipt(await response.json(), generation);
      if (proof) break;
      await new Promise((done) => setTimeout(done, 10));
    }
    assert.equal(proof?.requestId, generation);
    assert.equal(proof?.cleaned, true);
  } finally {
    server.closeAllConnections();
    await new Promise<void>((done, reject) =>
      server.close((error) => (error ? reject(error) : done())),
    );
  }
});

test("합성 접수의 실제 임시 주소 파일만 읽고 다른 주소는 거절한다", async () => {
  const dir = mkdtempSync(join(tmpdir(), "receipt-url-"));
  const file = join(dir, "url"),
    generation = randomUUID();
  const runtime = await startSyntheticReceiptRuntime(generation, file);
  try {
    const actual = readSyntheticReceiptUrl(file);
    const address = runtime.address() as AddressInfo;
    const url = new URL(actual);
    assert.equal(url.hostname, "127.0.0.1");
    assert.equal(Number(url.port), address.port);
    assert.equal(statSync(file).mode & 0o777, 0o600);
    assert.equal((await fetch(actual + "/receipt/" + generation)).status, 404);
    writeFileSync(file, "https://example.invalid");
    assert.throws(() => readSyntheticReceiptUrl(file));
  } finally {
    runtime.closeAllConnections();
    await new Promise<void>((done, reject) =>
      runtime.close((error) => (error ? reject(error) : done())),
    );
    rmSync(dir, { recursive: true, force: true });
  }
});
