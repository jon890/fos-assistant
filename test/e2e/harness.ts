/**
 * 시나리오 파일이 함께 쓰는 것들이다.
 *
 * 러너가 Control Plane 과 fake Hermes 를 띄운 뒤 시나리오마다 {@link Context} 를 넘긴다.
 * 시나리오는 그 문맥으로만 바깥과 이야기하고 포트나 비밀값을 직접 알지 않는다.
 */
import { createHmac } from "node:crypto";
import { parseArgs } from "node:util";
import type { FakeHermes } from "./fake-hermes.ts";

export type Context = {
  /** Control Plane 의 `/api/v1` 까지의 주소 */
  readonly api: string;
  /**
   * 그룹 사용자의 토큰. 먼저 부른 쪽이 admin 이 된다.
   *
   * `signin` 은 로그인 판정 경로만 부르는 토큰이라 신원을 담지 않는다.
   */
  readonly tokens: {
    readonly dad: string;
    readonly kid: string;
    /** 화면에서 더해진 뒤 처음 들어오는 사람. 그 첫 요청에 사용자와 에이전트가 함께 생긴다 */
    readonly aunt: string;
    readonly signin: string;
  };
  /** fake Hermes 가 듣고 있는 주소 */
  readonly hermesBaseUrl: string;
  /** profile 마다 쓰는 API server key. 대역을 하나 더 띄우는 시나리오가 같은 값을 받아야 한다 */
  readonly hermesProfileKey: string;
  /** 실행 완료를 제어하는 fake Hermes */
  readonly hermes: FakeHermes;
  /**
   * Control Plane 프로세스를 강제로 내리고 같은 환경으로 다시 띄워 건강해질 때까지 기다린다.
   *
   * <p>데이터베이스는 파일이라 남지만 메모리에만 있던 turn 잠금과 SSE 구독이 사라진다.
   */
  restartControlPlane(): Promise<void>;
  /** 지금까지 쌓인 Control Plane 로그 전체. 본문 없는 단계 사건을 모으는 시나리오가 읽는다 */
  readBackendLog(): Promise<string>;
  /**
   * 사용량 검사가 실행을 세는 구간의 시작 시각이다.
   *
   * <p>시나리오가 돌기 전에 고정한다. 자정이나 월말을 넘겨도 그 시각 이후의 실행을 한 묶음으로 비교한다.
   */
  readonly countedFrom: string;
};

export type Scenario = {
  readonly name: string;
  /** 이 시나리오가 기대는 상태를 만드는 앞 시나리오다. `--scenario` 로 이것만 골라도 함께 돈다. 러너가 늘 먼저 돌리는 바탕은 적지 않는다. */
  readonly needs?: readonly Scenario[];
  run(context: Context): Promise<void>;
};

/** 명령 인자가 틀렸다. 러너는 아무것도 띄우지 않고 멈춘다. */
export class UsageError extends Error {}

/** `--scenario <이름>` 을 준 순서대로 모은다. 주지 않으면 빈 목록이다. */
export function requestedScenarios(argv: readonly string[]): string[] {
  try {
    const { values } = parseArgs({
      args: [...argv],
      options: { scenario: { type: "string", multiple: true } },
    });
    return values.scenario ?? [];
  } catch (error) {
    throw new UsageError((error as Error).message);
  }
}

/**
 * 고른 시나리오와 그것이 기대는 앞 시나리오를 등록 순서대로 돌려준다. 고르지 않으면 전체다.
 *
 * <p>`base` 는 거의 모든 시나리오가 기대는 사용자와 에이전트를 만든다. 고른 것보다 앞에 등록된 것만 함께 돈다.
 */
export function pickScenarios(
  all: readonly Scenario[],
  base: readonly Scenario[],
  names: readonly string[],
): readonly Scenario[] {
  if (names.length === 0) return all;
  const unknown = names.filter(
    (name) => !all.some((scenario) => scenario.name === name),
  );
  if (unknown.length > 0)
    throw new UsageError(
      `모르는 시나리오다: ${unknown.join(", ")}\n있는 시나리오:\n${all.map((scenario) => `  ${scenario.name}`).join("\n")}`,
    );
  const picked = new Set<Scenario>();
  const add = (scenario: Scenario): void => {
    if (picked.has(scenario)) return;
    picked.add(scenario);
    const index = all.indexOf(scenario);
    for (const before of base) if (all.indexOf(before) < index) add(before);
    for (const needed of scenario.needs ?? []) add(needed);
  };
  for (const scenario of all) if (names.includes(scenario.name)) add(scenario);
  return all.filter((scenario) => picked.has(scenario));
}

/** 그 시나리오만 다시 돌리는 명령이다. 이름에 빈칸이 있어 따옴표로 감싼다. */
export function rerunCommand(name: string): string {
  return `node test/e2e/run.ts --scenario '${name.replaceAll("'", "'\\''")}'`;
}

export class ScenarioFailure extends Error {}

/** 시나리오 안의 단계를 한 줄로 알린다. */
export function step(message: string): void {
  console.log(`   - ${message}`);
}

