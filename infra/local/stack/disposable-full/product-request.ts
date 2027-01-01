// A trusted synthetic request enters only the preverified fixture's internal API. No ordinary slot token source.
import assert from "node:assert/strict";
import type { Fixture } from "../disposable-test/run.ts";
import type { FixtureDocker } from "../disposable-test/docker.ts";
import {
  verifyTopology,
  type CleanedReceipt,
} from "../disposable-test/topology.ts";

export type ProductReply = { status: number; body: unknown };
const getRoutes = new Set([
  "/me",
  "/admin/build-revision",
  "/admin/quality/evaluation-user",
  "/admin/quality/eval-bundles",
  "/admin/quality/evals",
]);
export function allowedProductRequest(
  method: string,
  path: string,
  generation: string,
): boolean {
  return (
    (method === "GET" &&
      (getRoutes.has(path) ||
        path === `/admin/quality/eval-start-receipts/${generation}`)) ||
    (method === "POST" &&
      ["/admin/quality/evaluation-user", "/admin/quality/evals"].includes(path))
  );
}
export const PRODUCT_REQUEST = `const fs=require('node:fs'),crypto=require('node:crypto');const x=JSON.parse(fs.readFileSync(0,'utf8'));(async()=>{const base=process.env.CONTROL_PLANE_BASE_URL;const secret=process.env.ASSISTANT_JWT_SECRET;if(!base||!secret||!/^http:\\/\\/fos-local-rfx-[0-9a-f]{16}-backend:8080$/.test(base)||base!==x.base||x.email!=='regress@quality.invalid')throw Error('fixture endpoint');const encode=v=>Buffer.from(JSON.stringify(v)).toString('base64url');const now=Math.floor(Date.now()/1000);const jwt=encode({alg:'HS256',typ:'JWT'})+'.'+encode({sub:x.email,name:x.email,iat:now,exp:now+300});const token=jwt+'.'+crypto.createHmac('sha256',secret).update(jwt).digest('base64url');const r=await fetch(base+'/api/v1'+x.path,{method:x.method,headers:{Authorization:'Bearer '+token,'Content-Type':'application/json'},...(x.body===undefined?{}:{body:JSON.stringify(x.body)}),redirect:'error',signal:AbortSignal.timeout(x.method==='POST'&&x.path.endsWith('/evaluation-user')?150000:15000)});if(x.discard){await r.body?.cancel();process.exit(39)}const t=await r.text();let body=null;try{body=JSON.parse(t)}catch{};console.log(JSON.stringify({status:r.status,body}));})().catch(()=>process.exit(1));`;

export function productRequest(
  docker: FixtureDocker,
  fixture: Fixture,
  method: string,
  path: string,
  body?: unknown,
  discard = false,
): ProductReply {
  if (
    !fixture.product ||
    !allowedProductRequest(method, path, fixture.claim.generation)
  )
    throw new Error("synthetic product route rejected");
  if (discard && !(method === "POST" && path === "/admin/quality/evals"))
    throw new Error("synthetic response discard rejected");
  if (method === "GET" && body !== undefined)
    throw new Error("synthetic GET body rejected");
  if (method === "POST") {
    if (path.endsWith("/evaluation-user"))
      assert.deepEqual(body, { hermesProfile: "evaluation" });
    else {
      const value = body as {
        requestId?: unknown;
        expectedAdminId?: unknown;
        bundles?: unknown;
      };
      assert.equal(value?.requestId, fixture.claim.generation);
      assert(
        Number.isSafeInteger(value?.expectedAdminId) &&
          Number(value.expectedAdminId) > 0,
      );
      assert.deepEqual(value.bundles, ["e2e"]);
      assert.deepEqual(Object.keys(value).sort(), [
        "bundles",
        "expectedAdminId",
        "requestId",
      ]);
    }
  }
  verifyTopology(fixture.topology, docker.inventory());
  return JSON.parse(
    docker.run(
      [
        "exec",
        "--interactive",
        fixture.topology.containers.web.id,
        "node",
        "-e",
        PRODUCT_REQUEST,
      ],
      JSON.stringify({
        method,
        path,
        body,
        email: fixture.product.email,
        base: `http://${fixture.project}-backend:8080`,
        discard,
      }),
    ),
  ) as ProductReply;
}

