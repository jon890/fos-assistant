import { afterEach, expect, test } from "bun:test";
import { execFileSync } from "node:child_process";
import {
  chmod,
  lstat,
  mkdir,
  mkdtemp,
  readFile,
  rename,
  rm,
  symlink,
  writeFile,
} from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { buildPackage, verifyPackage } from "./package.ts";
import { distBuilds } from "./plugin-build.ts";

// 변조 검사가 고치는 묶음 manifest 의 칸이다.
type BundleManifest = {
  connectors: Record<
    string,
    {
      entry: string | null;
      files: Record<string, string>;
      modes: Record<string, string>;
    }
  >;
};

const temporary: string[] = [];
afterEach(async () => {
  for (const root of temporary.splice(0))
    await rm(root, { recursive: true, force: true });
});

// 작은 실제 Bun 서버를 빌드한다. manifest에서 정상 fixture를 역으로 만들지 않는다.
async function fixture(args = ["${CLAUDE_PLUGIN_ROOT}/dist/sample-mcp.js"]) {
  const work = await mkdtemp(join(tmpdir(), "connector-package-test-"));
  temporary.push(work);
  const root = join(work, "source");
  const connector = join(root, "sample");
  const files = {
    "assistant.json": '{"id":"sample"}\n',
    ".mcp.json":
      JSON.stringify({ mcpServers: { sample: { command: "bun", args } } }) +
      "\n",
    ".claude-plugin/plugin.json": '{"name":"sample"}\n',
    "src/server.ts": 'console.log("sample ready");\n',
    "scripts/check.sh": '#!/bin/sh\nprintf "ready\\n"\n',
    "skills/sample/SKILL.md": "# Sample\n",
    "icon.svg": '<svg xmlns="http://www.w3.org/2000/svg"/>\n',
    "dist/keep.txt": "추적한 dist 부속 파일\n",
  };
  for (const [name, body] of Object.entries(files)) {
    await mkdir(join(connector, name, ".."), { recursive: true });
    await writeFile(join(connector, name), body);
  }
  await chmod(join(connector, "scripts/check.sh"), 0o755);
  await mkdir(join(connector, "node_modules"));
  function git(...args: string[]) {
    return execFileSync("git", ["-C", root, ...args], { encoding: "utf8" });
  }
  git("init", "--quiet");
  git("add", "sample");
  git(
    "-c",
    "user.name=Bundle test",
    "-c",
    "user.email=bundle-test@example.invalid",
    "commit",
    "--quiet",
    "-m",
    "fixture",
  );
  const commit = git("rev-parse", "HEAD").trim();
  const output = join(work, "bundle");
  return { work, root, connector, commit, output, git, files };
}

test("dotenv 차단 옵션과 단일 entry를 실제 빌드와 설치 묶음에 그대로 보존한다", async () => {
  const f = await fixture([
    "--no-env-file",
    "${CLAUDE_PLUGIN_ROOT}/dist/sample-mcp.js",
  ]);
  await buildPackage(f.root, f.output, f.commit);
  await verifyPackage(f.root, f.output, f.commit);
  const installed = join(f.output, "hermes/connectors/sample");
  const bytes = await readFile(join(installed, ".mcp.json"), "utf8");
  expect(bytes).toBe(f.files[".mcp.json"]);
  const server = JSON.parse(bytes).mcpServers.sample;
  expect(server.command).toBe("bun");
  expect(server.args).toEqual([
    "--no-env-file",
    "${CLAUDE_PLUGIN_ROOT}/dist/sample-mcp.js",
  ]);
  expect(
    execFileSync(
      process.execPath,
      server.args.map((arg: string) =>
        arg.replace("${CLAUDE_PLUGIN_ROOT}", installed),
      ),
      { encoding: "utf8" },
    ),
  ).toBe("sample ready\n");
});

