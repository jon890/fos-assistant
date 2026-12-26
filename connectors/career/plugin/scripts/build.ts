import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

/** MCP 서버를 의존성까지 묶은 실행 파일 하나로 빌드한다. 설치본은 `bun install` 없이 이 파일만 실행한다. */
export async function buildBundle(outdir: string) {
  const root = resolve(dirname(fileURLToPath(import.meta.url)), "..");
  const result = await Bun.build({
    entrypoints: [resolve(root, "src/server.ts")],
    target: "bun",
    format: "esm",
    minify: true,
    outdir,
    naming: "career-mcp.js",
  });
  if (!result.success) throw new Error("CAREER_BUILD_FAILED");
  // Zod 가 만든 함수 소스에 공백만 있는 줄이 남는다. 빌드 결과를 비교하기 쉽게 그 줄을 비운다.
  for (const output of result.outputs) {
    await Bun.write(
      output.path,
      (await output.text()).replace(/^[\t ]+$/gm, ""),
    );
  }
}

/**
 * 로컬 실행기 번들이다. 면접과 공부 실행기를 하나로 묶어, plugin 만 설치한 곳에서
 * 저장소와 `bun install` 없이 실행하게 한다. 소스는 `connectors/career/scripts/` 에 있다.
 */
export async function buildLocalBundle(outdir: string) {
  const root = resolve(dirname(fileURLToPath(import.meta.url)), "..");
  const scriptsRoot = resolve(root, "../scripts");
  const result = await Bun.build({
    entrypoints: [resolve(scriptsRoot, "plugin-local/main.ts")],
    target: "bun",
    format: "esm",
    minify: true,
    outdir,
    naming: "career-local.js",
    plugins: [
      {
        // 저장소 root 나 다른 패키지에 node_modules 가 있으면 그 아래 zod 가 따로 해석돼
        // 번들이 달라진다. 실행기 패키지(`connectors/career/scripts`)의 zod 하나로 고정한다.
        name: "pin-zod-to-scripts-package",
        setup(build) {
          build.onResolve({ filter: /^zod(\/.*)?$/ }, (args) => ({
            path: Bun.resolveSync(args.path, scriptsRoot),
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
  "career-mcp.js": buildBundle,
  "career-local.js": buildLocalBundle,
};

if (import.meta.main) {
  // 출력 위치를 인자로 받는다. 테스트는 임시 디렉터리를 넘겨 별도 프로세스에서 빌드한다.
  const outdir = resolve(
    process.argv[2] ?? resolve(import.meta.dir, "../dist"),
  );
  await buildBundle(outdir);
  await buildLocalBundle(outdir);
}
