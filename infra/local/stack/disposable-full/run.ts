// Hosted synthetic real product smoke. No shared provider credentials, ordinary slots, host ports or live model.
import assert from "node:assert/strict";
import {
  existsSync,
  lstatSync,
  readFileSync,
  realpathSync,
  statfsSync,
} from "node:fs";
import { join } from "node:path";
import { EvalJournal, UUID } from "../../../../scripts/dev/run-eval-journal.ts";
import {
  DisposablePendingError,
  runDisposableEvaluations,
  type DisposableDriver,
} from "../../../../scripts/dev/regress/disposable-evaluation.ts";
import type { EvalRequest } from "../../../../scripts/dev/run-eval.ts";
import {
  FixtureDocker,
  newSyntheticHome,
  diagnosticReason,
} from "../disposable-test/docker.ts";
import { DisposableClaims } from "../disposable-claims.ts";
import {
  create,
  sentinel,
  start,
  complete,
  cleanup,
  durable,
  REPO,
  type Fixture,
} from "../disposable-test/run.ts";
import { verifyTopology } from "../disposable-test/topology.ts";
import {
  PRODUCT_RESERVE_GIB,
  SENTINEL_RESERVE_GIB,
  HOST_RESERVE_GIB,
  type ProductInputs,
} from "./product-plan.ts";
import {
  productRequest,
  productCleanedReceipt,
  webRevision,
  encodeFixtureCookie,
  standaloneCodecAvailable,
  webProbeCode,
} from "./product-request.ts";
const GIB = 1024 ** 3;
const pause = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms));
let stage = "admission";
function hosted() {
  if (
    process.env.GITHUB_ACTIONS !== "true" ||
    process.env.RUNNER_ENVIRONMENT !== "github-hosted" ||
    process.platform !== "linux" ||
    !["--synthetic-ci", "--capacity-only"].includes(
      process.argv.slice(2).join(" "),
    )
  )
    throw new Error("hosted synthetic CI only");
}
async function ready(docker: FixtureDocker, a: Fixture) {
  for (let i = 0; i < 90; i++) {
    try {
      const r = productRequest(docker, a, "GET", "/me");
      if (r.status === 200) return r.body;
    } catch (e) {
      if (e instanceof Error && e.message === "ENV_CAPACITY") throw e;
    }
    await pause(2000);
  }
  throw new Error("synthetic product readiness timeout");
}
async function prepareProduct(
  docker: FixtureDocker,
  store: DisposableClaims,
  root: string,
  home: string,
  images: { node: string; mysql: string },
  inputs: ProductInputs,
  b: Fixture,
  bBefore: ReturnType<typeof sentinel>,
  generation: string,
) {
  const hash = inputs.sourceCommit;
  stage = "capacity-A";
  const beforeA = docker.capacity(home, PRODUCT_RESERVE_GIB + HOST_RESERVE_GIB);
  if (
    beforeA.diskBytes < 4 * GIB ||
    docker.slotBytes(Object.values(b.topology.containers).map((it) => it.id)) >
      SENTINEL_RESERVE_GIB * GIB
  )
    throw new Error("ENV_CAPACITY");
  stage = "product-A";
  const a = await create(docker, store, root, images, "A", inputs, generation);
  assert.deepEqual(sentinel(docker, b), bBefore);
  stage = "backend-ready";
  const me = (await ready(docker, a)) as {
    id?: number;
    email?: string;
    role?: string;
  };
  assert(Number.isSafeInteger(me.id) && me.id! > 0);
  assert.equal(me.email, a.claim.adminEmail);
  assert.equal(me.role, "ADMIN");
  const backend = productRequest(docker, a, "GET", "/admin/build-revision");
  assert.equal(backend.status, 200);
  assert.deepEqual(backend.body, { sourceCommit: hash });
  stage = "web-auth-cookie";
  // The real standalone image may bundle Auth.js without an importable package. Record only that capability, then use the same repository dependency codec in the owned fixture marker.
  console.log(
    JSON.stringify({
      kind: "synthetic-web-codec",
      standaloneAvailable: standaloneCodecAvailable(docker, a),
    }),
  );
  const cookie = encodeFixtureCookie(docker, a);
  stage = "web-ready";
  let webReady = false;
  for (let i = 0; i < 30; i++) {
    const result = webRevision(docker, a, cookie);
    if (result.kind === "VERIFIED") {
      webReady = true;
      break;
    }
    if (result.reason !== "WEB_HTTP_UNREADY") throw new Error(result.reason);
    await pause(1000);
  }
  if (!webReady) throw new Error("WEB_HTTP_UNREADY");
  durable(join(a.receiptDir, "PRODUCT_READY.json"), {
    generation: a.claim.generation,
    adminId: me.id,
    sourceCommit: hash,
  });
  const active = docker.capacity(home, HOST_RESERVE_GIB);
  const measuredA = docker.slotBytes(
    Object.values(a.topology.containers).map((it) => it.id),
  );
  if (measuredA > PRODUCT_RESERVE_GIB * GIB) throw new Error("ENV_CAPACITY");
  stage = "evaluation-db-ready";
  // EvalStartup migrates the independent evaluation DB asynchronously. Only read status while it starts.
  let initial: ReturnType<typeof productRequest> | undefined;
  for (let i = 0; i < 90; i++) {
    try {
      initial = productRequest(docker, a, "GET", "/admin/quality/evals");
    } catch (error) {
      if (
        error instanceof Error &&
        (error.message === "ENV_CAPACITY" ||
          error.message.startsWith("fixture ownership conflict"))
      )
        throw error;
      initial = undefined;
    }
    if (initial?.status === 200) break;
    if (initial && initial.status !== 503)
      throw new Error("synthetic evaluation DB readiness rejected");
    await pause(1000);
  }
  assert.equal(initial?.status, 200);
  assert.deepEqual(initial?.body, { items: [], nextCursor: null });
  stage = "evaluation-bundles";
  const bundles = productRequest(
    docker,
    a,
    "GET",
    "/admin/quality/eval-bundles",
  );
  assert.equal(bundles.status, 200);
  assert(
    Array.isArray(bundles.body) &&
      bundles.body.some((it) => it.id === "e2e" && it.questionCount === 2),
  );
  stage = "evaluation-prepare";
  const prepared = productRequest(
    docker,
    a,
    "POST",
    "/admin/quality/evaluation-user",
    { hermesProfile: "evaluation" },
  );
  assert.equal(prepared.status, 200);
  // Wait for the existing synthetic Hermes double to prove this exact evaluation profile's MCP keepalive.
  stage = "evaluation-mcp-ready";
  let connected = false;
  for (let i = 0; i < 30; i++) {
    try {
      verifyTopology(a.topology, docker.inventory());
      const proof = docker.run([
        "exec",
        a.topology.containers.hermes.id,
        "cat",
        "/tmp/fixture-eval-mcp-ready",
      ]);
      assert.equal(proof, a.claim.generation);
      connected = true;
      break;
    } catch (error) {
      if (
        error instanceof Error &&
        (error.message === "ENV_CAPACITY" ||
          error.message.startsWith("fixture ownership conflict"))
      )
        throw error;
    }
    await pause(1000);
  }
  assert.equal(connected, true);

  return { a, adminId: me.id!, measuredA, beforeA, active };
}

