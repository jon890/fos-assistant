// 저장소 스크립트가 `./gradlew` 를 부를 때 쓰는 Java 를 한곳에서 찾는다.
//
// 사용자 전역 Gradle 설정이 다른 Java 를 `org.gradle.java.home` 으로 고정하면 `JAVA_HOME` 이 맞아도 그 값이 이긴다.
// 명령 줄의 `-Dorg.gradle.java.home` 은 전역 설정보다 우선하므로 `.tool-versions` 의 Java 를 그렇게 넘긴다.
// 전역 설정 파일은 읽지도 고치지도 않는다.
import { existsSync, readdirSync, readFileSync, realpathSync } from "node:fs";
import { homedir } from "node:os";
import { delimiter, dirname, join } from "node:path";

/** 필요한 Java 를 찾지 못했다. message 는 필요한 버전과 설치 방법을 담는다. */
export class JavaNotFoundError extends Error {}

export type JavaSearch = {
  env?: NodeJS.ProcessEnv;
  homeDir?: string;
  /** JDK 가 바로 아래에 놓이는 운영체제 디렉터리들이다. */
  systemDirs?: string[];
};

export type GradleInvocation = {
  command: string;
  args: string[];
  env: NodeJS.ProcessEnv;
};

const SYSTEM_DIRS = [
  "/usr/lib/jvm",
  "/Library/Java/JavaVirtualMachines",
  "/opt/homebrew/opt",
  "/usr/local/opt",
];

function requiredJava(root: string): { version: string; major: string } {
  const text = readFileSync(join(root, ".tool-versions"), "utf8");
  const version = /^java\s+(\S+)/m.exec(text)?.[1];
  const major = version && /^(?:[a-z]+-)?(\d+)/.exec(version)?.[1];
  if (!version || !major)
    throw new JavaNotFoundError(".tool-versions 에서 java 버전을 읽지 못했다.");
  return { version, major };
}

/** 메이저가 같은 JDK 면 그 home 을 돌려준다. macOS 의 `Contents/Home` 배치도 본다. */
function jdkHome(candidate: string, major: string): string | undefined {
  const layouts = [
    candidate,
    join(candidate, "Contents/Home"),
    // Homebrew openjdk
    join(candidate, "libexec/openjdk.jdk/Contents/Home"),
  ];
  return layouts.find((home) => {
    if (!existsSync(join(home, "bin/javac"))) return false;
    try {
      const release = readFileSync(join(home, "release"), "utf8");
      return /^JAVA_VERSION="(\d+)/m.exec(release)?.[1] === major;
    } catch {
      return false;
    }
  });
}

function children(directory: string): string[] {
  try {
    return readdirSync(directory)
      .sort()
      .map((name) => join(directory, name));
  } catch {
    return [];
  }
}

/** PATH 의 `java` 가 링크면 실제 JDK 를 따라간다. */
function fromPath(path: string): string[] {
  return path.split(delimiter).flatMap((directory) => {
    try {
      return [dirname(dirname(realpathSync(join(directory, "java"))))];
    } catch {
      return [];
    }
  });
}

/**
 * `.tool-versions` 의 java 메이저와 같은 JDK home 을 찾는다.
 * `JAVA_HOME` 이 맞으면 그것을 쓰고, 그다음 mise 와 asdf 설치, PATH, 운영체제의 JDK 자리 순으로 본다.
 */
export function findJavaHome(root: string, search: JavaSearch = {}): string {
  const env = search.env ?? process.env;
  const home = search.homeDir ?? homedir();
  const { version, major } = requiredJava(root);
  const managers = [
    join(env.MISE_DATA_DIR || join(home, ".local/share/mise"), "installs/java"),
    join(env.ASDF_DATA_DIR || join(home, ".asdf"), "installs/java"),
  ];
  const candidates = [
    ...(env.JAVA_HOME ? [env.JAVA_HOME] : []),
    ...managers.map((directory) => join(directory, version)),
    ...managers.flatMap(children),
    ...fromPath(env.PATH ?? ""),
    ...(search.systemDirs ?? SYSTEM_DIRS).flatMap(children),
  ];
  for (const candidate of candidates) {
    const found = jdkHome(candidate, major);
    if (found) return found;
  }
  throw new JavaNotFoundError(
    [
      `Java ${major} JDK 를 찾지 못했다. 저장소의 .tool-versions 는 java ${version} 을 정한다.`,
      "저장소 root 에서 `mise install`(또는 `asdf install`)로 설치하거나, " +
        `Java ${major} JDK 경로를 JAVA_HOME 에 주고 다시 실행한다.`,
    ].join("\n"),
  );
}

/** 저장소의 Java 로 도는 `./gradlew` 호출이다. 작업 디렉터리는 부르는 쪽이 backend 로 준다. */
export function gradleInvocation(
  root: string,
  args: string[],
  search: JavaSearch = {},
): GradleInvocation {
  const javaHome = findJavaHome(root, search);
  return {
    command: "./gradlew",
    args: [`-Dorg.gradle.java.home=${javaHome}`, ...args],
    env: { ...(search.env ?? process.env), JAVA_HOME: javaHome },
  };
}
