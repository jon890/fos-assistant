import assert from "node:assert/strict";
import {
  mkdirSync,
  mkdtempSync,
  rmSync,
  symlinkSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import { gradleInvocation, JavaNotFoundError } from "./gradle-java.ts";

const VERSION = "temurin-25.0.5.1+2.0.LTS";

function fixture() {
  const root = mkdtempSync(join(tmpdir(), "fos-gradle-java-"));
  writeFileSync(join(root, ".tool-versions"), `java ${VERSION}\n`);
  function jdk(name: string, version: string): string {
    const home = join(root, name);
    mkdirSync(join(home, "bin"), { recursive: true });
    writeFileSync(join(home, "bin/java"), "");
    writeFileSync(join(home, "bin/javac"), "");
    writeFileSync(join(home, "release"), `JAVA_VERSION="${version}"\n`);
    return home;
  }
  // 이 머신에 설치된 JDK 를 보지 않도록 찾는 자리를 모두 fixture 안으로 준다.
  const search = (env: NodeJS.ProcessEnv = {}) => ({
    env: { PATH: "", ...env },
    homeDir: join(root, "home"),
    systemDirs: [join(root, "system")],
  });
  return {
    root,
    jdk,
    search,
    close: () => rmSync(root, { recursive: true, force: true }),
  };
}

test("JAVA_HOME 이 저장소의 Java 면 그것을 Gradle 에 넘긴다", () => {
  const f = fixture();
  try {
    const home = f.jdk("mine", "25.0.1");
    f.jdk("system/other", "25.0.5");
    const call = gradleInvocation(
      f.root,
      ["test"],
      f.search({ JAVA_HOME: home }),
    );
    assert.equal(call.command, "./gradlew");
    assert.deepEqual(call.args, [`-Dorg.gradle.java.home=${home}`, "test"]);
    assert.equal(call.env.JAVA_HOME, home);
  } finally {
    f.close();
  }
});

test("JAVA_HOME 이 다른 메이저면 mise 가 설치한 저장소의 Java 를 넘긴다", () => {
  const f = fixture();
  try {
    const old = f.jdk("java21", "21.0.4");
    const home = f.jdk(
      `home/.local/share/mise/installs/java/${VERSION}`,
      "25.0.5",
    );
    const call = gradleInvocation(
      f.root,
      ["test"],
      f.search({ JAVA_HOME: old }),
    );
    assert.equal(call.args[0], `-Dorg.gradle.java.home=${home}`);
    assert.equal(call.env.JAVA_HOME, home);
  } finally {
    f.close();
  }
});

test("PATH 의 java 링크와 macOS 의 Contents/Home 배치에서도 JDK 를 찾는다", () => {
  const f = fixture();
  try {
    const linked = f.jdk("linked", "25");
    const bin = join(f.root, "bin");
    mkdirSync(bin);
    symlinkSync(join(linked, "bin/java"), join(bin, "java"));
    assert.match(
      gradleInvocation(f.root, [], f.search({ PATH: bin })).args[0],
      /linked$/,
    );

    const bundled = f.jdk("system/temurin-25.jdk/Contents/Home", "25.0.5");
    assert.equal(
      gradleInvocation(f.root, [], f.search()).env.JAVA_HOME,
      bundled,
    );
  } finally {
    f.close();
  }
});

test("맞는 Java 가 없으면 Gradle 호출을 만들지 않고 버전과 설치 방법을 알린다", () => {
  const f = fixture();
  try {
    const old = f.jdk("java21", "21.0.4");
    assert.throws(
      () => gradleInvocation(f.root, ["test"], f.search({ JAVA_HOME: old })),
      (error) =>
        error instanceof JavaNotFoundError &&
        error.message.includes("Java 25") &&
        error.message.includes(VERSION) &&
        error.message.includes("mise install"),
    );
  } finally {
    f.close();
  }
});
