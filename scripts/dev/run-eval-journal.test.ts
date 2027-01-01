import assert from "node:assert/strict";
import { execFile } from "node:child_process";
import fs from "node:fs";
import {
  chmod,
  mkdir,
  mkdtemp,
  realpath,
  readFile,
  readdir,
  rm,
  symlink,
  writeFile,
} from "node:fs/promises";
import { syncBuiltinESMExports } from "node:module";
import { createServer } from "node:http";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import test, { type TestContext } from "node:test";
import { fileURLToPath } from "node:url";
import { EvalJournal, fingerprint } from "./run-eval-journal.ts";

const SCRIPT = fileURLToPath(new URL("./run-eval.ts", import.meta.url));
const RUN = "0b0f2f0e-0000-4000-8000-000000000001";

type Post = {
  requestId: string;
  expectedAdminId: number;
  bundles: string[];
  tier?: string;
  model?: object;
};
type Behavior = "lost" | "unknown" | "malformed" | "accepted" | "alias";

async function fixture(t: TestContext) {
  const state = await mkdtemp(join(await realpath(tmpdir()), "eval-cli-test-"));
  let behavior: Behavior = "accepted";
  let adminId = 11;
  let terminal = true;
  const posts: Post[] = [];
  const receipts = new Map<string, { adminId: number }>();
  const receiptsRead: string[] = [];
  const server = createServer(async (req, res) => {
    const send = (status: number, value: unknown) => {
      res.writeHead(status, { "Content-Type": "application/json" });
      res.end(JSON.stringify(value));
    };
    const view = () => ({
      publicId: RUN,
      status: terminal ? "PASSED" : "RUNNING",
      tier: "HIGH",
      elapsedMs: 1,
      cleaned: true,
      environmentError: false,
      bundles: [],
      items: [],
    });
    if (req.url === "/api/v1/me")
      return send(200, { id: adminId, role: "ADMIN" });
    if (req.method === "POST" && req.url === "/api/v1/admin/quality/evals") {
      const chunks: Buffer[] = [];
      for await (const chunk of req) chunks.push(chunk);
      const body = JSON.parse(Buffer.concat(chunks).toString()) as Post;
      const directory = join(state, "fos-eval", fingerprint([base, adminId]));
      const journalFiles = (await readdir(directory)).filter((name) =>
        name.endsWith(".json"),
      );
      const persisted = await Promise.all(
        journalFiles.map(async (name) =>
          JSON.parse(await readFile(join(directory, name), "utf8")),
        ),
      );
      assert(
        persisted.some((entry) => entry.requestId === body.requestId),
        "durable key exists before POST",
      );
      posts.push(body);
      if (body.expectedAdminId !== adminId) return send(403, {});
      if (behavior !== "unknown") receipts.set(body.requestId, { adminId });
      if (behavior === "lost" || behavior === "unknown")
        return req.socket.destroy();
      if (behavior === "malformed") return send(202, { invalid: true });
      return send(behavior === "alias" ? 200 : 202, view());
    }
    const prefix = "/api/v1/admin/quality/eval-start-receipts/";
    if (req.method === "GET" && req.url?.startsWith(prefix)) {
      const key = req.url.slice(prefix.length);
      receiptsRead.push(key);
      return receipts.get(key)?.adminId === adminId
        ? send(200, view())
        : send(404, {});
    }
    return send(404, {});
  });
  await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
  const address = server.address();
  assert(address && typeof address === "object");
  const base = `http://127.0.0.1:${address.port}`;
  t.after(async () => {
    server.closeAllConnections();
    await new Promise<void>((resolve) => server.close(() => resolve()));
    await rm(state, { recursive: true, force: true });
  });
  const runAt = (stateDirectory: string, ...args: string[]) =>
    new Promise<{ code: number; output: string }>((resolve, reject) => {
      execFile(
        process.execPath,
        [SCRIPT, ...args],
        {
          env: {
            PATH: process.env.PATH,
            XDG_STATE_HOME: stateDirectory,
            FOS_EVAL_BASE_URL: base,
            FOS_EVAL_TOKEN: "synthetic-token",
          },
          timeout: 10_000,
        },
        (error, stdout, stderr) => {
          if (error && typeof error.code !== "number") return reject(error);
          resolve({
            code: (error?.code as number) ?? 0,
            output: stdout + stderr,
          });
        },
      );
    });
  return {
    state,
    base,
    posts,
    receiptsRead,
    run: (...args: string[]) => runAt(state, ...args),
    runAt,
    behavior: (value: Behavior) => {
      behavior = value;
    },
    admin: (value: number) => {
      adminId = value;
    },
    terminal: (value: boolean) => {
      terminal = value;
    },
  };
}

