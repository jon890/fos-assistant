// connectors/ 바로 아래 플러그인의 실행 파일을 소스로 빌드한다. 플러그인마다 복사해 두지 않고 이 파일 하나를 쓴다.
// 플러그인 root 의 src/server.ts 를 dist/<서버 이름>-mcp.js 한 파일로 묶는다. 서버 이름은 .mcp.json 의 하나뿐인 서버다.
// 실행 파일을 더 만드는 플러그인은 package.json 의 extraBundles 에 만들 파일마다 아래 세 칸만 적는다.
//   name: dist/ 에 만들 파일 이름, entry: 시작 소스, dependencies: 의존성을 찾을 폴더(자기 package.json 을 갖는다)
//
// 사용법: 플러그인 root 에서 bun run ../core/bundle/plugin-build.ts [출력 디렉터리] (package.json 의 build 가 부른다)
import { existsSync } from "node:fs";
import { readFile } from "node:fs/promises";
import { join, resolve } from "node:path";
import type { BunPlugin } from "bun";

type ExtraBundle = { name: string; entry: string; dependencies: string };
export type Builder = (outdir: string) => Promise<void>;

/** .mcp.json 의 하나뿐인 MCP 서버 이름이다. 묶음 파일 이름과 오류 코드의 접두어가 된다. */
export async function serverName(root: string): Promise<string> {
  const mcp = JSON.parse(await readFile(join(root, ".mcp.json"), "utf8"));
  const names = Object.keys(mcp.mcpServers ?? {});
  if (names.length !== 1 || !/^[a-z][a-z0-9-]*$/.test(names[0]))
    throw new Error("INVALID_CONNECTOR_ENTRY");
  return names[0];
}

/**
 * .mcp.json 의 서버가 남이 운영하는 원격 서버인가. 우리가 띄울 코드가 없어 dist/ 와 의존성이 없다.
 * 실행 선언을 섞거나 주소가 HTTPS 가 아니면 거절한다. 헤더는 토큰을 Control Plane 중계가 넣으므로 받지 않는다.
 */
export async function isRemote(root: string): Promise<boolean> {
  const mcp = JSON.parse(await readFile(join(root, ".mcp.json"), "utf8"));
  const server = mcp.mcpServers?.[await serverName(root)];
  if (server?.type === undefined && server?.url === undefined) return false;
  if (
    Object.keys(server).sort().join() !== "type,url" ||
    server.type !== "http" ||
    typeof server.url !== "string" ||
    !/^https:\/\/[a-z0-9.-]+(?:\/[A-Za-z0-9._/-]*)?$/.test(server.url)
  )
    throw new Error("INVALID_CONNECTOR_ENTRY");
  return true;
}

async function bundle(
  entry: string,
  filename: string,
  outdir: string,
  plugins: BunPlugin[] = [],
) {
  const result = await Bun.build({
    entrypoints: [entry],
    target: "bun",
    format: "esm",
    minify: true,
    outdir,
    naming: filename,
    plugins,
  });
  if (!result.success) throw new Error(`BUNDLE_BUILD_FAILED: ${filename}`);
  for (const output of result.outputs) {
    const bundled = await output.text();
    // 공백만 있는 줄만 비운다. 문자열 안의 줄 끝 공백은 내용이라 지우지 않는다.
    await Bun.write(output.path, bundled.replace(/^[\t ]+$/gm, ""));
  }
}

export async function buildBundle(root: string, outdir: string) {
  await bundle(
    resolve(root, "src/server.ts"),
    `${await serverName(root)}-mcp.js`,
    outdir,
  );
}

/**
 * 의존성 폴더의 package.json 이 선언한 패키지를 그 폴더에 설치한 것 하나로 고정한다.
 * 소스가 그 폴더 밖의 코드를 부르면 같은 패키지가 다른 node_modules 에서 따로 해석돼 번들이 달라진다.
 * 패키지끼리의 import 는 설치된 자리에서 찾게 그대로 둔다.
 */
async function pinDependencies(directory: string): Promise<BunPlugin> {
  const { dependencies = {} } = JSON.parse(
    await readFile(join(directory, "package.json"), "utf8"),
  );
  // 선언한 패키지만 거른다. 모든 import 를 거르게 했더니 번들의 줄인 이름이 달라져 바이트가 바뀌었다.
  const names = Object.keys(dependencies).map((name) =>
    name.replaceAll(".", "\\."),
  );
  return {
    name: "pin-dependencies",
    setup(build) {
      if (names.length === 0) return;
      build.onResolve(
        { filter: new RegExp(`^(?:${names.join("|")})(?:/.*)?$`) },
        ({ path, importer }) =>
          importer.includes("/node_modules/")
            ? undefined
            : { path: Bun.resolveSync(path, directory) },
      );
    },
  };
}

function insidePlugin(path: unknown) {
  return (
    typeof path === "string" &&
    /^[A-Za-z0-9._/-]+$/.test(path) &&
    path.split("/").every((part) => part !== "" && !/^\.{1,2}$/.test(part))
  );
}

/** package.json 의 extraBundles 다. 없으면 빈 목록이고, 모양이 틀리면 거절한다. */
async function extraBundles(root: string): Promise<ExtraBundle[]> {
  const manifest = join(root, "package.json");
  if (!existsSync(manifest)) return [];
  const { extraBundles: declared = [] } = JSON.parse(
    await readFile(manifest, "utf8"),
  );
  const valid =
    Array.isArray(declared) &&
    declared.every(
      (item) =>
        item !== null &&
        typeof item === "object" &&
        Object.keys(item).sort().join() === "dependencies,entry,name" &&
        typeof item.name === "string" &&
        /^[a-z0-9][a-z0-9.-]*\.js$/.test(item.name) &&
        insidePlugin(item.entry) &&
        insidePlugin(item.dependencies),
    );
  if (!valid) throw new Error("INVALID_BUILD_DEFINITION");
  return declared;
}

/** 플러그인이 dist/ 에 만드는 파일 이름과 그 빌드 함수다. MCP entry 가 늘 첫 칸이다. 원격 플러그인은 만들 파일이 없어 비어 있다. */
export async function distBuilds(
  root: string,
): Promise<Record<string, Builder>> {
  if (await isRemote(root)) return {};
  const builds: Record<string, Builder> = {
    [`${await serverName(root)}-mcp.js`]: (outdir) => buildBundle(root, outdir),
  };
  for (const { name, entry, dependencies } of await extraBundles(root)) {
    if (Object.hasOwn(builds, name))
      throw new Error("INVALID_BUILD_DEFINITION");
    builds[name] = async (outdir) =>
      bundle(resolve(root, entry), name, outdir, [
        await pinDependencies(resolve(root, dependencies)),
      ]);
  }
  return builds;
}

if (import.meta.main) {
  const root = process.cwd();
  const outdir = resolve(root, process.argv[2] ?? "dist");
  for (const build of Object.values(await distBuilds(root)))
    await build(outdir);
}
