// 로컬 실제 검증 스택에 붙이는 자체 호스팅 Langfuse 의 준비와 켜짐 상태다. 부르는 쪽은 scripts/dev/local-stack.ts 다.
// 구성은 langfuse.yml, Hermes 에 키를 주는 덧붙임은 langfuse-hermes.yml, 이미 있는 profile 의 plugin 켜기는 local-stack.ts 의 syncLangfuseProfiles 가 갖는다.
// 쓰는 법은 같은 폴더의 README.md 「Langfuse」 절이 갖는다. 비밀값은 데이터 자리의 mode 600 파일에만 두고 출력하지 않는다.
import { randomBytes } from "node:crypto";
import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";

/** Langfuse 화면과 worker 이미지의 버전이다. 두 이미지는 같은 버전이어야 한다. */
export const LANGFUSE_VERSION = "4.98.0";

/**
 * Hermes 카탈로그의 Langfuse plugin 원본이다. 고정한 Hermes 이미지의 `/opt/hermes/plugin-catalog/langfuse.yaml` 과 같아야 한다.
 * Hermes 를 올려 카탈로그 값이 바뀌면 local-stack.ts 가 다르다고 알리고 멈춘다.
 */
export const LANGFUSE_PLUGIN = {
  repo: "https://github.com/NousResearch/hermes-official-plugins",
  sha: "e7a218f26db88426ab3e7376f0e000b6e356f5e7",
  subdir: "langfuse",
} as const;

/** plugin 이 쓰는 Langfuse Python SDK 다. hermes.Dockerfile 이 이미지에 같은 버전을 넣는다. */
export const LANGFUSE_SDK = "langfuse==4.15.2";

/** Hermes 가 로컬 스택 망 안에서 기록을 보내는 주소다. 화면 컨테이너 이름이다. */
export const LANGFUSE_INTERNAL_URL = "http://fos-local-langfuse-web:3000";

/** 첫 로그인 사용자의 주소다. 로컬에서만 쓰고 메일을 보내지 않는다. */
export const LANGFUSE_USER_EMAIL = "local@fos-assistant.localhost";

/** Langfuse 데이터 자리 안의 파일과 폴더다. */
export function langfusePaths(home: string) {
  return {
    home,
    /** 켜짐 표식이다. 있으면 up 이 Langfuse 를 함께 띄우고 Hermes 에 plugin 을 켠다. */
    enabled: join(home, "enabled"),
    /** langfuse.yml 이 읽는 compose env 파일이다. 비밀값이 들어 있다. */
    composeEnv: join(home, "compose.env"),
    /** Hermes 의 /etc/hermes/.env 로 붙이는 파일이다. 프로젝트 키가 들어 있다. */
    hermesEnv: join(home, "hermes.env"),
    /** 화면 로그인 주소와 비밀번호다. 사람이 열어 본다. */
    login: join(home, "login.txt"),
  };
}

const SECRET_NAMES = [
  "POSTGRES_PASSWORD",
  "CLICKHOUSE_PASSWORD",
  "REDIS_PASSWORD",
  "MINIO_PASSWORD",
  "SALT",
  "ENCRYPTION_KEY",
  "NEXTAUTH_SECRET",
  "LANGFUSE_PUBLIC_KEY",
  "LANGFUSE_SECRET_KEY",
  "LANGFUSE_USER_PASSWORD",
] as const;
type SecretName = (typeof SECRET_NAMES)[number];

/** 비밀값 하나를 새로 만든다. 프로젝트 키는 Langfuse 의 접두사를 붙이고, 암호화 키는 64자리 hex 다. */
export function newSecret(name: SecretName): string {
  const hex = (bytes: number) => randomBytes(bytes).toString("hex");
  if (name === "LANGFUSE_PUBLIC_KEY") return `pk-lf-${hex(16)}`;
  if (name === "LANGFUSE_SECRET_KEY") return `sk-lf-${hex(16)}`;
  return hex(32);
}

