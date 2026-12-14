import { readFile } from "node:fs/promises";
import ts from "../../node_modules/typescript/lib/typescript.js";

// 변환한 문자열만 공유한다. 요청 대역과 모듈 상태는 호출마다 새 VM에서 만든다.
const compiled = new Map<string, string>();

export async function compileRoute(file: URL): Promise<string> {
  const cached = compiled.get(file.href);
  if (cached !== undefined) return cached;
  const source = await readFile(file, "utf8");
  const code = ts.transpileModule(source, {
    compilerOptions: {
      module: ts.ModuleKind.CommonJS,
      target: ts.ScriptTarget.ES2022,
    },
  }).outputText;
  compiled.set(file.href, code);
  return code;
}
