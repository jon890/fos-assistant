// 떠 있는 컨테이너와 그것이 어느 슬롯의 것인지를 Docker 에 묻는다.
import { spawnSync } from "node:child_process";

import { type Inspected } from "../verify/reset-user.ts";
import { sh } from "./process.ts";

const LANGFUSE_PROJECT = "fos-local-langfuse";

/**
 * 컨테이너의 슬롯 프로젝트다. 브라우저와 실행 공간은 이미지에서 기본 슬롯의 프로젝트 라벨을 물려받아,
 * compose 가 띄운 컨테이너에만 붙는 번호 라벨이 있을 때만 슬롯으로 본다.
 */
export function slotProject(project = "", number = ""): string | undefined {
  return number !== "" &&
    isLocalProject(project) &&
    project !== LANGFUSE_PROJECT
    ? project
    : undefined;
}

/** 떠 있는 컨테이너마다 ID, 이름, compose 프로젝트, compose 번호를 탭으로 나눈 줄이다. */
export function dockerPs(): string {
  return sh("docker", [
    "ps",
    "--format",
    '{{.ID}}\t{{.Names}}\t{{.Label "com.docker.compose.project"}}\t{{.Label "com.docker.compose.container-number"}}',
  ]);
}

export function tabRows(text: string): string[][] {
  return text
    .split("\n")
    .filter(Boolean)
    .map((line) => line.split("\t"));
}

export function runningProjects(): Set<string> {
  return new Set(
    tabRows(dockerPs())
      .map(([, , project, number]) => slotProject(project, number))
      .filter((project) => project !== undefined),
  );
}

/** 로컬 스택 슬롯의 compose 프로젝트 이름인지다. */
export function isLocalProject(name: string): boolean {
  return name === "fos-local" || name.startsWith("fos-local-");
}

export function projectRunning(project: string): boolean {
  return runningProjects().has(project);
}

/** 그 컨테이너의 상태다. 없으면 undefined 다. 환경 변수에 비밀값이 있어 출력하지 않는다. */
export function inspectContainer(name: string): Inspected | undefined {
  const result = spawnSync(
    "docker",
    ["container", "inspect", "-f", "{{json .}}", name],
    { encoding: "utf-8", maxBuffer: 64 * 1024 * 1024 },
  );
  return result.status === 0
    ? (JSON.parse(result.stdout) as Inspected)
    : undefined;
}

export function containerStartedAt(name: string): string {
  const result = spawnSync(
    "docker",
    ["inspect", "-f", "{{.State.StartedAt}}", name],
    { encoding: "utf-8" },
  );
  return result.status === 0 ? result.stdout.trim() : "";
}