export function fail(message: string): never {
  throw new ScenarioFailure(message);
}

export function expect(condition: boolean, message: string): void {
  if (!condition) fail(message);
}

/**
 * 웹이 발급하는 것과 같은 짧은 수명의 토큰을 만든다.
 *
 * <p>메일 주소가 같으면 몇 번을 불러도 같은 사용자가 된다. Control Plane 은 이 토큰의 서명만 보고
 * 누구인지 정하므로, 서명을 망가뜨린 토큰은 거절되어야 한다.
 */
export function mintToken(email: string, secret: string): string {
  return sign({ sub: email, name: email }, secret);
}

/**
 * 웹이 로그인 판정을 물을 때 쓰는 토큰을 만든다.
 *
 * <p>아직 아무 사용자도 없는 시점에 쓰는 토큰이라 신원을 담지 않는다. 누구를 묻는지는 요청 본문이
 * 적고, Control Plane 은 `purpose` 가 이 값인 것만 그 경로에서 받는다.
 */
export function mintSignInToken(secret: string): string {
  return sign({ purpose: "signin" }, secret);
}

function sign(claims: Record<string, unknown>, secret: string): string {
  const base64url = (raw: Buffer | string): string =>
    Buffer.from(raw).toString("base64url");

  const header = base64url(JSON.stringify({ alg: "HS256", typ: "JWT" }));
  const now = Math.floor(Date.now() / 1000);
  const payload = base64url(
    JSON.stringify({ ...claims, iat: now, exp: now + 600 }),
  );
  const signature = createHmac("sha256", secret)
    .update(`${header}.${payload}`)
    .digest("base64url");
  return `${header}.${payload}.${signature}`;
}

export type Response = {
  readonly status: number;
  readonly body: string;
  json<T>(): T;
};

type CallOptions = {
  readonly method?: string;
  readonly token?: string;
  readonly body?: unknown;
  readonly signal?: AbortSignal;
};

/** Control Plane 을 부른다. 상태 코드를 던지지 않고 그대로 돌려주므로 거절도 검사할 수 있다. */
export async function call(
  context: Context,
  path: string,
  options: CallOptions = {},
): Promise<Response> {
  const headers: Record<string, string> = {};
  if (options.token) headers.Authorization = `Bearer ${options.token}`;
  if (options.body !== undefined) headers["Content-Type"] = "application/json";

  const response = await fetch(`${context.api}${path}`, {
    method: options.method ?? "GET",
    headers,
    body: options.body === undefined ? undefined : JSON.stringify(options.body),
    signal: options.signal,
  });
  const body = await response.text();
  return {
    status: response.status,
    body,
    json<T>(): T {
      if (body.length === 0) fail(`${path} 가 빈 본문을 돌려줬다`);
      return JSON.parse(body) as T;
    },
  };
}

/**
 * 파일 하나를 multipart 로 올린다. {@link call} 은 JSON 본문만 보내므로 따로 둔다.
 *
 * <p>상태 코드를 던지지 않고 그대로 돌려준다.
 */
export async function upload(
  context: Context,
  path: string,
  options: {
    readonly token: string;
    readonly field: string;
    readonly fileName: string;
    readonly contentType: string;
    readonly bytes: Uint8Array;
  },
): Promise<Response> {
  const form = new FormData();
  form.append(
    options.field,
    new Blob([options.bytes], { type: options.contentType }),
    options.fileName,
  );
  const response = await fetch(`${context.api}${path}`, {
    method: "POST",
    headers: { Authorization: `Bearer ${options.token}` },
    body: form,
  });
  const body = await response.text();
  return {
    status: response.status,
    body,
    json<T>(): T {
      if (body.length === 0) fail(`${path} 가 빈 본문을 돌려줬다`);
      return JSON.parse(body) as T;
    },
  };
}

/** 기대한 상태 코드가 아니면 받은 본문까지 붙여 세운다. */
export function expectStatus(
  response: Response,
  expected: number,
  what: string,
): Response {
  if (response.status !== expected) {
    fail(
      `${what}: HTTP ${expected} 을 기대했는데 ${response.status} 이 왔다\n${response.body}`,
    );
  }
  return response;
}

/** 대화 기록 한 줄에서 이어 받기에 쓰는 칸이다. 다른 줄이 대신한 앞 버전은 `replacesMessageId` 로 안다. */
type HistoryLine = {
  readonly id: number;
  readonly replacesMessageId?: number | null;
};

/**
 * 그 대화의 저장된 기록 전체를 번호 순으로 모은다. 나눠 받는 조회를 최근 30개부터 `hasOlder` 가 거짓일 때까지
 * `before` 로 이어 받는다(docs/features/chat/chat-paging). 커서는 웹처럼 받은 단위(앞 버전이 아닌 줄)의 가장 작은 번호다.
 *
 * <p>200 이 아니면 받은 본문까지 붙여 세운다. 거절을 검사할 때는 {@link call} 로 `/messages/page` 를 부른다.
 */