const entry = "${CLAUDE_PLUGIN_ROOT}/dist/sample-mcp.js";
const invalidLaunches: [string, string, unknown][] = [
  ["다른 command", "python3", [entry]],
  ["빈 인자", "bun", []],
  ["entry 누락", "bun", ["--no-env-file"]],
  ["다른 옵션", "bun", ["--env-file", entry]],
  ["옵션 오타", "bun", ["--no-env-files", entry]],
  ["옵션 중복", "bun", ["--no-env-file", "--no-env-file", entry]],
  ["옵션 순서", "bun", [entry, "--no-env-file"]],
  ["단일 entry 뒤 추가 옵션", "bun", [entry, "--arbitrary-flag"]],
  [
    "차단 옵션 뒤 추가 옵션",
    "bun",
    ["--no-env-file", "--arbitrary-flag", entry],
  ],
  ["entry 중복", "bun", ["--no-env-file", entry, entry]],
  [
    "다른 bundle",
    "bun",
    ["--no-env-file", "${CLAUDE_PLUGIN_ROOT}/dist/other-mcp.js"],
  ],
  [
    "source 경로",
    "bun",
    ["--no-env-file", "${CLAUDE_PLUGIN_ROOT}/src/server.ts"],
  ],
  [
    "상위 경로",
    "bun",
    ["--no-env-file", "${CLAUDE_PLUGIN_ROOT}/dist/../dist/sample-mcp.js"],
  ],
  ["문자열 인자", "bun", entry],
];
for (const [name, command, args] of invalidLaunches) {
  test(`생산 계약이 실행 선언을 거절한다: ${name}`, async () => {
    const f = await fixture();
    await buildPackage(f.root, f.output, f.commit);
    await writeFile(
      join(f.connector, ".mcp.json"),
      JSON.stringify({ mcpServers: { sample: { command, args } } }),
    );
    await expect(
      buildPackage(f.root, join(f.work, "bad"), f.commit),
    ).rejects.toThrow("INVALID_CONNECTOR_ENTRY");
    await expect(verifyPackage(f.root, f.output, f.commit)).rejects.toThrow(
      "INVALID_CONNECTOR_ENTRY",
    );
  });
}

test("설치 선언에서 dotenv 차단을 지우고 해시까지 바꿔도 source 바이트 대조로 거절한다", async () => {
  const f = await fixture(["--no-env-file", entry]);
  await buildPackage(f.root, f.output, f.commit);
  const bytes = JSON.stringify({
    mcpServers: { sample: { command: "bun", args: [entry] } },
  });
  await writeFile(join(f.output, "hermes/connectors/sample/.mcp.json"), bytes);
  const name = join(f.output, "manifest.json");
  const manifest = JSON.parse(await readFile(name, "utf8"));
  manifest.connectors.sample.files[".mcp.json"] = new Bun.CryptoHasher("sha256")
    .update(bytes)
    .digest("hex");
  await writeFile(name, JSON.stringify(manifest));
  await expect(verifyPackage(f.root, f.output, f.commit)).rejects.toThrow(
    "BUNDLE_SOURCE_MISMATCH",
  );
});

test("두 독립 빌드의 전체 바이트, 설치 파일과 git 실행 권한을 보존한다", async () => {
  const f = await fixture();
  expect(f.git("ls-files", "sample/dist/sample-mcp.js")).toBe("");
  await buildPackage(f.root, f.output, f.commit);
  const other = join(f.work, "other");
  await buildPackage(f.root, other, f.commit);
  await verifyPackage(f.root, f.output, f.commit);
  expect(await readFile(join(f.output, "manifest.json"), "utf8")).toBe(
    await readFile(join(other, "manifest.json"), "utf8"),
  );
  for (const [name, content] of Object.entries(f.files)) {
    expect(
      await readFile(join(f.output, "hermes/connectors/sample", name), "utf8"),
    ).toBe(content);
    expect(
      await readFile(join(other, "hermes/connectors/sample", name), "utf8"),
    ).toBe(content);
  }
  const entry = join(f.output, "hermes/connectors/sample/dist/sample-mcp.js");
  expect(
    (await readFile(entry)).equals(
      await readFile(
        join(other, "hermes/connectors/sample/dist/sample-mcp.js"),
      ),
    ),
  ).toBe(true);
  expect(execFileSync(process.execPath, [entry], { encoding: "utf8" })).toBe(
    "sample ready\n",
  );
  expect(
    (await lstat(join(f.output, "hermes/connectors/sample/scripts/check.sh")))
      .mode & 0o777,
  ).toBe(0o755);
  expect((await lstat(entry)).mode & 0o777).toBe(0o644);
});

