// 대시보드 plugin 묶음과 Hermes root 설정을 Hermes 집에 둔다.
import {
  cpSync,
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";

import {
  langfuseEnabled,
  withLangfuseInTemplate,
} from "../langfuse/langfuse.ts";
import { LOCAL_PROVIDERS } from "../model-account/provider-route.ts";
import { treeHash } from "./content-hash.ts";
import { LANGFUSE_PLUGIN_SRC, PATHS } from "./paths.ts";
import { sh } from "./process.ts";

/** 대시보드 plugin 묶음을 만들어 Hermes 집의 plugin 자리에 둔다. MCP 주소는 망 안의 Control Plane 이다. */
export function installHermesBundle(): string {
  const staging = mkdtempSync(join(tmpdir(), "fos-local-bundle-"));
  rmSync(staging, { recursive: true, force: true });
  sh("bash", [
    "hermes/bundle.sh",
    "--out",
    staging,
    "--mcp-url",
    "http://fos-local-backend:8080/mcp",
  ]);
  const target = join(PATHS.hermesHome, "plugins/dashboard-profile-api");
  rmSync(target, { recursive: true, force: true });
  mkdirSync(dirname(target), { recursive: true });
  cpSync(staging, target, { recursive: true });
  rmSync(staging, { recursive: true, force: true });
  if (langfuseEnabled(PATHS.langfuse)) addLangfuseToBundle(target);
  const config = join(PATHS.hermesHome, "config.yaml");
  if (!existsSync(config)) writeFileSync(config, ROOT_CONFIG);
  writeFileSync(
    config,
    withRootModel(withPluginLoadTimeout(readFileSync(config, "utf-8"))),
  );
  return treeHash(target);
}

/**
 * Langfuse 를 켰으면 새로 만들 에이전트 profile 도 plugin 을 받게 설치 묶음의 설정 틀을 고친다.
 * 묶음의 만들기 처리기가 틀의 plugins.enabled 에 있는 plugin 을 profile-plugins/<이름>/ 에서 복사한다.
 * 묶음 내용이 바뀌므로 compose 가 Hermes 를 다시 만든다. 끄면 다음 up 이 고치지 않은 묶음을 다시 둔다.
 */
function addLangfuseToBundle(target: string): void {
  const template = join(target, "default-config.yaml.template");
  writeFileSync(
    template,
    withLangfuseInTemplate(readFileSync(template, "utf-8")),
  );
  cpSync(LANGFUSE_PLUGIN_SRC, join(target, "profile-plugins/langfuse"), {
    recursive: true,
    filter: (src) => !/\/(tests|__pycache__|\.[^/]*)$/.test(src),
  });
}

/**
 * 처음 만드는 Hermes root 설정이다. 운영처럼 공용 모델은 Codex(openai-codex)이고 root plugin 은 대시보드 plugin 이다.
 * 기본 모델은 Codex 로그인 뒤 관리자 모델 화면이나 `hermes model` 로 바꾼다.
 */
const ROOT_MODEL = `model:\n  provider: ${LOCAL_PROVIDERS[0].provider}\n  default: ${LOCAL_PROVIDERS[0].model}\n`;

const ROOT_CONFIG = `${ROOT_MODEL}fallback_providers: []\nplugins:\n  enabled:\n    - dashboard-profile-api\n`;

/**
 * root 설정에 model 절이 없으면 운영과 같은 Codex 기본값을 앞에 더한다. 이미 있으면 건드리지 않는다.
 * 새 에이전트 profile 은 이 절을 물려받지 않고 설정 틀의 기본 모델을 쓴다. root 자신의 실행이 이 절을 쓴다.
 */
export function withRootModel(text: string): string {
  return /^model:/m.test(text) ? text : ROOT_MODEL + text;
}

/**
 * 대시보드 plugin 의 적재 한도를 늘린다. 기본 10초는 첫 기동의 import 에 모자라 실측에서 적재가 끊겼고,
 * 그러면 토큰 인증이 등록되지 않아 Control Plane 의 모든 호출이 401 이다. Hermes 가 기동 때 설정을 다시 쓰므로 한 줄만 더한다.
 */
export function withPluginLoadTimeout(text: string): string {
  if (/^\s+load_timeout_seconds:/m.test(text)) return text;
  return text.replace(
    /^plugins:\n/m,
    "plugins:\n  load_timeout_seconds: 120\n",
  );
}
