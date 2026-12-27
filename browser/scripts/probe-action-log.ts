// 동작 기록에 한 일이 정한 칸으로만 남고 문서 내용이 없는지, 컨테이너를 다시 띄워도 남는지 확인한다(REQ11).

import { FIELDS } from "../service/server/action-log.ts";
import { inside } from "./probe-inside.ts";
import { emit } from "./probe-output.ts";
import { SITE_HOST } from "./probe-site.ts";
import type { Browser } from "./probe-stage.ts";

/** 기록 한 줄이다. 칸의 이름은 FIELDS 가 갖는다. */
type LogRow = {
  op: string;
  caller?: string;
  site?: string;
  code?: string;
  steps?: number;
  kind?: string;
};

/** 기록 줄마다 정한 칸 밖의 칸이 있거나 JSON 이 아닌 줄을 찾는다. */
export function logLineProblems(
  lines: string[],
  fields: readonly string[],
): string[] {
  const problems: string[] = [];
  for (const [index, line] of lines.entries()) {
    let parsed: unknown;
    try {
      parsed = JSON.parse(line);
    } catch {
      problems.push(`log line ${index} is not json`);
      continue;
    }
    const extra = Object.keys(parsed as object).filter(
      (name) => !fields.includes(name),
    );
    if (extra.length)
      problems.push(`log line ${index} has fields ${extra.join(",")}`);
  }
  return problems;
}

/** imagePrefix 와 handoffDialogSessions 는 앞의 확인이 남긴 것이다. lines 는 다시 띄운 뒤의 기록과 견준다. */
export function checkActionLog(
  browser: Browser,
  {
    imagePrefix,
    handoffDialogSessions,
  }: { imagePrefix: string; handoffDialogSessions: number },
): { problems: string[]; lines: string[] } {
  const problems: string[] = [];
  const lines = inside(browser, "log");
  if (inside(browser, "stream_leak"))
    problems.push("서비스 출력에 입력이나 확인 창 본문이 남았다");
  emit({ log_lines: lines.length });
  for (const marker of [
    "probe-private-screen",
    "probe-private-query",
    "probe-private-html",
    "probe-private-text",
    "probe-private-secret",
    "probe-private-dialog",
    "probe-private-prompt-default",
    "probe-display-name",
    "probe-display-title",
    "probe-display-child",
    "probe-dialog",
    "Backspace",
    imagePrefix,
  ]) {
    if (lines.some((line) => line.includes(marker)))
      problems.push("동작 기록에 문서 내용이 남았다");
  }
  const records: LogRow[] = lines.map((line) => JSON.parse(line));
  if (
    !Number.isSafeInteger(handoffDialogSessions) ||
    handoffDialogSessions < 1 ||
    records
      .filter((row) => row.op === "screen.stream")
      .map((row) => row.kind)
      .join(",") !==
      "open,stopped,".repeat(handoffDialogSessions) +
        "open,stopped,open,open,stopped"
  )
    problems.push("원격 화면의 열기와 닫기 기록이 다르다");
  if (
    !records.some((row) => row.op === "screen.read" && row.site === SITE_HOST)
  )
    problems.push("화면 읽기 기록에 사이트가 없다");
  for (const code of ["secret_visible", "too_large"]) {
    if (!records.some((row) => row.code === code && row.site === SITE_HOST))
      problems.push("실패 기록에 사이트가 없다: " + code);
  }
  if (
    records.some((row) => row.op === "screen.tabs" && row.caller === "screen")
  )
    problems.push("원격 화면 목록이 기록에 남았다");
  if (
    !records.some(
      (row) =>
        row.op === "screen.act" && row.steps === 5 && row.site === SITE_HOST,
    )
  )
    problems.push("조작 기록에 단계 수와 사이트가 없다");
  if (
    !records.some(
      (row) =>
        row.op === "screen.entry" && row.steps === 1 && row.site === SITE_HOST,
    ) ||
    !records.some((row) => row.op === "screen.entry" && row.steps === 0)
  )
    problems.push("여는 항목 기록에 누른 수와 사이트가 없다");
  if (
    !records.some(
      (row) =>
        row.op === "screen.navigate" &&
        ["page_unreachable", "navigation_retryable"].includes(row.code ?? ""),
    )
  )
    problems.push("닿지 못한 주소로 가기의 기록이 없다");

  problems.push(...logLineProblems(lines, FIELDS));
  if (!lines.some((line) => line.includes('"op":"startup.trim"')))
    problems.push("startup.trim was not logged");
  return { problems, lines };
}

/** 같은 프로필로 다시 띄워도 앞 기록이 남고 새 기록이 이어진다. */
export function checkLogKept(browser: Browser, before: string[]): string[] {
  const after = inside(browser, "log");
  emit({ log_lines_after_restart: after.length });
  return before.every((line) => after.includes(line)) &&
    after.length > before.length
    ? []
    : ["log lines were lost across container restart"];
}