test("플러그인 root 의 docs/ 는 추적해도 묶지 않고 verify 도 통과한다", async () => {
  const f = await fixture();
  const adr = join(f.connector, "docs/adr/ADR-20261203-sample.md");
  await mkdir(join(adr, ".."), { recursive: true });
  await writeFile(adr, "## ADR-20261203 / sample: 결정\n");
  f.git("add", "sample");
  f.git(
    "-c",
    "user.name=Bundle test",
    "-c",
    "user.email=bundle-test@example.invalid",
    "commit",
    "--quiet",
    "-m",
    "docs",
  );
  const commit = f.git("rev-parse", "HEAD").trim();
  await buildPackage(f.root, f.output, commit);
  await verifyPackage(f.root, f.output, commit);
  const manifest = JSON.parse(
    await readFile(join(f.output, "manifest.json"), "utf8"),
  );
  expect(
    Object.keys(manifest.connectors.sample.files).some((name) =>
      name.startsWith("docs/"),
    ),
  ).toBe(false);
  expect(
    await lstat(join(f.output, "hermes/connectors/sample/docs")).catch(
      () => null,
    ),
  ).toBe(null);
  const before = join(f.work, "before");
  await buildPackage(f.root, before, f.commit);
  const earlier = JSON.parse(
    await readFile(join(before, "manifest.json"), "utf8"),
  );
  expect(manifest.connectors).toEqual(earlier.connectors);
});

test("플러그인들과 나란한 changes/ 와 docs/, core/ 는 플러그인으로 읽지 않고 묶지 않는다", async () => {
  const f = await fixture();
  await mkdir(join(f.root, "docs/adr"), { recursive: true });
  await writeFile(join(f.root, "docs/adr/INDEX.md"), "# 목록\n");
  await mkdir(join(f.root, "core/runtime"), { recursive: true });
  await writeFile(join(f.root, "core/runtime/retry.ts"), "export {};\n");
  await mkdir(join(f.root, "changes/sample"), { recursive: true });
  await writeFile(
    join(f.root, "changes/sample/search.minor.md"),
    "- 찾을 수 있어요\n",
  );
  await buildPackage(f.root, f.output, f.commit);
  await verifyPackage(f.root, f.output, f.commit);
  const manifest = JSON.parse(
    await readFile(join(f.output, "manifest.json"), "utf8"),
  );
  expect(Object.keys(manifest.connectors)).toEqual(["sample"]);
});

test("추적하지 않는 오래된 entry를 무시하고 source와 index를 바꾸지 않는다", async () => {
  const f = await fixture();
  const entry = join(f.connector, "dist/sample-mcp.js");
  await writeFile(entry, "stale generated entry\n");
  const before = f.git("ls-files", "--stage");
  await buildPackage(f.root, f.output, f.commit);
  await verifyPackage(f.root, f.output, f.commit);
  expect(await readFile(entry, "utf8")).toBe("stale generated entry\n");
  expect(f.git("ls-files", "--stage")).toBe(before);
  expect(f.git("diff", "--exit-code")).toBe("");
  expect(
    execFileSync(
      process.execPath,
      [join(f.output, "hermes/connectors/sample/dist/sample-mcp.js")],
      { encoding: "utf8" },
    ),
  ).toBe("sample ready\n");
});

const badBundles: [
  string,
  (f: Awaited<ReturnType<typeof fixture>>) => Promise<void>,
][] = [
  [
    "symlink",
    async (f) => {
      await symlink("manifest.json", join(f.output, "link"));
    },
  ],
  [
    "추가 파일",
    async (f) => {
      await writeFile(join(f.output, "extra"), "extra");
    },
  ],
  [
    "추가 빈 디렉터리",
    async (f) => {
      await mkdir(join(f.output, "extra"));
    },
  ],
  [
    "변조한 바이트",
    async (f) => {
      await writeFile(
        join(f.output, "hermes/connectors/sample/icon.svg"),
        "changed",
      );
    },
  ],
  [
    "누락한 entry",
    async (f) => {
      await rm(join(f.output, "hermes/connectors/sample/dist/sample-mcp.js"));
    },
  ],
  [
    "불필요한 실행 권한",
    async (f) => {
      await chmod(join(f.output, "hermes/connectors/sample/icon.svg"), 0o755);
    },
  ],
  [
    "사라진 실행 권한",
    async (f) => {
      await chmod(
        join(f.output, "hermes/connectors/sample/scripts/check.sh"),
        0o644,
      );
    },
  ],
  [
    "추가 쓰기 권한",
    async (f) => {
      await chmod(join(f.output, "hermes/connectors/sample/icon.svg"), 0o664);
    },
  ],
  [
    "디렉터리 권한",
    async (f) => {
      await chmod(join(f.output, "hermes/connectors/sample"), 0o777);
    },
  ],
];
for (const [name, mutate] of badBundles) {
  test(`verify 거절: ${name}`, async () => {
    const f = await fixture();
    await buildPackage(f.root, f.output, f.commit);
    await mutate(f);
    await expect(verifyPackage(f.root, f.output, f.commit)).rejects.toThrow();
  });
}

