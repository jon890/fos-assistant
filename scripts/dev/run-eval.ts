#!/usr/bin/env node
// 평가 묶음을 관리자 API 로 시작하고 끝날 때까지 기다려 묶음 결과와 문항 결과 표를 낸다.
// 기능 PR 의 배포 뒤 확인에 쓴다. 계약은 docs/features/admin/agent-quality/design.md 의 「기능 PR 의 배포 뒤 확인」 이 갖는다.
// 주소와 관리자 토큰은 환경 변수로만 받고 출력하지 않는다. 답 본문도 출력하지 않는다. 대화 공개 식별자와 실행 번호만 쓴다.
import { parseArgs } from "node:util";

import { report } from "./run-eval-report.ts";
import {
  EvalJournal,
  fingerprint,
  UUID,
  type ReceiptKey,
} from "./run-eval-journal.ts";

export const TIERS = ["INSTANT", "MEDIUM", "HIGH", "EXTRA_HIGH", "PRO"];
/** 같은 모델 이름에 무료와 유료 경로가 함께 있는 provider 다. 고정 모델이 무료 경로(":free")가 아니면 --allow-paid 없이 거절한다. */
export const FREE_ONLY_PROVIDERS = ["openrouter"];
const EFFORTS = ["none", "low", "medium", "high", "xhigh", "max"];
const DEFAULT_POLL_SECONDS = 15;
const DEFAULT_MAX_WAIT_MINUTES = 240;
const REQUEST_TIMEOUT_MS = 30_000;

export const USAGE = `사용법:
  node scripts/dev/run-eval.ts [--bundle <묶음 id>]... [--tier <모델 단계>] [--poll-seconds <초>] [--max-wait-minutes <분>]
  node scripts/dev/run-eval.ts [--bundle <묶음 id>]... --provider <provider> --model <모델 id> [--reasoning-effort <강도>] [--allow-paid]

--bundle 을 적지 않으면 모든 묶음을 돌린다. 묶음 id 는 backend/quality/src/main/resources/quality/bundles/ 의 파일 이름이다.
--tier 는 ${TIERS.join(", ")} 가운데 하나다. 없으면 평가 사용자에게 걸리는 기본 단계다.
--provider 와 --model 은 단계 대신 모델을 고정한다. 문항 대화의 모든 실행이 그 모델로 돌고, 다른 모델로 돈 실행이 있으면 그 문항은 MODEL_MISMATCH 다.
  --tier 와 함께 쓰지 못한다. provider 가 ${FREE_ONLY_PROVIDERS.join(", ")} 이면 모델 id 가 ":free" 로 끝나야 한다. 유료 모델을 일부러 돌릴 때만 --allow-paid 를 준다.
--resume 은 앞서 보관한 시작 번호의 접수 상태만 읽는다. 번호가 없거나 접수 여부를 모르면 시작하지 않는다.
기존 번호가 있으면 기본 실행도 새로 시작하지 않고 그 번호만 읽는다. 앞 평가가 끝났음을 확인한 뒤 --new 로만 새로 시작한다.
--new 는 기존 평가의 완료를 읽지 못하면 시작하지 않는다. 옛 번호는 지우지 않는다.
기존 실행의 접수를 읽어도 이 명령이 새로 시작했다는 202 응답 기록이 없으면 결과를 보이고 2 로 끝낸다.
보관 번호가 도입되기 전에 응답을 잃은 평가를 이 기능으로 확인하거나 새로 보내지 않는다.
환경 변수: FOS_EVAL_BASE_URL(Control Plane 주소), FOS_EVAL_TOKEN(관리자 토큰)
이미 도는 평가가 있으면 새로 시작하지 않고 그 평가의 번호를 알린 뒤 2 로 끝낸다.
종료 코드: 0 통과(사람 비교 대기 포함). 1 기준 미달. 2 사용법 오류, 요청 실패, 이미 도는 평가, 기다림 초과, 평가 환경 오류`;

export class UsageError extends Error {}

