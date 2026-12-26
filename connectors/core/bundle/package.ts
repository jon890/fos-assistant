import { execFileSync } from "node:child_process";
import {
  chmod,
  lstat,
  mkdir,
  mkdtemp,
  readdir,
  readFile,
  rm,
  stat as statTarget,
  writeFile,
} from "node:fs/promises";
import { tmpdir } from "node:os";
import { dirname, join, resolve } from "node:path";
import { pathToFileURL } from "node:url";
import { buildBundle } from "./plugin-build.ts";

export const BUN_VERSION = "1.4.5";
// 서비스 전용 모듈 안에 둔 플러그인의 설치 단위다. connectors/ 기준 상대 경로이고,
// Docker 빌드도 저장소와 같은 배치로 복사해 같은 경로로 읽는다. 모듈 디렉터리(career/)는 플러그인이 아니다.
export const EXTERNAL_SOURCES = ["career/plugin"];
// 묶음 안에서 플러그인을 두는 자리다. 운영 배포가 이 자리를 읽으므로 저장소의 디렉터리를 옮겨도 바꾸지 않는다.
export const BUNDLE_DIR = "hermes/connectors";
// 플러그인 root 의 docs/ 는 그 플러그인의 ADR 같은 저장소 문서다. 설치본에 넣지 않아 문서만 고쳐도 묶음이 바뀌지 않는다.
export const DOCS_DIR = "docs";
// connectors/ 바로 아래의 이 디렉터리는 플러그인이 함께 쓰는 코드다. 플러그인으로 읽지 않는다.
const CORE_DIR = "core";
type Mode = "0644" | "0755";
type Connector = {
  entry: string;
  files: Record<string, string>;
  modes: Record<string, Mode>;
};
type Manifest = {
  format: number;
  source_commit: string;
  bun_version: string;
  connectors: Record<string, Connector>;
};
type File = { name: string; mode: Mode };
// 묶음에 넣을 플러그인 하나다. id 는 assistant.json 의 id 이고 묶음 안 자리 BUNDLE_DIR/<id>/ 를 정한다.
type Source = { dir: string; entry: string };
type Builder = (outdir: string) => Promise<void>;

function requireValue(value: unknown, code: string): asserts value {
  if (!value) throw new Error(code);
}

function checkCommit(commit: string) {
  requireValue(/^[a-f0-9]{40}$/.test(commit), "INVALID_SOURCE_COMMIT");
}

function safePath(name: string) {
  requireValue(
    typeof name === "string" &&
      name.length > 0 &&
      !name.includes("\\") &&
      !/[\x00-\x1f\x7f]/.test(name) &&
      name
        .split("/")
        .every((part) => part !== "" && part !== "." && part !== ".."),
    "UNSAFE_BUNDLE_PATH",
  );
}

function bundlePath(name: string) {
  safePath(name);
  // 연결 보관 디렉터리, 환경 파일과 key 파일은 셸에 붙일 배포 묶음에 두지 않는다.
  requireValue(
    name
      .split("/")
      .every(
        (part) =>
          !/^(?:\.env(?:\..*)?|connector-vault|(?:connector-)?vault[-_.]keys?(?:\..*)?|.*\.(?:key|pem))$/i.test(
            part,
          ),
      ),
    "BUNDLE_PRIVATE_PATH",
  );
}

function hash(bytes: Uint8Array) {
  return new Bun.CryptoHasher("sha256").update(bytes).digest("hex");
}

function sorted(value: unknown): unknown {
  if (value !== null && typeof value === "object" && !Array.isArray(value))
    return Object.fromEntries(
      Object.entries(value)
        .sort(([a], [b]) => (a < b ? -1 : a > b ? 1 : 0))
        .map(([key, item]) => [key, sorted(item)]),
    );
  return value;
}

function sameKeys(actual: object, expected: string[]) {
  requireValue(
    JSON.stringify(Object.keys(actual).sort()) ===
      JSON.stringify(expected.sort()),
    "BUNDLE_INVENTORY_MISMATCH",
  );
}

