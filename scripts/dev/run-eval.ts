#!/usr/bin/env node
// 평가 묶음을 관리자 API 로 시작하고 끝날 때까지 기다려 묶음 결과와 문항 결과 표를 낸다.
// 기능 PR 의 배포 뒤 확인에 쓴다. 계약은 docs/features/admin/agent-quality/design.md 의 「기능 PR 의 배포 뒤 확인」 이 갖는다.
// 주소와 관리자 토큰은 환경 변수로만 받고 출력하지 않는다. 답 본문도 출력하지 않는다. 대화 공개 식별자와 실행 번호만 쓴다.
import { parseArgs } from "node:util";

export const TIERS = ["INSTANT", "MEDIUM", "HIGH", "EXTRA_HIGH", "PRO"];
const DEFAULT_POLL_SECONDS = 15;
const DEFAULT_MAX_WAIT_MINUTES = 240;
const REQUEST_TIMEOUT_MS = 30_000;

export const USAGE = `사용법:
  node scripts/dev/run-eval.ts [--bundle <묶음 id>]... [--tier <모델 단계>] [--poll-seconds <초>] [--max-wait-minutes <분>]

--bundle 을 적지 않으면 모든 묶음을 돌린다. 묶음 id 는 backend/src/main/resources/quality/bundles/ 의 파일 이름이다.
--tier 는 ${TIERS.join(", ")} 가운데 하나다. 없으면 평가 사용자에게 걸리는 기본 단계다.
환경 변수: FOS_EVAL_BASE_URL(Control Plane 주소), FOS_EVAL_TOKEN(관리자 토큰)
이미 도는 평가가 있으면 새로 시작하지 않고 그 평가의 번호를 알린 뒤 2 로 끝낸다.
종료 코드: 0 통과(사람 비교 대기 포함). 1 기준 미달. 2 사용법 오류, 요청 실패, 이미 도는 평가, 기다림 초과, 평가 환경 오류`;

export class UsageError extends Error {}

export type Options = { bundles: string[]; tier: string | null; pollMs: number; maxWaitMs: number };

/** 평가 한 번이다(`GET /api/v1/admin/quality/evals/{publicId}`). 표에 쓰는 칸만 적는다. */
export type EvalView = {
  publicId: string;
  status: "RUNNING" | "PASSED" | "FAILED";
  tier: string | null;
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
  }[];
};

