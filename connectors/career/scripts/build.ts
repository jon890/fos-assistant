import { resolve } from "node:path";
import { buildBundle } from "../../core/bundle/plugin-build.ts";

const root = resolve(import.meta.dir, "..");

/** MCP 서버 하나는 다른 플러그인과 같은 공용 빌더로 만든다. */
const buildServerBundle = (outdir: string) => buildBundle(root, outdir);

/**
 * 로컬 실행기 번들이다. 면접과 공부 실행기를 하나로 묶어, plugin 만 설치한 곳에서
 * 저장소와 `bun install` 없이 실행하게 한다. 소스는 `connectors/career/runner/` 에 있다.
 */
export async function buildLocalBundle(outdir: string) {
  const runnerRoot = resolve(root, "runner");
  const result = await Bun.build({
    entrypoints: [resolve(runnerRoot, "plugin-local/main.ts")],
    target: "bun",
    format: "esm",
    minify: true,
    outdir,
    naming: "career-local.js",
    plugins: [
      {
        // 저장소 root 나 다른 패키지에 node_modules 가 있으면 그 아래 zod 가 따로 해석돼
        // 번들이 달라진다. 실행기 패키지(`connectors/career/runner`)의 zod 하나로 고정한다.
        name: "pin-zod-to-runner-package",
        setup(build) {
          build.onResolve({ filter: /^zod(\/.*)?$/ }, (args) => ({
            path: Bun.resolveSync(args.path, runnerRoot),
          }));
        },
      },
    ],
  });
  if (!result.success) throw new Error("CAREER_LOCAL_BUILD_FAILED");
  for (const output of result.outputs) {
    await Bun.write(
      output.path,
      (await output.text()).replace(/^[\t ]+$/gm, ""),
    );
  }
}

/**
 * 커넥터 묶음(`connectors/core/bundle/package.ts`)이 `dist/` 에 만들 파일과 그 빌드 함수다.
 * 묶음은 파일마다 두 번 빌드해 바이트를 비교하고 설치본에 함께 넣는다.
 */
export const distBuilds = {
  "career-mcp.js": buildServerBundle,
  "career-local.js": buildLocalBundle,
};

if (import.meta.main) {
  // 출력 위치를 인자로 받는다. 테스트는 임시 디렉터리를 넘겨 별도 프로세스에서 빌드한다.
  const outdir = resolve(
    process.argv[2] ?? resolve(import.meta.dir, "../dist"),
  );
  await buildServerBundle(outdir);
  await buildLocalBundle(outdir);
}
