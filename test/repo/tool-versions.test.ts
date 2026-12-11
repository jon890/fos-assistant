import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";

/**
 * 개발 도구 버전은 저장소 root 의 .tool-versions 한곳이 정한다.
 * mise 와 asdf 가 이 파일로 로컬 버전을 맞추고, CI 의 setup action 도 같은 파일을 읽는다.
 * 파일이 읽지 못하는 선언(packageManager, engines, Gradle 의 Java 버전, Dockerfile 의 이미지 태그,
 * 묶음 빌드의 Bun 상수)은 여기서 값이 같은지 본다.
 */
const ROOT = join(import.meta.dirname, "../..");
const read = (file: string) => readFileSync(join(ROOT, file), "utf8");

function toolVersions(): Map<string, string> {
  const tools = new Map<string, string>();
  for (const line of read(".tool-versions").split("\n")) {
    const [name, version, ...rest] = line
      .replace(/#.*/, "")
      .trim()
      .split(/\s+/);
    if (!name) continue;
    assert.ok(
      version && rest.length === 0,
      `.tool-versions 의 ${name} 는 정확한 버전 하나만 둔다: ${line}`,
    );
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
const javaMajor = () => /^temurin-(\d+)\./.exec(tool("java"))?.[1];
const matches = (file: string, pattern: RegExp) => {
  const found = [...read(file).matchAll(pattern)];
  assert.ok(found.length > 0, `${file} 에서 ${pattern} 을 찾지 못했다`);
  return found;
};

test(".tool-versions 는 정해진 도구를 정확한 버전으로 둔다", () => {
  assert.deepEqual([...tools.keys()].sort(), [
    "bun",
    "java",
    "nodejs",
    "pnpm",
    "python",
  ]);
  for (const name of ["nodejs", "pnpm", "bun"])
    assert.match(tool(name), /^\d+\.\d+\.\d+$/, name);
  // Python 은 Hermes 이미지가 정하는 메이저.마이너만 둔다. 패치까지 고정하면 로컬의 mise 가 패키지 없는 새 인터프리터로 바꿔
  // Hermes 테스트가 의존성을 찾지 못한다. setup-python 은 이 값의 최신 패치를 쓴다.
  assert.match(tool("python"), /^\d+\.\d+$/, "python");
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
  assert.ok(
    major > low || (major === low && minor >= lowMinor),
    `nodejs ${tool("nodejs")} 가 ${pkg.engines.node} 보다 낮다`,
  );
  assert.ok(
    major < high,
    `nodejs ${tool("nodejs")} 가 ${pkg.engines.node} 를 넘는다`,
  );
});

test("backend 의 Java 버전이 .tool-versions 의 java 메이저와 같다", () => {
  const declared = matches(
    "backend/build.gradle.kts",
    /JavaVersion\.VERSION_(\d+)|JavaLanguageVersion\.of\((\d+)\)|options\.release\s*=\s*(\d+)/g,
  );
  for (const match of declared)
    assert.equal(match[1] ?? match[2] ?? match[3], javaMajor(), match[0]);
});

test("backend 이미지의 JDK 메이저와 Gradle 이 .tool-versions 와 wrapper 에 맞는다", () => {
  const wrapper = /gradle-(\d+\.\d+)(?:\.\d+)?-bin\.zip/.exec(
    read("backend/gradle/wrapper/gradle-wrapper.properties"),
  )?.[1];
  assert.ok(
    wrapper,
    "gradle-wrapper.properties 에서 Gradle 버전을 찾지 못했다",
  );
  for (const [line, gradle, jdk] of matches(
    "backend/Dockerfile",
    /^FROM gradle:(\d+\.\d+)-jdk(\d+)\S*/gm,
  )) {
    assert.equal(gradle, wrapper, line);
    assert.equal(jdk, javaMajor(), line);
  }
  for (const [line, jre] of matches(
    "backend/Dockerfile",
    /^FROM eclipse-temurin:(\d+)\S*/gm,
  ))
    assert.equal(jre, javaMajor(), line);
});

test("web 이미지의 Node 와 pnpm 이 .tool-versions 와 같다", () => {
  for (const [line, node] of matches(
    "web/Dockerfile",
    /^FROM node:([^-\s]+)\S*/gm,
  ))
    assert.equal(node, tool("nodejs"), line);
  for (const [line, pnpm] of matches("web/Dockerfile", /pnpm@(\S+)/g))
    assert.equal(pnpm, tool("pnpm"), line);
});

test("플러그인 묶음 빌드와 검사 이미지의 Bun 이 .tool-versions 와 같다", () => {
  const [[line, constant]] = matches(
    "connectors/package.ts",
    /^export const BUN_VERSION = "([^"]+)";$/gm,
  );
  assert.equal(constant, tool("bun"), line);
  for (const file of [
    "connectors/Dockerfile",
    "connectors/naver-blog/scripts/test.Dockerfile",
  ]) {
    for (const [from, bun] of matches(file, /^FROM oven\/bun:([^-@\s]+)\S*/gm))
      assert.equal(bun, tool("bun"), `${file}: ${from}`);
  }
});

// 플러그인의 실행 하한은 운영 Hermes 이미지의 Bun 에 맞추는 값이라 빌드 버전과 따로 둔다. 빌드 버전보다 높을 수만 없다.
test("플러그인의 실행 하한 Bun 은 .tool-versions 의 bun 이하다", () => {
  const pinned = numbers(tool("bun"));
  const files = [
    "connectors/gmail/src/constants.ts",
    "connectors/tossinvest/src/constants.ts",
    "connectors/naver-blog/src/server.ts",
  ];
  for (const file of files) {
    for (const [line, ...parts] of matches(
      file,
      /MINIMUM_BUN_VERSION = \[(\d+), (\d+), (\d+)\]/g,
    )) {
      const minimum = parts.slice(0, 3).map(Number);
      const index = minimum.findIndex((part, at) => part !== pinned[at]);
      assert.ok(
        index === -1 || minimum[index]! < pinned[index]!,
        `${file}: ${line} 가 bun ${tool("bun")} 보다 높다`,
      );
    }
  }
});

test("워크플로의 setup action 은 버전 숫자를 직접 적지 않고 .tool-versions 를 읽는다", () => {
  const dir = join(ROOT, ".github/workflows");
  const pinned: string[] = [];
  for (const file of readdirSync(dir).filter((name) => /\.ya?ml$/.test(name))) {
    readFileSync(join(dir, file), "utf8")
      .split("\n")
      .forEach((line, index) => {
        // pnpm/action-setup 의 version 은 packageManager 를 읽으므로 두지 않는다.
        if (
          /^\s*(java-version|node-version|bun-version|python-version|version):/.test(
            line,
          )
        )
          pinned.push(`${file}:${index + 1}: ${line.trim()}`);
      });
  }
  assert.deepEqual(pinned, []);
});
