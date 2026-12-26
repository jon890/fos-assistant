// 사용자 파일을 검사하고, 로컬 비밀값과 서비스마다의 비밀값 env 파일을 소유자만 읽게 만든다. 값은 출력하지 않는다.
import { randomBytes } from "node:crypto";
import {
  chmodSync,
  existsSync,
  mkdirSync,
  readFileSync,
  writeFileSync,
} from "node:fs";
import { dirname, join } from "node:path";

import {
  GOOGLE_FIELDS,
  SLOT,
  USER_ENV_FILE,
  financialAccountEnv,
  googleOffWarning,
  googleWebEnv,
  loosePermissions,
  missingFields,
  missingMessage,
  parseEnvFile,
} from "../shared/config.ts";
import { withBuildLock } from "./locks.ts";
import { PATHS } from "./paths.ts";
import { StackError, log } from "./process.ts";

export function writeSecretFile(file: string, content: string): void {
  mkdirSync(dirname(file), { recursive: true });
  writeFileSync(file, content, { mode: 0o600 });
  chmodSync(file, 0o600);
}

/** Hermes dashboard_auth 의 assess_secret_strength 기준이다. */
function acceptedDashboardToken(token: string): boolean {
  const counts = new Map<string, number>();
  const characters = [...token];
  for (const character of characters)
    counts.set(character, (counts.get(character) ?? 0) + 1);
  if (characters.length < 43 || counts.size < 16) return false;
  let bits = 0;
  for (const count of counts.values())
    bits -= count * Math.log2(count / characters.length);
  return bits >= 128;
}

/** Hermes 대시보드가 받는 비밀값을 보존하고 기준에 못 미치는 옛 값을 교체한다. */
export function ensureDashboardToken(file: string): string {
  const existing = existsSync(file) ? readFileSync(file, "utf-8").trim() : "";
  if (acceptedDashboardToken(existing)) return existing;

  let token: string;
  do {
    token = randomBytes(32).toString("base64url");
  } while (!acceptedDashboardToken(token));
  writeSecretFile(file, token);
  return token;
}

export function readUserEnv(): Map<string, string> {
  if (existsSync(USER_ENV_FILE) && loosePermissions(USER_ENV_FILE))
    throw new StackError(
      `${USER_ENV_FILE} 을 다른 사람이 읽을 수 있다. chmod 600 으로 바꾼 뒤 다시 실행한다`,
    );
  const values = existsSync(USER_ENV_FILE)
    ? parseEnvFile(readFileSync(USER_ENV_FILE, "utf-8"))
    : null;
  const missing = missingFields(values);
  if (missing.length > 0)
    throw new StackError(missingMessage(USER_ENV_FILE, missing));
  // Google 리디렉션 주소는 기본 슬롯의 web 포트에만 등록돼 있다. 다른 슬롯은 Google 로그인을 끄고 로컬 관리자 토큰으로 돈다
  if (SLOT.index !== 0) {
    for (const key of Object.keys(GOOGLE_FIELDS)) values!.delete(key);
    log(
      `슬롯 ${SLOT.name} 은 Google 로그인 없이 돈다. 화면은 open 명령으로 연다. 사람이 Google 로 로그인해야 하면 기본 슬롯을 쓴다`,
    );
    return values!;
  }
  const googleMissing = missingFields(values, GOOGLE_FIELDS);
  if (googleMissing.length > 0)
    console.warn(googleOffWarning(USER_ENV_FILE, googleMissing));
  return values!;
}

/** 만든 값을 파일 하나에 두고 env 파일에 넣는 비밀값의 이름이다. 파일 이름과 같다. */
const SECRET_NAMES = [
  "jwt-secret",
  "auth-secret",
  "eval-mysql-password",
  "listener-key",
  "mysql-password",
  "mysql-root-password",
] as const;

/** 서비스의 env 파일에 넣을 로컬 비밀값이다. */
export type LocalSecrets = Record<
  (typeof SECRET_NAMES)[number] | "dashboard-token",
  string
>;

