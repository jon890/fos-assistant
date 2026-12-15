import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { test } from "node:test";
import { fileURLToPath } from "node:url";

import {
  LANGFUSE_PLUGIN,
  LANGFUSE_SDK,
  catalogMismatch,
  composeEnvText,
  dockerfileHasSdk,
  fillSecrets,
  hermesEnvText,
  mcpRegisteredCounts,
  sdkMismatch,
  withLangfuseEnabled,
  withLangfuseInTemplate,
} from "./langfuse.ts";

const HERE = dirname(fileURLToPath(import.meta.url));
const ROOT = join(HERE, "../../..");

test("profile 설정 틀의 plugins.enabled 에 langfuse 를 한 번만 더하고, 꼴이 다르면 멈춘다", () => {
  const template = readFileSync(
    join(ROOT, "hermes/profile-template/config.yaml.template"),
    "utf-8",
  );
  const once = withLangfuseInTemplate(template);
  assert.match(
    once,
    /^plugins:\n {2}enabled:\n {4}- langfuse\n {4}- fos-ctx\n/m,
  );
  assert.equal(withLangfuseInTemplate(once), once);
  assert.throws(
    () => withLangfuseInTemplate("plugins: {}\n"),
    /plugins\.enabled/,
  );
});

test("있던 비밀값은 그대로 두고 빠진 것만 Langfuse 키 꼴로 만든다", () => {
  const filled = fillSecrets(new Map([["SALT", "keep-me"]]));
  assert.equal(filled.SALT, "keep-me");
  assert.match(filled.LANGFUSE_PUBLIC_KEY, /^pk-lf-[0-9a-f]{32}$/);
  assert.match(filled.LANGFUSE_SECRET_KEY, /^sk-lf-[0-9a-f]{32}$/);
  assert.match(filled.ENCRYPTION_KEY, /^[0-9a-f]{64}$/);
});

test("compose env 와 Hermes env 는 langfuse.yml 과 plugin 이 읽는 이름을 모두 담는다", () => {
  const secrets = fillSecrets(new Map());
  const compose = composeEnvText(secrets, "/data/langfuse", 47330);
  const yml = readFileSync(join(HERE, "langfuse.yml"), "utf-8");
  const used = new Set(
    [...yml.matchAll(/\$\{([A-Z_]+)\}/g)].map((match) => match[1]),
  );
  const given = new Set(compose.split("\n").map((line) => line.split("=")[0]));
  assert.deepEqual(
    [...used].filter((name) => !given.has(name)),
    [],
    "langfuse.yml 이 쓰는데 compose env 에 없는 이름",
  );
  const hermes = hermesEnvText(secrets);
  assert.match(hermes, /^HERMES_LANGFUSE_PUBLIC_KEY=pk-lf-/m);
  assert.match(hermes, /^HERMES_LANGFUSE_SECRET_KEY=sk-lf-/m);
  assert.match(
    hermes,
    /^HERMES_LANGFUSE_BASE_URL=http:\/\/fos-local-langfuse-web:3000$/m,
  );
});

test("카탈로그와 SDK 버전이 고정값과 다르면 고칠 곳을 알린다", () => {
  const catalog = `name: langfuse\nrepo: ${LANGFUSE_PLUGIN.repo}\nsha: ${LANGFUSE_PLUGIN.sha}\nsubdir: langfuse\n`;
  assert.equal(catalogMismatch(catalog), null);
  assert.match(
    catalogMismatch(catalog.replace(LANGFUSE_PLUGIN.sha, "0".repeat(40))) ?? "",
    /sha=0{40}/,
  );
  assert.equal(sdkMismatch(`dependencies = [\n  "${LANGFUSE_SDK}",\n]`), null);
  assert.match(
    sdkMismatch(`dependencies = ["langfuse==9.9.9"]`) ?? "",
    /langfuse==9\.9\.9/,
  );
});

test("hermes.Dockerfile 이 plugin 의 SDK 버전을 설치한다", () => {
  assert.ok(
    dockerfileHasSdk(readFileSync(join(HERE, "hermes.Dockerfile"), "utf-8")),
  );
});

test("agent.log 에서 MCP 도구 수를 차례대로 꺼낸다", () => {
  const log = [
    "INFO tools.mcp_tool: MCP: registered 0 tool(s) from 0 server(s) (1 failed: ...)",
    "INFO other line",
    "INFO tools.mcp_tool: MCP: registered 54 tool(s) from 1 server(s)",
  ].join("\n");
  assert.deepEqual(mcpRegisteredCounts(log), [0, 54]);
});

test("profile config.yaml 의 plugins.enabled 에 langfuse 를 더하고 빼며, 두 번 해도 같다", () => {
  const hermes =
    "model:\n  default: m\nplugins:\n  enabled:\n    - fos-ctx\n  disabled: []\n  entries:\n    fos-ctx:\n      allow_tool_override: false\n";
  const on = withLangfuseEnabled(hermes, true);
  assert.match(
    on,
    /^ {2}enabled:\n {4}- fos-ctx\n {4}- langfuse\n {2}disabled: \[\]$/m,
  );
  assert.equal(withLangfuseEnabled(on, true), on);
  assert.equal(withLangfuseEnabled(on, false), hermes);
  assert.equal(withLangfuseEnabled(hermes, false), hermes);
  const dumped = "plugins:\n  enabled:\n  - fos-ctx\n  disabled: []\n";
  assert.equal(
    withLangfuseEnabled(dumped, true),
    "plugins:\n  enabled:\n  - fos-ctx\n  - langfuse\n  disabled: []\n",
  );
  assert.equal(
    withLangfuseEnabled("plugins:\n  enabled: []\n", true),
    "plugins:\n  enabled:\n  - langfuse\n",
  );
  assert.equal(
    withLangfuseEnabled("plugins:\n  enabled:\n  - langfuse\n", false),
    "plugins:\n  enabled: []\n",
  );
  assert.throws(
    () => withLangfuseEnabled("plugins:\n  enabled: [fos-ctx]\n", true),
    /꼴을 모른다/,
  );
});
