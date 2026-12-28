import { z } from "zod";
import { textAsset } from "../lib/text-asset.ts";
import agentUsageSource from "./agent_usage.py" with { type: "text" };

/** 측정 스크립트 본문. 번들에 넣어 실행 파일 위치와 상관없이 stdin 으로 넘긴다. */
const agentUsageScript = textAsset(agentUsageSource, "agent_usage.py");

export type MonthlyMeasurement = {
  month: string;
  claudeTokens: number;
  codexTokens: number;
  grokTokens: number;
  claudeCostUsd: number;
  codexCostUsd: number;
  sessions: number;
  unpricedTokens: number;
  /** 세션마다 일한 구간을 각각 더한 시간. 하위 에이전트와 병렬 세션이 겹쳐도 따로 센다. */
  agentHours: number;
  /** 같은 구간을 겹치지 않게 합친 실제 시각. 에이전트 시간을 이것으로 나누면 사람 1시간당 에이전트 시간이다. */
  wallHours: number;
};

/** 측정 스크립트의 표준 출력을 돌려준다. 테스트가 대역을 넣는 자리다. */
export type MeasurementRunner = () => Promise<string>;

const count = z.number().int().nonnegative();
const cost = z.number().nonnegative();

const measurementSchema = z.object({
  months: z.array(
    z.object({
      month: z.string().regex(/^\d{4}\.\d{2}$/),
      claude_tokens: count,
      codex_tokens: count,
      grokTokens: count.default(0),
      claude_cost: cost,
      codex_cost: cost,
      sessions: count,
      unpriced_tokens: count,
      agent_hours: cost,
      wall_hours: cost,
    }),
  ),
});

export function parseMeasurement(stdout: string): MonthlyMeasurement[] {
  let json: unknown;
  try {
    json = JSON.parse(stdout);
  } catch {
    throw new Error("측정 출력이 계약과 다르다.");
  }
  const parsed = measurementSchema.safeParse(json);
  if (!parsed.success) throw new Error("측정 출력이 계약과 다르다.");
  return parsed.data.months.map((row) => ({
    month: row.month.replace(".", "-"),
    claudeTokens: row.claude_tokens,
    codexTokens: row.codex_tokens,
    grokTokens: row.grokTokens,
    claudeCostUsd: row.claude_cost,
    codexCostUsd: row.codex_cost,
    sessions: row.sessions,
    unpricedTokens: row.unpriced_tokens,
    agentHours: row.agent_hours,
    wallHours: row.wall_hours,
  }));
}

/** `extraArguments` 는 `--merge <파일>` 처럼 측정 스크립트에 그대로 넘길 인자다. */
export function agentUsageCommand(
  extraArguments: readonly string[] = [],
): string[] {
  return [
    "python3",
    "-",
    ...(extraArguments[0] === "--daily-json"
      ? extraArguments
      : ["--json", ...extraArguments]),
  ];
}

export async function runAgentUsageScript(
  extraArguments: readonly string[] = [],
): Promise<string> {
  const child = Bun.spawn(agentUsageCommand(extraArguments), {
    stdin: new Blob([agentUsageScript]),
    stdout: "pipe",
    stderr: "inherit",
  });
  const [stdout, exitCode] = await Promise.all([
    new Response(child.stdout).text(),
    child.exited,
  ]);
  if (exitCode !== 0) throw new Error("측정 스크립트가 실패했다.");
  return stdout;
}

export async function measureUsage(
  run: MeasurementRunner = runAgentUsageScript,
): Promise<MonthlyMeasurement[]> {
  return parseMeasurement(await run());
}
