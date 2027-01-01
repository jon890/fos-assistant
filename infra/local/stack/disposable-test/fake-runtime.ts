// 실제 공급자나 계정을 전혀 받지 않는 기존 E2E Hermes 대역이다.
import { writeFileSync } from "node:fs";
import {
  startFakeHermes,
  FAKE_DASHBOARD_TOKEN,
} from "../../../../test/e2e/fake-hermes.ts";

export async function startSyntheticRuntime(generation: string) {
  const runtime = await startFakeHermes({}, "disposable-topology");
  try {
    const response = await fetch(runtime.baseUrl + "/api/profiles", {
      method: "POST",
      headers: {
        Authorization: "Bearer " + FAKE_DASHBOARD_TOKEN,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({ name: "fixture-" + generation }),
    });
    if (!response.ok) throw new Error("synthetic profile creation failed");
    return runtime;
  } catch (error) {
    await runtime.close();
    throw error;
  }
}

if (import.meta.main) {
  const runtime = await startSyntheticRuntime(process.env.FIXTURE_GENERATION!);
  writeFileSync("/tmp/fixture-hermes-url", runtime.baseUrl, { mode: 0o600 });
}
