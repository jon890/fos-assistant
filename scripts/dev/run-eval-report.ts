import type { EvalView, ItemUsage } from "./run-eval.ts";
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
