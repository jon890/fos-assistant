// 로컬 스택의 Control Plane 을 관리자로 부르는 도우미다. local-stack.ts 의 준비 단계와 local-regress.ts 가 쓴다.
// 관리자 토큰은 로컬 스택이 만든 JWT 비밀값으로 만들어 Google 로그인이 필요 없다. 토큰과 비밀값은 출력하지 않는다.
import { createHmac } from "node:crypto";
import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { setTimeout as sleep } from "node:timers/promises";

import {
  BACKEND_PORT,
  DATA_ROOT,
  USER_ENV_FILE,
  parseEnvFile,
} from "./config.ts";

export const BASE_URL = `http://127.0.0.1:${BACKEND_PORT}`;

export class LocalApiError extends Error {}

/** 평가 전용 사용자의 주소다. 제품의 DeployCheckItems.EMAIL 과 같다. */
const EVALUATION_EMAIL = "evaluation@quality.invalid";

/** 로컬 스택이 만든 JWT 비밀값으로 그 사용자의 토큰을 만든다. web 이 Control Plane 에 보내는 것과 같은 모양이다. */
function userToken(email: string): string {
  const secretFile = join(DATA_ROOT, "secrets/jwt-secret");
  if (!existsSync(secretFile))
    throw new LocalApiError(
      "로컬 스택 비밀값이 없다. local-stack up 을 먼저 돌린다",
    );
  const secret = readFileSync(secretFile, "utf-8").trim();
  const encode = (value: object) =>
    Buffer.from(JSON.stringify(value)).toString("base64url");
  const now = Math.floor(Date.now() / 1000);
  const body = `${encode({ alg: "HS256", typ: "JWT" })}.${encode({ sub: email, name: email, iat: now, exp: now + 6 * 3600 })}`;
  return `${body}.${createHmac("sha256", secret).update(body).digest("base64url")}`;
}

/** 첫 관리자의 토큰이다. */
export function adminToken(): string {
  const email = existsSync(USER_ENV_FILE)
    ? parseEnvFile(readFileSync(USER_ENV_FILE, "utf-8")).get(
        "ASSISTANT_FIRST_ADMIN_EMAIL",
      )
    : undefined;
  if (!email)
    throw new LocalApiError(
      `${USER_ENV_FILE} 의 ASSISTANT_FIRST_ADMIN_EMAIL 이 없다. local-stack up 을 먼저 돌린다`,
    );
  return userToken(email);
}

/** 평가 전용 사용자의 토큰이다. */
export const evaluationToken = (): string => userToken(EVALUATION_EMAIL);

const DEFAULT_TIMEOUT_MS = 30_000;

export type CallOptions = {
  /** 응답을 기다리는 상한이다. 주지 않으면 30초다. */
  timeoutMs?: number;
  /** 요청을 보낼 Control Plane 주소다. 테스트가 시험용 서버를 넣는다. */
  baseUrl?: string;
};

/**
 * `/api/v1` 아래 경로를 관리자 토큰으로 부른다. 응답 검사는 부르는 쪽이 한다.
 * 시간이 초과되면 어느 요청인지 알 수 있게 메서드, 경로, 기다린 초만 담은 오류를 낸다. 토큰과 본문, 헤더는 담지 않는다.
 */