async function directory(directory: string, exactMode = false) {
  const stat = await lstat(directory);
  requireValue(
    stat.isDirectory() && !stat.isSymbolicLink(),
    "BUNDLE_NOT_DIRECTORY",
  );
  if (exactMode)
    requireValue((stat.mode & 0o7777) === 0o755, "BUNDLE_MODE_MISMATCH");
}

// node_modules만 제외하고, dist 안의 다른 추적 파일도 보존한다.
async function walk(
  root: string,
  skip: Set<string> = new Set(),
  exactMode = false,
): Promise<{ files: File[]; directories: string[] }> {
  await directory(root, exactMode);
  const files: File[] = [];
  const directories: string[] = [];
  async function visit(prefix: string) {
    for (const name of (await readdir(join(root, prefix))).sort()) {
      const item = prefix ? `${prefix}/${name}` : name;
      bundlePath(item);
      if (skip.has(item)) continue;
      const stat = await lstat(join(root, item));
      requireValue(!stat.isSymbolicLink(), "BUNDLE_SYMLINK");
      if (stat.isDirectory()) {
        if (exactMode)
          requireValue((stat.mode & 0o7777) === 0o755, "BUNDLE_MODE_MISMATCH");
        directories.push(item);
        await visit(item);
      } else {
        requireValue(stat.isFile(), "BUNDLE_SPECIAL_FILE");
        const mode: Mode = stat.mode & 0o111 ? "0755" : "0644";
        if (exactMode)
          requireValue(
            (stat.mode & 0o7777) === Number.parseInt(mode, 8),
            "BUNDLE_MODE_MISMATCH",
          );
        files.push({ name: item, mode });
      }
    }
  }
  await visit("");
  return { files, directories };
}

// 플러그인 디렉터리 하나의 설치 선언을 읽어 id 와 MCP entry 를 정한다.
// connectors/ 바로 아래 플러그인은 디렉터리 이름, id, MCP 서버 이름이 모두 같아야 한다.
async function source(dir: string, name?: string) {
  const metadata = JSON.parse(
    await readFile(join(dir, "assistant.json"), "utf8"),
  );
  const id = metadata.id;
  requireValue(
    typeof id === "string" && /^[a-z][a-z0-9-]*$/.test(id),
    "INVALID_CONNECTOR_ID",
  );
  if (name !== undefined) requireValue(id === name, "CONNECTOR_ID_MISMATCH");
  const plugin = JSON.parse(
    await readFile(join(dir, ".claude-plugin/plugin.json"), "utf8"),
  );
  requireValue(plugin.name === id, "CONNECTOR_ID_MISMATCH");
  const mcp = JSON.parse(await readFile(join(dir, ".mcp.json"), "utf8"));
  const servers = Object.keys(mcp.mcpServers ?? {});
  requireValue(servers.length === 1, "BUNDLE_INVENTORY_MISMATCH");
  const serverName = servers[0];
  if (name !== undefined) sameKeys(mcp.mcpServers, [name]);
  requireValue(/^[a-z][a-z0-9-]*$/.test(serverName), "INVALID_CONNECTOR_ENTRY");
  const server = mcp.mcpServers[serverName];
  const entry = `dist/${serverName}-mcp.js`;
  const args = JSON.stringify(server.args);
  const bundle = `\${CLAUDE_PLUGIN_ROOT}/${entry}`;
  requireValue(
    server.command === "bun" &&
      (args === JSON.stringify([bundle]) ||
        args === JSON.stringify(["--no-env-file", bundle])),
    "INVALID_CONNECTOR_ENTRY",
  );
  return { id, entry };
}

