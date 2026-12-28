import { writeFile } from "node:fs/promises";
import os from "node:os";
import { firstOptionValue, UsageError } from "../lib/cli.ts";
import {
  formatBillions,
  renderUsageChart,
  toTenths,
  type MissingMonth,
  type UsageBar,
} from "./chart.ts";
import { localDate } from "./daily_file.ts";
import {
  readUsageFile,
  resolveUsageFilePath,
  type UsageSnapshot,
} from "./usage_file.ts";

/**
 * 노트북의 사용량 파일로 GitHub 프로필의 Tokens 배지, Agent hours 배지, 배지 아래 설명, 월별 차트(SVG)를 한 묶음으로 만든다.
 * 비서는 노트북 파일을 읽지 못하므로, 사용자가 이 묶음을 대화에 붙여 넣고 비서가 README 변경안과 차트를 한 승인으로 올린다.
 * 세션 기록이 지워져 재지 못한 달은 지어내지 않고 「기록 없음」 으로 둔다.
 */

export const BUNDLE_KIND = "fos-career-agent-usage";

export type BundleMonth = {
  month: string;
  recorded: boolean;
  estimated?: true;
  coveredDays?: number;
  tokens?: string;
  grokTokens?: number;
  agentHours?: number;
  wallHours?: number;
};

export type ProfileBundle = {
  kind: typeof BUNDLE_KIND;
  schemaVersion: 1;
  months: BundleMonth[];
  /** 토큰 기록이 없는 달. */
  missingMonths: string[];
  /** 토큰은 있지만 에이전트 시간을 재기 전에 기록한 달. */
  hoursMissingMonths: string[];
  /** 캐시 읽기를 포함한 처리 토큰의 합. */
  totalTokens: string;
  grokTokens: number;
  agentHours: number | null;
  /** 사람 1시간당 에이전트 시간. 에이전트 시간 합을 실제 시각 합으로 나눈 값이다. */
  agentHoursPerHumanHour: number | null;
  badges: { tokens: string; agentHours: string | null };
  caption: string;
  chart: string;
};

const usage = `사용법: profile_bundle.ts [--months <1-6>] [--out <파일>]

노트북의 사용량 파일에서 가장 최근에 끝난 달까지 N개월(기본 6)의 배지와 설명, 차트를 묶은 JSON 을 낸다.
가장 오래된 기록보다 앞의 달은 넣지 않는다.
--out 이 없으면 표준 출력에 쓴다. 예: bun profile_bundle.ts | pbcopy 로 복사해 대화에 붙여 넣는다.
가장 최근에 끝난 달이 아직 기록되지 않았으면 수집기(collect_usage.ts)를 먼저 돌리라고 알리고 끝낸다.
`;

const dotted = (month: string) => month.replace("-", ".");

function round1(value: number): number {
  return Math.round(value * 10) / 10;
}

