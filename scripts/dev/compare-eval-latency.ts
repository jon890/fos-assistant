#!/usr/bin/env node
// #3830 모델 단계와 응답 시간 비교. 이미 저장한 관리자 API 응답만 읽는다. 새 평가나 설정 변경은 하지 않는다.
// 사용법: node scripts/dev/compare-eval-latency.ts <묶음 id> <기준 평가.json> <후보 평가.json> <묶음 응답 시간.json>
// 평가 두 파일은 GET /api/v1/admin/quality/evals/{publicId}, 응답 시간 파일은
// GET /api/v1/admin/quality/eval-bundles/{bundleId}/response-times 의 같은 묶음 응답이다.
// 파일과 결과는 저장소 밖에 둔다. 글 본문, 계정, 대화/실행 번호와 토큰은 출력하지 않는다.
import { readFileSync } from "node:fs";
import { pathToFileURL } from "node:url";
import { isError } from "./run-eval-report.ts";
import type { EvalView } from "./run-eval.ts";

type Item = EvalView["items"][number] & {
  attempt: number;
  definitionVersion: number | null;
};
type Run = Omit<EvalView, "items"> & {
  source: "OPERATIONS" | "LOCAL";
  items: Item[];
};
type Median = number | null;
type Timing = {
  publicId: string;
  tier: string | null;
  model: string | null;
  measuredItems: number;
  firstDisplayMedianMs: Median;
  firstAnswerMedianMs: Median;
  completedMedianMs: Median;
};

const METRICS = [
  "firstDisplayMedianMs",
  "firstAnswerMedianMs",
  "completedMedianMs",
] as const;
const FINISHED = ["PASSED", "FAILED", "TIMED_OUT", "SKIPPED"];
// 화면 동작이 실패하면 까닭 목록이 있어도 채점에 도달하지 않은 것이다.
const evaluationError = (item: Item) =>
  isError(item) ||
  (item.status === "FAILED" && item.reasonCode === "ACTION_FAILED");
const positiveInteger = (value: unknown): value is number =>
  Number.isSafeInteger(value) && (value as number) > 0;

function cohort(run: Run, bundle: string): Map<string, Item> {
  if (run.source !== "OPERATIONS" || !["PASSED", "FAILED"].includes(run.status))
    throw new Error("서버에서 끝난 평가만 비교한다");
  const summary = run.bundles.filter((row) => row.id === bundle);
  if (summary.length !== 1 || !summary[0]?.status)
    throw new Error("끝난 묶음 결과가 하나 있어야 한다");
  const rows = run.items.filter((item) => item.bundle === bundle);
  if (
    rows.length === 0 ||
    rows.length !== summary[0].ran + summary[0].skipped ||
    rows.filter((item) => item.status === "SKIPPED").length !==
      summary[0].skipped ||
    rows.filter((item) => item.status === "PASSED").length !==
      summary[0].passed ||
    rows.filter(evaluationError).length !== summary[0].errors
  )
    throw new Error("묶음과 문항 건수가 다르거나 비었다");
  const entries = new Map<string, Item>();
  for (const item of rows) {
    if (
      !positiveInteger(item.attempt) ||
      !positiveInteger(item.definitionVersion) ||
      !FINISHED.includes(item.status) ||
      typeof item.question !== "string" ||
      !item.question
    )
      throw new Error("회차와 버전을 아는 끝난 문항만 비교한다");
    const key = JSON.stringify([
      item.question,
      item.attempt,
      item.definitionVersion,
    ]);
    if (entries.has(key)) throw new Error("겹친 문항이 있다");
    entries.set(key, item);
  }
  return entries;
}

function timingOf(run: Run, rows: Timing[], count: number): Timing {
  const matching = rows.filter((row) => row.publicId === run.publicId);
  if (matching.length !== 1)
    throw new Error("평가 응답 시간이 하나 있어야 한다");
  const row = matching[0]!;
  if (
    row.tier !== (run.model ? null : run.tier) ||
    row.model !== (run.model?.model ?? null) ||
    !positiveInteger(row.measuredItems) ||
    row.measuredItems > count ||
    METRICS.some(
      (metric) =>
        row[metric] !== null &&
        (!Number.isSafeInteger(row[metric]) || row[metric]! < 0),
    )
  )
    throw new Error("평가 모델 표시나 응답 시간 건수/값이 맞지 않는다");
  return row;
}