test("해시와 목록까지 다시 쓴 변조도 checkout의 바이트와 대조해 거절한다", async () => {
  const f = await fixture();
  await buildPackage(f.root, f.output, f.commit);
  const name = join(f.output, "manifest.json");
  const manifest = JSON.parse(await readFile(name, "utf8"));
  const bytes = "tampered";
  await writeFile(join(f.output, "hermes/connectors/sample/icon.svg"), bytes);
  manifest.connectors.sample.files["icon.svg"] = new Bun.CryptoHasher("sha256")
    .update(bytes)
    .digest("hex");
  await writeFile(name, JSON.stringify(manifest));
  await expect(verifyPackage(f.root, f.output, f.commit)).rejects.toThrow(
    "BUNDLE_SOURCE_MISMATCH",
  );
});

test("다른 SHA, path traversal, 다른 entry와 추가 connector를 거절한다", async () => {
  const f = await fixture();
  await buildPackage(f.root, f.output, f.commit);
  await expect(verifyPackage(f.root, f.output, "a".repeat(40))).rejects.toThrow(
    "BUNDLE_MANIFEST_MISMATCH",
  );
  const name = join(f.output, "manifest.json");
  const original = await readFile(name, "utf8");
  for (const mutate of [
    (m: BundleManifest) => {
      m.connectors.sample.files["../../escape"] = "a".repeat(64);
    },
    (m: BundleManifest) => {
      m.connectors.sample.entry = "../escape";
    },
    (m: BundleManifest) => {
      m.connectors.extra = m.connectors.sample;
    },
    (m: BundleManifest) => {
      m.connectors.sample.modes["scripts/check.sh"] = "0644";
    },
  ]) {
    const manifest = JSON.parse(original);
    mutate(manifest);
    await writeFile(name, JSON.stringify(manifest));
    await expect(verifyPackage(f.root, f.output, f.commit)).rejects.toThrow();
  }
});

test("잘못된 SHA와 mcp 실행 경로, 미설치 connector, source symlink를 거절한다", async () => {
  const f = await fixture();
  await expect(buildPackage(f.root, f.output, "bad")).rejects.toThrow(
    "INVALID_SOURCE_COMMIT",
  );
  await writeFile(
    join(f.connector, ".mcp.json"),
    '{"mcpServers":{"sample":{"command":"bun","args":["../escape"]}}}',
  );
  await expect(buildPackage(f.root, f.output, f.commit)).rejects.toThrow(
    "INVALID_CONNECTOR_ENTRY",
  );
  await writeFile(join(f.connector, ".mcp.json"), f.files[".mcp.json"]);
  await rm(join(f.connector, "node_modules"), { recursive: true });
  await expect(buildPackage(f.root, f.output, f.commit)).rejects.toThrow();
  await mkdir(join(f.connector, "node_modules"));
  await symlink("icon.svg", join(f.connector, "link"));
  await expect(buildPackage(f.root, f.output, f.commit)).rejects.toThrow(
    "BUNDLE_SYMLINK",
  );
});

test(".git 없는 context의 extra도 소비 시 git 목록과 대조해 거절한다", async () => {
  const f = await fixture();
  await rename(join(f.root, ".git"), join(f.work, "git"));
  await writeFile(join(f.connector, "untracked.txt"), "extra");
  await buildPackage(f.root, f.output, f.commit);
  await rename(join(f.work, "git"), join(f.root, ".git"));
  await expect(verifyPackage(f.root, f.output, f.commit)).rejects.toThrow(
    "BUNDLE_INVENTORY_MISMATCH",
  );
});