export async function history<T>(
  context: Context,
  conversationId: string,
  token: string,
  what: string,
): Promise<T[]> {
  const byId = new Map<number, HistoryLine>();
  let query = "";
  for (;;) {
    const page = expectStatus(
      await call(
        context,
        `/chat/conversations/${conversationId}/messages/page${query}`,
        { token },
      ),
      200,
      what,
    ).json<{ messages: HistoryLine[]; hasOlder: boolean }>();
    for (const line of page.messages) byId.set(line.id, line);
    const replaced = new Set(
      page.messages.map((line) => line.replacesMessageId),
    );
    const units = page.messages
      .map((line) => line.id)
      .filter((id) => !replaced.has(id));
    if (!page.hasOlder || units.length === 0) break;
    query = `?before=${Math.min(...units)}`;
  }
  return [...byId.values()].sort((a, b) => a.id - b.id) as T[];
}

/**
 * 부르는 사람의 기본 비서를 그 에이전트로 둔다. 새 대화는 기본 비서로만 열린다(docs/features/chat/assistant-hub/spec.md 의 REQ4).
 *
 * <p>검사 사용자는 허용 목록 없이 토큰으로 들어와 기본 비서가 없다. 테스트 전용 API 로 허용 목록 줄을 쓴다.
 */
export async function usePrimary(
  context: Context,
  token: string,
  agentCode: string,
): Promise<void> {
  expectStatus(
    await call(context, `/test-support/primary-agent/${agentCode}`, {
      method: "PUT",
      token,
    }),
    200,
    `기본 비서를 ${agentCode} 로 두기`,
  );
}

/**
 * 그 에이전트와의 빈 대화를 만들고 공개 식별자를 돌려준다. 그 에이전트를 부르는 사람의 기본 비서로 잠시 둔다.
 *
 * <p>새 대화는 기본 비서로만 열리고 비서가 아닌 대화는 읽기 전용이라(docs/features/chat/assistant-hub/spec.md 의 REQ4, REQ5) 다른
 * 에이전트의 실행을 보는 시나리오가 쓴다. 러너가 시나리오마다 {@link restorePrimaries} 로 되돌린다.
 */
export async function seedConversation(
  context: Context,
  token: string,
  agentCode: string,
): Promise<string> {
  return expectStatus(
    await call(context, "/test-support/chat/conversations", {
      method: "POST",
      token,
      body: { agentCode },
    }),
    200,
    `${agentCode} 와의 대화 만들기`,
  ).json<{ conversationId: string }>().conversationId;
}

/** 부르는 사람의 기본 비서를 없앤다. 기본 비서는 지울 수 없으므로 검사가 만든 에이전트를 지우기 전에 부른다. */
export async function clearPrimary(
  context: Context,
  token: string,
): Promise<void> {
  expectStatus(
    await call(context, "/test-support/primary-agent", {
      method: "DELETE",
      token,
    }),
    200,
    "기본 비서 지우기",
  );
}

/** 그 에이전트를 부르는 사람의 기본 비서로 잠시 둔다. 러너가 시나리오마다 {@link restorePrimaries} 로 되돌린다. */
export async function usePrimaryTemporarily(
  context: Context,
  token: string,
  agentCode: string,
): Promise<void> {
  expectStatus(
    await call(context, `/test-support/primary-agent/${agentCode}/temporary`, {
      method: "PUT",
      token,
    }),
    200,
    `기본 비서를 잠시 ${agentCode} 로 두기`,
  );
}

/** test-support 가 메모리에 든 「잠시 바꾸기 전의 값」 이다. Control Plane 재기동 앞뒤로 옮긴다. */
export type PrimaryOriginals = {
  profiles: Record<string, string | null>;
  owners: Record<string, number | null>;
};

/** 잠시 바꾸기 전의 값을 읽는다. 재기동하면 잃으므로 러너가 내리기 전에 부른다. */
export async function readPrimaryOriginals(
  context: Context,
): Promise<PrimaryOriginals> {
  return expectStatus(
    await call(context, "/test-support/primary-agent/originals", {
      token: context.tokens.dad,
    }),
    200,
    "잠시 바꾸기 전의 기본 비서 읽기",
  ).json<PrimaryOriginals>();
}

/** 읽어 둔 「잠시 바꾸기 전의 값」 을 다시 띄운 Control Plane 에 넣는다. */
export async function rememberPrimaryOriginals(
  context: Context,
  originals: PrimaryOriginals,
): Promise<void> {
  expectStatus(
    await call(context, "/test-support/primary-agent/originals", {
      method: "PUT",
      token: context.tokens.dad,
      body: originals,
    }),
    200,
    "잠시 바꾸기 전의 기본 비서 다시 넣기",
  );
}

/** 잠시 바꾼 기본 비서와 에이전트 주인을 처음 값으로 되돌린다. 바꾼 것이 없으면 그대로다. */
export async function restorePrimaries(context: Context): Promise<void> {
  expectStatus(
    await call(context, "/test-support/primary-agent/restore", {
      method: "POST",
      token: context.tokens.dad,
    }),
    200,
    "잠시 바꾼 기본 비서 되돌리기",
  );
}