async function connectors(root: string, external: string[]) {
  await directory(root);
  const result: Record<string, Source> = {};
  function add(id: string, item: Source) {
    requireValue(!(id in result), "DUPLICATE_CONNECTOR_ID");
    result[id] = item;
  }
  // 모듈 안에 플러그인을 둔 서비스 전용 모듈은 바로 아래 플러그인으로 읽지 않는다.
  const modules = new Set(external.map((relative) => relative.split("/")[0]));
  for (const name of (await readdir(root)).sort()) {
    // 바로 아래 docs/ 는 여러 플러그인에 걸친 결정 문서, core/ 는 함께 쓰는 코드라 플러그인이 아니다.
    if (name === ".git" || name === DOCS_DIR || name === CORE_DIR) continue;
    const stat = await lstat(join(root, name));
    if (stat.isSymbolicLink()) {
      // root 의 지침 파일 링크(CLAUDE.md → AGENTS.md)는 플러그인이 아니다. 디렉터리를 가리키는 링크만 막는다.
      requireValue(
        !(await statTarget(join(root, name))).isDirectory(),
        "BUNDLE_SYMLINK",
      );
      continue;
    }
    // root 의 docs/ 는 여러 플러그인에 걸친 결정을 두는 저장소 문서다.
    if (!stat.isDirectory() || modules.has(name) || name === DOCS_DIR) continue;
    requireValue(/^[a-z][a-z0-9-]*$/.test(name), "INVALID_CONNECTOR_ID");
    const dir = join(root, name);
    const { id, entry } = await source(dir, name);
    add(id, { dir, entry });
  }
  for (const relative of external) {
    const dir = resolve(root, relative);
    await directory(dir);
    const { id, entry } = await source(dir);
    add(id, { dir, entry });
  }
  requireValue(Object.keys(result).length > 0, "NO_CONNECTORS");
  return result;
}

// dist 에 만들 파일과 빌드 함수다. 플러그인에 scripts/build.ts 가 없으면 공용 빌더(plugin-build.ts)가
// MCP entry 하나를 만든다. 있으면 그 파일이 distBuilds 를 내보낼 때 그 목록을 쓰고, 없으면 buildBundle 하나가
// MCP entry 만 만든다. entry 는 목록에 반드시 있어야 한다.
async function distBuilds(dir: string, entry: string) {
  const filename = entry.slice("dist/".length);
  const script = join(dir, "scripts/build.ts");
  let builds: Record<string, Builder>;
  if (await Bun.file(script).exists()) {
    const module = await import(pathToFileURL(script).href);
    builds = module.distBuilds ?? { [filename]: module.buildBundle };
  } else {
    builds = { [filename]: (outdir) => buildBundle(dir, outdir) };
  }
  requireValue(
    builds !== null &&
      typeof builds === "object" &&
      filename in builds &&
      Object.entries(builds).every(
        ([name, build]) =>
          /^[a-z0-9][a-z0-9.-]*\.js$/.test(name) && typeof build === "function",
      ),
    "INVALID_BUILD_DEFINITION",
  );
  return builds;
}

function git(root: string, args: string[]) {
  return execFileSync("git", ["-C", root, ...args], {
    maxBuffer: 32 * 1024 * 1024,
    stdio: ["ignore", "pipe", "pipe"],
  });
}

// .git 없는 Docker context는 목록을 증명할 수 없다. verify는 checkout의 git 목록을 요구한다.
function inventory(dir: string): Map<string, Mode> {
  const result = new Map<string, Mode>();
  // git -C의 ls-files 경로는 해당 디렉터리를 기준으로 나온다.
  for (const record of git(dir, ["ls-files", "--stage", "-z", "--", "."])
    .toString()
    .split("\0")
    .filter(Boolean)) {
    const [header, name] = record.split("\t");
    const [mode, , stage] = header.split(" ");
    requireValue(
      stage === "0" && (mode === "100644" || mode === "100755"),
      "UNSUPPORTED_GIT_MODE",
    );
    if (name.startsWith(`${DOCS_DIR}/`)) continue;
    bundlePath(name);
    requireValue(!name.startsWith("node_modules/"), "TRACKED_NODE_MODULES");
    result.set(name, mode === "100755" ? "0755" : "0644");
  }
  requireValue(result.size > 0, "GIT_INVENTORY_MISMATCH");
  return result;
}