/** 있던 비밀값은 그대로 두고 빠진 것만 만든다. 다시 만들면 DB 의 암호화 데이터와 로그인이 깨진다. */
export function fillSecrets(
  existing: Map<string, string>,
): Record<SecretName, string> {
  const values = {} as Record<SecretName, string>;
  for (const name of SECRET_NAMES)
    values[name] = existing.get(name) || newSecret(name);
  return values;
}

/** langfuse.yml 의 compose env 파일 내용이다. */
export function composeEnvText(
  secrets: Record<SecretName, string>,
  home: string,
  port: number,
): string {
  const values: Record<string, string> = {
    ...secrets,
    LANGFUSE_HOME: home,
    LANGFUSE_PORT: String(port),
    LANGFUSE_VERSION,
    LANGFUSE_USER_EMAIL,
  };
  return (
    Object.entries(values)
      .map(([key, value]) => `${key}=${value}`)
      .join("\n") + "\n"
  );
}

/**
 * Hermes 의 관리자 고정 env 내용이다. 모든 profile 의 비밀값 범위에 들어간다.
 * 지시문 전체가 보이도록 글자 수 한도를 늘린다. plugin 기본은 칸마다 12000자라 지시문이 잘린다.
 */
export function hermesEnvText(secrets: Record<SecretName, string>): string {
  const values: Record<string, string> = {
    HERMES_LANGFUSE_PUBLIC_KEY: secrets.LANGFUSE_PUBLIC_KEY,
    HERMES_LANGFUSE_SECRET_KEY: secrets.LANGFUSE_SECRET_KEY,
    HERMES_LANGFUSE_BASE_URL: LANGFUSE_INTERNAL_URL,
    HERMES_LANGFUSE_ENV: "local",
    HERMES_LANGFUSE_MAX_CHARS: "400000",
    HERMES_LANGFUSE_MAX_DEPTH: "8",
  };
  return (
    Object.entries(values)
      .map(([key, value]) => `${key}=${value}`)
      .join("\n") + "\n"
  );
}

/** 화면 로그인 안내 파일 내용이다. */
export function loginText(
  secrets: Record<SecretName, string>,
  port: number,
): string {
  return `주소: http://localhost:${port}\n이메일: ${LANGFUSE_USER_EMAIL}\n비밀번호: ${secrets.LANGFUSE_USER_PASSWORD}\n`;
}

/**
 * 설치한 profile 설정 틀(default-config.yaml.template)의 plugins.enabled 에 langfuse 를 더한다.
 * 틀은 hermes/profile-template 에서 오고 그 꼴이 정해져 있다. 꼴이 다르면 조용히 넘기지 않고 멈춘다.
 */
export function withLangfuseInTemplate(text: string): string {
  if (/^ {4}- langfuse$/m.test(text)) return text;
  const anchor = "plugins:\n  enabled:\n";
  if (!text.includes(anchor))
    throw new Error(
      "profile 설정 틀에서 plugins.enabled 를 찾지 못했다. hermes/profile-template 의 꼴이 바뀌었으면 langfuse.ts 를 맞춘다",
    );
  return text.replace(anchor, `${anchor}    - langfuse\n`);
}

/** 카탈로그 파일(plugin-catalog/langfuse.yaml)의 repo, sha, subdir 이 고정값과 같은지 본다. 다르면 고칠 곳을 돌려준다. */
export function catalogMismatch(catalog: string): string | null {
  const pick = (key: string) =>
    catalog.match(new RegExp(`^${key}: *(\\S+)`, "m"))?.[1] ?? "";
  const found = {
    repo: pick("repo"),
    sha: pick("sha"),
    subdir: pick("subdir"),
  };
  const differs = (Object.keys(found) as (keyof typeof found)[]).filter(
    (key) => found[key] !== LANGFUSE_PLUGIN[key],
  );
  if (differs.length === 0) return null;
  return `Hermes 카탈로그의 Langfuse plugin(${differs.map((k) => `${k}=${found[k]}`).join(", ")})이 langfuse.ts 의 LANGFUSE_PLUGIN 과 다르다. 그 값과 plugin pyproject 의 SDK 버전(LANGFUSE_SDK, hermes.Dockerfile)을 함께 맞춘다`;
}

