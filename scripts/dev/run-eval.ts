#!/usr/bin/env node
// 평가 묶음을 관리자 API 로 시작하고 끝날 때까지 기다려 묶음 결과와 문항 결과 표를 낸다.
// 기능 PR 의 배포 뒤 확인에 쓴다. 계약은 docs/features/admin/agent-quality/design.md 의 「기능 PR 의 배포 뒤 확인」 이 갖는다.
// 주소와 관리자 토큰은 환경 변수로만 받고 출력하지 않는다. 답 본문도 출력하지 않는다. 대화 공개 식별자와 실행 번호만 쓴다.
import { parseArgs } from "node:util";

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

--bundle 을 적지 않으면 모든 묶음을 돌린다. 묶음 id 는 backend/core/src/main/resources/quality/bundles/ 의 파일 이름이다.
--tier 는 ${TIERS.join(", ")} 가운데 하나다. 없으면 평가 사용자에게 걸리는 기본 단계다.
--provider 와 --model 은 단계 대신 모델을 고정한다. 문항 대화의 모든 실행이 그 모델로 돌고, 다른 모델로 돈 실행이 있으면 그 문항은 MODEL_MISMATCH 다.
  --tier 와 함께 쓰지 못한다. provider 가 ${FREE_ONLY_PROVIDERS.join(", ")} 이면 모델 id 가 ":free" 로 끝나야 한다. 유료 모델을 일부러 돌릴 때만 --allow-paid 를 준다.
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
      },
      allowPositionals: false,
    });
  } catch (error) {
    throw new UsageError((error as Error).message);
  }
  const { values } = parsed;
  if (values.help) return "help";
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

const BUNDLE_STATUS: Record<string, string> = {
  PASSED: "통과",
  FAILED: "미달",
  PENDING_COMPARE: "규칙 통과, 사람 비교 대기",
  EXTERNAL: "밖에서 채점",
};
const ITEM_STATUS: Record<string, string> = {
  PASSED: "통과",
  FAILED: "실패",
  TIMED_OUT: "시간 초과",
  SKIPPED: "건너뜀",
  RUNNING: "도는 중",
};

const cell = (text: string) =>
  text.replaceAll("|", "\\|").replaceAll("\n", " ");
const seconds = (ms: number | null) =>
  ms === null ? "-" : `${Math.round(ms / 1000)}초`;
const percent = (part: number, whole: number) =>
  whole === 0 ? "-" : `${Math.round((part / whole) * 100)}% (${part}/${whole})`;
const money = (micros: number | null, currency: string | null) =>
  micros === null
    ? "-"
    : `${(micros / 1_000_000).toFixed(4)} ${currency ?? ""}`.trim();
const tokens = (usage: ItemUsage | null | undefined) =>
  usage ? `${usage.inputTokens}/${usage.outputTokens}` : "-";
const servedText = (usage: ItemUsage | null | undefined) =>
  usage && usage.served.length > 0
    ? usage.served
        .map(
          (it) =>
            `${it.provider ?? "?"}/${it.model ?? "?"}${it.reasoningEffort ? ` (${it.reasoningEffort})` : ""}`,
        )
        .join(", ")
    : "-";

type Item = EvalView["items"][number];

/** 판정까지 가지 못한 문항이다. 서버의 `EvalJudge.isError` 와 같다. 규칙 미달은 실패 코드가 있어 여기에 들지 않는다. */
export function isError(item: Item): boolean {
  return (
    item.status === "TIMED_OUT" ||
    item.status === "RUNNING" ||
    (item.status === "FAILED" && item.failures.length === 0)
  );
}

/**
 * 작업 유형(문항 `tag`)별 비교표다. 품질 통과율은 판정까지 간 문항 가운데 통과 비율, 완료율은 돈 문항 가운데 판정까지 간 비율이다.
 * 판정까지 가지 못한 까닭(시간 초과, 실행 실패, 무료 한도와 제공업체 오류 코드, 모델 불일치)은 품질 실패와 따로 센다.
 */
export function summaryByTag(items: Item[]): string[] {
  const ran = items.filter((item) => item.status !== "SKIPPED");
  const tags = [...new Set(ran.map((item) => item.tag ?? "-"))];
  const lines = [
    "| 작업 유형 | 품질 통과율 | 완료율 | 평균 시간 | 도구 호출 | 토큰(입력/출력) | 금액 | 판정 못 한 까닭 |",
    "| --- | --- | --- | --- | --- | --- | --- | --- |",
  ];
  for (const tag of tags) {
    const group = ran.filter((item) => (item.tag ?? "-") === tag);
    const judged = group.filter((item) => !isError(item));
    const passed = judged.filter((item) => item.status === "PASSED").length;
    const elapsed =
      group.reduce((sum, item) => sum + item.elapsedMs, 0) / group.length;
    const usages = group
      .map((item) => item.usage)
      .filter((usage): usage is ItemUsage => Boolean(usage));
    const sum = (pick: (usage: ItemUsage) => number) =>
      usages.reduce((total, usage) => total + pick(usage), 0);
    const costs = usages.filter((usage) => usage.costMicros !== null);
    const cost =
      costs.length === 0
        ? null
        : costs.reduce((total, usage) => total + (usage.costMicros ?? 0), 0);
    const reasons = new Map<string, number>();
    for (const item of group.filter(isError)) {
      for (const code of [
        item.status === "TIMED_OUT"
          ? "TIMED_OUT"
          : (item.reasonCode ?? item.status),
        ...(item.usage?.errorCodes ?? []),
      ])
        reasons.set(code, (reasons.get(code) ?? 0) + 1);
    }
    lines.push(
      `| ${cell(tag)} | ${percent(passed, judged.length)} | ${percent(judged.length, group.length)} | ${seconds(elapsed)} | ` +
        `${usages.length === 0 ? "-" : sum((usage) => usage.toolCalls)} | ${usages.length === 0 ? "-" : `${sum((usage) => usage.inputTokens)}/${sum((usage) => usage.outputTokens)}`} | ` +
        `${money(cost, costs[0]?.currency ?? null)} | ${cell([...reasons].map(([code, count]) => `${code} ${count}`).join(", ") || "-")} |`,
    );
  }
  return lines;
}