test.each([".env", "connector-vault/c1.json", "vault-key.txt"])(
  "git 추적 여부와 관계없이 비밀 파일 경로를 묶지 않는다: %s",
  async (name) => {
    const f = await fixture();
    await buildPackage(f.root, f.output, f.commit);
    const installed = join(f.output, "hermes/connectors/sample", name);
    await mkdir(join(installed, ".."), { recursive: true });
    await writeFile(installed, "test only");
    await expect(verifyPackage(f.root, f.output, f.commit)).rejects.toThrow(
      "BUNDLE_PRIVATE_PATH",
    );
    await rm(f.output, { recursive: true });
    await rename(join(f.root, ".git"), join(f.work, "git"));
    const source = join(f.connector, name);
    await mkdir(join(source, ".."), { recursive: true });
    await writeFile(source, "test only");
    await expect(buildPackage(f.root, f.output, f.commit)).rejects.toThrow(
      "BUNDLE_PRIVATE_PATH",
    );
  },
);

test("build가 같은 경로의 출력을 덮어쓰지 않는다", async () => {
  const f = await fixture();
  await buildPackage(f.root, f.output, f.commit);
  const before = await readFile(join(f.output, "manifest.json"));
  await expect(buildPackage(f.root, f.output, f.commit)).rejects.toThrow();
  expect((await readFile(join(f.output, "manifest.json"))).equals(before)).toBe(
    true,
  );
});

test("실제 빌드 출력이 두 번 다르면 묶음을 남기지 않는다", async () => {
  const f = await fixture();
  // macro 는 빌드할 때마다 돌아 묶음에 다른 값을 남긴다.
  await writeFile(
    join(f.connector, "src/stamp.ts"),
    "export function stamp() { return crypto.randomUUID(); }\n",
  );
  await writeFile(
    join(f.connector, "src/server.ts"),
    'import { stamp } from "./stamp.ts" with { type: "macro" };\nconsole.log(stamp());\n',
  );
  await expect(buildPackage(f.root, f.output, f.commit)).rejects.toThrow(
    "CONNECTOR_BUILD_NOT_REPRODUCIBLE",
  );
  await expect(lstat(f.output)).rejects.toThrow();
});

test("root 의 파일 링크는 플러그인으로 읽지 않고 디렉터리 링크는 거절한다", async () => {
  const f = await fixture();
  await writeFile(join(f.root, "AGENTS.md"), "# 지침\n");
  await symlink("AGENTS.md", join(f.root, "CLAUDE.md"));
  await buildPackage(f.root, f.output, f.commit);
  await verifyPackage(f.root, f.output, f.commit);
  await rm(f.output, { recursive: true });
  await symlink("sample", join(f.root, "linked"));
  await expect(buildPackage(f.root, f.output, f.commit)).rejects.toThrow(
    "BUNDLE_SYMLINK",
  );
});

test("git mode가 symlink거나 index가 다른 SHA의 목록이면 거절한다", async () => {
  const f = await fixture();
  await buildPackage(f.root, f.output, f.commit);
  f.git("update-index", "--chmod=+x", "sample/icon.svg");
  await expect(verifyPackage(f.root, f.output, f.commit)).rejects.toThrow();
  f.git("reset", "--quiet", "HEAD");
  await symlink("icon.svg", join(f.connector, "link"));
  f.git("add", "sample/link");
  await expect(verifyPackage(f.root, f.output, f.commit)).rejects.toThrow();
});

