import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import {
  mkdtempSync,
  mkdirSync,
  writeFileSync,
  readFileSync,
  statSync,
  rmSync,
  realpathSync,
  symlinkSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import { randomUUID } from "node:crypto";
import {
  fixtureBindMounts,
  verifyFixtureBindMounts,
} from "../disposable-test/topology.ts";
import { startProductRuntime } from "./fake-runtime.ts";
import { disposableSlotName } from "../../shared/disposable-namespace.ts";
import type { DisposableClaimView } from "../disposable-claims.ts";
import {
  PRODUCT_REQUEST,
  AUTH_HELPER,
  WEB_REVISION,
  allowedProductRequest,
  productCleanedReceipt,
} from "./product-request.ts";
import {
  productDatabaseSql,
  productContainer,
  productSeed,
  type ProductSeed,
} from "./product-plan.ts";
const generation = randomUUID();
const slot = disposableSlotName(generation);
const claim = {
  generation,
  slot,
  adminEmail: "regress@quality.invalid",
  dataRoot: "/tmp/owned/" + slot,
} as DisposableClaimView;
const seed: ProductSeed = {
  inputs: {
    jar: "/tmp/jar",
    webImage: "sha256:" + "a".repeat(64),
    authImage: "sha256:" + "d".repeat(64),
    jreImage: "eclipse-temurin@sha256:" + "b".repeat(64),
    sourceCommit: "c".repeat(40),
  },
  email: claim.adminEmail,
  jwt: "synthetic-jwt",
  auth: "synthetic-auth",
  dbPassword: "c".repeat(64),
  evalPassword: "d".repeat(64),
};
test("제품 binder uses only fixed own directories, no host socket or shared auth", () => {
  for (const role of ["backend", "hermes", "web", "browser"] as const) {
    const expected = fixtureBindMounts(role, claim.dataRoot, true);
    verifyFixtureBindMounts(role, expected, claim.dataRoot, true);
    const plan = productContainer(
      role,
      seed,
      claim,
      "fos-local-" + slot,
      "node",
    )!;
    assert(!JSON.stringify(plan).includes("/var/run/docker.sock"));
    assert(!JSON.stringify(plan).includes("codex-auth"));
    if (role === "browser") {
      assert(plan.args.includes(seed.inputs.authImage));
      assert(!plan.args.includes("--mount"));
      assert.deepEqual(plan.env, {});
    }
    assert(
      !Object.keys(plan.env).some((k) =>
        /^(OPENAI|ANTHROPIC|GROK|CODEX)/.test(k),
      ),
    );
    for (const m of expected) assert(m.Source.startsWith(claim.dataRoot + "/"));
    assert.throws(() =>
      verifyFixtureBindMounts(
        role,
        [
          ...expected,
          {
            Type: "bind",
            Source: "/foreign",
            Destination: "/unexpected",
            RW: true,
          },
        ],
        claim.dataRoot,
        true,
      ),
    );
  }
  assert.throws(() =>
    productContainer("backend", seed, claim, "ordinary", "node"),
  );
});
test("각 DB 이름과 사용자 권한은 합성 세대에서만 만들고 평가에는 DROP 을 주지 않는다", () => {
  const sql = productDatabaseSql(generation, seed);
  assert.match(sql, /fixture_app_[0-9a-f]{32}/);
  assert.match(sql, /fixture_eval_[0-9a-f]{32}/);
  assert.match(
    sql,
    /GRANT SELECT,INSERT,UPDATE,DELETE,CREATE,ALTER,INDEX,REFERENCES ON fixture_eval_/,
  );
  assert.doesNotMatch(sql, /GRANT .*DROP/);
  assert.throws(() =>
    productDatabaseSql(generation, { ...seed, dbPassword: "invalid'" }),
  );
});
test("허용한 정확한 평가 receipt 이외의 요청과 결과는 정리 증거가 아니다", () => {
  assert(
    allowedProductRequest(
      "GET",
      `/admin/quality/eval-start-receipts/${generation}`,
      generation,
    ),
  );
  assert(
    !allowedProductRequest(
      "GET",
      `/admin/quality/eval-start-receipts/${randomUUID()}`,
      generation,
    ),
  );
  assert(!allowedProductRequest("DELETE", "/admin/quality/evals", generation));
  const publicId = randomUUID();
  const view = {
    publicId,
    status: "FAILED",
    cleaned: true,
    environmentError: false,
    source: "OPERATIONS",
    items: [
      { bundle: "e2e", question: "files-link", status: "PASSED", failures: [] },
      {
        bundle: "e2e",
        question: "memory-link",
        status: "FAILED",
        failures: ["MISSING_LINK:/memory"],
      },
    ],
  };
  assert.deepEqual(
    productCleanedReceipt({ status: 200, body: view }, generation),
    {
      requestId: generation,
      runId: publicId,
      status: "FINISHED",
      cleaned: true,
    },
  );
  for (const bad of [
    { ...view, cleaned: false },
    { ...view, status: "RUNNING" },
    { ...view, environmentError: true },
    { ...view, items: [] },
    {
      ...view,
      items: [
        view.items[0],
        { ...view.items[1], failures: "prefix MISSING_LINK:/memory suffix" },
      ],
    },
    {
      ...view,
      items: [view.items[0], { ...view.items[1], bundle: "foreign" }],
    },
    {
      ...view,
      items: [
        view.items[0],
        { ...view.items[1], failures: ["MISSING_LINK:/memory", "OTHER"] },
      ],
    },
    { ...view, items: [view.items[0], { ...view.items[1], failures: [null] }] },
    { ...view, publicId: "bad" },
  ])
    assert.equal(
      productCleanedReceipt({ status: 200, body: bad }, generation),
      undefined,
    );
  assert.equal(
    productCleanedReceipt({ status: 404, body: view }, generation),
    undefined,
  );
});

test("actual request child signs only fixture origin and intentionally discards accepted POST response", () => {
  const base = `http://fos-local-${slot}-backend:8080`;
  const body = { bundles: ["e2e"], requestId: generation, expectedAdminId: 2 };
  const prefix = `globalThis.fetch=async(url,options)=>{const assert=require('node:assert/strict');assert.equal(url,${JSON.stringify(base + "/api/v1/admin/quality/evals")});assert.equal(options.method,'POST');assert.deepEqual(JSON.parse(options.body),${JSON.stringify(body)});assert.match(options.headers.Authorization,/^Bearer [A-Za-z0-9_.-]+$/);return new Response(JSON.stringify({publicId:'synthetic'}),{status:202})};`;
  const run = (discard: boolean, target = base) =>
    spawnSync(process.execPath, ["-e", prefix + PRODUCT_REQUEST], {
      env: {
        PATH: process.env.PATH,
        CONTROL_PLANE_BASE_URL: base,
        ASSISTANT_JWT_SECRET: "synthetic-only",
      },
      input: JSON.stringify({
        method: "POST",
        path: "/admin/quality/evals",
        email: claim.adminEmail,
        body,
        base: target,
        discard,
      }),
      encoding: "utf8",
    });
  const reply = run(false);
  assert.equal(reply.status, 0, reply.stderr);
  assert.deepEqual(JSON.parse(reply.stdout), {
    status: 202,
    body: { publicId: "synthetic" },
  });
  const lost = run(true);
  assert.equal(lost.status, 39);
  assert.equal(lost.stdout, "");
  const foreign = run(false, "http://foreign.invalid");
  assert.equal(foreign.status, 1);
  assert.equal(foreign.stdout, "");
});

test("product seed copies only exact build and fixture files, generates private independent synthetic secrets", () => {
  const dir = realpathSync(mkdtempSync(join(tmpdir(), "product-seed-")));
  try {
    const repo = join(dir, "repo");
    for (const sub of [
      "backend/app/build/libs",
      "test/e2e/fixtures/quality-bundles",
      "backend/core/src/testFixtures/resources/pricing",
    ])
      mkdirSync(join(repo, sub), { recursive: true });
    const jar = join(repo, "backend/app/build/libs/app.jar");
    writeFileSync(jar, "synthetic jar marker");
    writeFileSync(
      join(repo, "test/e2e/fixtures/quality-bundles/e2e.json"),
      "{}",
    );
    writeFileSync(
      join(
        repo,
        "backend/core/src/testFixtures/resources/pricing/models-dev-sample.json",
      ),
      "{}",
    );
    const inputs = { ...seed.inputs, jar };
    const a = join(dir, "a"),
      b = join(dir, "b");
    mkdirSync(a);
    mkdirSync(b);
    const sa = productSeed(inputs, { ...claim, dataRoot: a }, repo),
      sb = productSeed(inputs, { ...claim, dataRoot: b }, repo);
    assert.notEqual(sa.jwt, sb.jwt);
    assert.notEqual(sa.auth, sb.auth);
    assert.notEqual(sa.dbPassword, sb.dbPassword);
    assert.notEqual(sa.evalPassword, sb.evalPassword);
    assert.equal(
      statSync(join(a, "product-private/kek.keys")).mode & 0o777,
      0o600,
    );
    assert.equal(
      readFileSync(join(a, "product-artifacts/app.jar"), "utf8"),
      "synthetic jar marker",
    );
    assert.equal(
      readFileSync(join(a, "product-artifacts/bundles/e2e.json"), "utf8"),
      "{}",
    );
    rmSync(jar);
    symlinkSync(join(a, "product-artifacts/app.jar"), jar);
    const c = join(dir, "c");
    mkdirSync(c);
    assert.throws(() => productSeed(inputs, { ...claim, dataRoot: c }, repo));
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test("actual Web child rejects a non-fixture or mismatched origin before loading auth or fetching", () => {
  const origin = `http://fos-local-${slot}-web:3000`,
    cookiePrefix = `authjs-${slot}`;
  const run = (actual: string, expected: string) =>
    spawnSync(
      process.execPath,
      ["-e", `globalThis.fetch=()=>{process.exit(88)};` + WEB_REVISION],
      {
        env: {
          PATH: process.env.PATH,
          AUTH_URL: actual,
          AUTH_SECRET: "synthetic-only",
          AUTH_COOKIE_PREFIX: cookiePrefix,
        },
        input: JSON.stringify({
          cookie: "abc..def.ghi.jkl",
          sourceCommit: seed.inputs.sourceCommit,
          origin: expected,
          cookiePrefix,
        }),
        encoding: "utf8",
      },
    );
  for (const [actual, expected] of [
    ["http://foreign.invalid", origin],
    [origin, "http://foreign.invalid"],
    ["http://fos-local-rfx-0000000000000000-web:3000", origin],
  ]) {
    const result = run(actual, expected);
    assert.equal(result.status, 0);
    assert.deepEqual(JSON.parse(result.stdout), {
      kind: "ERROR",
      reason: "WEB_SCOPE_REJECTED",
    });
  }
});

test("fake runtime rejects a different disposable generation's backend before listener startup", async () => {
  await assert.rejects(
    startProductRuntime({
      FIXTURE_GENERATION: generation,
      FIXTURE_BACKEND_URL: `http://fos-local-${disposableSlotName(randomUUID())}-backend:8080`,
    }),
    /synthetic runtime configuration rejected/,
  );
});

test("fixture Auth.js helper identifies a missing dependency without printing input or error details", () => {
  const dir = realpathSync(mkdtempSync(join(tmpdir(), "synthetic-codec-")));
  try {
    const input = JSON.stringify({
      email: claim.adminEmail,
      cookiePrefix: `authjs-${slot}`,
      secret: "a".repeat(64),
    });
    const run = () =>
      spawnSync(process.execPath, ["-e", AUTH_HELPER], {
        cwd: dir,
        env: { PATH: process.env.PATH },
        input,
        encoding: "utf8",
      });
    const missing = run();
    assert.equal(missing.status, 0);
    assert.deepEqual(JSON.parse(missing.stdout), {
      kind: "ERROR",
      reason: "AUTH_HELPER_MODULE_UNAVAILABLE",
    });
    assert.equal(missing.stderr, "");
    const pkg = join(dir, "node_modules/next-auth");
    mkdirSync(pkg, { recursive: true });
    writeFileSync(
      join(pkg, "package.json"),
      JSON.stringify({ type: "module", exports: { "./jwt": "./jwt.mjs" } }),
    );
    writeFileSync(
      join(pkg, "jwt.mjs"),
      `export async function encode({token,secret,salt,maxAge}){if(token.email!==${JSON.stringify(claim.adminEmail)}||secret!==${JSON.stringify("a".repeat(64))}||salt!==${JSON.stringify(`authjs-${slot}.session-token`)}||maxAge!==300)throw Error('synthetic');return 'abc..def.ghi.jkl';}`,
    );
    const ready = run();
    assert.equal(ready.status, 0);
    assert.deepEqual(JSON.parse(ready.stdout), {
      kind: "COOKIE",
      cookie: "abc..def.ghi.jkl",
    });
    assert.equal(ready.stderr, "");
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test("actual standalone HTTP proof needs no Auth.js import and emits only fixed reasons", () => {
  const origin = `http://fos-local-${slot}-web:3000`,
    cookiePrefix = `authjs-${slot}`,
    cookie = "abc..def.ghi.jkl",
    sourceCommit = seed.inputs.sourceCommit;
  const input = JSON.stringify({ origin, cookiePrefix, cookie, sourceCommit });
  const expected = {
    webSourceCommit: sourceCommit,
    backendSourceCommit: sourceCommit,
    backendLookup: "SAMPLED",
  };
  const run = (mode: string) =>
    spawnSync(
      process.execPath,
      [
        "-e",
        `const assert=require('node:assert/strict');let calls=0;globalThis.fetch=async(url,o)=>{calls++;assert.equal(url,${JSON.stringify(origin + "/api/admin/build-revision")});assert.equal(o.headers.Host,${JSON.stringify(new URL(origin).host)});assert.equal(o.headers.Origin,${JSON.stringify(origin)});const mode=${JSON.stringify(mode)};if(mode==='unready')throw Error('raw synthetic transport detail');if(calls===1){assert(!o.headers.Cookie);return new Response('{}',{status:mode==='anon'?200:401})}assert.equal(o.headers.Cookie,${JSON.stringify(cookiePrefix + ".session-token=" + cookie)});if(mode==='auth')return new Response('{}',{status:403});return new Response(mode==='invalid'?'raw non-JSON':JSON.stringify(mode==='revision'?{webSourceCommit:'wrong',secret:'do not log'}:${JSON.stringify(expected)}),{status:200,headers:{'Cache-Control':'no-store'}})};` +
          WEB_REVISION,
      ],
      {
        env: {
          PATH: process.env.PATH,
          AUTH_URL: origin,
          AUTH_COOKIE_PREFIX: cookiePrefix,
        },
        input,
        encoding: "utf8",
      },
    );
  for (const [mode, expectedReply] of [
    ["ok", { kind: "VERIFIED" }],
    ["unready", { kind: "ERROR", reason: "WEB_HTTP_UNREADY" }],
    ["anon", { kind: "ERROR", reason: "WEB_ANON_REJECTED" }],
    ["auth", { kind: "ERROR", reason: "WEB_AUTH_REJECTED" }],
    ["invalid", { kind: "ERROR", reason: "WEB_RESPONSE_INVALID" }],
    ["revision", { kind: "ERROR", reason: "WEB_REVISION_REJECTED" }],
  ]) {
    const result = run(mode as string);
    assert.equal(result.status, 0, result.stderr);
    assert.deepEqual(JSON.parse(result.stdout), expectedReply);
    assert.equal(result.stderr, "");
  }
});