export async function buildPackage(
  root: string,
  output: string,
  commit: string,
  external: string[] = [],
) {
  checkCommit(commit);
  requireValue(Bun.version === BUN_VERSION, "BUN_VERSION_MISMATCH");
  root = resolve(root);
  output = resolve(output);
  requireValue(
    output !== root && !output.startsWith(`${root}/`),
    "OUTPUT_INSIDE_SOURCE",
  );
  const entries = await connectors(root, external);
  // 기존 출력을 덮어쓰지 않는다. 실패하면 이번에 만든 출력만 지운다.
  await mkdir(output, { mode: 0o755 });
  await chmod(output, 0o755);
  const temporary = await mkdtemp(join(tmpdir(), "connector-build-"));
  const manifest: Manifest = {
    format: 1,
    source_commit: commit,
    bun_version: BUN_VERSION,
    connectors: {},
  };
  try {
    for (const [id, { dir, entry }] of Object.entries(entries)) {
      await directory(join(dir, "node_modules"));
      const builds = await distBuilds(dir, entry);
      const generated = Object.keys(builds).map((name) => `dist/${name}`);
      let sourceFiles = (
        await walk(dir, new Set(["node_modules", DOCS_DIR, ...generated]))
      ).files;
      const built = new Map<string, Buffer>();
      for (const [filename, build] of Object.entries(builds)) {
        const first = join(temporary, id, filename, "a");
        const second = join(temporary, id, filename, "b");
        await build(first);
        await build(second);
        sameKeys(
          Object.fromEntries(
            (await walk(first)).files.map((file) => [file.name, true]),
          ),
          [filename],
        );
        sameKeys(
          Object.fromEntries(
            (await walk(second)).files.map((file) => [file.name, true]),
          ),
          [filename],
        );
        const bytes = await readFile(join(first, filename));
        requireValue(
          bytes.equals(await readFile(join(second, filename))),
          `CONNECTOR_BUILD_NOT_REPRODUCIBLE: ${id}`,
        );
        built.set(`dist/${filename}`, bytes);
      }
      let tracked: Map<string, Mode> | undefined;
      try {
        git(dir, ["rev-parse", "--show-toplevel"]);
        tracked = inventory(dir);
      } catch (error) {
        const failure = error as { status?: number; code?: string };
        if (failure.status !== 128 && failure.code !== "ENOENT") throw error;
      }
      if (tracked) {
        sourceFiles = sourceFiles.filter((file) => tracked.has(file.name));
        sameKeys(
          Object.fromEntries(sourceFiles.map((file) => [file.name, true])),
          [...tracked.keys()].filter((name) => !built.has(name)),
        );
      }
      const connector: Connector = { entry, files: {}, modes: {} };
      for (const file of [
        ...sourceFiles,
        ...generated.map((name) => ({ name, mode: "0644" as Mode })),
      ].sort((a, b) => (a.name < b.name ? -1 : a.name > b.name ? 1 : 0))) {
        const bytes =
          built.get(file.name) ?? (await readFile(join(dir, file.name)));
        const mode = tracked?.get(file.name) ?? file.mode;
        const destination = join(output, BUNDLE_DIR, id, file.name);
        await mkdir(dirname(destination), { recursive: true, mode: 0o755 });
        await writeFile(destination, bytes, { mode: Number.parseInt(mode, 8) });
        await chmod(destination, Number.parseInt(mode, 8));
        connector.files[file.name] = hash(bytes);
        connector.modes[file.name] = mode;
      }
      manifest.connectors[id] = connector;
    }
    // umask와 관계없이 출력 디렉터리의 권한을 맞춘다.
    for (const name of (await walk(output)).directories)
      await chmod(join(output, name), 0o755);
    await writeFile(
      join(output, "manifest.json"),
      JSON.stringify(sorted(manifest), null, 2) + "\n",
      { mode: 0o644 },
    );
    await chmod(join(output, "manifest.json"), 0o644);
  } catch (error) {
    await rm(output, { recursive: true, force: true });
    throw error;
  } finally {
    await rm(temporary, { recursive: true, force: true });
  }
}

