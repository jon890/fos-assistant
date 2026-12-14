// 로컬 실제 검증 스택의 이름, 포트, 자리, 사용자 파일 검사다. 실행하는 쪽은 scripts/dev/local-stack.ts 다.
// 여기 적은 이름과 포트는 이 맥에서만 쓰는 로컬 값이고 운영 값과 관계없다.
import { homedir } from "node:os";
import { join } from "node:path";

/** 스택이 만드는 컨테이너, 망, 이미지의 이름 앞머리다. 운영과 겹치지 않게 `fos-local` 로 시작한다. */
export const PREFIX = "fos-local";
export const NETWORK = `${PREFIX}`;
/** 브라우저 컨테이너가 Control Plane 만 받도록 Control Plane 에 고정 주소를 준다. 그래서 망의 대역을 정한다. */
export const SUBNET = "10.247.73.0/24";
export const BACKEND_ADDRESS = "10.247.73.10";
/** 스택이 만든 것에 붙이는 라벨이다. `down` 과 `status` 가 이 라벨로 찾는다. */
export const STACK_LABEL = "fos-local.stack";

export const CONTAINERS = {
  mysql: `${PREFIX}-mysql`,
  proxy: `${PREFIX}-docker-proxy`,
  hermes: `${PREFIX}-hermes`,
  backend: `${PREFIX}-backend`,
  web: `${PREFIX}-web`,
} as const;
export type Target = keyof typeof CONTAINERS;

/** 맥에서 여는 포트다. 127.0.0.1 에만 연다. 환경 변수로 바꿀 수 있다. */
export const WEB_PORT = Number(process.env.FOS_LOCAL_WEB_PORT ?? "47300");
export const BACKEND_PORT = Number(
  process.env.FOS_LOCAL_BACKEND_PORT ?? "47380",
);

/** 컨테이너 안의 포트다. 망 안에서만 쓴다. */
export const INNER = {
  backend: 8080,
  web: 3000,
  dashboard: 9119,
  listener: 8642,
  proxy: 2375,
  cdp: 9222,
  mysql: 3306,
};

export const MYSQL_IMAGE = "mysql:8.4";
export const JAVA_IMAGE = "eclipse-temurin:25-jre";
/** 브라우저 이미지와 같은 node 이미지다(browser-image/Dockerfile). Docker 중계를 이 이미지로 띄운다. */
export const NODE_IMAGE = "node:26.15.0-trixie-slim";
export const BUN_IMAGE = "oven/bun:1.4.5-slim";

/** 브라우저 컨테이너의 사용자와 프로필 자리다. Control Plane 컨테이너도 같은 uid 로 돈다. */
export const BROWSER = {
  uid: 100,
  gid: 101,
  profileDir: "/home/browser/profile",
};

/** 사용자가 채우는 파일이다. 스택은 칸이 있는지만 보고 값을 출력하지 않는다. */
export const USER_ENV_FILE =
  process.env.FOS_LOCAL_ENV ??
  join(homedir(), ".config/fos-assistant/local.env");
/** 로컬 데이터와 만든 비밀값, 내려받은 원본을 두는 자리다. 저장소 밖이다. */
export const DATA_ROOT =
  process.env.FOS_LOCAL_STACK_HOME ??
  join(homedir(), ".local/share/fos-assistant/local-stack");

/** 사용자 파일의 필수 칸과 뜻이다. 빠지면 이 목록을 보여 주고 멈춘다. */
export const REQUIRED_FIELDS: Record<string, string> = {
  AUTH_GOOGLE_ID: `Google OAuth 웹 클라이언트 id. 승인된 리디렉션 URI 에 http://localhost:${WEB_PORT}/api/auth/callback/google 을 넣는다`,
  AUTH_GOOGLE_SECRET: "위 클라이언트의 secret",
  ASSISTANT_FIRST_ADMIN_EMAIL: "로컬 web 에 관리자로 들어갈 Google 계정 주소",
};

/** 선택 칸이다. 없어도 뜬다. */
export const OPTIONAL_FIELDS: Record<string, string> = {
  CLAUDE_CODE_OAUTH_TOKEN:
    "claude setup-token 으로 만든 토큰. 넣으면 Hermes 의 공용 Claude 구독 provider 로 쓴다(web 의 AI 구독 화면에 넣어도 된다)",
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

/** 비었거나 없는 필수 칸 이름이다. 값은 돌려주지 않는다. */
export function missingFields(values: Map<string, string> | null): string[] {
  return Object.keys(REQUIRED_FIELDS).filter(
    (key) => !(values?.get(key) ?? "").trim(),
  );
}

/** 칸이 빠졌을 때 보여 줄 안내다. 값은 담지 않는다. */
export function missingMessage(file: string, missing: string[]): string {
  const lines = [
    `사용자 파일 ${file} 에 아래 칸을 채운 뒤 다시 실행한다. 파일은 mode 600 으로 둔다.`,
  ];
  for (const key of missing) lines.push(`  ${key}=  # ${REQUIRED_FIELDS[key]}`);
  lines.push("선택 칸:");
  for (const [key, meaning] of Object.entries(OPTIONAL_FIELDS))
    lines.push(`  ${key}=  # ${meaning}`);
  return lines.join("\n");
}

/** 데이터 자리다. 컨테이너 안에서는 같은 이름으로 `/data/<이름>` 에 붙인다. */
export function dataPaths(root: string = DATA_ROOT) {
  return {
    root,
    src: join(root, "src"),
    secrets: join(root, "secrets"),
    run: join(root, "run"),
    logs: join(root, "logs"),
    hermesHome: join(root, "hermes-home"),
    backendJar: join(root, "backend/app.jar"),
    attachments: join(root, "attachments"),
    artifacts: join(root, "artifacts"),
    skills: join(root, "skills"),
    browserProfiles: join(root, "browser-profiles"),
    profileKeys: join(root, "profile-keys"),
    connectors: join(root, "connectors"),
    bundles: join(root, "quality-bundles"),
  };
}
