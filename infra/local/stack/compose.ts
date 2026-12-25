// docker compose 를 부르는 인자와 compose 가 읽는 값 파일(compose.env)을 만든다.
import { writeFileSync } from "node:fs";
import { dirname, join } from "node:path";

import { langfuseEnabled } from "../langfuse/langfuse.ts";
import { BUILD_LOCK } from "../shared/config.ts";
import { withBuildLock } from "./locks.ts";
import {
  COMPOSE_ENV,
  COMPOSE_FILE,
  LANGFUSE,
  LANGFUSE_COMPOSE_FILE,
  LANGFUSE_HERMES_FILE,
  PATHS,
} from "./paths.ts";

/** `up` 이 쓸 이미지 태그를 compose.env 에 적는 일과 옛 이미지를 지우는 일이 겹치지 않게 하는 잠금 폴더다. 빌드 동안에는 쥐지 않는다. */
export const IMAGE_LOCK = join(dirname(BUILD_LOCK), "local-stack-images.lock");

/** Langfuse 를 켰으면 Hermes 에 키를 주는 덧붙임 파일도 붙인다. 켜짐이 바뀌면 compose 가 Hermes 를 다시 만든다. */
export function composeArgs(args: string[]): string[] {
  const files = ["-f", COMPOSE_FILE];
  if (langfuseEnabled(PATHS.langfuse)) files.push("-f", LANGFUSE_HERMES_FILE);
  return ["compose", "--env-file", COMPOSE_ENV, ...files, ...args];
}

export function langfuseComposeArgs(args: string[]): string[] {
  return [
    "compose",
    "--env-file",
    LANGFUSE.composeEnv,
    "-f",
    LANGFUSE_COMPOSE_FILE,
    ...args,
  ];
}

/**
 * compose.env 를 적는다. 이미지가 있는지 보기 전에 불러야 한다. 다른 `up` 의 정리가 먼저면 지운 뒤의 상태를 보고 다시 만들고,
 * 이쪽이 먼저면 정리가 이 파일을 읽고 그 이미지를 남긴다.
 */
export function writeComposeEnv(values: Record<string, string>): void {
  withBuildLock(
    "이미지 태그 적기",
    () => writeFileSync(COMPOSE_ENV, envText(values)),
    IMAGE_LOCK,
  );
}

/** compose 의 env 파일 줄이다. JSON 값은 작은따옴표로 감싸 compose 가 그대로 읽게 한다. */
export function envText(values: Record<string, string>): string {
  return (
    Object.entries(values)
      .map(
        ([key, value]) =>
          `${key}=${value.startsWith("{") ? `'${value}'` : value}`,
      )
      .join("\n") + "\n"
  );
}
