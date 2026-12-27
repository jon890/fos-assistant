// 작업 지식의 주소를 바꾸고 되돌리는 일을 Control Plane 없이 본다.
import "../shared/test-slot.ts";
import assert from "node:assert/strict";
import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";

import { restorePlaybook, swapPlaybook, withStoreHosts } from "./playbook.ts";
import type { Product } from "./run.ts";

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
  const dir = mkdtempSync(join(tmpdir(), "mock-store-playbook-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const saved = join(dir, "playbook.json");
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