/** Actual EvalView read from the one exact server UUID endpoint. Absence/malformed/running is not cleanup authority. */
export function productCleanedReceipt(
  reply: ProductReply,
  generation: string,
): CleanedReceipt | undefined {
  if (
    reply.status !== 200 ||
    typeof reply.body !== "object" ||
    reply.body === null
  )
    return undefined;
  const view = reply.body as {
    publicId?: unknown;
    status?: unknown;
    cleaned?: unknown;
    environmentError?: unknown;
    source?: unknown;
    items?: unknown;
  };
  if (
    view.status !== "FAILED" ||
    view.cleaned !== true ||
    view.environmentError !== false ||
    view.source !== "OPERATIONS" ||
    typeof view.publicId !== "string" ||
    !/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/.test(
      view.publicId,
    ) ||
    !Array.isArray(view.items)
  )
    return undefined;
  const items = view.items as {
    bundle?: unknown;
    question?: unknown;
    status?: unknown;
    failures?: unknown;
  }[];
  if (
    items.length !== 2 ||
    items.some(
      (it) =>
        typeof it !== "object" ||
        it === null ||
        it.bundle !== "e2e" ||
        !Array.isArray(it.failures) ||
        !it.failures.every((value) => typeof value === "string"),
    ) ||
    !items.some(
      (it) =>
        it.question === "files-link" &&
        it.status === "PASSED" &&
        Array.isArray(it.failures) &&
        it.failures.length === 0,
    ) ||
    !items.some(
      (it) =>
        it.question === "memory-link" &&
        it.status === "FAILED" &&
        Array.isArray(it.failures) &&
        it.failures.length === 1 &&
        it.failures[0] === "MISSING_LINK:/memory",
    )
  )
    return undefined;
  return {
    requestId: generation,
    runId: view.publicId,
    status: "FINISHED",
    cleaned: true,
  };
}

// Auth.js is bundled in the standalone app and is not necessarily exposed as an importable module there.
// Encode in the already-owned A marker with the repository's actual dependency image; no secret is stored or printed.
export const AUTH_HELPER = `const fs=require('node:fs');const emit=reason=>console.log(JSON.stringify({kind:'ERROR',reason}));(async()=>{const x=JSON.parse(fs.readFileSync(0,'utf8'));if(x.email!=='regress@quality.invalid'||!/^authjs-rfx-[0-9a-f]{16}$/.test(x.cookiePrefix)||!(/^[0-9a-f]{64}$/).test(x.secret))return emit('AUTH_HELPER_INPUT_REJECTED');let encode;try{({encode}=await import('next-auth/jwt'));if(typeof encode!=='function')return emit('AUTH_HELPER_MODULE_UNAVAILABLE')}catch{return emit('AUTH_HELPER_MODULE_UNAVAILABLE')}try{const cookie=await encode({token:{sub:x.email,email:x.email,name:'Synthetic Administrator'},secret:x.secret,salt:x.cookiePrefix+'.session-token',maxAge:300});if(typeof cookie!=='string'||!cookie)return emit('AUTH_HELPER_ENCODE_FAILED');console.log(JSON.stringify({kind:'COOKIE',cookie}));}catch{return emit('AUTH_HELPER_ENCODE_FAILED')}})().catch(()=>emit('AUTH_HELPER_INPUT_REJECTED'));`;

export const WEB_REVISION = `const fs=require('node:fs');const emit=reason=>console.log(JSON.stringify({kind:'ERROR',reason}));(async()=>{const x=JSON.parse(fs.readFileSync(0,'utf8'));const origin=process.env.AUTH_URL;const prefix=process.env.AUTH_COOKIE_PREFIX;if(!origin||!/^http:\\/\\/fos-local-rfx-[0-9a-f]{16}-web:3000$/.test(origin)||origin!==x.origin||prefix!==x.cookiePrefix||typeof x.cookie!=='string'||!(/^[A-Za-z0-9_-]+(?:\\.[A-Za-z0-9_-]*){4}$/).test(x.cookie)||!(/^[0-9a-f]{40}$/).test(x.sourceCommit))return emit('WEB_SCOPE_REJECTED');const name=prefix+'.session-token';const endpoint=origin+'/api/admin/build-revision';let anon,authorized;try{anon=await fetch(endpoint,{headers:{Host:new URL(origin).host,Origin:origin},redirect:'error',signal:AbortSignal.timeout(5000)});if(anon.status>=500)return emit('WEB_HTTP_UNREADY');if(anon.status!==401)return emit('WEB_ANON_REJECTED');authorized=await fetch(endpoint,{headers:{Host:new URL(origin).host,Origin:origin,Cookie:name+'='+x.cookie},redirect:'error',signal:AbortSignal.timeout(5000)})}catch{return emit('WEB_HTTP_UNREADY')}if(authorized.status>=500)return emit('WEB_HTTP_UNREADY');if(authorized.status!==200)return emit('WEB_AUTH_REJECTED');let body;try{body=await authorized.json()}catch{return emit('WEB_RESPONSE_INVALID')}if(authorized.headers.get('cache-control')!=='no-store'||body?.webSourceCommit!==x.sourceCommit||body?.backendSourceCommit!==x.sourceCommit||body?.backendLookup!=='SAMPLED')return emit('WEB_REVISION_REJECTED');console.log(JSON.stringify({kind:'VERIFIED'}));})().catch(()=>emit('WEB_SCOPE_REJECTED'));`;