function positive(value: string | undefined, name: string, fallback: number): number {
  if (value === undefined) return fallback;
  const parsed = Number(value);
  if (!Number.isFinite(parsed) || parsed <= 0) throw new UsageError(`${name} 는 양수여야 한다`);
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
  for (const bundle of bundles) if (!/^[a-z0-9][a-z0-9-]*$/.test(bundle)) throw new UsageError(`묶음 id 형식이 틀렸다: ${bundle}`);
  const tier = values.tier ?? null;
  if (tier !== null && !TIERS.includes(tier)) throw new UsageError(`모르는 모델 단계다: ${tier}`);
  return {
    bundles: [...new Set(bundles)],
    tier,
    pollMs: positive(values["poll-seconds"], "--poll-seconds", DEFAULT_POLL_SECONDS) * 1000,
    maxWaitMs: positive(values["max-wait-minutes"], "--max-wait-minutes", DEFAULT_MAX_WAIT_MINUTES) * 60_000,
  };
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

const cell = (text: string) => text.replaceAll("|", "\\|").replaceAll("\n", " ");
const seconds = (ms: number | null) => (ms === null ? "-" : `${Math.round(ms / 1000)}초`);

/** 기능 완료 증거에 붙일 마크다운이다. 묶음 결과 표와 문항 결과 표, 사람 비교로 남긴 대화 목록을 낸다. */
export function report(view: EvalView): string {
  const lines = [
    `평가 ${view.publicId}: ${view.status === "PASSED" ? "통과" : view.environmentError ? "환경 오류" : "미달"}` +
      ` (모델 단계 ${view.tier ?? "기본"}, ${seconds(view.elapsedMs)}${view.cleaned ? "" : ", 비우기 남음"})`,
    "",
    "| 묶음 | 결과 | 통과 | 돈 문항 | 건너뜀 | 오류 | 기준 미달 |",
    "| --- | --- | --- | --- | --- | --- | --- |",
    ...view.bundles.map((bundle) =>
      `| ${cell(bundle.id)} | ${BUNDLE_STATUS[bundle.status ?? ""] ?? bundle.status ?? "-"} | ${bundle.passed} | ${bundle.ran} | ${bundle.skipped} | ${bundle.errors} | ${cell((bundle.answer?.reasons ?? []).join(", ") || "-")} |`),
    "",
    "| 묶음 | 문항 | 결과 | 까닭 | 걸린 시간 | 남긴 대화 | 실행 |",
    "| --- | --- | --- | --- | --- | --- | --- |",
    ...view.items.map((item) => {
      const reason = [item.reasonCode, ...item.failures].filter((value): value is string => Boolean(value)).join(", ");
      return `| ${cell(item.bundle)} | ${cell(item.question)} | ${ITEM_STATUS[item.status] ?? item.status} | ${cell(reason || "-")} | ${seconds(item.elapsedMs)} | ${item.conversationPublicId ?? "-"} | ${item.executionIds.join(", ") || "-"} |`;
    }),
  ];
  const compare = view.items.filter((item) => item.keep && item.conversationPublicId);
  if (compare.length > 0) {
    lines.push("", "사람 비교 문항의 대화는 관리자 「품질」 화면의 평가 기록에서 열어 ChatGPT 의 답과 나란히 본다:");
    for (const item of compare) lines.push(`- ${item.bundle}/${item.question}: ${item.conversationPublicId}`);
  }
  return lines.join("\n");
}

function requireEnv(names: string[]): Record<string, string> {
  const missing = names.filter((name) => !process.env[name]);
  if (missing.length > 0) throw new UsageError(`환경 변수가 없다: ${missing.join(", ")}`);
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
  if (parsed.protocol !== "http:" && parsed.protocol !== "https:") throw new UsageError("FOS_EVAL_BASE_URL 은 http 나 https 주소여야 한다");
  return value.replace(/\/+$/, "");
}

/**
 * 관리자 API 를 부른다. 실패하면 상태 코드와 응답의 `code` 만 담은 오류를 던진다.
 * 토큰, 주소, 응답 본문은 넣지 않는다. 연결 실패는 `fetch` 의 문구에 주소가 들어 있어 오류 종류 이름만 쓴다.
 */
async function call(baseUrl: string, token: string, method: string, path: string, body?: unknown): Promise<Response> {
  let response: Response;
  try {
    response = await fetch(`${baseUrl}${path}`, {
      method,
      headers: { Authorization: `Bearer ${token}`, ...(body === undefined ? {} : { "Content-Type": "application/json" }) },
      body: body === undefined ? undefined : JSON.stringify(body),
      signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
    });
  } catch (error) {
    throw new Error(`${method} ${path} 요청을 보내지 못했다(${error instanceof Error ? error.name : "알 수 없는 오류"})`);
  }
  if (!response.ok) {
    const parsed = (await response.json().catch(() => ({}))) as { code?: unknown };
    throw new Error(`${method} ${path} 실패: HTTP ${response.status}${typeof parsed.code === "string" ? ` ${parsed.code}` : ""}`);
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
  const request = (method: string, path: string, body?: unknown) => call(baseUrl, env.FOS_EVAL_TOKEN, method, path, body);
  const started = await request("POST", "/api/v1/admin/quality/evals", { bundles: options.bundles, ...(options.tier ? { tier: options.tier } : {}) });
  let view = (await started.json()) as EvalView;
  if (started.status !== 202) {
    console.error(`이미 평가가 돌고 있다: ${view.publicId}. 끝난 뒤 다시 돌린다.`);
    return 2;
  }
  console.error(`평가를 시작했다: ${view.publicId}`);
  const deadline = Date.now() + options.maxWaitMs;
  while (view.status === "RUNNING") {
    if (Date.now() > deadline) {
      console.error(`기다림 상한을 넘겼다. 평가 ${view.publicId} 는 계속 돈다. 관리자 「품질」 화면에서 결과를 본다.`);
      return 2;
    }
    await new Promise((resolve) => setTimeout(resolve, options.pollMs));
    view = (await (await request("GET", `/api/v1/admin/quality/evals/${view.publicId}`)).json()) as EvalView;
  }
  console.log(report(view));
  return exitCodeOf(view);
}

if (import.meta.main) {
  main(process.argv.slice(2)).then(
    (code) => process.exit(code),
    (error: unknown) => {
      console.error(error instanceof UsageError ? `${error.message}\n\n${USAGE}` : (error as Error).message);
      process.exit(2);
    },
  );
}
