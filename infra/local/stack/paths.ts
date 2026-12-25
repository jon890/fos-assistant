// 이 슬롯이 쓰는 파일의 자리다. 저장소에서 읽는 것과 데이터 자리에 만드는 것의 경로만 갖는다.
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

import { LANGFUSE_PLUGIN, langfusePaths } from "../langfuse/langfuse.ts";
import { DATA_ROOT, dataPaths } from "../shared/config.ts";

export const LOCAL_DIR = resolve(dirname(fileURLToPath(import.meta.url)), "..");
/** 명령의 진입점이다. 감시 프로세스를 띄울 때도 이 파일을 부른다. */
export const ENTRY = join(LOCAL_DIR, "local-stack.ts");

export const ROOT = resolve(LOCAL_DIR, "../..");

export const PATHS = dataPaths(DATA_ROOT);

export const COMPOSE_FILE = join(LOCAL_DIR, "compose.yml");

export const COMPOSE_ENV = join(PATHS.run, "compose.env");

export const LANGFUSE = langfusePaths(PATHS.langfuse);

export const LANGFUSE_COMPOSE_FILE = join(LOCAL_DIR, "langfuse/langfuse.yml");

export const LANGFUSE_HERMES_FILE = join(
  LOCAL_DIR,
  "langfuse/langfuse-hermes.yml",
);

export const LANGFUSE_PLUGIN_SRC = join(
  PATHS.src,
  "hermes-official-plugins",
  LANGFUSE_PLUGIN.subdir,
);

/** Control Plane 이 토큰으로 만든 profile 에 dashboard-profile-api 가 남기는 표식 파일이다(common.py 의 MANAGED_MARKER). */
export const MANAGED_MARKER = ".fos-assistant-managed";
