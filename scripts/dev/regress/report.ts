// 실행 기록을 사람이 읽는 보고서로 쓴다.
import { cellKey, type Cell } from "./cells.ts";
import type { RunRecord } from "./record.ts";

export function render(record: RunRecord, fresh: Cell[]): string {
  const lines = [
    `# 로컬 회귀 ${record.startedAt}`,
    "",
    `commit ${record.commit.slice(0, 12)}`,
    "",
  ];
  if (record.stopped) {
    lines.push("## 중간에 멈췄다", "", record.stopped.reason, "");
    for (const left of record.stopped.unfinished) lines.push(`- ${left}`);
    lines.push("");
  }
  const errored = record.cells.filter((cell) => cell.errored);
  if (errored.length > 0) {
    lines.push("## 실행이 실패해 반복을 채우지 못한 칸", "");
    for (const cell of errored)
      lines.push(
        `- ${cellKey(cell)}: 실행 실패 ${cell.errored}번. 판정한 ${cell.runs - cell.errored!}번 중 ${cell.passed}번 통과`,
      );
    lines.push("");
  }
  lines.push(
    fresh.length > 0
      ? `## 새로 실패한 칸 ${fresh.length}개`
      : "## 새로 실패한 칸 없음",
    "",
  );
  for (const cell of fresh)
    lines.push(
      `- ${cellKey(cell)}: ${cell.passed}/${cell.runs} 통과. ${cell.failures.join(" / ")}`,
    );
  lines.push(
    "",
    "## 칸마다 결과와 비용",
    "",
    "| 칸 | 통과 | 실행 실패 | 실패 내용 | 모델 | 모델 호출 | 도구 호출 | 입력 토큰 | 출력 토큰 | 걸린 시간(초) |",
    "| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |",
  );
  for (const cell of record.cells)
    lines.push(
      `| ${cellKey(cell)} | ${cell.passed}/${cell.runs} | ${cell.errored ?? 0} | ${cell.failures.join(" / ") || "-"} | ${cell.models.join(", ") || "-"} | ${cell.executions} | ${cell.toolCalls} | ${cell.inputTokens} | ${cell.outputTokens} | ${Math.round(cell.elapsedMs / 1000)} |`,
    );
  const total = record.cells.reduce(
    (sum, cell) => ({
      in: sum.in + cell.inputTokens,
      out: sum.out + cell.outputTokens,
      calls: sum.calls + cell.executions,
    }),
    { in: 0, out: 0, calls: 0 },
  );
  lines.push(
    "",
    `합계: 모델 호출 ${total.calls}, 입력 토큰 ${total.in}, 출력 토큰 ${total.out}`,
  );
  if (record.blocks) {
    lines.push("", "## 막은 요청", "");
    for (const { scenario, round, blocked, broken } of record.blocks) {
      const total = blocked.reduce((sum, { count }) => sum + count, 0);
      lines.push(`- ${scenario} ${round}번째 회차: ${total}번`);
      for (const { path, count } of blocked)
        lines.push(`  - ${path}: ${count}번`);
      for (const reason of broken)
        lines.push(`  - 막기가 끊긴 적이 있다: ${reason}`);
    }
  }
  if (record.skipped.length > 0) {
    lines.push("", "## 돌리지 않은 시나리오", "");
    for (const skip of record.skipped)
      lines.push(`- ${skip.scenario}: ${skip.reason}`);
  }
  return lines.join("\n") + "\n";
}