const WEB_PROBE_CODES = [
  "AUTH_HELPER_INPUT_REJECTED",
  "AUTH_HELPER_MODULE_UNAVAILABLE",
  "AUTH_HELPER_ENCODE_FAILED",
  "AUTH_HELPER_PROTOCOL_REJECTED",
  "WEB_SCOPE_REJECTED",
  "WEB_HTTP_UNREADY",
  "WEB_ANON_REJECTED",
  "WEB_AUTH_REJECTED",
  "WEB_RESPONSE_INVALID",
  "WEB_REVISION_REJECTED",
  "WEB_PROTOCOL_REJECTED",
] as const;
export type WebProbeCode = (typeof WEB_PROBE_CODES)[number];
export function webProbeCode(value: unknown): WebProbeCode | undefined {
  return typeof value === "string" &&
    WEB_PROBE_CODES.includes(value as WebProbeCode)
    ? (value as WebProbeCode)
    : undefined;
}
type WebProbeReply =
  | { kind: "VERIFIED" }
  | { kind: "ERROR"; reason: WebProbeCode };
const validCookie = /^[A-Za-z0-9_-]+(?:\.[A-Za-z0-9_-]*){4}$/;
export function encodeFixtureCookie(
  docker: FixtureDocker,
  fixture: Fixture,
): string {
  assert(fixture.product);
  verifyTopology(fixture.topology, docker.inventory());
  let value: unknown;
  try {
    value = JSON.parse(
      docker.run(
        [
          "exec",
          "--interactive",
          "--workdir",
          "/app",
          fixture.topology.containers.browser.id,
          "node",
          "-e",
          AUTH_HELPER,
        ],
        JSON.stringify({
          email: fixture.product.email,
          cookiePrefix: `authjs-${fixture.claim.slot}`,
          secret: fixture.product.auth,
        }),
      ),
    );
  } catch (error) {
    if (error instanceof Error && error.message === "ENV_CAPACITY") throw error;
    throw new Error("AUTH_HELPER_PROTOCOL_REJECTED");
  }
  const reply = value as {
    kind?: unknown;
    cookie?: unknown;
    reason?: unknown;
  } | null;
  if (reply?.kind === "ERROR")
    throw new Error(
      webProbeCode(reply.reason) ?? "AUTH_HELPER_PROTOCOL_REJECTED",
    );
  if (
    reply?.kind !== "COOKIE" ||
    typeof reply.cookie !== "string" ||
    !validCookie.test(reply.cookie)
  )
    throw new Error("AUTH_HELPER_PROTOCOL_REJECTED");
  return reply.cookie;
}
/** Diagnostic only: actual standalone module visibility never gates success and never reads credentials. */
export function standaloneCodecAvailable(
  docker: FixtureDocker,
  fixture: Fixture,
): boolean {
  verifyTopology(fixture.topology, docker.inventory());
  const reply = docker.run([
    "exec",
    fixture.topology.containers.web.id,
    "node",
    "-e",
    "import('next-auth/jwt').then(m=>console.log(typeof m.encode==='function'?'AVAILABLE':'UNAVAILABLE')).catch(()=>console.log('UNAVAILABLE'))",
  ]);
  if (reply !== "AVAILABLE" && reply !== "UNAVAILABLE")
    throw new Error("WEB_PROTOCOL_REJECTED");
  return reply === "AVAILABLE";
}
export function webRevision(
  docker: FixtureDocker,
  fixture: Fixture,
  cookie: string,
): WebProbeReply {
  assert(fixture.product);
  verifyTopology(fixture.topology, docker.inventory());
  if (!validCookie.test(cookie))
    return { kind: "ERROR", reason: "WEB_SCOPE_REJECTED" };
  let value: unknown;
  try {
    value = JSON.parse(
      docker.run(
        [
          "exec",
          "--interactive",
          fixture.topology.containers.web.id,
          "node",
          "-e",
          WEB_REVISION,
        ],
        JSON.stringify({
          cookie,
          origin: `http://${fixture.project}-web:3000`,
          cookiePrefix: `authjs-${fixture.claim.slot}`,
          sourceCommit: fixture.product.inputs.sourceCommit,
        }),
      ),
    );
  } catch (error) {
    if (error instanceof Error && error.message === "ENV_CAPACITY") throw error;
    return { kind: "ERROR", reason: "WEB_PROTOCOL_REJECTED" };
  }
  const reply = value as { kind?: unknown; reason?: unknown } | null;
  if (reply?.kind === "VERIFIED") return { kind: "VERIFIED" };
  return {
    kind: "ERROR",
    reason:
      reply?.kind === "ERROR"
        ? (webProbeCode(reply.reason) ?? "WEB_PROTOCOL_REJECTED")
        : "WEB_PROTOCOL_REJECTED",
  };
}