export async function verifyPackage(
  root: string,
  output: string,
  commit: string,
  external: string[] = [],
) {
  checkCommit(commit);
  const actual = await walk(output, new Set(), true);
  const manifest: Manifest = JSON.parse(
    await readFile(join(output, "manifest.json"), "utf8"),
  );
  sameKeys(manifest, ["format", "source_commit", "bun_version", "connectors"]);
  requireValue(
    manifest.format === 1 &&
      manifest.source_commit === commit &&
      manifest.bun_version === BUN_VERSION,
    "BUNDLE_MANIFEST_MISMATCH",
  );
  requireValue(
    git(root, ["rev-parse", "HEAD"]).toString().trim() === commit,
    "SOURCE_CHECKOUT_MISMATCH",
  );
  const entries = await connectors(root, external);
  sameKeys(manifest.connectors, Object.keys(entries));
  const expected = ["manifest.json"];
  for (const [id, { dir, entry }] of Object.entries(entries)) {
    git(dir, ["diff", "--cached", "--quiet", commit, "--", "."]);
    const connector = manifest.connectors[id];
    sameKeys(connector, ["entry", "files", "modes"]);
    requireValue(connector.entry === entry, "INVALID_CONNECTOR_ENTRY");
    const tracked = inventory(dir);
    const generated = Object.keys(await distBuilds(dir, entry)).map(
      (name) => `dist/${name}`,
    );
    const names = [...new Set([...tracked.keys(), ...generated])];
    sameKeys(connector.files, names);
    sameKeys(connector.modes, names);
    // 저장소 root 기준 경로다. 플러그인 디렉터리가 root 가 아니면 `/` 로 끝난다.
    const prefix = git(dir, ["rev-parse", "--show-prefix"]).toString().trim();
    for (const name of names) {
      safePath(name);
      const full = `${BUNDLE_DIR}/${id}/${name}`;
      const bytes = await readFile(join(output, full));
      requireValue(
        /^[a-f0-9]{64}$/.test(connector.files[name]) &&
          hash(bytes) === connector.files[name],
        "BUNDLE_HASH_MISMATCH",
      );
      const mode = tracked.get(name) ?? "0644";
      requireValue(
        connector.modes[name] === mode &&
          ((await lstat(join(output, full))).mode & 0o7777) ===
            Number.parseInt(mode, 8),
        "BUNDLE_MODE_MISMATCH",
      );
      if (tracked.has(name))
        requireValue(
          bytes.equals(git(dir, ["show", `${commit}:${prefix}${name}`])),
          "BUNDLE_SOURCE_MISMATCH",
        );
      expected.push(full);
    }
  }
  sameKeys(
    Object.fromEntries(actual.files.map((file) => [file.name, true])),
    expected,
  );
  const directories = new Set<string>();
  for (const name of expected) {
    let parent = dirname(name);
    while (parent !== ".") {
      directories.add(parent);
      parent = dirname(parent);
    }
  }
  sameKeys(Object.fromEntries(actual.directories.map((name) => [name, true])), [
    ...directories,
  ]);
}

if (import.meta.main) {
  const [action, output, commit, ...extra] = Bun.argv.slice(2);
  requireValue(
    (action === "build" || action === "verify") &&
      output &&
      commit &&
      extra.length === 0,
    "USAGE: package.ts <build|verify> <output> <SOURCE_COMMIT>",
  );
  await (action === "build" ? buildPackage : verifyPackage)(
    resolve(import.meta.dir, "../.."),
    output,
    commit,
    EXTERNAL_SOURCES,
  );
}