export async function call(
  token: string,
  method: string,
  route: string,
  body?: unknown,
  { timeoutMs = DEFAULT_TIMEOUT_MS, baseUrl = BASE_URL }: CallOptions = {},
): Promise<Response> {
  return fetch(`${baseUrl}/api/v1${route}`, {
    method,
    headers: {
      Authorization: `Bearer ${token}`,
      ...(body === undefined ? {} : { "Content-Type": "application/json" }),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(timeoutMs),
  }).catch((error: unknown) => {
    if ((error as Error).name !== "TimeoutError") throw error;
    throw new LocalApiError(
      `${method} /api/v1${route} 요청이 ${timeoutMs / 1000}초 안에 끝나지 않았다`,
    );
  });
}

/** 관리 API 로 아직 없는 중계 서명 비밀만 만든다. 응답의 값과 본문은 로그에 남기지 않는다. */
export async function ensureBrowserGateway(
  token: string,
  request = call,
  wait = sleep,
): Promise<boolean> {
  const readStatus = () =>
    request(token, "GET", "/admin/secrets").catch(() => {
      throw new LocalApiError("서버 비밀값 상태 조회 요청에 응답이 없다");
    });
  let response = await readStatus();
  // HTTP 상태 확인이 기동 작업보다 먼저 끝날 수 있다. 첫 관리자가 등록될 때까지 상태 조회만 다시 한다.
  for (
    let attempt = 0;
    attempt < 15 && (response.status === 401 || response.status === 403);
    attempt += 1
  ) {
    await response.body?.cancel();
    await wait(2_000);
    response = await readStatus();
  }
  if (!response.ok)
    throw new LocalApiError(
      `서버 비밀값 상태를 읽지 못했다 (HTTP ${response.status})`,
    );
  const status = (await response.json().catch(() => null)) as {
    storeAvailable?: boolean;
    browserGateway?: { set?: boolean };
  } | null;
  if (status?.browserGateway?.set === true) return false;
  if (status?.storeAvailable !== true || status.browserGateway?.set !== false)
    throw new LocalApiError(
      "브라우저 중계 서명 비밀을 만들 수 있는 상태가 아니다",
    );

  const created = await request(
    token,
    "POST",
    "/admin/secrets/browser-gateway/regenerate",
  ).catch(() => {
    throw new LocalApiError("브라우저 중계 서명 비밀 생성 요청에 응답이 없다");
  });
  if (!created.ok)
    throw new LocalApiError(
      `브라우저 중계 서명 비밀을 만들지 못했다 (HTTP ${created.status})`,
    );
  const result = (await created.json().catch(() => null)) as {
    browserGateway?: { set?: boolean };
  } | null;
  if (result?.browserGateway?.set !== true)
    throw new LocalApiError(
      "브라우저 중계 서명 비밀이 생성됐는지 확인하지 못했다",
    );
  return true;
}

const SHELL_TOOLSETS = ["terminal", "file", "code_execution"];
const LOCAL_HERMES_LISTENER = "http://fos-local-hermes:8642/p/";

type LocalAgent = {
  code: string;
  hermesProfile: string;
  apiBaseUrl: string;
  runtime: string;
  connectorRemoved: boolean;
};

type Toolsets = { toolsets: { name: string; enabled: boolean }[] };

/** 이 슬롯이 만든 Hermes profile 에서 빠진 셸 기본 도구만 관리 API 로 더한다. */
export async function restoreSandboxDefaults(
  token: string,
  localProfiles: ReadonlySet<string>,
  request = call,
): Promise<{ restored: number; blockedBySkills: number }> {
  const result = { restored: 0, blockedBySkills: 0 };
  if (localProfiles.size === 0) return result;
  const listing = await request(token, "GET", "/admin/agents");
  if (!listing.ok)
    throw new LocalApiError(
      `로컬 에이전트 목록을 읽지 못했다 (HTTP ${listing.status})`,
    );
  const agents = (await listing.json()) as LocalAgent[];
  for (const agent of agents) {
    if (
      agent.runtime !== "HERMES" ||
      agent.connectorRemoved ||
      !localProfiles.has(agent.hermesProfile) ||
      agent.apiBaseUrl !== LOCAL_HERMES_LISTENER + agent.hermesProfile
    )
      continue;

    const route = `/admin/agents/${encodeURIComponent(agent.code)}/tools`;
    const read = await request(token, "GET", route);
    if (!read.ok)
      throw new LocalApiError(
        `로컬 에이전트 ${agent.code} 의 도구를 읽지 못했다 (HTTP ${read.status})`,
      );
    const { toolsets } = (await read.json()) as Toolsets;
    const enabled = toolsets
      .filter((tool) => tool.enabled)
      .map((tool) => tool.name);
    const missing = SHELL_TOOLSETS.filter((name) => !enabled.includes(name));
    if (missing.length === 0) continue;
    const saved = await request(token, "PUT", route, {
      enabled: [...enabled, ...missing],
    });
    if (saved.status === 409) {
      const error = (await saved.json().catch(() => null)) as {
        code?: string;
      } | null;
      if (error?.code === "AGENT_SKILL_REQUESTS_SECRETS") {
        result.blockedBySkills += 1;
        continue;
      }
    }
    if (!saved.ok)
      throw new LocalApiError(
        `로컬 에이전트 ${agent.code} 의 셸 도구를 복구하지 못했다 (HTTP ${saved.status})`,
      );
    const updated = (await saved.json()) as Toolsets;
    if (
      !SHELL_TOOLSETS.every((name) =>
        updated.toolsets.some((tool) => tool.name === name && tool.enabled),
      )
    )
      throw new LocalApiError(
        `로컬 에이전트 ${agent.code} 에 셸 도구가 모두 켜지지 않았다`,
      );
    result.restored += 1;
  }
  return result;
}
