import assert from "node:assert/strict";
import { readdir, readFile } from "node:fs/promises";
import { join } from "node:path";
import test from "node:test";

const WEB_ROOT = join(import.meta.dirname, "../..");
const SCAN_ROOTS = ["src", "packages"];
const ALLOWED = join("src", "lib", "control-plane.ts");

/** 주석 속 이름은 호출이 아니다. */
function stripComments(source: string): string {
  return source
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/(^|[^:])\/\/.*$/gm, "$1");
}

/** 생성물과 의존성 폴더는 계약 호출이 아니다. */
function skipDirectory(name: string): boolean {
  return name === "node_modules" || name === "build" || name === "generated";
}

async function typescriptFiles(dir: string): Promise<string[]> {
  const entries = await readdir(dir, { withFileTypes: true });
  const found: string[] = [];
  for (const entry of entries) {
    if (skipDirectory(entry.name)) continue;
    const entryPath = join(dir, entry.name);
    if (entry.isDirectory()) found.push(...(await typescriptFiles(entryPath)));
    else if (entry.name.endsWith(".ts") || entry.name.endsWith(".tsx"))
      found.push(entryPath);
  }
  return found;
}

test("웹의 Control Plane JSON 호출은 callContract 만 쓰고 callControlPlane 을 import 하거나 부르지 않는다", async () => {
  const hits: string[] = [];
  for (const root of SCAN_ROOTS) {
    for (const file of await typescriptFiles(join(WEB_ROOT, root))) {
      const relative = file.slice(WEB_ROOT.length + 1);
      if (relative === ALLOWED) continue;
      const source = await readFile(file, "utf8");
      // 직접 호출뿐 아니라 import 해 별칭으로 부르거나 함수 값으로 넘기는 것도 막는다.
      if (/\bcallControlPlane\b/.test(stripComments(source)))
        hits.push(relative);
    }
  }
  assert.deepEqual(hits, []);
});
