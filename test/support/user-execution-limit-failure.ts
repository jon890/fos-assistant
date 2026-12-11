/** 실제 시나리오에서 다른 사용자의 요청이 먼저 실패하는 순서를 만든다. */
import { createServer } from "node:http";
import { mkdtemp, rm } from "node:fs/promises";
import { join } from "node:path";
import { userExecutionLimitScenario } from "../e2e/scenarios/user-execution-limit.ts";
import type { Context } from "../e2e/harness.ts";

const work = await mkdtemp(join(process.argv[2]!, "owned-"));
const server = createServer();
await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
const failure = new Error("합성 요청 실패");
let requests = 0;
let pendingOtherRequests = 0;
let otherRequestsPendingAtFailure = false;
const otherRequests = Promise.withResolvers<void>();
globalThis.fetch = async (input, options) => {
  const route = new URL(String(input)).pathname;
  let body: unknown = [];
  if (route === "/agents")
    body =
      options?.method === "POST" ? { code: "kid-test" } : [{ code: "aunt" }];
  if (route === "/admin/agents")
    body = [{ code: "aunt", hermesProfile: "aunt" }];
  if (route === "/chat/conversations") body = { items: [] };
  if (route === "/chat/messages") {
    requests++;
    if (
      options?.headers &&
      (options.headers as Record<string, string>).Authorization === "Bearer kid"
    ) {
      await new Promise<void>((resolve) => setImmediate(resolve));
      otherRequestsPendingAtFailure = pendingOtherRequests > 0;
      otherRequests.resolve();
      throw failure;
    }
    // 같은 사용자의 요청은 다른 사용자가 실패할 때까지 끝내지 않는다.
    pendingOtherRequests++;
    await otherRequests.promise;
    pendingOtherRequests--;
  }
  return new Response(JSON.stringify(body), {
    status: route === "/agents" && options?.method === "POST" ? 201 : 200,
  });
};
const context = {
  api: "http://fixture.invalid",
  tokens: { aunt: "aunt", kid: "kid", dad: "dad", signin: "signin" },
  restartControlPlane: async () => {},
  hermes: { holdRuns: () => () => {}, runConcurrency: () => ({ held: 0 }) },
} as unknown as Context;

try {
  await userExecutionLimitScenario.run(context);
  process.exitCode = 2;
} catch (error) {
  // 실패를 성공으로 바꾸지 않는다. 바깥 검사는 실패한 러너의 정리 결과를 확인한다.
  console.log(
    JSON.stringify({
      status: "FAILED",
      caught: error === failure,
      requests,
      otherRequestsPendingAtFailure,
    }),
  );
  process.exitCode = 1;
} finally {
  await new Promise<void>((resolve, reject) =>
    server.close((error) => (error ? reject(error) : resolve())),
  );
  await rm(work, { recursive: true, force: true });
  console.log(
    JSON.stringify({ cleanup: "DONE", serverClosed: !server.listening }),
  );
}