function exactProductProof(docker: FixtureDocker, a: Fixture) {
  const proof = productCleanedReceipt(
    productRequest(
      docker,
      a,
      "GET",
      `/admin/quality/eval-start-receipts/${a.claim.generation}`,
    ),
    a.claim.generation,
  );
  if (!proof) return undefined;
  const listed = productRequest(docker, a, "GET", "/admin/quality/evals");
  assert.equal(listed.status, 200);
  const page = listed.body as {
    items: { publicId: string }[];
    nextCursor: unknown;
  };
  assert.deepEqual(
    page.items.map((it) => it.publicId),
    [proof.runId],
  );
  assert.equal(page.nextCursor, null);
  return proof;
}

async function main() {
  hosted();
  const hash = process.env.GITHUB_SHA ?? "";
  if (!/^[0-9a-f]{40}$/.test(hash))
    throw new Error("synthetic source SHA missing");
  const home = newSyntheticHome(),
    docker = new FixtureDocker(home);
  if (process.argv[2] === "--capacity-only") {
    stage = "pre-build-capacity";
    assert.equal(docker.inventory().containers.length, 0);
    const measured = docker.capacity(
      home,
      PRODUCT_RESERVE_GIB + SENTINEL_RESERVE_GIB + HOST_RESERVE_GIB,
    );
    const workspace = statfsSync(REPO);
    const workspaceBytes = workspace.bavail * workspace.bsize;
    if (measured.diskBytes < 14 * GIB || workspaceBytes < 14 * GIB)
      throw new Error("ENV_CAPACITY");
    console.log(
      JSON.stringify({
        result: "SYNTHETIC_PRODUCT_BUILD_CAPACITY",
        ...measured,
        workspaceBytes,
      }),
    );
    return;
  }
  const jar = realpathSync(join(REPO, "backend/app/build/libs/app.jar"));
  assert(lstatSync(jar).isFile());
  const root = join(home, "fixtures"),
    store = new DisposableClaims(root, home);
  stage = "capacity";
  assert.equal(docker.inventory().containers.length, 0);
  const before = docker.capacity(
    home,
    PRODUCT_RESERVE_GIB + SENTINEL_RESERVE_GIB + HOST_RESERVE_GIB,
  );
  if (before.diskBytes < 7 * GIB) throw new Error("ENV_CAPACITY");
  stage = "images";
  const images = {
    node: docker.image("node:26.15.1-trixie-slim"),
    mysql: docker.image("mysql:8.4"),
  };
  const jreImage = docker.image("eclipse-temurin:25-jre");
  const localImage = (tag: string) => {
    const id = docker.run(["image", "inspect", "--format", "{{.Id}}", tag]);
    assert.match(id, /^sha256:[0-9a-f]{64}$/);
    assert.equal(
      docker.run([
        "image",
        "inspect",
        "--format",
        '{{ index .Config.Labels "org.opencontainers.image.revision" }}',
        id,
      ]),
      hash,
    );
    return id;
  };
  const webImage = localImage("fos-fixture-web:" + hash),
    authImage = localImage("fos-fixture-auth:" + hash);
  const inputs: ProductInputs = {
    jar,
    webImage,
    authImage,
    jreImage,
    sourceCommit: hash,
  };
  const afterImages = docker.capacity(
    home,
    PRODUCT_RESERVE_GIB + SENTINEL_RESERVE_GIB + HOST_RESERVE_GIB,
  );
  if (afterImages.diskBytes < 7 * GIB) throw new Error("ENV_CAPACITY");
  stage = "sentinel-B";
  const b = await create(docker, store, root, images, "B");
  const bBefore = sentinel(docker, b);
  assert.equal(bBefore.db, b.claim.generation + "\n" + b.claim.generation);
  assert.match(bBefore.profile, new RegExp("fixture-" + b.claim.generation));
  // The exact journal namespace is fixture-private, never the ordinary CLI state directory.
  // Each prepared product has its own authenticated ADMIN id, read again by the client.
  const journal = () =>
    new EvalJournal(
      "synthetic-product:" + hash,
      1,
      join(home, "client-journal"),
    );
  const prepared = new Map<
    string,
    Awaited<ReturnType<typeof prepareProduct>>
  >();
  const starts: string[] = [];
  const reads: { generation: string; method: string; path: string }[] = [];
  let closeCalls = 0;
  let discard = false;
  const fixtureOf = (generation: string) => {
    const entry = prepared.get(generation);
    assert(entry && entry.a.claim.generation === generation);
    return entry;
  };
  const requestFor =
    (generation: string): EvalRequest =>
    async (method, path, body) => {
      const { a } = fixtureOf(generation);
      if (!path.startsWith("/api/v1/"))
        throw new Error("synthetic client route rejected");
      const route = path.slice("/api/v1".length);
      const isStart = method === "POST" && route === "/admin/quality/evals";
      // Count every attempt, including rejected/ambiguous ones, before dispatch.
      if (isStart) {
        stage = "client-start";
        starts.push(generation);
      } else if (route.startsWith("/admin/quality/eval-start-receipts/"))
        stage = "client-receipt";
      reads.push({ generation, method, path });
      const reply = productRequest(
        docker,
        a,
        method,
        route,
        body,
        isStart && discard,
      );
      return Response.json(reply.body, { status: reply.status });
    };
  const driver: DisposableDriver = {
    async prepare(generation) {
      // The client has already fsynced the UUID. No product can be booted before this claim.
      assert.equal(journal().latest()?.requestId, generation);
      const entry = await prepareProduct(
        docker,
        store,
        root,
        home,
        images,
        inputs,
        b,
        bBefore,
        generation,
      );
      prepared.set(generation, entry);
      assert.deepEqual(sentinel(docker, b), bBefore);
      return { request: requestFor(generation), adminId: entry.adminId };
    },
    async authorize(generation) {
      const { a, adminId } = fixtureOf(generation);
      stage = "client-authorize";
      verifyTopology(a.topology, docker.inventory());
      durable(join(a.receiptDir, "AUTHORIZED.json"), {
        requestId: generation,
        expectedAdminId: adminId,
      });
    },
    async inspect(generation) {
      const entry = prepared.get(generation);
      // An unresolved in-memory fixture cannot be guessed/recreated from a missing descriptor.
      if (!entry) return {};
      const { a, adminId } = entry;
      const path = join(a.receiptDir, "CLOSED.json");
      if (!existsSync(path))
        return { request: requestFor(generation), adminId };
      const proof = JSON.parse(readFileSync(path, "utf8")) as {
        requestId?: unknown;
        runId?: unknown;
        status?: unknown;
        cleaned?: unknown;
      };
      assert.equal(proof.requestId, generation);
      assert(proof.status === "FINISHED" && proof.cleaned === true);
      assert(typeof proof.runId === "string" && UUID.test(proof.runId));
      return {
        closure: {
          kind: "EVAL_CLEANED",
          requestId: generation,
          runId: proof.runId,
        },
      };
    },
    async close(generation) {
      const { a } = fixtureOf(generation);
      stage = "client-close";
      closeCalls++;
      assert(cleanup(docker, a, () => exactProductProof(docker, a)));
      assert.deepEqual(sentinel(docker, b), bBefore);
    },
  };
  const round = { bundleId: "e2e", pin: {} };
  const runRounds = (count: number) =>
    runDisposableEvaluations(
      journal(),
      driver,
      Array.from({ length: count }, () => round),
      async () => {},
      () => pause(1000),
      180_000,
    );
  stage = "client-repeat";
  const results = await runRounds(3);
  assert.equal(results.length, 3);
  assert.equal(new Set(results.map((view) => view.publicId)).size, 3);
  assert.equal(starts.length, 3);
  assert.equal(new Set(starts).size, 3);
  assert.equal(closeCalls, 3);
  assert.deepEqual(sentinel(docker, b), bBefore);

  // The same actual client sees a lost start response on its fourth product generation.
  // It must stop this batch, and a fresh invocation must perform only exact read-only recovery.
  stage = "client-unknown";
  discard = true;
  await assert.rejects(runRounds(3), DisposablePendingError);
  assert.equal(starts.length, 4);
  assert.equal(new Set(starts).size, 4);
  assert.equal(closeCalls, 3);
  const unresolved = journal().latest();
  assert(unresolved && unresolved.requestId === starts.at(-1));
  assert.equal(journal().observation(unresolved), null);
  const a = fixtureOf(unresolved.requestId).a;
  assert.equal(existsSync(join(a.receiptDir, "CLEANING.json")), false);
  assert.deepEqual(sentinel(docker, b), bBefore);
  stage = "client-unknown-reconcile";
  const beforeRead = reads.length;
  await assert.rejects(runRounds(3), DisposablePendingError);
  assert.equal(starts.length, 4);
  assert.equal(closeCalls, 3);
  assert.deepEqual(reads.slice(beforeRead), [
    { generation: unresolved.requestId, method: "GET", path: "/api/v1/me" },
    {
      generation: unresolved.requestId,
      method: "GET",
      path: `/api/v1/admin/quality/eval-start-receipts/${unresolved.requestId}`,
    },
  ]);
  assert.equal(existsSync(join(a.receiptDir, "CLEANING.json")), false);
  verifyTopology(a.topology, docker.inventory());
  assert.deepEqual(sentinel(docker, b), bBefore);

  // Separate test-fixture reconciliation, not a new client round and no POST.
  // Exact terminal receipt and one actual run authorize only this generation's teardown.
  stage = "exact-receipt-A";
  let closed = false;
  for (let i = 0; i < 120; i++) {
    if (cleanup(docker, a, () => exactProductProof(docker, a))) {
      closed = true;
      break;
    }
    await pause(1000);
  }
  assert(closed);
  assert(existsSync(join(a.receiptDir, "CLOSED.json")));
  assert.equal(starts.length, 4);
  assert.equal(journal().observation(unresolved), null);
  assert.deepEqual(sentinel(docker, b), bBefore);
  stage = "cleanup-B";
  start(docker, b);
  assert.equal(cleanup(docker, b), false);
  await complete(docker, b);
  assert.equal(docker.inventory().containers.length, 0);
  console.log(
    JSON.stringify({
      result: "SYNTHETIC_PRODUCT_CLIENT_PASSED",
      sourceCommit: hash,
      scope: "sequential-real-product-generations-plus-synthetic-sentinel",
      clientCompletedRounds: results.length,
      startPostAttempts: starts.length,
      distinctStartGenerations: new Set(starts).size,
      unknownCleanupWrites: 0,
      unknownRecoveryStartPosts: 0,
      actualEvaluationRuns: starts.length,
      foreignSentinelUnchanged: true,
      measuredA: [...prepared.values()].map((entry) => entry.measuredA),
      before,
      afterImages,
    }),
  );
}
if (import.meta.main)
  main().catch((error: unknown) => {
    const cause = error instanceof DisposablePendingError ? error.cause : error;
    console.error(
      "SYNTHETIC_PRODUCT_A_FAILED (" +
        stage +
        "): " +
        (webProbeCode(cause instanceof Error ? cause.message : undefined) ??
          diagnosticReason(cause)) +
        "; unresolved fixture retained",
    );
    process.exitCode = 1;
  });