export type PinnedModel = {
  provider: string;
  model: string;
  reasoningEffort: string | null;
};
export type Options = {
  bundles: string[];
  tier: string | null;
  model: PinnedModel | null;
  pollMs: number;
  maxWaitMs: number;
  mode?: "resume" | "new";
};

/** 문항이 쓴 실행의 합이다. 서버의 `EvalResult.ItemUsage` 와 같다. */
export type ItemUsage = {
  executions: number;
  toolCalls: number;
  inputTokens: number;
  outputTokens: number;
  costMicros: number | null;
  currency: string | null;
  served: {
    provider: string | null;
    model: string | null;
    reasoningEffort: string | null;
  }[];
  errorCodes: string[];
};

/** 평가 한 번이다(`GET /api/v1/admin/quality/evals/{publicId}`). 표에 쓰는 칸만 적는다. */
export type EvalView = {
  publicId: string;
  status: "RUNNING" | "PASSED" | "FAILED";
  tier: string | null;
  model?: PinnedModel | null;
  elapsedMs: number | null;
  cleaned: boolean;
  environmentError: boolean;
  bundles: {
    id: string;
    status: string | null;
    passed: number;
    ran: number;
    skipped: number;
    errors: number;
    answer: { reasons: string[] } | null;
  }[];
  items: {
    bundle: string;
    question: string;
    status: string;
    reasonCode: string | null;
    failures: string[];
    elapsedMs: number;
    conversationPublicId: string | null;
    executionIds: number[];
    keep: boolean;
    tag?: string | null;
    usage?: ItemUsage | null;
    usageByModel?: {
      provider: string | null;
      model: string | null;
      executions: number;
      judge: boolean;
    }[];
  }[];
};

function positive(
  value: string | undefined,
  name: string,
  fallback: number,
): number {
  if (value === undefined) return fallback;
  const parsed = Number(value);
  if (!Number.isFinite(parsed) || parsed <= 0)
    throw new UsageError(`${name} 는 양수여야 한다`);
  return parsed;
}

export function parseOptions(argv: string[]): Options | "help" {
  let parsed;
  try {
    parsed = parseArgs({
      args: argv,
      options: {
        bundle: { type: "string", multiple: true },
        tier: { type: "string" },
        provider: { type: "string" },
        model: { type: "string" },
        "reasoning-effort": { type: "string" },
        "allow-paid": { type: "boolean" },
        "poll-seconds": { type: "string" },
        "max-wait-minutes": { type: "string" },
        help: { type: "boolean", short: "h" },
        resume: { type: "boolean" },
        new: { type: "boolean" },
      },
      allowPositionals: false,
    });
  } catch (error) {
    throw new UsageError((error as Error).message);
  }
  const { values } = parsed;
  if (values.help) return "help";
  if (values.resume && values.new)
    throw new UsageError("--resume 과 --new 는 함께 쓰지 못한다");
  if (
    values.resume &&
    (values.bundle ||
      values.tier ||
      values.provider ||
      values.model ||
      values["reasoning-effort"] ||
      values["allow-paid"])
  )
    throw new UsageError("--resume 은 평가 조건을 새로 받지 않는다");
  const bundles = values.bundle ?? [];
  for (const bundle of bundles)
    if (!/^[a-z0-9][a-z0-9-]*$/.test(bundle))
      throw new UsageError(`묶음 id 형식이 틀렸다: ${bundle}`);
  const tier = values.tier ?? null;
  if (tier !== null && !TIERS.includes(tier))
    throw new UsageError(`모르는 모델 단계다: ${tier}`);
  const model = pinnedModel(
    values.provider,
    values.model,
    values["reasoning-effort"],
    values["allow-paid"] ?? false,
  );
  if (model !== null && tier !== null)
    throw new UsageError("--tier 와 --model 은 함께 쓰지 못한다");
  return {
    bundles: [...new Set(bundles)],
    tier,
    model,
    ...(values.resume
      ? { mode: "resume" as const }
      : values.new
        ? { mode: "new" as const }
        : {}),
    pollMs:
      positive(values["poll-seconds"], "--poll-seconds", DEFAULT_POLL_SECONDS) *
      1000,
    maxWaitMs:
      positive(
        values["max-wait-minutes"],
        "--max-wait-minutes",
        DEFAULT_MAX_WAIT_MINUTES,
      ) * 60_000,
  };
}

