// connectors/ 바로 아래 플러그인의 비서용 스킬(agent_skills)과 묶음 파일을 검사한다. 플러그인마다 복사해 두지 않고 이 파일 하나를 쓴다.
// .mcp.json 의 entry 선언을 보고, 임시 디렉터리 두 곳에 빌드해 출력 목록과 바이트 재현성을 본 뒤 로컬 dist 와 비교한다.
//
// 사용법: 플러그인 root 에서 bun run ../core/bundle/plugin-check-bundle.ts [--no-env-file]
//   --no-env-file: .mcp.json 의 bun 인자가 entry 앞에 --no-env-file 을 두어야 한다(네이버 플러그인)
import { mkdtemp, rm, readFile, readdir } from "node:fs/promises";
import { tmpdir } from "node:os";
import { basename, join } from "node:path";
import { agentSkillProblems } from "./agent-skills.ts";
import { buildBundle, serverName } from "./plugin-build.ts";

export async function checkBundle(root: string, noEnvFile: boolean) {
  const problems = agentSkillProblems(root);
  if (problems.length > 0) throw new Error(problems.join("\n"));

  const name = await serverName(root);
  // 바로 아래 플러그인은 디렉터리 이름과 MCP 서버 이름이 같다.
  if (name !== basename(root)) throw new Error("INVALID_CONNECTOR_ENTRY");
  const filename = `${name}-mcp.js`;
  const mcp = JSON.parse(await readFile(join(root, ".mcp.json"), "utf8"));
  const server = mcp.mcpServers[name];
  const entry = `\${CLAUDE_PLUGIN_ROOT}/dist/${filename}`;
  if (
    server.command !== "bun" ||
    JSON.stringify(server.args) !==
      JSON.stringify(noEnvFile ? ["--no-env-file", entry] : [entry])
  )
    throw new Error("INVALID_CONNECTOR_ENTRY");

  const directory = await mkdtemp(join(tmpdir(), `${name}-bundle-`));
  try {
    const first = join(directory, "first");
    const second = join(directory, "second");
    await buildBundle(root, first);
    await buildBundle(root, second);
    for (const output of [first, second]) {
      if (JSON.stringify(await readdir(output)) !== JSON.stringify([filename]))
        throw new Error("BUNDLE_INVENTORY_MISMATCH");
    }
    const built = await readFile(join(first, filename));
    if (!built.equals(await readFile(join(second, filename))))
      throw new Error("CONNECTOR_BUILD_NOT_REPRODUCIBLE");
    if (!built.equals(await readFile(join(root, "dist", filename))))
      throw new Error("LOCAL_BUNDLE_MISMATCH");
  } finally {
    await rm(directory, { recursive: true, force: true });
  }
}

if (import.meta.main) {
  const args = process.argv.slice(2);
  if (args.some((arg) => arg !== "--no-env-file"))
    throw new Error("USAGE: plugin-check-bundle.ts [--no-env-file]");
  await checkBundle(process.cwd(), args.includes("--no-env-file"));
}
