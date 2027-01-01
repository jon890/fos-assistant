import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { mkdtemp, realpath, rm } from "node:fs/promises";
import { createServer } from "node:http";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test, { type TestContext } from "node:test";
import { EvalJournal } from "../run-eval-journal.ts";
import type { EvalRequest, EvalView } from "../run-eval.ts";
import {
  DisposablePendingError,
  runDisposableEvaluations,
  type DisposableClosure,
  type DisposableDriver,
} from "./disposable-evaluation.ts";

type Behavior =
  | "pass"
  | "lost"
  | "404"
  | "alias"
  | "invalid"
  | "mismatch"
  | "unclean"
  | "refused"
  | "close-lost"
  | "admin-error"
  | "authorize-error"
  | "wrong-closure"
  | "second-lost"
  | "admin-mismatch";
type Fixture = {
  runId: string;
  adminId: number;
  authorized: boolean;
  started: boolean;
  closure?: DisposableClosure;
};
async function fixture(t: TestContext, behavior: Behavior) {
  const root = await mkdtemp(
    join(await realpath(tmpdir()), "eval-round-test-"),
  );
  const original = process.env.XDG_STATE_HOME;
  process.env.XDG_STATE_HOME = root;
  const states = new Map<string, Fixture>();
  const posts: string[] = [];
  const admins: number[] = [];
  const reads: string[] = [];
  let closeCalls = 0;
  const completed: EvalView[] = [];
  const sentinel = { data: randomUUID() };
  const foreignGeneration = randomUUID();
  const view = (f: Fixture, changes: Partial<EvalView> = {}): EvalView => ({
    publicId: f.runId,
    status: "PASSED",
    tier: null,
    elapsedMs: 1,
    cleaned: true,
    environmentError: false,
    bundles: [],
    items: [],
    ...changes,
  });
  const server = createServer(async (req, res) => {
    const send = (status: number, body: unknown) => {
      res.writeHead(status, { "Content-Type": "application/json" });
      res.end(JSON.stringify(body));
    };
    const generation = req.headers["x-fixture-generation"] as string;
    if (
      generation === foreignGeneration &&
      req.method === "GET" &&
      req.url === "/synthetic-sentinel"
    )
      return send(200, sentinel);
    const f = states.get(generation);
    if (req.method === "POST" && req.url === "/api/v1/admin/quality/evals") {
      // 모든 시도를 기록한다. 잘못된 세대, 거절, 중복도 이보다 뒤에서 검사한다.
      posts.push(generation);
      if (!f || !f.authorized || f.started) return send(409, {});
      const chunks: Buffer[] = [];
      for await (const chunk of req) chunks.push(chunk);
      const body = JSON.parse(Buffer.concat(chunks).toString());
      assert.equal(body.requestId, generation);
      assert.equal(body.expectedAdminId, f.adminId);
      admins.push(body.expectedAdminId);
      assert.equal(journal.latest()?.requestId, generation);
      if (behavior === "refused") return send(409, {});
      f.started = true;
      if (
        behavior === "lost" ||
        (behavior === "second-lost" && posts.length === 2)
      )
        return res.destroy();
      if (behavior === "invalid") return send(202, { invalid: true });
      return send(behavior === "alias" ? 200 : 202, view(f));
    }
    if (!f) return send(404, {});
    if (req.url === "/api/v1/me")
      return send(behavior === "admin-error" ? 403 : 200, {
        id: behavior === "admin-mismatch" ? f.adminId + 1 : f.adminId,
        role: "ADMIN",
      });
    if (
      req.method === "GET" &&
      req.url === `/api/v1/admin/quality/eval-start-receipts/${generation}`
    ) {
      reads.push(generation);
      if (!f.started || behavior === "404") return send(404, {});
      return send(
        200,
        view(f, {
          ...(behavior === "mismatch" ? { publicId: randomUUID() } : {}),
          ...(behavior === "unclean" ? { cleaned: false } : {}),
        }),
      );
    }
    send(404, {});
  });
  await new Promise<void>((resolve, reject) => {
    server.once("error", reject);
    server.listen(0, "127.0.0.1", resolve);
  });
  t.after(async () => {
    await new Promise<void>((resolve) => server.close(() => resolve()));
    if (original === undefined) delete process.env.XDG_STATE_HOME;
    else process.env.XDG_STATE_HOME = original;
    await rm(root, { recursive: true, force: true });
  });
  const address = server.address();
  if (!address || typeof address === "string") throw new Error();
  const base = `http://127.0.0.1:${address.port}`;
  const journalFor = () => new EvalJournal(base, 1, root);
  const journal = journalFor();
  const transport =
    (generation: string): EvalRequest =>
    (method, path, body) =>
      fetch(base + path, {
        method,
        redirect: "error",
        headers: {
          "x-fixture-generation": generation,
          "Content-Type": "application/json",
        },
        body: body === undefined ? undefined : JSON.stringify(body),
      });
  const readForeign = async () => {
    const response = await transport(foreignGeneration)(
      "GET",
      "/synthetic-sentinel",
    );
    assert.equal(response.status, 200);
    return await response.json();
  };
  const foreign = await readForeign();
  const driver: DisposableDriver = {
    async prepare(generation) {
      assert.equal(journal.latest()?.requestId, generation);
      assert(!states.has(generation));
      states.set(generation, {
        runId: randomUUID(),
        adminId: states.size + 1,
        authorized: false,
        started: false,
      });
      return {
        request: transport(generation),
        adminId: states.get(generation)!.adminId,
      };
    },
    async authorize(generation) {
      assert.equal(journal.latest()?.requestId, generation);
      if (behavior === "authorize-error") throw new Error();
      states.get(generation)!.authorized = true;
    },
    async inspect(generation) {
      const f = states.get(generation);
      return {
        request: f && transport(generation),
        closure: f?.closure,
        adminId: f?.adminId,
      };
    },
    async close(generation) {
      closeCalls++;
      const f = states.get(generation)!;
      if (behavior !== "close-lost")
        f.closure = {
          kind: "EVAL_CLEANED",
          requestId: generation,
          runId: behavior === "wrong-closure" ? randomUUID() : f.runId,
        };
    },
  };
  const run = (count: number) =>
    runDisposableEvaluations(
      journalFor(),
      driver,
      Array.from({ length: count }, () => ({ bundleId: "synthetic", pin: {} })),
      async () => {},
      async () => {
        throw new Error("synthetic polling bound");
      },
      1_000,
      async (view) => {
        completed.push(view);
      },
    );
  return {
    run,
    posts,
    admins,
    reads,
    states,
    journal,
    readForeign,
    foreign,
    closeCalls: () => closeCalls,
    completed,
  };
}