function pinnedModel(
  rawProvider: string | undefined,
  rawModel: string | undefined,
  rawEffort: string | undefined,
  allowPaid: boolean,
): PinnedModel | null {
  // 서버의 ModelChoice 처럼 앞뒤 공백을 지운 값으로 검사한다. 지우기 전 값으로 보면 " openrouter " 가 무료 경로 검사를 빠져나간다
  const provider = rawProvider?.trim();
  const model = rawModel?.trim();
  const effort = rawEffort?.trim() || undefined;
  if (rawProvider === undefined && rawModel === undefined) {
    if (effort !== undefined)
      throw new UsageError("--reasoning-effort 는 --model 과 함께 쓴다");
    if (allowPaid) throw new UsageError("--allow-paid 는 --model 과 함께 쓴다");
    return null;
  }
  if (!provider || !model)
    throw new UsageError("--provider 와 --model 은 함께 준다");
  if (effort !== undefined && !EFFORTS.includes(effort))
    throw new UsageError(`모르는 강도다: ${effort}`);
  if (
    FREE_ONLY_PROVIDERS.includes(provider.toLowerCase()) &&
    !model.endsWith(":free") &&
    !allowPaid
  )
    throw new UsageError(
      `${provider} 의 모델 id 가 ":free" 로 끝나지 않는다. 유료 경로로 돌리려면 --allow-paid 를 준다`,
    );
  return { provider, model, reasoningEffort: effort ?? null };
}

/** 끝난 평가의 종료 코드다. 환경 오류는 품질 미달이 아니라 돌리는 환경의 문제라 2 다. */
export function exitCodeOf(view: EvalView): number {
  if (view.status === "PASSED") return 0;
  if (view.environmentError) return 2;
  return 1;
}

export { isError, report, summaryByTag } from "./run-eval-report.ts";

function requireEnv(names: string[]): Record<string, string> {
  const missing = names.filter((name) => !process.env[name]);
  if (missing.length > 0)
    throw new UsageError(`환경 변수가 없다: ${missing.join(", ")}`);
  return Object.fromEntries(names.map((name) => [name, process.env[name]!]));
}

/** 기본 주소가 http(s) 주소인지 본다. 틀려도 주소는 오류 문구에 넣지 않는다. */
export function baseUrlOf(value: string): string {
  let parsed: URL;
  try {
    parsed = new URL(value);
  } catch {
    throw new UsageError("FOS_EVAL_BASE_URL 이 주소 형식이 아니다");
  }
  if (parsed.protocol !== "http:" && parsed.protocol !== "https:")
    throw new UsageError("FOS_EVAL_BASE_URL 은 http 나 https 주소여야 한다");
  if (parsed.username || parsed.password || parsed.search || parsed.hash)
    throw new UsageError(
      "FOS_EVAL_BASE_URL 은 인증값이나 질의, 조각을 포함할 수 없다",
    );
  return parsed.href.replace(/\/+$/, "");
}

/**
 * 관리자 API 를 부른다. 실패하면 상태 코드와 응답의 `code` 만 담은 오류를 던진다.
 * 토큰, 주소, 응답 본문은 넣지 않는다. 연결 실패는 `fetch` 의 문구에 주소가 들어 있어 오류 종류 이름만 쓴다.
 */