function quality(run: Run, items: Item[], timing: Timing) {
  const judged = items.filter(
    (item) => item.status !== "SKIPPED" && !evaluationError(item),
  );
  return {
    tier: run.model ? null : run.tier,
    pinnedModel: run.model
      ? {
          provider: run.model.provider,
          model: run.model.model,
          reasoningEffort: run.model.reasoningEffort,
        }
      : null,
    measuredItems: timing.measuredItems,
    total: items.length,
    passed: judged.filter((item) => item.status === "PASSED").length,
    judged: judged.length,
    errors: items.filter(evaluationError).length,
    skipped: items.filter((item) => item.status === "SKIPPED").length,
    served: [
      ...new Set(
        items.flatMap((item) =>
          (item.usage?.served ?? []).map(
            ({ provider, model, reasoningEffort }) =>
              JSON.stringify([provider, model, reasoningEffort]),
          ),
        ),
      ),
    ]
      .sort()
      .map(
        (value) =>
          JSON.parse(value) as [string | null, string | null, string | null],
      ),
  };
}

/** 같은 문항과 글 버전, 회차 전체를 비교하되 시간 중앙값의 관측 문항이 같은지는 별도 확인한다. */
export function compareBundle(
  bundle: string,
  baseline: Run,
  candidate: Run,
  rows: Timing[],
) {
  if (!bundle || baseline.publicId === candidate.publicId)
    throw new Error("서로 다른 평가 두 개와 묶음이 필요하다");
  const before = cohort(baseline, bundle);
  const after = cohort(candidate, bundle);
  if (
    before.size !== after.size ||
    [...before.keys()].some((key) => !after.has(key))
  )
    throw new Error("문항, 회차 또는 글 버전이 달라 비교할 수 없다");
  const ran = (items: Map<string, Item>) =>
    [...items.values()].filter((item) => item.status !== "SKIPPED").length;
  const first = timingOf(baseline, rows, ran(before));
  const second = timingOf(candidate, rows, ran(after));
  const left = quality(baseline, [...before.values()], first);
  const right = quality(candidate, [...after.values()], second);
  const regressions = [...before].filter(
    ([key, item]) =>
      item.status === "PASSED" && after.get(key)!.status !== "PASSED",
  ).length;
  return {
    bundle,
    baseline: left,
    candidate: right,
    regressions,
    timing: Object.fromEntries(
      METRICS.map((metric) => [
        metric,
        {
          baselineMs: first[metric],
          candidateMs: second[metric],
          // 측정 문항 수가 같아도 지표마다 관측한 문항은 다를 수 있다.
          // API 에서 문항별 관측 값을 확인할 수 없으므로 변화량을 계산하지 않는다.
          comparison: "UNPAIRED_AGGREGATE",
          deltaMs: null,
        },
      ]),
    ),
    notes: [
      "같은 문항/회차/버전의 평가끼리 비교했다. 실제 질문 내용, 환경, 캐시 조건과 모델 선택이 같았는지는 별도 확인한다.",
      "서버의 중앙값은 문항 첫 차례 기준이며 지표마다 관측한 문항이 같은지는 응답에서 알 수 없다. 각 중앙값만 따로 표시하며 변화량은 계산하지 않는다.",
      "통과율/오류/건너뜀, 실제 모델 목록과 반복 결과를 함께 보고 판단한다. 이 결과만으로 기본 단계를 바꾸지 않는다.",
    ],
  };
}

function main(args: string[]) {
  if (args.length !== 4)
    throw new Error("묶음 id 와 평가 두 파일, 응답 시간 파일을 준다");
  const [bundle, baseline, candidate, timings] = args as [
    string,
    string,
    string,
    string,
  ];
  const read = (path: string) => JSON.parse(readFileSync(path, "utf8"));
  console.log(
    JSON.stringify(
      compareBundle(bundle, read(baseline), read(candidate), read(timings)),
      null,
      2,
    ),
  );
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(process.argv[1]).href
) {
  try {
    main(process.argv.slice(2));
  } catch {
    console.error(
      "비교할 수 없다. 두 평가와 같은 묶음 응답 시간의 형식, 문항/회차/버전, 건수를 확인한다.",
    );
    process.exitCode = 1;
  }
}
