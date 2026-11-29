import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";

/**
 * 개발 도구 버전은 저장소 root 의 .tool-versions 한곳이 정한다.
 * mise 와 asdf 가 이 파일로 로컬 버전을 맞추고, CI 의 setup action 도 같은 파일을 읽는다.
 * 파일이 읽지 못하는 선언(packageManager, engines, Gradle 의 Java 버전)은 여기서 값이 같은지 본다.
 */
const ROOT = join(import.meta.dirname, "../..");
const read = (file: string) => readFileSync(join(ROOT, file), "utf8");

function toolVersions(): Map<string, string> {
  const tools = new Map<string, string>();
  for (const line of read(".tool-versions").split("\n")) {
    const [name, version, ...rest] = line.replace(/#.*/, "").trim().split(/\s+/);
    if (!name) continue;
    assert.ok(version && rest.length === 0, `.tool-versions 의 ${name} 는 정확한 버전 하나만 둔다: ${line}`);
    tools.set(name, version);
  }
  return tools;
}

const tools = toolVersions();
const tool = (name: string) => {
  const version = tools.get(name);
  assert.ok(version, `.tool-versions 에 ${name} 가 없다`);
  return version;
};
const numbers = (version: string) => version.split(".").map(Number);

test(".tool-versions 는 네 도구를 정확한 버전으로 둔다", () => {
  assert.deepEqual([...tools.keys()].sort(), ["bun", "java", "nodejs", "pnpm"]);
  for (const name of ["nodejs", "pnpm", "bun"]) assert.match(tool(name), /^\d+\.\d+\.\d+$/, name);
  // CI 의 setup-java 가 접두어를 배포판으로 읽는다. 워크플로의 distribution 과 같은 temurin 을 쓴다.
  assert.match(tool("java"), /^temurin-\d+\.\d+\.\d+/);
});

test("web/package.json 의 pnpm 과 Node 범위가 .tool-versions 와 맞는다", () => {
  const pkg = JSON.parse(read("web/package.json"));
  assert.equal(pkg.packageManager, `pnpm@${tool("pnpm")}`);

  const range = /^>=(\d+)\.(\d+)\s+<(\d+)$/.exec(pkg.engines.node);
  assert.ok(range, `engines.node 형식이 바뀌었다: ${pkg.engines.node}`);
  const [major, minor] = numbers(tool("nodejs"));
  const [low, lowMinor, high] = range.slice(1).map(Number);
  assert.ok(major > low || (major === low && minor >= lowMinor), `nodejs ${tool("nodejs")} 가 ${pkg.engines.node} 보다 낮다`);
  assert.ok(major < high, `nodejs ${tool("nodejs")} 가 ${pkg.engines.node} 를 넘는다`);
});

test("backend 의 Java 버전이 .tool-versions 의 java 메이저와 같다", () => {
  const javaMajor = /^temurin-(\d+)\./.exec(tool("java"))?.[1];
  const declared = [...read("backend/build.gradle.kts").matchAll(/JavaVersion\.VERSION_(\d+)|JavaLanguageVersion\.of\((\d+)\)/g)];
  assert.ok(declared.length > 0, "backend/build.gradle.kts 에서 Java 버전 선언을 찾지 못했다");
  for (const match of declared) assert.equal(match[1] ?? match[2], javaMajor, match[0]);
});

test("워크플로의 setup action 은 버전 숫자를 직접 적지 않고 .tool-versions 를 읽는다", () => {
  const dir = join(ROOT, ".github/workflows");
  const pinned: string[] = [];
  for (const file of readdirSync(dir).filter((name) => /\.ya?ml$/.test(name))) {
    readFileSync(join(dir, file), "utf8")
      .split("\n")
      .forEach((line, index) => {
        // pnpm/action-setup 의 version 은 packageManager 를 읽으므로 두지 않는다.
        if (/^\s*(java-version|node-version|bun-version|version):/.test(line)) pinned.push(`${file}:${index + 1}: ${line.trim()}`);
      });
  }
  assert.deepEqual(pinned, []);
});
