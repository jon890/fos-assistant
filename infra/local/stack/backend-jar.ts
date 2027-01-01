// Control Plane 실행 묶음(jar)을 만들고 지난 것을 치운다.
import { spawnSync } from "node:child_process";
import {
  copyFileSync,
  existsSync,
  mkdirSync,
  readdirSync,
  renameSync,
  rmSync,
} from "node:fs";
import { basename, join } from "node:path";

import {
  type GradleInvocation,
  JavaNotFoundError,
  type JavaSearch,
  gradleInvocation,
} from "../../../scripts/lib/gradle-java.ts";
import { CONTAINER_PREFIX } from "../shared/config.ts";
import { withBuildLock } from "./locks.ts";
import { PATHS, ROOT } from "./paths.ts";
import { StackError, longRun, sh } from "./process.ts";

type BackendJarBuild = { sourceTag: string; sourceCommit: string };

/** 커밋하지 않은 변경이 있으면 빌드 원본을 한 커밋으로 나타낼 수 없다. 그때는 판별할 수 없는 값으로 둔다. */
function backendJarSourceCommit(root = ROOT): string {
  const commit = sh("git", ["rev-parse", "HEAD"], root);
  const changes = sh(
    "git",
    [
      "status",
      "--porcelain=v1",
      "--untracked-files=normal",
      "--ignore-submodules=none",
    ],
    root,
  );
  return changes === "" ? commit : "";
}

/** 내용이 같아도 다른 커밋의 jar 나 전에 커밋 값을 넣지 않은 jar 를 다시 쓰지 않는다. */
export function backendJarBuild(
  contentTag: string,
  root = ROOT,
): BackendJarBuild {
  const sourceCommit = backendJarSourceCommit(root);
  return {
    sourceTag: `${contentTag}-${sourceCommit || "unknown"}`,
    sourceCommit,
  };
}

/** 저장소의 Java 로 bootJar 를 만드는 호출이다. 그 Java 가 없으면 Gradle 을 부르지 않고 안내하며 멈춘다. */
export function backendJarGradle(
  sourceCommit: string,
  search?: JavaSearch,
): GradleInvocation {
  try {
    return gradleInvocation(
      ROOT,
      ["--quiet", ":app:bootJar", `-PsourceCommit=${sourceCommit}`],
      search,
    );
  } catch (error) {
    if (!(error instanceof JavaNotFoundError)) throw error;
    throw new StackError(error.message);
  }
}

/**
 * Control Plane 실행 묶음(bootJar)을 원본 내용 값의 이름으로 데이터 자리에 둔다. 그 이름이 이미 있으면 빌드하지 않는다.
 * 도는 JVM 이 연 jar 를 덮어쓰면 클래스를 읽지 못해 요청이 멈춘다(실측). 그래서 새 이름으로 두고 컨테이너를 바꾼다.
 */
export function buildBackendJar(build: BackendJarBuild): void {
  const target = join(PATHS.backend, `app-${build.sourceTag}.jar`);
  if (existsSync(target)) return;
  const gradle = backendJarGradle(build.sourceCommit);
  const checkSource = () => {
    if (build.sourceCommit && backendJarSourceCommit() !== build.sourceCommit)
      throw new StackError(
        "Control Plane 빌드의 원본 커밋이 바뀌었다. 다시 up 한다",
      );
  };
  withBuildLock("build-backend", () => {
    checkSource();
    longRun(
      "build-backend",
      gradle.command,
      gradle.args,
      join(ROOT, "backend"),
      gradle.env,
    );
    checkSource();
  });
  const libs = join(ROOT, "backend/app/build/libs");
  const jar = readdirSync(libs).find(
    (name) => name.endsWith(".jar") && !name.endsWith("-plain.jar"),
  );
  if (!jar) throw new StackError("backend/app/build/libs 에 실행 jar 가 없다");
  mkdirSync(PATHS.backend, { recursive: true });
  copyFileSync(join(libs, jar), `${target}.tmp`);
  renameSync(`${target}.tmp`, target);
  // 지난 jar 는 지우되 이 슬롯의 도는 backend 가 쓰는 jar 는 남긴다.
  // 그 컨테이너가 이번 up 에서 바뀌지 않으면(다른 워크트리가 띄운 backend, Hermes 만 다시 만드는 up) 재시작할 때 그 jar 를 다시 연다(실측)
  for (const old of staleJars(readdirSync(PATHS.backend), [
    target,
    runningBackendJar(),
  ]))
    rmSync(join(PATHS.backend, old));
}

/** 지워도 되는 지난 jar 이름이다. keep 은 남길 jar 의 경로나 이름이다(컨테이너 안 경로여도 파일 이름으로 맞춘다). */
export function staleJars(
  names: string[],
  keep: (string | undefined)[],
): string[] {
  const kept = new Set(keep.filter(Boolean).map((k) => basename(k as string)));
  return names.filter((name) => name.endsWith(".jar") && !kept.has(name));
}

/** 이 슬롯의 backend 컨테이너가 실행하는 jar 의 컨테이너 안 경로다. 컨테이너가 없으면 undefined 다. */
function runningBackendJar(): string | undefined {
  const result = spawnSync(
    "docker",
    ["inspect", "-f", "{{json .Config.Cmd}}", `${CONTAINER_PREFIX}backend`],
    { encoding: "utf-8" },
  );
  if (result.status !== 0) return undefined;
  const cmd = JSON.parse(result.stdout) as string[] | null;
  return cmd?.find((arg) => arg.endsWith(".jar"));
}

/** 이 up 이 backend 컨테이너를 만들거나 바꿀 수 있는지다. web 은 backend 에 기대므로 backend 도 맞춘다. */
export function upTouchesBackend(services: string[]): boolean {
  return (
    services.length === 0 ||
    services.includes("backend") ||
    services.includes("web")
  );
}