async function call(
  baseUrl: string,
  token: string,
  method: string,
  path: string,
  body?: unknown,
): Promise<Response> {
  let response: Response;
  try {
    response = await fetch(`${baseUrl}${path}`, {
      method,
      redirect: "error",
      headers: {
        Authorization: `Bearer ${token}`,
        ...(body === undefined ? {} : { "Content-Type": "application/json" }),
      },
      body: body === undefined ? undefined : JSON.stringify(body),
      signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
    });
  } catch (error) {
    throw new Error(
      `${method} ${path} 요청을 보내지 못했다(${error instanceof Error ? error.name : "알 수 없는 오류"})`,
    );
  }
  if (!response.ok) {
    const parsed = (await response.json().catch(() => ({}))) as {
      code?: unknown;
    };
    throw new Error(
      `${method} ${path} 실패: HTTP ${response.status}${typeof parsed.code === "string" && /^[A-Z0-9_]+$/.test(parsed.code) ? ` ${parsed.code}` : ""}`,
    );
  }
  return response;
}

export type EvalRequest = (
  method: string,
  path: string,
  body?: unknown,
) => Promise<Response>;

export async function adminIdOf(request: EvalRequest): Promise<number> {
  let me: { id?: unknown; role?: unknown };
  try {
    const response = await request("GET", "/api/v1/me");
    if (!response.ok) throw new Error();
    me = (await response.json()) as typeof me;
  } catch {
    throw new Error("인증된 관리자를 확인하지 못했다. 평가를 시작하지 않는다.");
  }
  if (
    !me ||
    me.role !== "ADMIN" ||
    typeof me.id !== "number" ||
    !Number.isSafeInteger(me.id) ||
    me.id < 1
  )
    throw new Error("인증된 관리자를 확인하지 못했다. 평가를 시작하지 않는다.");
  return me.id;
}

export async function evalView(response: Response): Promise<EvalView> {
  const view = (await response.json()) as EvalView | null;
  if (
    !view ||
    typeof view.publicId !== "string" ||
    !UUID.test(view.publicId) ||
    !["RUNNING", "PASSED", "FAILED"].includes(view.status) ||
    (view.tier !== null && typeof view.tier !== "string") ||
    (view.elapsedMs !== null &&
      (!Number.isFinite(view.elapsedMs) || view.elapsedMs < 0)) ||
    typeof view.cleaned !== "boolean" ||
    typeof view.environmentError !== "boolean" ||
    !Array.isArray(view.bundles) ||
    !Array.isArray(view.items)
  )
    throw new Error("평가 응답을 확인하지 못했다.");
  return view;
}

export async function receiptView(
  request: EvalRequest,
  key: ReceiptKey,
): Promise<EvalView> {
  try {
    const response = await request(
      "GET",
      `/api/v1/admin/quality/eval-start-receipts/${key.requestId}`,
    );
    if (response.status !== 200)
      throw new Error("접수 조회 응답이 올바르지 않다.");
    return await evalView(response);
  } catch {
    throw new Error(
      "기존 평가의 접수 여부를 확인하지 못했다. 새 평가는 시작하지 않는다. --resume 으로 다시 확인한다.",
    );
  }
}

async function waitForResult(
  request: EvalRequest,
  key: ReceiptKey,
  view: EvalView,
  options: Options,
): Promise<number> {
  const deadline = Date.now() + options.maxWaitMs;
  const publicId = view.publicId;
  while (view.status === "RUNNING") {
    if (Date.now() > deadline) {
      console.error(
        `기다림 상한을 넘겼다. 평가 ${view.publicId} 는 계속 돈다. --resume 으로 같은 접수를 확인한다.`,
      );
      return 2;
    }
    await new Promise((resolve) => setTimeout(resolve, options.pollMs));
    view = await receiptView(request, key);
    if (view.publicId !== publicId)
      throw new Error(
        "접수한 평가 번호가 달라졌다. 새 평가는 시작하지 않는다.",
      );
  }
  console.log(report(view));
  return exitCodeOf(view);
}