/** 기능 완료 증거에 붙일 마크다운이다. 묶음 결과 표와 문항 결과 표, 사람 비교로 남긴 대화 목록을 낸다. */
export function report(view: EvalView): string {
  const lines = [
    `평가 ${view.publicId}: ${view.status === "PASSED" ? "통과" : view.environmentError ? "환경 오류" : "미달"}` +
      ` (${view.model ? `고정 모델 ${view.model.provider}/${view.model.model}${view.model.reasoningEffort ? ` 강도 ${view.model.reasoningEffort}` : ""}` : `모델 단계 ${view.tier ?? "기본"}`}` +
      `, ${seconds(view.elapsedMs)}${view.cleaned ? "" : ", 비우기 남음"})`,
    "",
    "| 묶음 | 결과 | 통과 | 돈 문항 | 건너뜀 | 오류 | 기준 미달 |",
    "| --- | --- | --- | --- | --- | --- | --- |",
    ...view.bundles.map(
      (bundle) =>
        `| ${cell(bundle.id)} | ${BUNDLE_STATUS[bundle.status ?? ""] ?? bundle.status ?? "-"} | ${bundle.passed} | ${bundle.ran} | ${bundle.skipped} | ${bundle.errors} | ${cell((bundle.answer?.reasons ?? []).join(", ") || "-")} |`,
    ),
    "",
    "| 묶음 | 문항 | 결과 | 까닭 | 걸린 시간 | 남긴 대화 | 실행 | 도구 호출 | 토큰(입력/출력) | 금액 | 실제로 돈 모델 |",
    "| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |",
    ...view.items.map((item) => {
      const reason = [
        item.reasonCode,
        ...item.failures,
        ...(item.usage?.errorCodes ?? []),
      ]
        .filter((value): value is string => Boolean(value))
        .join(", ");
      return (
        `| ${cell(item.bundle)} | ${cell(item.question)} | ${ITEM_STATUS[item.status] ?? item.status} | ${cell(reason || "-")} | ${seconds(item.elapsedMs)} | ${item.conversationPublicId ?? "-"} | ${item.executionIds.join(", ") || "-"} | ` +
        `${item.usage?.toolCalls ?? "-"} | ${tokens(item.usage)} | ${money(item.usage?.costMicros ?? null, item.usage?.currency ?? null)} | ${cell(servedText(item.usage))} |`
      );
    }),
  ];
  if (view.items.some((item) => item.tag))
    lines.push("", ...summaryByTag(view.items));
  const compare = view.items.filter(
    (item) => item.keep && item.conversationPublicId,
  );
  if (compare.length > 0) {
    lines.push(
      "",
      "사람 비교 문항의 대화는 관리자 「품질」 화면의 평가 기록에서 열어 ChatGPT 의 답과 나란히 본다:",
    );
    for (const item of compare)
      lines.push(
        `- ${item.bundle}/${item.question}: ${item.conversationPublicId}`,
      );
  }
  return lines.join("\n");
}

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
  return value.replace(/\/+$/, "");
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
      `${method} ${path} 실패: HTTP ${response.status}${typeof parsed.code === "string" ? ` ${parsed.code}` : ""}`,
    );
  }
  return response;
}

async function main(argv: string[]): Promise<number> {
  const options = parseOptions(argv);
  if (options === "help") {
    console.log(USAGE);
    return 0;
  }
  const env = requireEnv(["FOS_EVAL_BASE_URL", "FOS_EVAL_TOKEN"]);
  const baseUrl = baseUrlOf(env.FOS_EVAL_BASE_URL);
  const request = (method: string, path: string, body?: unknown) =>
    call(baseUrl, env.FOS_EVAL_TOKEN, method, path, body);
  const started = await request("POST", "/api/v1/admin/quality/evals", {
    bundles: options.bundles,
    ...(options.tier ? { tier: options.tier } : {}),
    ...(options.model ? { model: options.model } : {}),
  });
  let view = (await started.json()) as EvalView;
  if (started.status !== 202) {
    console.error(
      `이미 평가가 돌고 있다: ${view.publicId}. 끝난 뒤 다시 돌린다.`,
    );
    return 2;
  }
  console.error(`평가를 시작했다: ${view.publicId}`);
  const deadline = Date.now() + options.maxWaitMs;
  while (view.status === "RUNNING") {
    if (Date.now() > deadline) {
      console.error(
        `기다림 상한을 넘겼다. 평가 ${view.publicId} 는 계속 돈다. 관리자 「품질」 화면에서 결과를 본다.`,
      );
      return 2;
    }
    await new Promise((resolve) => setTimeout(resolve, options.pollMs));
    view = (await (
      await request("GET", `/api/v1/admin/quality/evals/${view.publicId}`)
    ).json()) as EvalView;
  }
  console.log(report(view));
  return exitCodeOf(view);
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
