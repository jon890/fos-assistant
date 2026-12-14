import { spawn } from "node:child_process";
import { once } from "node:events";
import { mkdtemp, readFile, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join, resolve } from "node:path";
import type { JSONReport } from "@playwright/test/reporter";
import { filePattern, splitFiles } from "./shard-files.ts";
import { checkTests } from "./shard-report.ts";

const args = process.argv.slice(2);
const cli = "node_modules/@playwright/test/cli.js";
const test = [cli, "test", "--config", "test/browser/playwright.config.ts"];

const parallel = Number(process.env.BROWSER_SHARD_PARALLEL ?? 2);
const shard = process.env.BROWSER_SHARD;
if (shard && (!Number.isSafeInteger(parallel) || parallel < 1))
  throw new Error("BROWSER_SHARD_PARALLEL은 양의 정수여야 한다.");

// 파일 선택이나 반복 검사, 고정 포트를 쓰는 실행은 Playwright에 그대로 맡긴다.
const project = args.filter((arg) => arg !== "--reporter=list,json,junit");
const parallelShard =
  shard && parallel > 1 && project.every((arg) => arg.startsWith("--project="));
const localFull =
  !shard &&
  !args.length &&
  !process.env.CI &&
  !process.env.PLAYWRIGHT_JSON_OUTPUT_NAME &&
  !process.env.PLAYWRIGHT_JUNIT_OUTPUT_NAME;
if (
  (!parallelShard && !localFull) ||
  process.env.BROWSER_WEB_SERVER ||
  process.env.BROWSER_WEB_PORT ||
  process.env.BROWSER_CONTROL_PLANE_PORT ||
  process.env.BROWSER_RUN_ID ||
  process.env.BROWSER_CONNECTOR_CALLS_LOG ||
  process.env.CONNECTION_CARD_SHOTS
) {
  process.execve(
    process.execPath,
    [process.execPath, ...test, ...args],
    process.env,
  );
}

// 같은 빌드로 묶음마다 웹 서버, Control Plane, 가짜 Hermes와 DB를 따로 띄운다.
const backend = resolve("../backend");
const bundle =
  process.env.CONTROL_PLANE_SMOKE_BUNDLE ??
  resolve(backend, "app/build/smoke-bundle");
if (!process.env.CONTROL_PLANE_SMOKE_BUNDLE) {
  await run("./gradlew", ["--no-daemon", "--quiet", "smokeBundle"], backend);
}
await run(process.execPath, ["test/browser/web-server.ts", "--build-only"]);
if (parallelShard) {
  const dir = await mkdtemp(join(tmpdir(), "browser-shard-"));
  try {
    await runShard(dir);
  } finally {
    await rm(dir, { recursive: true, force: true });
  }
} else {
  await runAll(
    ["mobile", "desktop"].map((name) =>
      playwright([...test, `--project=${name}`]),
    ),
  );
}

function playwright(argv: string[], env: NodeJS.ProcessEnv = {}) {
  return run(process.execPath, argv, process.cwd(), {
    ...process.env,
    CONTROL_PLANE_SMOKE_BUNDLE: bundle,
    BROWSER_LOCAL_BUILD: "1",
    ...env,
  });
}

async function runShard(dir: string) {
  const list = join(dir, "list.json");
  await playwright([...test, ...project, "--list", "--reporter=json"], {
    PLAYWRIGHT_JSON_OUTPUT_FILE: list,
  });
  const planned: JSONReport = JSON.parse(await readFile(list, "utf8"));
  const names = planned.suites.map((suite) => suite.file);
  if (!names.length) throw new Error("브라우저 shard 목록이 비어 있다.");
  const root = planned.config.rootDir;
  const groups = splitFiles(root, names, Math.min(parallel, names.length));
  await runAll(
    groups.map((files, index) => {
      const filters = files.map((name) => filePattern(root, name));
      return playwright(
        [...test, ...project, "--reporter=list,blob", ...filters],
        {
          PLAYWRIGHT_BLOB_OUTPUT_FILE: join(dir, `group-${index}.zip`),
        },
      );
    }),
  );

  // 실패한 묶음도 합쳐서 기존 실패 이슈 집계와 시간 기록에 같은 결과를 준다.
  const output =
    process.env.PLAYWRIGHT_JSON_OUTPUT_FILE ??
    process.env.PLAYWRIGHT_JSON_OUTPUT_NAME ??
    join(dir, "merged.json");
  const junit =
    process.env.PLAYWRIGHT_JUNIT_OUTPUT_NAME ||
    process.env.PLAYWRIGHT_JUNIT_OUTPUT_FILE;
  await playwright(
    [
      cli,
      "merge-reports",
      dir,
      junit ? "--reporter=json,junit" : "--reporter=json",
    ],
    { PLAYWRIGHT_JSON_OUTPUT_FILE: output },
  );
  const merged: JSONReport = JSON.parse(await readFile(output, "utf8"));
  checkTests(planned.suites, merged.suites);
  console.log(
    `브라우저 shard ${shard} 묶음 ${groups.length}개 대조 완료`,
    merged.stats,
  );
}

async function runAll(runs: Promise<void>[]) {
  for (const result of await Promise.allSettled(runs)) {
    if (result.status === "rejected") {
      console.error(result.reason);
      process.exitCode = 1;
    }
  }
}

async function run(
  command: string,
  argv: string[],
  cwd = process.cwd(),
  env = process.env,
) {
  const child = spawn(command, argv, {
    cwd,
    env,
    // 목록은 JSON으로 읽는다. 실행할 때 같은 이름을 다시 출력한다.
    stdio: argv.includes("--list")
      ? ["inherit", "ignore", "inherit"]
      : "inherit",
  });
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