// 커리어처럼 id 가 디렉터리 이름 앞에 fos- 를 붙인 이름이고, dist 파일이 둘이며 실행기 소스 runner/ 를 함께 갖는 플러그인이다.
async function runnerFixture() {
  const work = await mkdtemp(join(tmpdir(), "connector-package-runner-"));
  temporary.push(work);
  const repo = join(work, "repo");
  const root = join(repo, "connectors");
  const plugin = join(repo, "connectors/svc");
  const files: Record<string, string> = {
    "assistant.json": '{"id":"fos-svc"}\n',
    ".mcp.json":
      JSON.stringify({
        mcpServers: {
          svc: {
            command: "bun",
            args: ["${CLAUDE_PLUGIN_ROOT}/dist/svc-mcp.js"],
          },
        },
      }) + "\n",
    ".claude-plugin/plugin.json": '{"name":"fos-svc"}\n',
    "src/server.ts": 'console.log("svc ready");\n',
    "agent-skills/svc/SKILL.md": "# Svc\n",
    "package.json":
      JSON.stringify({
        name: "fos-svc",
        extraBundles: [
          {
            name: "svc-local.js",
            entry: "runner/local.ts",
            dependencies: "runner",
          },
        ],
      }) + "\n",
  };
  // 실행기는 자기 package.json 을 갖는 소스다. 설치본에는 이 소스로 만든 dist 파일만 들어간다.
  const runner: Record<string, string> = {
    "runner/local.ts": 'console.log("svc local");\n',
    "runner/package.json": '{"name":"svc-runner"}\n',
  };
  for (const [name, body] of Object.entries({ ...files, ...runner })) {
    await mkdir(join(plugin, name, ".."), { recursive: true });
    await writeFile(join(plugin, name), body);
  }
  await mkdir(join(plugin, "node_modules"));
  await mkdir(root, { recursive: true });
  await writeFile(
    join(root, "README.md"),
    "묶음 root 의 파일은 플러그인이 아니다\n",
  );
  function git(...args: string[]) {
    return execFileSync("git", ["-C", repo, ...args], { encoding: "utf8" });
  }
  git("init", "--quiet");
  git("add", ".");
  git(
    "-c",
    "user.name=Bundle test",
    "-c",
    "user.email=bundle-test@example.invalid",
    "commit",
    "--quiet",
    "-m",
    "fixture",
  );
  const commit = git("rev-parse", "HEAD").trim();
  const output = join(work, "bundle");
  return { work, repo, root, plugin, commit, output, git, files };
}

test("실행기를 가진 플러그인을 assistant.json 의 id 자리에 dist 파일 둘과 함께 묶고 runner/ 소스는 넣지 않는다", async () => {
  const f = await runnerFixture();
  // 오래된 생성 파일은 묶음에 들어가지 않는다.
  await mkdir(join(f.plugin, "dist"));
  await writeFile(join(f.plugin, "dist/svc-local.js"), "stale\n");
  await buildPackage(f.root, f.output, f.commit);
  await verifyPackage(f.root, f.output, f.commit);
  const manifest = JSON.parse(
    await readFile(join(f.output, "manifest.json"), "utf8"),
  );
  expect(Object.keys(manifest.connectors)).toEqual(["fos-svc"]);
  expect(manifest.connectors["fos-svc"].entry).toBe("dist/svc-mcp.js");
  const installed = join(f.output, "hermes/connectors/fos-svc");
  for (const [name, content] of Object.entries(f.files))
    expect(await readFile(join(installed, name), "utf8")).toBe(content);
  expect(Object.keys(manifest.connectors["fos-svc"].files).sort()).toEqual(
    [...Object.keys(f.files), "dist/svc-local.js", "dist/svc-mcp.js"].sort(),
  );
  expect(
    execFileSync(process.execPath, [join(installed, "dist/svc-mcp.js")], {
      encoding: "utf8",
    }),
  ).toBe("svc ready\n");
  expect(
    execFileSync(process.execPath, [join(installed, "dist/svc-local.js")], {
      encoding: "utf8",
    }),
  ).toBe("svc local\n");
  // 묶음 안 바이트를 바꾸고 해시를 다시 써도 checkout 의 바이트와 대조해 거절한다.
  const bytes = "tampered";
  await writeFile(join(installed, "agent-skills/svc/SKILL.md"), bytes);
  manifest.connectors["fos-svc"].files["agent-skills/svc/SKILL.md"] =
    new Bun.CryptoHasher("sha256").update(bytes).digest("hex");
  await writeFile(join(f.output, "manifest.json"), JSON.stringify(manifest));
  await expect(verifyPackage(f.root, f.output, f.commit)).rejects.toThrow(
    "BUNDLE_SOURCE_MISMATCH",
  );
});

test("실행기로 만든 dist 파일이 묶음에서 빠지면 verify 가 거절한다", async () => {
  const f = await runnerFixture();
  await buildPackage(f.root, f.output, f.commit);
  await rm(join(f.output, "hermes/connectors/fos-svc/dist/svc-local.js"));
  await expect(verifyPackage(f.root, f.output, f.commit)).rejects.toThrow();
});

