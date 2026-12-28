// 커넥터 배포 묶음 안의 MCP 실행 파일만으로 서버가 뜨는지 본다.
// 묶음의 플러그인마다 설치 선언 다섯 가지가 있는지 보고, 저장소 밖 임시 폴더에 그 플러그인만 복사해
// `.mcp.json` 의 실행 선언 그대로 띄운 뒤 initialize 와 tools/list 를 주고받는다.
// 쓰임: bun scripts/ci/release/check-connector-bundle-servers.ts <묶음 디렉터리>
import { spawn } from "node:child_process";
import { cp, mkdtemp, readFile, rm, stat } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";

const TIMEOUT_MS = 20_000;

type Manifest = {
  connectors: Record<
    string,
    { entry: string | null; files: Record<string, string> }
  >;
};

type Answer = {
  id?: number;
  result?: { tools?: { name: string }[] };
  error?: unknown;
};

function fail(message: string): never {
  throw new Error(message);
}

async function exists(file: string) {
  return stat(file).then(
    () => true,
    () => false,
  );
}

// 줄 단위 JSON-RPC 로 요청을 보내고 id 가 같은 응답을 기다린다.
async function listTools(
  command: string,
  args: string[],
  cwd: string,
  env: Record<string, string>,
) {
  const child = spawn(command, args, {
    cwd,
    env,
    stdio: ["pipe", "pipe", "pipe"],
  });
  let stdout = "";
  let stderr = "";
  const waiting = new Map<number, (message: Answer) => void>();
  child.stdout.setEncoding("utf8").on("data", (chunk: string) => {
    stdout += chunk;
    let index: number;
    while ((index = stdout.indexOf("\n")) >= 0) {
      const line = stdout.slice(0, index).trim();
      stdout = stdout.slice(index + 1);
      if (!line) continue;
      const message: Answer = JSON.parse(line);
      if (message.id !== undefined) waiting.get(message.id)?.(message);
    }
  });
  child.stderr.setEncoding("utf8").on("data", (chunk: string) => {
    stderr += chunk;
  });
  const exited = new Promise<never>((_, reject) =>
    child.on("exit", (code) =>
      reject(new Error(`서버가 끝났다(code ${code}): ${stderr.trim()}`)),
    ),
  );
  function request(id: number, method: string, params: object) {
    const answer = new Promise<Answer>((resolve) => waiting.set(id, resolve));
    child.stdin.write(
      JSON.stringify({ jsonrpc: "2.0", id, method, params }) + "\n",
    );
    return answer;
  }
  let timer: ReturnType<typeof setTimeout> | undefined;
  const timeout = new Promise<never>((_, reject) => {
    timer = setTimeout(
      () => reject(new Error(`${TIMEOUT_MS}ms 안에 답하지 않았다`)),
      TIMEOUT_MS,
    );
  });
  try {
    return await Promise.race([
      (async () => {
        const init = await request(1, "initialize", {
          protocolVersion: "2025-06-18",
          capabilities: {},
          clientInfo: { name: "connector-bundle-check", version: "1.0.0" },
        });
        if (!init.result)
          fail(`initialize 실패: ${JSON.stringify(init.error)}`);
        child.stdin.write(
          JSON.stringify({
            jsonrpc: "2.0",
            method: "notifications/initialized",
          }) + "\n",
        );
        const tools = await request(2, "tools/list", {});
        if (!tools.result?.tools)
          fail(`tools/list 실패: ${JSON.stringify(tools.error)}`);
        return tools.result.tools.map((tool) => tool.name).sort();
      })(),
      exited,
      timeout,
    ]);
  } finally {
    clearTimeout(timer);
    child.kill();
  }
}

async function check(bundle: string, id: string, entry: string | null) {
  const installed = join(bundle, "hermes/connectors", id);
  for (const name of [
    ".mcp.json",
    ".claude-plugin/plugin.json",
    "assistant.json",
    ...(entry === null ? [] : [entry]),
  ])
    if (!(await exists(join(installed, name))))
      fail(`${id}: ${name} 이 묶음에 없다`);
  const metadata = JSON.parse(
    await readFile(join(installed, "assistant.json"), "utf8"),
  );
  if (
    metadata.agent_skills?.path &&
    !(await exists(join(installed, metadata.agent_skills.path)))
  )
    fail(`${id}: ${metadata.agent_skills.path} 가 묶음에 없다`);
  // 원격 플러그인은 띄울 서버가 없다. 남의 서버에는 CI 가 접속하지 않는다.
  if (entry === null) {
    console.log(`${id}: 원격 서버라 띄우지 않고 설치 선언만 확인했다`);
    return;
  }
  // 저장소의 node_modules 를 찾지 못하는 곳에서 띄운다.
  const work = await mkdtemp(join(tmpdir(), "connector-bundle-server-"));
  try {
    const root = join(work, id);
    await cp(installed, root, { recursive: true });
    const mcp = JSON.parse(await readFile(join(root, ".mcp.json"), "utf8"));
    const [server] = Object.values(mcp.mcpServers) as {
      command: string;
      args: string[];
    }[];
    const args = server.args.map((arg) =>
      arg.replace("${CLAUDE_PLUGIN_ROOT}", root),
    );
    // 플러그인은 값 없이 떠서 도구 목록을 낸다(connectors/README.md). 칸 값을 주지 않는다.
    const env = { PATH: process.env.PATH ?? "", HOME: work };
    const tools = await listTools(server.command, args, work, env);
    const declared = Object.keys(metadata.tools ?? {}).sort();
    if (
      metadata.default_tool_policy !== "ask" &&
      JSON.stringify(tools) !== JSON.stringify(declared)
    )
      fail(
        `${id}: 서버 도구 ${tools.join(",")} 와 선언 ${declared.join(",")} 이 다르다`,
      );
    console.log(
      `${id}: 묶음 안 ${entry} 로 서버가 떴고 도구 ${tools.length}개를 냈다`,
    );
  } finally {
    await rm(work, { recursive: true, force: true });
  }
}

const [bundle, ...extra] = process.argv.slice(2);
if (!bundle || extra.length > 0)
  fail("USAGE: check-connector-bundle-servers.ts <묶음 디렉터리>");
const manifest: Manifest = JSON.parse(
  await readFile(join(bundle, "manifest.json"), "utf8"),
);
for (const [id, connector] of Object.entries(manifest.connectors))
  await check(bundle, id, connector.entry);