test("repeat three: exact three unique POST attempts, verified closes, B unchanged", async (t) => {
  const f = await fixture(t, "pass");
  assert.equal((await f.run(3)).length, 3);
  assert.equal(f.posts.length, 3);
  assert.equal(new Set(f.posts).size, 3);
  assert.deepEqual(f.admins, [1, 2, 3]);
  assert.deepEqual(f.reads, f.posts);
  assert.equal(f.closeCalls(), 3);
  assert.deepEqual(await f.readForeign(), f.foreign);
  assert.equal((await f.run(1)).length, 1);
  assert.equal(f.posts.length, 4);
});

for (const behavior of [
  "lost",
  "404",
  "alias",
  "invalid",
  "mismatch",
  "unclean",
  "refused",
  "close-lost",
  "admin-error",
  "admin-mismatch",
  "authorize-error",
  "wrong-closure",
] as const) {
  test(`${behavior}: stops batch, exact read-only recovery, B unchanged`, async (t) => {
    const f = await fixture(t, behavior);
    await assert.rejects(f.run(3), DisposablePendingError);
    const key = f.journal.latest()!.requestId;
    assert.equal(
      f.posts.length,
      behavior === "admin-error" ||
        behavior === "admin-mismatch" ||
        behavior === "authorize-error"
        ? 0
        : 1,
    );
    assert.equal(
      f.closeCalls(),
      behavior === "close-lost" || behavior === "wrong-closure" ? 1 : 0,
    );
    const oldReads = f.reads.length;
    await assert.rejects(f.run(3), DisposablePendingError);
    assert.equal(
      f.posts.length,
      behavior === "admin-error" ||
        behavior === "admin-mismatch" ||
        behavior === "authorize-error"
        ? 0
        : 1,
    );
    assert.equal(
      f.closeCalls(),
      behavior === "close-lost" || behavior === "wrong-closure" ? 1 : 0,
    );
    assert.deepEqual(
      f.reads.slice(oldReads),
      behavior === "admin-error" || behavior === "admin-mismatch" ? [] : [key],
    );
    assert.equal(f.states.size, 1);
    assert.equal(f.completed.length, 0);
    assert.deepEqual(await f.readForeign(), f.foreign);
  });
}

test("durable claim before preparation, crash recovery never starts a new round", async (t) => {
  const f = await fixture(t, "pass");
  f.journal.claim(null, "a".repeat(64));
  await assert.rejects(f.run(3), DisposablePendingError);
  assert.equal(f.posts.length, 0);
  assert.equal(f.states.size, 0);
  assert.equal(f.closeCalls(), 0);
});

test("concurrent contenders cannot both start the same chain", async (t) => {
  const f = await fixture(t, "pass");
  const results = await Promise.allSettled([f.run(1), f.run(1)]);
  assert.equal(
    results.filter(({ status }) => status === "fulfilled").length,
    1,
  );
  assert.equal(f.posts.length, 1);
  assert.equal(f.closeCalls(), 1);
});

test("earlier completed round is reported even when later start is lost", async (t) => {
  const f = await fixture(t, "second-lost");
  await assert.rejects(f.run(3), DisposablePendingError);
  assert.equal(f.posts.length, 2);
  assert.equal(f.closeCalls(), 1);
  assert.equal(f.completed.length, 1);
  await assert.rejects(f.run(3), DisposablePendingError);
  assert.equal(f.posts.length, 2);
  assert.equal(f.completed.length, 1);
  assert.deepEqual(await f.readForeign(), f.foreign);
});
