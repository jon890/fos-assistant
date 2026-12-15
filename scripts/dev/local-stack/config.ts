// 로컬 실제 검증 스택의 이름, 포트, 자리, 사용자 파일 검사다. 실행하는 쪽은 scripts/dev/local-stack.ts 다.
// 여기 적은 이름과 포트는 이 맥에서만 쓰는 로컬 값이고 운영 값과 관계없다. 컨테이너 구성은 compose.yml 이 갖는다.
import { statSync } from "node:fs";
import { homedir } from "node:os";
import { join } from "node:path";

/** compose 의 서비스 이름과 컨테이너 이름이다. `logs` 가 받는 대상이다. */
export const SERVICES = [
  "mysql",
  "docker-proxy",
  "hermes",
  "backend",
  "web",
] as const;
export const CONTAINER_PREFIX = "fos-local-";
/** Control Plane 이 브라우저 컨테이너에 붙이는 라벨이다(DockerProxyBrowserRuntime). `down` 이 이 라벨과 망으로 찾는다. */
export const BROWSER_LABEL = "fos-browser";
export const NETWORK = "fos-local";

/** 맥에서 여는 포트다. 127.0.0.1 에만 연다. 환경 변수로 바꿀 수 있다. */
export const WEB_PORT = Number(process.env.FOS_LOCAL_WEB_PORT ?? "47300");
export const BACKEND_PORT = Number(
  process.env.FOS_LOCAL_BACKEND_PORT ?? "47380",
);

/** Langfuse 화면 포트다. 켰을 때만 127.0.0.1 에 연다. 띄우는 쪽은 langfuse.ts 다. */
export const LANGFUSE_PORT = Number(
  process.env.FOS_LOCAL_LANGFUSE_PORT ?? "47330",
);

/** 사용자가 채우는 파일이다. 스택은 칸이 있는지만 보고 값을 출력하지 않는다. */
export const USER_ENV_FILE =
  process.env.FOS_LOCAL_ENV ??
  join(homedir(), ".config/fos-assistant/local.env");
/** 로컬 데이터와 만든 비밀값, 내려받은 원본을 두는 자리다. 저장소 밖이다. */
export const DATA_ROOT =
  process.env.FOS_LOCAL_STACK_HOME ??
  join(homedir(), ".local/share/fos-assistant/local-stack");

/**
 * 사용자 파일의 필수 칸과 뜻이다. 빠지면 이 목록을 보여 주고 멈춘다.
 * 모델 계정은 여기 넣지 않는다. 운영과 같이 Claude 구독은 web 의 AI 구독 화면, Codex 는 Hermes root 로그인으로 넣는다.
 */
export const REQUIRED_FIELDS: Record<string, string> = {
  ASSISTANT_FIRST_ADMIN_EMAIL: "로컬 web 에 관리자로 들어갈 Google 계정 주소",
};

/**
 * 비어도 뜨는 칸이다. 회귀 실행기는 로컬 JWT 로 관리자 토큰을 만들어 Google 로그인 없이 돈다.
 * 비면 로컬 web 의 Google 로그인만 꺼진다.
 */
export const GOOGLE_FIELDS: Record<string, string> = {
  AUTH_GOOGLE_ID: `Google OAuth 웹 클라이언트 id. 승인된 리디렉션 URI 에 http://localhost:${WEB_PORT}/api/auth/callback/google 을 넣는다`,
  AUTH_GOOGLE_SECRET: "위 클라이언트의 secret",
};

/** `KEY=VALUE` 줄만 읽는다. 따옴표 하나로 감싼 값은 벗긴다. 주석과 빈 줄은 건너뛴다. */
export function parseEnvFile(text: string): Map<string, string> {
  const values = new Map<string, string>();
  for (const raw of text.split("\n")) {
    const line = raw.trim();
    if (line === "" || line.startsWith("#")) continue;
    const at = line.indexOf("=");
    if (at <= 0) continue;
    const key = line
      .slice(0, at)
      .replace(/^export\s+/, "")
      .trim();
    let value = line.slice(at + 1).trim();
    if (
      value.length >= 2 &&
      (value[0] === '"' || value[0] === "'") &&
      value.at(-1) === value[0]
    )
      value = value.slice(1, -1);
    values.set(key, value);
  }
  return values;
}

/** 그룹이나 다른 사람이 읽을 수 있는 파일이면 참이다. 사용자 파일은 mode 600 이어야 한다. */
export function loosePermissions(file: string): boolean {
  return (statSync(file).mode & 0o077) !== 0;
}

/** 비었거나 없는 칸 이름이다. 값은 돌려주지 않는다. */
export function missingFields(
  values: Map<string, string> | null,
  fields: Record<string, string> = REQUIRED_FIELDS,
): string[] {
  return Object.keys(fields).filter((key) => !(values?.get(key) ?? "").trim());
}

/** 칸이 빠졌을 때 보여 줄 안내다. 값은 담지 않는다. */
export function missingMessage(file: string, missing: string[]): string {
  const lines = [
    `사용자 파일 ${file} 에 아래 칸을 채운 뒤 다시 실행한다. 파일은 mode 600 으로 둔다.`,
  ];
  for (const key of missing) lines.push(`  ${key}=  # ${REQUIRED_FIELDS[key]}`);
  return lines.join("\n");
}

/** Google 칸이 비었을 때 띄우기 전에 보여 줄 경고다. 값은 담지 않는다. */
export function googleOffWarning(file: string, missing: string[]): string {
  const lines = [
    `경고: 로컬 web 의 Google 로그인은 꺼짐. 회귀 실행은 그대로 된다. 켜려면 ${file} 에 아래 칸을 채우고 다시 up 한다.`,
  ];
  for (const key of missing) lines.push(`  ${key}=  # ${GOOGLE_FIELDS[key]}`);
  return lines.join("\n");
}

/** 데이터 자리다. compose.yml 이 `${FOS_LOCAL_STACK_HOME}` 아래 같은 이름으로 붙인다. */
export function dataPaths(root: string = DATA_ROOT) {
  return {
    root,
    src: join(root, "src"),
    secrets: join(root, "secrets"),
    run: join(root, "run"),
    logs: join(root, "logs"),
    hermesHome: join(root, "hermes-home"),
    backend: join(root, "backend"),
    attachments: join(root, "attachments"),
    artifacts: join(root, "artifacts"),
    skills: join(root, "skills"),
    browserProfiles: join(root, "browser-profiles"),
    profileKeys: join(root, "profile-keys"),
    connectors: join(root, "connectors"),
    bundles: join(root, "quality-bundles"),
    langfuse: join(root, "langfuse"),
  };
}
