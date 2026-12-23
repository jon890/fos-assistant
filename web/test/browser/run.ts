import { spawn } from "node:child_process";
import { once } from "node:events";
import { resolve } from "node:path";
import { gradleInvocation } from "../../../scripts/lib/gradle-java.ts";

const args = process.argv.slice(2);
const cli = [
  "node_modules/@playwright/test/cli.js",
  "test",
  "--config",
  "test/browser/playwright.config.ts",
];

// 파일이나 옵션을 지정했거나 포트·출력 파일이 고정된 실행은 Playwright에 그대로 맡긴다.
if (
  args.length ||
  process.env.CI ||
  process.env.BROWSER_WEB_SERVER ||
  process.env.BROWSER_WEB_PORT ||
  process.env.BROWSER_CONTROL_PLANE_PORT ||
  process.env.BROWSER_RUN_ID ||
  process.env.BROWSER_CONNECTOR_CALLS_LOG ||
  process.env.PLAYWRIGHT_JSON_OUTPUT_NAME ||
  process.env.PLAYWRIGHT_JUNIT_OUTPUT_NAME ||
  process.env.CONNECTION_CARD_SHOTS
) {
  process.execve(
    process.execPath,
    [process.execPath, ...cli, ...args],
    process.env,
  );
}

// 같은 빌드로 폭마다 웹 서버, Control Plane, 가짜 Hermes와 DB를 따로 띄운다.
const backend = resolve("../backend");
const bundle =
  process.env.CONTROL_PLANE_SMOKE_BUNDLE ??
  resolve(backend, "app/build/smoke-bundle");
if (!process.env.CONTROL_PLANE_SMOKE_BUNDLE) {
  const gradle = gradleInvocation(resolve(".."), [
    "--no-daemon",
    "--quiet",
    "smokeBundle",
  ]);
  await run(gradle.command, gradle.args, backend, gradle.env);
}
await run(process.execPath, ["test/browser/web-server.ts", "--build-only"]);
const results = await Promise.allSettled(
  ["mobile", "desktop"].map((project) =>
    run(process.execPath, [...cli, `--project=${project}`], process.cwd(), {
      ...process.env,
      CONTROL_PLANE_SMOKE_BUNDLE: bundle,
      BROWSER_LOCAL_BUILD: "1",
    }),
  ),
);

for (const result of results) {
  if (result.status === "rejected") {
    console.error(result.reason);
    process.exitCode = 1;
  }
}

async function run(
  command: string,
  argv: string[],
  cwd = process.cwd(),
  env = process.env,
) {
  const child = spawn(command, argv, { cwd, env, stdio: "inherit" });
  const interrupt = () => child.kill("SIGINT");
  const terminate = () => child.kill("SIGTERM");
  process.on("SIGINT", interrupt);
  process.on("SIGTERM", terminate);
  try {
    const [code, signal] = await once(child, "exit");
    if (code !== 0)
      throw new Error(
        `${command} ${argv.join(" ")} 실행 실패 (${signal ?? code})`,
      );
  } finally {
    process.off("SIGINT", interrupt);
    process.off("SIGTERM", terminate);
  }
}
