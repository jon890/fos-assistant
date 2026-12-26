// connectors/ 바로 아래 플러그인의 MCP entry 를 소스로 빌드한다. 플러그인마다 복사해 두지 않고 이 파일 하나를 쓴다.
// 플러그인 root 의 src/server.ts 를 dist/<서버 이름>-mcp.js 한 파일로 묶는다. 서버 이름은 .mcp.json 의 하나뿐인 서버다.
// 실행 파일을 여럿 만드는 플러그인은 자기 scripts/build.ts 가 distBuilds 를 내보내고, MCP entry 는 거기서도 이 파일의 buildBundle 로 만든다
// (package.ts 의 distBuilds).
//
// 사용법: 플러그인 root 에서 bun run ../core/bundle/plugin-build.ts (package.json 의 build 가 부른다)
import { readFile } from "node:fs/promises";
import { join, resolve } from "node:path";

/** .mcp.json 의 하나뿐인 MCP 서버 이름이다. 묶음 파일 이름과 오류 코드의 접두어가 된다. */
export async function serverName(root: string): Promise<string> {
  const mcp = JSON.parse(await readFile(join(root, ".mcp.json"), "utf8"));
  const names = Object.keys(mcp.mcpServers ?? {});
  if (names.length !== 1 || !/^[a-z][a-z0-9-]*$/.test(names[0]))
    throw new Error("INVALID_CONNECTOR_ENTRY");
  return names[0];
}

export async function buildBundle(root: string, outdir: string) {
  const name = await serverName(root);
  const result = await Bun.build({
    entrypoints: [resolve(root, "src/server.ts")],
    target: "bun",
    format: "esm",
    minify: true,
    outdir,
    naming: `${name}-mcp.js`,
  });
  if (!result.success)
    throw new Error(`${name.toUpperCase().replaceAll("-", "_")}_BUILD_FAILED`);
  for (const output of result.outputs) {
    const bundled = await output.text();
    await Bun.write(output.path, bundled.replace(/[\t ]+$/gm, ""));
  }
}

if (import.meta.main) {
  const root = process.cwd();
  await buildBundle(root, resolve(root, "dist"));
}