const localBundle = {
  name: "svc-local.js",
  entry: "runner/local.ts",
  dependencies: "runner",
};
const badDeclarations: [string, unknown][] = [
  ["배열이 아니다", localBundle],
  ["객체가 아닌 항목", [null]],
  ["MCP entry 와 같은 이름", [{ ...localBundle, name: "svc-mcp.js" }]],
  ["같은 이름 둘", [localBundle, localBundle]],
  ["경로가 든 이름", [{ ...localBundle, name: "../svc-local.js" }]],
  ["플러그인 밖의 시작 위치", [{ ...localBundle, entry: "../local.ts" }]],
  ["절대 경로 시작 위치", [{ ...localBundle, entry: "/local.ts" }]],
  ["플러그인 밖의 의존성 폴더", [{ ...localBundle, dependencies: ".." }]],
  ["빠진 칸", [{ name: "svc-local.js", entry: "runner/local.ts" }]],
  ["모르는 칸", [{ ...localBundle, minify: false }]],
];
for (const [name, extraBundles] of badDeclarations) {
  test(`추가 실행 파일 선언이 틀리면 INVALID_BUILD_DEFINITION 으로 거절한다: ${name}`, async () => {
    const f = await runnerFixture();
    await writeFile(
      join(f.plugin, "package.json"),
      JSON.stringify({ name: "fos-svc", extraBundles }),
    );
    await expect(buildPackage(f.root, f.output, f.commit)).rejects.toThrow(
      "INVALID_BUILD_DEFINITION",
    );
  });
}

test("추가 실행 파일은 플러그인 폴더의 소스가 부른 패키지도 선언한 의존성 폴더의 것으로 묶는다", async () => {
  const f = await runnerFixture();
  // 같은 패키지가 플러그인과 실행기에 따로 설치돼 있다. 실행기는 플러그인의 src/ 도 불러 쓴다.
  const files = {
    "node_modules/dep/package.json": '{"name":"dep","main":"index.js"}',
    "node_modules/dep/index.js": 'export const from = "plugin";',
    "runner/node_modules/dep/package.json": '{"name":"dep","main":"index.js"}',
    "runner/node_modules/dep/index.js": 'export const from = "runner";',
    "runner/package.json": '{"name":"svc-runner","dependencies":{"dep":"1"}}',
    "src/shared.ts": 'export { from } from "dep";',
    "src/server.ts": 'import { from } from "./shared.ts"; console.log(from);',
    "runner/local.ts":
      'import { from } from "../src/shared.ts"; console.log(from);',
  };
  for (const [name, body] of Object.entries(files)) {
    await mkdir(join(f.plugin, name, ".."), { recursive: true });
    await writeFile(join(f.plugin, name), body);
  }
  const outdir = join(f.work, "dist");
  for (const build of Object.values(await distBuilds(f.plugin)))
    await build(outdir);
  const run = (name: string) =>
    execFileSync(process.execPath, [join(outdir, name)], { encoding: "utf8" });
  expect(run("svc-local.js")).toBe("runner\n");
  expect(run("svc-mcp.js")).toBe("plugin\n");
});

test("plugin.json 의 name 이 id 와 다르면 CONNECTOR_ID_MISMATCH 로 거절한다", async () => {
  const f = await runnerFixture();
  await writeFile(
    join(f.plugin, ".claude-plugin/plugin.json"),
    '{"name":"svc"}\n',
  );
  await expect(buildPackage(f.root, f.output, f.commit)).rejects.toThrow(
    "CONNECTOR_ID_MISMATCH",
  );
});

test("id 가 디렉터리 이름도 fos- 를 붙인 이름도 아니면 CONNECTOR_ID_MISMATCH 로 거절한다", async () => {
  const f = await runnerFixture();
  await writeFile(join(f.plugin, "assistant.json"), '{"id":"other-svc"}\n');
  await writeFile(
    join(f.plugin, ".claude-plugin/plugin.json"),
    '{"name":"other-svc"}\n',
  );
  await expect(buildPackage(f.root, f.output, f.commit)).rejects.toThrow(
    "CONNECTOR_ID_MISMATCH",
  );
});

