import { describe, expect, test } from "bun:test";
import { UsageError } from "../lib/cli.ts";
import { buildProfileBundle, profileBundleCommand } from "./profile_bundle.ts";
import type { UsageSnapshot } from "./usage_file.ts";

const now = new Date("2031-07-01T03:00:00Z");

function snapshot(
  month: string,
  claudeTokens: number,
  codexTokens: number,
  hours?: [number, number],
): UsageSnapshot {
  return {
    month,
    claudeTokens,
    codexTokens,
    grokTokens: 0,
    claudeCostUsd: 0,
    codexCostUsd: 0,
    sessions: 1,
    unpricedTokens: 0,
    measuredOn: "2031-07-01",
    source: "MEASURED",
    ...(hours ? { agentHours: hours[0], wallHours: hours[1] } : {}),
  };
}

describe("buildProfileBundle", () => {
  test("오른쪽 최고 막대에 Grok을 쌓고 합계 글자보다 위에 범례를 둔다", () => {
    const bundle = buildProfileBundle(
      [
        ...["01", "02", "03", "04", "05"].map((month) =>
          snapshot(`2031-${month}`, 1_000_000_000, 0),
        ),
        { ...snapshot("2031-06", 1_000_000_000, 0), grokTokens: 4_000_000_000 },
      ],
      now,
    );
    expect(bundle.months.at(-1)).toMatchObject({
      tokens: "5.0B",
      grokTokens: 4_000_000_000,
    });
    expect(bundle.badges.tokens).toContain("Tokens-10.0B");
    expect(bundle.grokTokens).toBe(4_000_000_000);
    expect(bundle.caption).toContain("Claude Code, Codex, Grok");
    expect(bundle.chart).toContain('fill="#f6ad55"');
    expect(bundle.chart).toMatch(/y="17"[^>]*>Grok<\/text>/);
    expect(bundle.chart).toMatch(/y="34.0"[^>]*>5.0B<\/text>/);
  });

  test("가장 최근에 끝난 달까지 N개월을 묶고 기록이 지워진 달은 기록 없음으로 둔다", () => {
    const bundle = buildProfileBundle(
      [
        snapshot("2031-04", 1_000_000_000, 500_000_000),
        snapshot("2031-06", 2_000_000_000, 0, [300, 100]),
        // 창 밖의 달은 넣지 않는다
        snapshot("2031-01", 9_000_000_000, 0, [900, 100]),
      ],
      now,
      3,
    );
    expect(bundle.months).toEqual([
      { month: "2031-04", recorded: true, tokens: "1.5B", grokTokens: 0 },
      { month: "2031-05", recorded: false },
      {
        month: "2031-06",
        recorded: true,
        tokens: "2.0B",
        grokTokens: 0,
        agentHours: 300,
        wallHours: 100,
      },
    ]);
    expect(bundle.missingMonths).toEqual(["2031-05"]);
    expect(bundle.hoursMissingMonths).toEqual(["2031-04"]);
    expect(bundle.totalTokens).toBe("3.5B");
    expect(bundle.agentHours).toBe(300);
    expect(bundle.agentHoursPerHumanHour).toBe(3);
    expect(bundle.badges).toEqual({
      tokens: "![Tokens](https://img.shields.io/badge/Tokens-3.5B-26d0ce)",
      agentHours:
        "![Agent hours](https://img.shields.io/badge/Agent%20hours-300h-7b61ff)",
    });
    expect(bundle.caption).toContain("캐시 읽기 포함");
    expect(bundle.caption).toContain("기록 없음: 2031.05.");
    expect(bundle.caption).toContain("에이전트 시간 기록 없음: 2031.04.");
    expect(bundle.chart).toContain(">기록 없음</text>");
    expect(bundle.chart).toContain(">300h</text>");
  });

  test("가장 오래된 기록보다 앞의 달은 창에 넣지 않는다", () => {
    const bundle = buildProfileBundle(
      [
        snapshot("2031-05", 1_000_000_000, 0),
        snapshot("2031-06", 1_000_000_000, 0),
      ],
      now,
    );
    expect(bundle.months.map((month) => month.month)).toEqual([
      "2031-05",
      "2031-06",
    ]);
    expect(bundle.missingMonths).toEqual([]);
    expect(bundle.caption).toContain("최근 2개월(2031.05~2031.06)");
  });

  test("연도를 넘는 창도 달을 차례로 만든다", () => {
    const bundle = buildProfileBundle(
      [
        snapshot("2030-11", 1_000_000_000, 0),
        snapshot("2030-12", 1_000_000_000, 0),
      ],
      new Date("2031-01-05T00:00:00Z"),
      2,
    );
    expect(bundle.months.map((month) => month.month)).toEqual([
      "2030-11",
      "2030-12",
    ]);
  });

  test("시간을 잰 달이 없으면 시간 배지가 없고 설명에도 시간이 없다", () => {
    const bundle = buildProfileBundle(
      [snapshot("2031-06", 1_000_000_000, 0)],
      now,
      1,
    );
    expect(bundle.badges.agentHours).toBeNull();
    expect(bundle.agentHoursPerHumanHour).toBeNull();
    expect(bundle.caption).not.toContain("에이전트");
  });

  test("사용량이 적어 모든 달이 0.0B 로 반올림돼도 묶음을 만든다", () => {
    const bundle = buildProfileBundle(
      [snapshot("2031-06", 10_000_000, 1_000_000, [5, 2])],
      now,
      1,
    );
    expect(bundle.totalTokens).toBe("0.0B");
    expect(bundle.agentHours).toBe(5);
    expect(bundle.chart).toContain(">0.0B</text>");
  });

  test("가장 최근에 끝난 달이 아직 기록되지 않았으면 묶지 않는다", () => {
    expect(() =>
      buildProfileBundle([snapshot("2031-05", 1_000_000_000, 0)], now),
    ).toThrow("collect_usage.ts");
  });

  test("달 수가 1 에서 6 밖이면 사용법 오류다", () => {
    for (const count of [0, 7, 1.5]) {
      expect(() =>
        buildProfileBundle([snapshot("2031-06", 1, 0)], now, count),
      ).toThrow(UsageError);
    }
  });
});

describe("profileBundleCommand", () => {
  test("--out 을 주면 그 파일에 같은 JSON 을 쓴다", async () => {
    const written: Array<[string, string]> = [];
    const text = await profileBundleCommand(
      ["--months", "1", "--out", "/tmp/bundle.json"],
      {
        snapshots: () => [snapshot("2031-06", 1_000_000_000, 0, [10, 5])],
        now,
        write: async (target, body) => {
          written.push([target, body]);
        },
      },
    );
    expect(written).toEqual([["/tmp/bundle.json", text]]);
    expect(JSON.parse(text)).toMatchObject({
      kind: "fos-career-agent-usage",
      schemaVersion: 1,
      totalTokens: "1.0B",
    });
  });
});