test("응답을 잃거나 형식이 틀려 다시 실행해도 접수 번호를 조회하기만 한다", async (t) => {
  for (const behavior of ["lost", "malformed"] as const) {
    const f = await fixture(t);
    f.behavior(behavior);
    assert.equal(
      (await f.run("--bundle", "quality-test", "--tier", "HIGH")).code,
      2,
    );
    assert.equal(f.posts.length, 1);
    const body = f.posts[0]!;
    assert.equal(body.expectedAdminId, 11);
    assert.deepEqual(body.bundles, ["quality-test"]);
    assert.equal(body.tier, "HIGH");
    assert.match(body.requestId, /^[0-9a-f-]{36}$/);
    const result = await f.run("--bundle", "quality-test", "--tier", "HIGH");
    assert.match(result.output, new RegExp(RUN));
    assert.equal(result.code, 2);
    assert.equal(f.posts.length, 1);
    assert.deepEqual(f.receiptsRead, [body.requestId]);
    const directory = join(f.state, "fos-eval", fingerprint([f.base, 11]));
    const journal = await readFile(join(directory, "first.json"), "utf8");
    assert.doesNotMatch(journal, /synthetic-token|127\.0\.0\.1|quality-test/);
    assert.equal(JSON.parse(journal).requestId, body.requestId);
  }
});

test("404 와 없는 번호, 다른 관리자는 다시 시작하지 않는다", async (t) => {
  const f = await fixture(t);
  assert.equal((await f.run("--resume")).code, 2);
  assert.equal((await f.run("--new")).code, 2);
  assert.equal(f.posts.length, 0);
  f.behavior("unknown");
  assert.equal((await f.run()).code, 2);
  for (const args of [[], ["--resume"], ["--new"]])
    assert.equal((await f.run(...args)).code, 2);
  f.admin(12);
  assert.equal((await f.run("--resume")).code, 2);
  assert.equal((await f.run("--new")).code, 2);
  assert.equal(f.posts.length, 1);
});

test("완료를 확인한 뒤 명시한 --new 만 다음 번호를 만든다", async (t) => {
  const f = await fixture(t);
  assert.equal((await f.run("--bundle", "quality-test")).code, 0);
  const first = f.posts[0]!.requestId;
  assert.equal((await f.run("--bundle", "other-bundle")).code, 2);
  assert.equal(f.posts.length, 1);
  assert.equal((await f.run("--resume")).code, 0);
  f.terminal(false);
  assert.equal((await f.run("--new", "--bundle", "other-bundle")).code, 2);
  assert.equal(f.posts.length, 1);
  f.terminal(true);
  assert.equal(
    (
      await f.run(
        "--new",
        "--bundle",
        "other-bundle",
        "--provider",
        "openrouter",
        "--model",
        "vendor/model:free",
      )
    ).code,
    0,
  );
  assert.equal(f.posts.length, 2);
  assert.notEqual(f.posts[1]!.requestId, first);
  assert.deepEqual(f.posts[1]!.model, {
    provider: "openrouter",
    model: "vendor/model:free",
    reasoningEffort: null,
  });
  assert.equal((await f.run("--resume")).code, 0);
  assert.equal(f.receiptsRead.at(-1), f.posts[1]!.requestId);
  assert.deepEqual(
    (await readdir(join(f.state, "fos-eval", fingerprint([f.base, 11]))))
      .filter((name) => name.endsWith(".json"))
      .sort(),
    ["first.json", `${first}.json`].sort(),
  );
});