export function buildProfileBundle(
  snapshots: readonly UsageSnapshot[],
  now: Date,
  count = 6,
): ProfileBundle {
  if (!Number.isInteger(count) || count < 1 || count > 6)
    throw new UsageError("--months 는 1 에서 6 사이 정수여야 한다.");
  const latest = localDate(
    new Date(now.getFullYear(), now.getMonth(), 0),
  ).slice(0, 7);
  const byMonth = new Map(
    snapshots.map((snapshot) => [snapshot.month, snapshot]),
  );
  if (!byMonth.has(latest)) {
    throw new Error(
      `${latest} 이 아직 기록되지 않았다. collect_usage.ts 를 먼저 돌린다. 그 달의 세션 기록이 지워졌으면 묶음을 만들지 않는다.`,
    );
  }
  // 가장 오래된 기록보다 앞의 달은 수집기가 돌기 전이라 넣지 않는다. 그 뒤에 빠진 달만 「기록 없음」 이다.
  const earliest = [...byMonth.keys()].sort()[0]!;
  const first = Array.from({ length: count }, (_, index) => {
    const date = new Date(now.getFullYear(), now.getMonth() - count + index, 1);
    return localDate(date).slice(0, 7);
  }).filter((month) => month >= earliest);

  const months: BundleMonth[] = [];
  const slots: Array<UsageBar | MissingMonth> = [];
  const missingMonths: string[] = [];
  const hoursMissingMonths: string[] = [];
  let totalTenths = 0;
  let grokTokens = 0;
  let agentHours = 0;
  let wallHours = 0;
  let hoursMonths = 0;
  for (const month of first) {
    const snapshot = byMonth.get(month);
    if (!snapshot) {
      missingMonths.push(month);
      months.push({ month, recorded: false });
      slots.push({ month, missing: true });
      continue;
    }
    const claudeTenths = toTenths(snapshot.claudeTokens);
    const codexTenths = toTenths(snapshot.codexTokens);
    const grokTenths = toTenths(snapshot.grokTokens);
    const monthTenths = claudeTenths + codexTenths + grokTenths;
    totalTenths += monthTenths;
    grokTokens += snapshot.grokTokens;
    const hasHours =
      snapshot.agentHours !== undefined && snapshot.wallHours !== undefined;
    if (hasHours) {
      agentHours += snapshot.agentHours!;
      wallHours += snapshot.wallHours!;
      hoursMonths += 1;
    } else {
      hoursMissingMonths.push(month);
    }
    months.push({
      month,
      recorded: true,
      ...(snapshot.estimated
        ? { estimated: true, coveredDays: snapshot.coveredDays }
        : {}),
      tokens: formatBillions(monthTenths),
      grokTokens: snapshot.grokTokens,
      ...(hasHours
        ? { agentHours: snapshot.agentHours, wallHours: snapshot.wallHours }
        : {}),
    });
    slots.push({
      month,
      claudeTenths,
      codexTenths,
      grokTenths,
      estimated: snapshot.estimated,
      ...(hasHours ? { agentHours: snapshot.agentHours } : {}),
    });
  }

  const totalTokens = formatBillions(totalTenths);
  const hours = hoursMonths > 0 ? Math.round(agentHours) : null;
  const ratio =
    hoursMonths > 0 && wallHours > 0 ? round1(agentHours / wallHours) : null;
  const range = `${dotted(first[0]!)}~${dotted(first.at(-1)!)}`;
  const agents =
    grokTokens > 0 ? "Claude Code, Codex, Grok" : "Claude Code 와 Codex";
  let caption = `최근 ${first.length}개월(${range}) ${agents} 가 처리한 토큰 ${totalTokens}(캐시 읽기 포함)`;
  if (hours !== null) {
    caption += `, 에이전트가 일한 시간 ${hours}h`;
    if (ratio !== null) caption += `(사람 1시간당 에이전트 ${ratio}시간)`;
  }
  caption += ".";
  const estimatedMonths = months.filter((month) => month.estimated);
  if (estimatedMonths.length > 0)
    caption += ` 추정: ${estimatedMonths.map(({ month }) => dotted(month)).join(", ")}.`;
  if (missingMonths.length > 0)
    caption += ` 기록 없음: ${missingMonths.map(dotted).join(", ")}.`;
  if (hours !== null && hoursMissingMonths.length > 0) {
    caption += ` 에이전트 시간 기록 없음: ${hoursMissingMonths.map(dotted).join(", ")}.`;
  }

  return {
    kind: BUNDLE_KIND,
    schemaVersion: 1,
    months,
    missingMonths,
    hoursMissingMonths,
    totalTokens,
    grokTokens,
    agentHours: hours,
    agentHoursPerHumanHour: ratio,
    badges: {
      tokens: `![Tokens](https://img.shields.io/badge/Tokens-${totalTokens}-26d0ce)`,
      agentHours:
        hours === null
          ? null
          : `![Agent hours](https://img.shields.io/badge/Agent%20hours-${hours}h-7b61ff)`,
    },
    caption,
    chart: renderUsageChart(slots),
  };
}

export async function profileBundleCommand(
  args: string[],
  dependencies: {
    snapshots?: () => UsageSnapshot[];
    now?: Date;
    write?: (target: string, text: string) => Promise<void>;
  } = {},
): Promise<string> {
  const monthsArg = firstOptionValue(args, "--months");
  const out = firstOptionValue(args, "--out");
  const count = monthsArg === undefined ? 6 : Number(monthsArg);
  const snapshots = (
    dependencies.snapshots ??
    (() => readUsageFile(resolveUsageFilePath(process.env, os.homedir())))
  )();
  const text = `${JSON.stringify(buildProfileBundle(snapshots, dependencies.now ?? new Date(), count), null, 1)}\n`;
  if (out)
    await (
      dependencies.write ?? ((target, body) => writeFile(target, body, "utf8"))
    )(out, text);
  return text;
}

if (import.meta.main) {
  const args = process.argv.slice(2);
  if (args.some((arg) => ["help", "--help", "-h"].includes(arg))) {
    process.stdout.write(usage);
    process.exit(0);
  }
  profileBundleCommand(args)
    .then((text) => {
      if (!firstOptionValue(args, "--out")) process.stdout.write(text);
    })
    .catch((error) => {
      process.stderr.write(
        `${error instanceof Error ? error.message : String(error)}\n`,
      );
      if (error instanceof UsageError) process.stderr.write(`\n${usage}`);
      process.exit(error instanceof UsageError ? 2 : 1);
    });
}