/** 로컬에서만 쓰는 비밀값을 처음 한 번 만든다. 다시 띄워도 같은 값을 써야 로그인과 암호화한 데이터가 남는다. */
export function localSecrets(): LocalSecrets {
  const values: Partial<LocalSecrets> = {};
  for (const name of SECRET_NAMES) {
    const file = join(PATHS.secrets, name);
    if (!existsSync(file))
      writeSecretFile(file, randomBytes(32).toString("hex"));
    values[name] = readFileSync(file, "utf-8").trim();
  }
  values["dashboard-token"] = withBuildLock(
    "로컬 대시보드 토큰 준비",
    () => ensureDashboardToken(join(PATHS.secrets, "dashboard-token")),
    join(PATHS.run, "dashboard-token.lock"),
  );
  const kek = join(PATHS.secrets, "kek.keys");
  if (!existsSync(kek))
    writeSecretFile(kek, `local-kek-1:${randomBytes(32).toString("base64")}\n`);
  // Control Plane 이 파일로만 읽는다. 바꾸면 이전 키로 만든 주문 줄이 남은 동안 금융이 닫히므로 한 번만 만든다
  const digestKey = join(PATHS.secrets, "financial-digest-key");
  if (!existsSync(digestKey))
    writeSecretFile(digestKey, randomBytes(32).toString("hex"));
  return values as LocalSecrets;
}

/**
 * `up --no-reattach` 일 때만 다시 붙이기 예약(application.yml 의 `assistant.connector.binding.drift-cron`)을 끄는 칸을 낸다.
 * 켤 때는 칸을 두지 않아 application.yml 의 값을 그대로 쓴다.
 */
export function reattachEnv(on: boolean): Record<string, string> {
  return on ? {} : { ASSISTANT_CONNECTOR_BINDING_DRIFTCRON: "-" };
}

/** 서비스마다 비밀값과 켤 때만 넣는 칸을 담은 env 파일이다. compose.yml 의 env_file 이 읽는다. */
export function writeSecretEnvFiles(
  user: Map<string, string>,
  secrets: LocalSecrets,
  reattach: boolean,
): void {
  const files: Record<string, Record<string, string>> = {
    mysql: {
      MYSQL_DATABASE: "assistant",
      MYSQL_USER: "assistant",
      MYSQL_PASSWORD: secrets["mysql-password"],
      MYSQL_ROOT_PASSWORD: secrets["mysql-root-password"],
    },
    // Hermes 환경에는 모델 자격 증명(ANTHROPIC_*, CLAUDE_*)을 두지 않는다. 운영과 같은 길로만 넣는다
    hermes: {
      HERMES_DASHBOARD_PROFILE_API_SECRET: secrets["dashboard-token"],
      API_SERVER_KEY: secrets["listener-key"],
    },
    backend: {
      DB_PASSWORD: secrets["mysql-password"],
      EVAL_DB_PASSWORD: secrets["eval-mysql-password"],
      ASSISTANT_JWT_SECRET: secrets["jwt-secret"],
      HERMES_DASHBOARD_TOKEN: secrets["dashboard-token"],
      ASSISTANT_FIRST_ADMIN_EMAIL: user.get("ASSISTANT_FIRST_ADMIN_EMAIL")!,
      ...financialAccountEnv(
        SLOT.index,
        process.env.FOS_LOCAL_FINANCIAL_ACCOUNT,
        user.get("ASSISTANT_FIRST_ADMIN_EMAIL")!,
      ),
      ...reattachEnv(reattach),
    },
    web: {
      ASSISTANT_JWT_SECRET: secrets["jwt-secret"],
      AUTH_SECRET: secrets["auth-secret"],
      // 쿠키는 포트를 가리지 않아 슬롯끼리 localhost 의 로그인 쿠키를 덮는다. 기본 슬롯이 아닌 슬롯은 쿠키 이름을 슬롯마다 다르게 둔다
      ...(SLOT.index === 0
        ? {}
        : { AUTH_COOKIE_PREFIX: `authjs-${SLOT.name}` }),
      ...googleWebEnv(user),
    },
  };
  for (const [name, env] of Object.entries(files))
    writeSecretFile(
      join(PATHS.run, `${name}.env`),
      Object.entries(env)
        .map(([key, value]) => `${key}=${value}`)
        .join("\n") + "\n",
    );
}