/** plugin 원본의 pyproject 가 고정한 SDK 버전이 LANGFUSE_SDK 와 같은지 본다. */
export function sdkMismatch(pyproject: string): string | null {
  const pinned = pyproject.match(/"(langfuse==[^"]+)"/)?.[1] ?? "";
  return pinned === LANGFUSE_SDK
    ? null
    : `Langfuse plugin 이 ${pinned || "알 수 없는 SDK"} 를 요구한다. langfuse.ts 의 LANGFUSE_SDK 와 hermes.Dockerfile 을 맞춘다`;
}

/** Dockerfile 이 LANGFUSE_SDK 를 설치하는지 본다. */
export function dockerfileHasSdk(dockerfile: string): boolean {
  return dockerfile.includes(`"${LANGFUSE_SDK}"`);
}

/** 켜짐 표식이 있는지 본다. */
export function langfuseEnabled(home: string): boolean {
  return existsSync(langfusePaths(home).enabled);
}

/** agent.log 의 덧붙은 부분에서 MCP 등록 줄의 도구 수를 모두 꺼낸다. */
export function mcpRegisteredCounts(log: string): number[] {
  return [...log.matchAll(/MCP: registered (\d+) tool\(s\)/g)].map((m) =>
    Number(m[1]),
  );
}

/** 파일의 지금 길이다. 없으면 0 이다. 다시 띄운 뒤 덧붙은 부분만 읽으려고 쓴다. */
export function fileLength(file: string): number {
  return existsSync(file) ? readFileSync(file).length : 0;
}

/**
 * profile config.yaml 의 plugins.enabled 목록에 langfuse 를 더하거나 뺀다. 바뀌지 않으면 같은 글을 돌려준다.
 * Hermes 가 쓰는 꼴(최상위 `plugins:` 아래 `  enabled:` 와 `- 이름` 줄, 또는 `  enabled: []`)만 다룬다.
 * 다른 꼴이면 조용히 넘기지 않고 멈춘다.
 */
export function withLangfuseEnabled(text: string, on: boolean): string {
  const lines = text.split("\n");
  const top = lines.findIndex((line) => line === "plugins:");
  if (top < 0) {
    if (!on) return text;
    return `${text.replace(/\n*$/, "\n")}plugins:\n  enabled:\n  - langfuse\n`;
  }
  let end = top + 1;
  while (end < lines.length && (lines[end] === "" || /^\s/.test(lines[end])))
    end++;
  const at = lines.findIndex(
    (line, index) => index > top && index < end && /^ {2}enabled:/.test(line),
  );
  if (at < 0) {
    if (!on) return text;
    lines.splice(top + 1, 0, "  enabled:", "  - langfuse");
    return lines.join("\n");
  }
  if (/^ {2}enabled: *\[\] *$/.test(lines[at])) {
    if (!on) return text;
    lines.splice(at, 1, "  enabled:", "  - langfuse");
    return lines.join("\n");
  }
  if (!/^ {2}enabled: *$/.test(lines[at]))
    throw new Error(
      `config.yaml 의 plugins.enabled 꼴을 모른다: ${lines[at].trim()}`,
    );
  let last = at;
  while (last + 1 < end && /^\s*- /.test(lines[last + 1])) last++;
  const items = lines.slice(at + 1, last + 1);
  const index = items.findIndex((line) => /^\s*- langfuse\s*$/.test(line));
  if (on === index >= 0) return text;
  if (on) {
    const indent = items[0]?.match(/^(\s*)- /)?.[1] ?? "  ";
    lines.splice(last + 1, 0, `${indent}- langfuse`);
  } else {
    lines.splice(at + 1 + index, 1);
    if (items.length === 1) lines.splice(at, 1, "  enabled: []");
  }
  return lines.join("\n");
}