async function runEvaluation(
  request: EvalRequest,
  journal: EvalJournal,
  adminId: number,
  options: Options,
): Promise<number> {
  const body = {
    bundles: options.bundles,
    ...(options.tier ? { tier: options.tier } : {}),
    ...(options.model ? { model: options.model } : {}),
  };
  const intentHash = fingerprint(body);
  let previous: ReceiptKey | null;
  try {
    previous = journal.latest();
  } catch {
    throw new Error("보관한 접수 기록을 읽지 못했다. 새로 시작하지 않는다.");
  }
  if (previous) {
    const old = await receiptView(request, previous);
    let observation;
    try {
      observation = journal.observation(previous);
    } catch {
      throw new Error(
        "평가 시작 응답 기록을 읽지 못했다. 새로 시작하지 않는다.",
      );
    }
    if (observation && observation.publicId !== old.publicId)
      throw new Error("접수한 평가 번호가 달라졌다. 새로 시작하지 않는다.");
    if (options.mode !== "new") {
      if (options.mode !== "resume" && previous.intentHash !== intentHash)
        throw new Error(
          "앞서 보낸 평가 조건이 다르다. --resume 으로 접수를 확인한다. 완료 뒤 --new 로 새로 시작한다.",
        );
      console.error(
        `앞서 접수한 평가: ${old.publicId}. 새 실행이 아니라 이미 돌던 평가를 가리킬 수도 있다.`,
      );
      const result = await waitForResult(request, previous, old, options);
      if (observation?.status === 202) return result;
      console.error(
        "이 요청이 새 평가를 시작했는지 확인하지 못했다. 읽은 결과만 보이고 종료 코드는 2 다.",
      );
      return 2;
    }
    if (old.status === "RUNNING")
      throw new Error(
        "앞 평가가 도는 중이다. --resume 으로 확인한다. 새로 시작하지 않는다.",
      );
  } else if (options.mode) {
    throw new Error(
      "보관한 평가 시작 번호가 없다. 접수 여부를 몰라 새로 시작하지 않는다.",
    );
  }
  let key: ReceiptKey;
  try {
    key = journal.claim(previous, intentHash);
  } catch {
    throw new Error(
      "접수 번호를 안전하게 보관하지 못했다. 새로 시작하지 않는다. --resume 으로 확인한다.",
    );
  }
  let started: Response;
  let view: EvalView;
  try {
    started = await request("POST", "/api/v1/admin/quality/evals", {
      ...body,
      requestId: key.requestId,
      expectedAdminId: adminId,
    });
    view = await evalView(started);
    if (started.status !== 200 && started.status !== 202)
      throw new Error("평가 시작 상태를 확인하지 못했다.");
    journal.rememberObservation(key, {
      status: started.status,
      publicId: view.publicId,
    });
  } catch {
    throw new Error(
      "평가 시작 응답을 확인하지 못했다. 번호는 보관했다. --resume 으로 확인하고 다시 시작하지 않는다.",
    );
  }
  if (started.status !== 202) {
    console.error(
      `이미 평가가 돌고 있다: ${view.publicId}. --resume 으로 접수를 확인한다.`,
    );
    return 2;
  }
  console.error(`평가를 시작했다: ${view.publicId}`);
  return waitForResult(request, key, view, options);
}

async function main(argv: string[]): Promise<number> {
  const options = parseOptions(argv);
  if (options === "help") {
    console.log(USAGE);
    return 0;
  }
  const env = requireEnv(["FOS_EVAL_BASE_URL", "FOS_EVAL_TOKEN"]);
  const baseUrl = baseUrlOf(env.FOS_EVAL_BASE_URL);
  const request: EvalRequest = (method, path, body) =>
    call(baseUrl, env.FOS_EVAL_TOKEN, method, path, body);
  const adminId = await adminIdOf(request);
  const journal = new EvalJournal(baseUrl, adminId);
  return runEvaluation(request, journal, adminId, options);
}

if (import.meta.main) {
  main(process.argv.slice(2)).then(
    (code) => process.exit(code),
    (error: unknown) => {
      console.error(
        error instanceof UsageError
          ? `${error.message}\n\n${USAGE}`
          : (error as Error).message,
      );
      process.exit(2);
    },
  );
}
