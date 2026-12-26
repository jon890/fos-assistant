import { existsSync, readFileSync, statSync } from "node:fs";
import { createRequire } from "node:module";
import { dirname, join } from "node:path";
import ts from "../../node_modules/typescript/lib/typescript.js";

/**
 * 제품의 컴포넌트를 서버와 웹 빌드 없이 `page.addScriptTag` 로 띄울 스크립트 하나로 묶는다. 서버 없는 spec 이 쓴다.
 *
 * <p>저장소의 TypeScript 로 파일마다 바꾸고 `require` 로 잇기만 한다. 번들러를 새 의존성으로 들이지 않으려는 것이고, 제품 코드는 고치지 않는다.
 */

const WEB_DIR = join(import.meta.dirname, "../..");
/** `tsconfig.json` 의 `@/*` 와 같은 자리다. */
const ALIAS_ROOTS = ["src", "packages/shared/src"].map((path) =>
  join(WEB_DIR, path),
);
const ENDINGS = ["", ".ts", ".tsx", "/index.ts", "/index.tsx"];

function fileAt(base: string) {
  return ENDINGS.map((ending) => base + ending).find(
    (path) => existsSync(path) && statSync(path).isFile(),
  );
}

function resolveFrom(from: string, name: string) {
  const bases = name.startsWith("@/")
    ? ALIAS_ROOTS.map((root) => join(root, name.slice(2)))
    : name.startsWith(".")
      ? [join(dirname(from), name)]
      : [];
  for (const base of bases) {
    const found = fileAt(base);
    if (found) return found;
  }
  return createRequire(from).resolve(name);
}

function toCommonJs(path: string) {
  const source = readFileSync(path, "utf8").replaceAll(
    "process.env.NODE_ENV",
    '"production"',
  );
  if (!/\.(tsx?|mjs)$/.test(path) && !/^\s*(import|export)\b/m.test(source))
    return source;
  return ts.transpileModule(source, {
    fileName: path.replace(/\.m?js$/, ".ts"),
    compilerOptions: {
      module: ts.ModuleKind.CommonJS,
      target: ts.ScriptTarget.ES2022,
      jsx: ts.JsxEmit.ReactJSX,
      esModuleInterop: true,
    },
  }).outputText;
}

/** `entry` 를 돌리는 스크립트를 만든다. `replaced` 는 모듈 이름마다 대신 쓸 파일이다. */
export function bundleComponent(
  entry: string,
  replaced: Record<string, string> = {},
) {
  const modules = new Map<string, string>();
  const add = (path: string) => {
    if (modules.has(path)) return;
    modules.set(path, "");
    const links: Record<string, string> = {};
    const code = toCommonJs(path);
    for (const [, name] of code.matchAll(/\brequire\(["']([^"']+)["']\)/g)) {
      // 운영 모드에서는 부르지 않는다
      if (name.includes(".development")) continue;
      links[name] = replaced[name] ?? resolveFrom(path, name);
      add(links[name]);
    }
    modules.set(
      path,
      `[${JSON.stringify(links)}, function (module, exports, require) {${code}\n}]`,
    );
  };
  add(entry);
  const table = [...modules].map(
    ([path, body]) => `${JSON.stringify(path)}: ${body}`,
  );
  // Next.js 의 부품이 빌드 때 채워지는 `process.env` 값을 읽는다
  return `(() => {
    const process = { env: {} };
    const table = {${table.join(",\n")}};
    const loaded = {};
    const load = (path) => {
      if (loaded[path]) return loaded[path].exports;
      const module = (loaded[path] = { exports: {} });
      const [links, run] = table[path];
      run(module, module.exports, (name) => load(links[name]));
      return module.exports;
    };
    load(${JSON.stringify(entry)});
  })();`;
}