test("두 디렉터리가 같은 id 를 쓰면 DUPLICATE_CONNECTOR_ID 로 거절한다", async () => {
  const f = await runnerFixture();
  const other = join(f.root, "fos-svc");
  const files = {
    "assistant.json": '{"id":"fos-svc"}\n',
    ".claude-plugin/plugin.json": '{"name":"fos-svc"}\n',
    ".mcp.json": JSON.stringify({
      mcpServers: {
        "fos-svc": {
          command: "bun",
          args: ["${CLAUDE_PLUGIN_ROOT}/dist/fos-svc-mcp.js"],
        },
      },
    }),
  };
  for (const [name, body] of Object.entries(files)) {
    await mkdir(join(other, name, ".."), { recursive: true });
    await writeFile(join(other, name), body);
  }
  await expect(buildPackage(f.root, f.output, f.commit)).rejects.toThrow(
    "DUPLICATE_CONNECTOR_ID",
  );
});

// 남이 운영하는 MCP 서버를 가리키는 플러그인이다. 소스와 의존성, dist 가 없다.
async function remoteFixture(server: object) {
  const f = await fixture();
  const plugin = join(f.root, "remote-notes");
  const files: Record<string, string> = {
    "assistant.json": '{"id":"remote-notes"}\n',
    ".claude-plugin/plugin.json": '{"name":"remote-notes"}\n',
    ".mcp.json":
      JSON.stringify({ mcpServers: { "remote-notes": server } }) + "\n",
    "skills/remote-notes/SKILL.md": "# Remote\n",
  };
  for (const [name, body] of Object.entries(files)) {
    await mkdir(join(plugin, name, ".."), { recursive: true });
    await writeFile(join(plugin, name), body);
  }
  f.git("add", ".");
  f.git(
    "-c",
    "user.name=Bundle test",
    "-c",
    "user.email=bundle-test@example.invalid",
    "commit",
    "--quiet",
    "-m",
    "remote",
  );
  return { ...f, files, commit: f.git("rev-parse", "HEAD").trim() };
}

test("원격 플러그인은 실행 파일 없이 추적한 파일만 묶고 entry 를 null 로 적는다", async () => {
  const f = await remoteFixture({
    type: "http",
    url: "https://mcp.example.test/mcp/v1",
  });
  await buildPackage(f.root, f.output, f.commit);
  await verifyPackage(f.root, f.output, f.commit);
  const name = join(f.output, "manifest.json");
  const manifest = JSON.parse(await readFile(name, "utf8"));
  expect(manifest.connectors["remote-notes"].entry).toBe(null);
  expect(Object.keys(manifest.connectors["remote-notes"].files).sort()).toEqual(
    Object.keys(f.files).sort(),
  );
  expect(manifest.connectors.sample.entry).toBe("dist/sample-mcp.js");
  manifest.connectors["remote-notes"].entry = "dist/remote-notes-mcp.js";
  await writeFile(name, JSON.stringify(manifest));
  await expect(verifyPackage(f.root, f.output, f.commit)).rejects.toThrow(
    "INVALID_CONNECTOR_ENTRY",
  );
});

const remoteUrl = "https://mcp.example.test/mcp/v1";
const badRemotes: [string, object][] = [
  ["실행 선언을 섞음", { type: "http", url: remoteUrl, command: "bun" }],
  ["헤더", { type: "http", url: remoteUrl, headers: { "X-Api-Key": "a" } }],
  ["type 없음", { url: remoteUrl }],
  ["주소 없음", { type: "http" }],
  ["다른 전송", { type: "sse", url: remoteUrl }],
  ["HTTP 주소", { type: "http", url: "http://mcp.example.test/mcp" }],
  ["계정이 든 주소", { type: "http", url: "https://a:b@mcp.example.test/" }],
  ["env 자리", { type: "http", url: "https://${HOST}/mcp" }],
];
for (const [name, server] of badRemotes) {
  test(`원격 선언이 틀리면 INVALID_CONNECTOR_ENTRY 로 거절한다: ${name}`, async () => {
    const f = await remoteFixture(server);
    await expect(buildPackage(f.root, f.output, f.commit)).rejects.toThrow(
      "INVALID_CONNECTOR_ENTRY",
    );
  });
}
