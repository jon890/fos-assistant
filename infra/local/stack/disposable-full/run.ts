// Hosted synthetic real product smoke. No shared provider credentials, ordinary slots, host ports or live model.
import assert from "node:assert/strict";
import { existsSync, lstatSync, realpathSync, statfsSync } from "node:fs";
import { join } from "node:path";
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
  stage = "capacity-A";
  const beforeA = docker.capacity(home, PRODUCT_RESERVE_GIB + HOST_RESERVE_GIB);
  if (
    beforeA.diskBytes < 4 * GIB ||
    docker.slotBytes(Object.values(b.topology.containers).map((it) => it.id)) >
      SENTINEL_RESERVE_GIB * GIB
  )
    throw new Error("ENV_CAPACITY");
  stage = "product-A";
  const a = await create(docker, store, root, images, "A", inputs);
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
  stage = "evaluation-authorize";
  durable(join(a.receiptDir, "AUTHORIZED.json"), {
    requestId: a.claim.generation,
    expectedAdminId: me.id,
  });
  // One POST. Discard response deliberately; actual success is read only from the exact receipt, not from this return.
  try {
    productRequest(
      docker,
      a,
      "POST",
      "/admin/quality/evals",
      {
        bundles: ["e2e"],
        requestId: a.claim.generation,
        expectedAdminId: me.id,
      },
      true,
    );
  } catch (e) {
    if (e instanceof Error && e.message === "ENV_CAPACITY") throw e;
  }
  stage = "unknown-A";
  assert.equal(
    cleanup(docker, a, () => undefined),
    false,
  );
  assert.equal(existsSync(join(a.receiptDir, "CLEANING.json")), false);
  verifyTopology(a.topology, docker.inventory());
  assert.deepEqual(sentinel(docker, b), bBefore);
  stage = "exact-receipt-A";
  const readProof = () => {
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
  };
  let closed = false;
  for (let i = 0; i < 120; i++) {
    if (cleanup(docker, a, readProof)) {
      closed = true;
      break;
    }
    await pause(1000);
  }
  assert(closed);
  assert(existsSync(join(a.receiptDir, "CLOSED.json")));
  assert.deepEqual(sentinel(docker, b), bBefore);
  stage = "cleanup-B";
  start(docker, b);
  assert.equal(cleanup(docker, b), false);
  await complete(docker, b);
  assert.equal(docker.inventory().containers.length, 0);
  console.log(
    JSON.stringify({
      result: "SYNTHETIC_PRODUCT_A_PASSED",
      sourceCommit: hash,
      scope: "one-real-product-slot-plus-synthetic-sentinel-not-two-real-slots",
      unknownCleanupWrites: 0,
      actualEvaluationRuns: 1,
      foreignSentinelUnchanged: true,
      measuredA,
      before,
      afterImages,
      beforeA,
      active,
    }),
  );
}
if (import.meta.main)
  main().catch((error: unknown) => {
    console.error(
      "SYNTHETIC_PRODUCT_A_FAILED (" +
        stage +
        "): " +
        (webProbeCode(error instanceof Error ? error.message : undefined) ??
          diagnosticReason(error)) +
        "; unresolved fixture retained",
    );
    process.exitCode = 1;
  });