test("동시에 시작해도 번호 하나만 보내고 손상된 기록은 시작을 막는다", async (t) => {
  const f = await fixture(t);
  await Promise.all([f.run(), f.run()]);
  assert.equal(f.posts.length, 1);
  const directory = join(f.state, "fos-eval", fingerprint([f.base, 11]));
  await writeFile(join(directory, "first.json"), "not-json");
  for (const args of [[], ["--resume"], ["--new"]])
    assert.equal((await f.run(...args)).code, 2);
  assert.equal(f.posts.length, 1);
  await rm(join(directory, "first.json"));
  assert.equal((await f.run()).code, 2);
  assert.equal(f.posts.length, 1);
});

test("이미 돌던 평가를 돌려준 200 은 나중에 결과를 읽어도 새 실행의 통과로 보지 않는다", async (t) => {
  const f = await fixture(t);
  f.behavior("alias");
  assert.equal((await f.run()).code, 2);
  const result = await f.run("--resume");
  assert.match(result.output, new RegExp(RUN));
  assert.equal(result.code, 2);
  assert.equal(f.posts.length, 1);
});

test("먼저 다른 프로세스가 만든 폴더도 번호를 쓰기 전에 모든 조상 폴더를 디스크에 남긴다", async (t) => {
  const state = await mkdtemp(
    join(await realpath(tmpdir()), "eval-journal-fsync-"),
  );
  const namespace = join(state, "fos-eval");
  const leaf = join(namespace, fingerprint(["synthetic-installation", 11]));
  // 다른 프로세스가 mkdir 을 마치고 조상 폴더 sync 전에 멈춘 경우와 같다.
  await mkdir(leaf, { recursive: true, mode: 0o700 });
  const previousState = process.env.XDG_STATE_HOME;
  process.env.XDG_STATE_HOME = state;
  const realOpen = fs.openSync;
  const realSync = fs.fsyncSync;
  const opened = new Map<number, string>();
  const synced: string[] = [];
  t.mock.method(
    fs,
    "openSync",
    (path: fs.PathLike, flags: string | number, mode?: fs.Mode) => {
      const fd = realOpen(path, flags, mode);
      opened.set(fd, String(path));
      return fd;
    },
  );
  t.mock.method(fs, "fsyncSync", (fd: number) => {
    synced.push(opened.get(fd) ?? "unknown");
    realSync(fd);
  });
  syncBuiltinESMExports();
  try {
    const journal = new EvalJournal("synthetic-installation", 11);
    journal.claim(null, fingerprint([]));
    const keySync = synced.indexOf(join(leaf, "first.json"));
    assert(keySync >= 0);
    for (const path of [leaf, namespace, state, dirname(state)]) {
      assert(
        synced.indexOf(path) >= 0 && synced.indexOf(path) < keySync,
        `${path} sync before key`,
      );
    }
    assert.equal(synced.at(-1), leaf, "key directory synced after the file");
  } finally {
    t.mock.restoreAll();
    syncBuiltinESMExports();
    if (previousState === undefined) delete process.env.XDG_STATE_HOME;
    else process.env.XDG_STATE_HOME = previousState;
    await rm(state, { recursive: true, force: true });
  }
});

test("상위 보관 폴더에 심볼릭 링크나 다른 사용자의 쓰기 권한이 있으면 시작하지 않는다", async (t) => {
  const f = await fixture(t);
  const linked = join(f.state, "linked-state");
  await symlink(f.state, linked, "dir");
  assert.equal((await f.runAt(linked)).code, 2);
  await chmod(f.state, 0o777);
  try {
    assert.equal((await f.run()).code, 2);
  } finally {
    await chmod(f.state, 0o700);
  }
  const namespace = join(f.state, "fos-eval");
  const other = join(f.state, "other");
  await mkdir(other, { mode: 0o700 });
  await symlink(other, namespace, "dir");
  assert.equal((await f.run()).code, 2);
  await rm(namespace);
  await mkdir(namespace, { mode: 0o700 });
  await chmod(namespace, 0o770);
  assert.equal((await f.run()).code, 2);
  await chmod(namespace, 0o700);
  assert.equal(f.posts.length, 0);
  // 안전하게 만든 새 보관함은 같은 설치와 관리자에서 정상적으로 쓸 수 있다.
  assert.equal((await f.run()).code, 0);
  assert.equal(f.posts.length, 1);
});
