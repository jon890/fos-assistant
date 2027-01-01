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

export const WEB_REVISION = `const fs=require('node:fs');(async()=>{const x=JSON.parse(fs.readFileSync(0,'utf8'));const origin=process.env.AUTH_URL;const prefix=process.env.AUTH_COOKIE_PREFIX;const secret=process.env.AUTH_SECRET;if(!origin||!/^http:\\/\\/fos-local-rfx-[0-9a-f]{16}-web:3000$/.test(origin)||origin!==x.origin||prefix!==x.cookiePrefix||!secret||x.email!=='regress@quality.invalid')throw Error('fixture web origin');const {encode}=await import('next-auth/jwt');const name=prefix+'.session-token';const cookie=await encode({token:{sub:x.email,email:x.email,name:'Synthetic Administrator'},secret,salt:name,maxAge:300});const endpoint=origin+'/api/admin/build-revision';const anon=await fetch(endpoint,{headers:{Host:new URL(origin).host,Origin:origin},redirect:'error'});const authorized=await fetch(endpoint,{headers:{Host:new URL(origin).host,Origin:origin,Cookie:name+'='+cookie},redirect:'error'});console.log(JSON.stringify({anon:anon.status,status:authorized.status,cache:authorized.headers.get('cache-control'),body:await authorized.json()}));})().catch(()=>process.exit(1));`;
export function webRevision(docker: FixtureDocker, fixture: Fixture): unknown {
  assert(fixture.product);
  verifyTopology(fixture.topology, docker.inventory());
  return JSON.parse(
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
        email: fixture.product.email,
        origin: `http://${fixture.project}-web:3000`,
        cookiePrefix: `authjs-${fixture.claim.slot}`,
      }),
    ),
  );
}
