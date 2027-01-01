// Actual E2E Hermes double, bound only inside this hosted fixture's internal Docker network.
import { existsSync, writeFileSync } from "node:fs";
import { createHash } from "node:crypto";
import { startFakeHermes } from "../../../../test/e2e/fake-hermes.ts";
import {
  FAKE_DASHBOARD_TOKEN,
  TEST_SCRIPT_PATH,
} from "../../../../test/e2e/fake-hermes/runtime-fixtures.ts";

export async function startProductRuntime(
  env: NodeJS.ProcessEnv = process.env,
) {
  if (
    !/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/.test(
      env.FIXTURE_GENERATION ?? "",
    ) ||
    env.FIXTURE_BACKEND_URL !==
      `http://fos-local-rfx-${createHash("sha256")
        .update(env.FIXTURE_GENERATION ?? "")
        .digest("hex")
        .slice(0, 16)}-backend:8080`
  )
    throw new Error("synthetic runtime configuration rejected");
  const runtime = await startFakeHermes(
    {},
    "disposable-full",
    {},
    "/data/shared/skills",
    { host: "0.0.0.0", port: 9119 },
  );
  try {
    // Same deterministic answer fixture as test/e2e/scenarios/eval-run.ts.
    const response = await fetch(runtime.baseUrl + TEST_SCRIPT_PATH, {
      method: "POST",
      body: JSON.stringify({
        input: "평가 e2e: 내 파일은 어디서 봐?",
        output: "내 파일은 [파일 공간](/files) 에서 봐요.",
      }),
    });
    if (!response.ok) throw new Error("synthetic answer setup rejected");
    const profile = await fetch(runtime.baseUrl + "/api/profiles", {
      method: "POST",
      headers: {
        Authorization: "Bearer " + FAKE_DASHBOARD_TOKEN,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({ name: "fixture-" + env.FIXTURE_GENERATION }),
    });
    if (!profile.ok) throw new Error("synthetic profile marker rejected");
    writeFileSync("/tmp/fixture-hermes-url", runtime.baseUrl, {
      mode: 0o600,
      flag: "wx",
    });
    // The real runtime sends MCP keepalives. This double sends only tools/list for its own evaluation profile, using its own freshly issued token in process memory.
    const pulse = async () => {
      const token = runtime.profileEnv("evaluation").MCP_FOS_ASSISTANT_API_KEY;
      if (!token) return;
      try {
        const response = await fetch(env.FIXTURE_BACKEND_URL + "/mcp", {
          method: "POST",
          headers: {
            Authorization: "Bearer " + token,
            "Content-Type": "application/json",
          },
          body: JSON.stringify({ jsonrpc: "2.0", id: 1, method: "tools/list" }),
          signal: AbortSignal.timeout(3000),
        });
        if (response.ok && !existsSync("/tmp/fixture-eval-mcp-ready"))
          writeFileSync(
            "/tmp/fixture-eval-mcp-ready",
            env.FIXTURE_GENERATION!,
            { mode: 0o600, flag: "wx" },
          );
      } catch {
        /* product may be booting */
      }
    };
    const timer = setInterval(() => void pulse(), 1000);
    timer.unref();
    return runtime;
  } catch (error) {
    await runtime.close();
    throw error;
  }
}

if (import.meta.main) await startProductRuntime();
