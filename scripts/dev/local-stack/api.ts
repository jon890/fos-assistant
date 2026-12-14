// 로컬 스택의 Control Plane 을 관리자로 부르는 도우미다. local-stack.ts 의 준비 단계와 local-regress.ts 가 쓴다.
// 관리자 토큰은 로컬 스택이 만든 JWT 비밀값으로 만들어 Google 로그인이 필요 없다. 토큰과 비밀값은 출력하지 않는다.
import { createHmac } from "node:crypto";
import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";

import {
  BACKEND_PORT,
  DATA_ROOT,
  USER_ENV_FILE,
  parseEnvFile,
} from "./config.ts";

export const BASE_URL = `http://127.0.0.1:${BACKEND_PORT}`;

export class LocalApiError extends Error {}

/** 로컬 스택이 만든 JWT 비밀값으로 첫 관리자 토큰을 만든다. web 이 Control Plane 에 보내는 것과 같은 모양이다. */
export function adminToken(): string {
  const secretFile = join(DATA_ROOT, "secrets/jwt-secret");
  if (!existsSync(secretFile))
    throw new LocalApiError(
      "로컬 스택 비밀값이 없다. local-stack up 을 먼저 돌린다",
    );
  const secret = readFileSync(secretFile, "utf-8").trim();
  const email = existsSync(USER_ENV_FILE)
    ? parseEnvFile(readFileSync(USER_ENV_FILE, "utf-8")).get(
        "ASSISTANT_FIRST_ADMIN_EMAIL",
      )
    : undefined;
  if (!email)
    throw new LocalApiError(
      `${USER_ENV_FILE} 의 ASSISTANT_FIRST_ADMIN_EMAIL 이 없다. local-stack up 을 먼저 돌린다`,
    );
  const encode = (value: object) =>
    Buffer.from(JSON.stringify(value)).toString("base64url");
  const now = Math.floor(Date.now() / 1000);
  const body = `${encode({ alg: "HS256", typ: "JWT" })}.${encode({ sub: email, name: email, iat: now, exp: now + 6 * 3600 })}`;
  return `${body}.${createHmac("sha256", secret).update(body).digest("base64url")}`;
}

/** `/api/v1` 아래 경로를 관리자 토큰으로 부른다. 응답 검사는 부르는 쪽이 한다. */
export async function call(
  token: string,
  method: string,
  route: string,
  body?: unknown,
): Promise<Response> {
  return fetch(`${BASE_URL}/api/v1${route}`, {
    method,
    headers: {
      Authorization: `Bearer ${token}`,
      ...(body === undefined ? {} : { "Content-Type": "application/json" }),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(30_000),
  });
}
