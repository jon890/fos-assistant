import { afterEach, describe, expect, test } from "bun:test";
import {
  mkdirSync,
  mkdtempSync,
  readdirSync,
  readFileSync,
  rmSync,
  statSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import type { MonthlyMeasurement } from "./measure.ts";
import {
  createUsageFileStore,
  readUsageFile,
  resolveUsageFilePath,
  UsageShrinkError,
} from "./usage_file.ts";

const directories: string[] = [];

function usageFile(): string {
  const directory = mkdtempSync(join(tmpdir(), "usage-file-"));
  directories.push(directory);
  return join(directory, "agent-usage", "snapshots.json");
}

afterEach(() => {
  for (const directory of directories.splice(0))
    rmSync(directory, { recursive: true, force: true });
});

function measurement(month: string, claudeTokens = 1000): MonthlyMeasurement {
  return {
    month,
    claudeTokens,
    codexTokens: 2000,
    grokTokens: 0,
    claudeCostUsd: 1.5,
    codexCostUsd: 2.5,
    sessions: 3,
    unpricedTokens: 0,
    agentHours: 120.5,
    wallHours: 40.2,
  };
}

describe("resolveUsageFilePath", () => {
  test("환경값이 없으면 홈 아래 기본 자리, 있으면 그 절대 경로다", () => {
    expect(resolveUsageFilePath({}, "/home/example")).toBe(
      "/home/example/.fos-career/agent-usage/snapshots.json",
    );
    expect(
      resolveUsageFilePath(
        { CAREER_AGENT_USAGE_FILE: " /data/usage.json " },
        "/home/example",
      ),
    ).toBe("/data/usage.json");
  });

  test("상대 경로는 거절한다", () => {
    expect(() =>
      resolveUsageFilePath(
        { CAREER_AGENT_USAGE_FILE: "usage.json" },
        "/home/example",
      ),
    ).toThrow("절대 경로");
  });
});

describe("createUsageFileStore", () => {
  test("파일이 없으면 빈 목록이고, 처음 쓰면 소유자만 읽고 쓰는 파일이 달 오름차순으로 생긴다", async () => {
    const file = usageFile();
    const store = createUsageFileStore(file);
    expect(await store.listMonths()).toEqual([]);

    expect(
      await store.putMeasured(measurement("2026-02"), "2026-03-01"),
    ).toEqual({ created: true, replaced: false });
    expect(
      await store.putMeasured(measurement("2026-01"), "2026-03-01"),
    ).toEqual({ created: true, replaced: false });

    expect(await store.listMonths()).toEqual(["2026-01", "2026-02"]);
    expect(statSync(file).mode & 0o777).toBe(0o600);
    expect(readdirSync(dirname(file))).toEqual(["snapshots.json"]);
  });

  test("이미 있는 달은 사유 없이 바꾸지 않고, 사유를 주면 값과 사유를 바꾼다", async () => {
    const file = usageFile();
    const store = createUsageFileStore(file);
    await store.putMeasured(measurement("2026-02", 1000), "2026-03-01");

    expect(
      await store.putMeasured(measurement("2026-02", 5), "2026-03-02"),
    ).toEqual({ created: false, replaced: false });
    expect(readUsageFile(file)[0]).toMatchObject({
      claudeTokens: 1000,
      measuredOn: "2026-03-01",
    });

    expect(
      await store.putMeasured(measurement("2026-02", 7000), "2026-03-03", {
        replaceNote: "다른 기기 합계를 더했다",
      }),
    ).toEqual({ created: false, replaced: true });
    const { month: _month, ...firstValues } = measurement("2026-02", 1000);
    expect(readUsageFile(file)).toEqual([
      {
        ...measurement("2026-02", 7000),
        measuredOn: "2026-03-03",
        source: "MEASURED",
        note: "다른 기기 합계를 더했다",
        previous: {
          ...firstValues,
          measuredOn: "2026-03-01",
          source: "MEASURED",
        },
      },
    ]);
  });

  test("사유를 줘도 제공자별 토큰이 기록보다 작으면 던지고 파일을 건드리지 않는다", async () => {
    const file = usageFile();
    const store = createUsageFileStore(file);
    const recorded = { ...measurement("2026-02", 1000), grokTokens: 100 };
    await store.putMeasured(recorded, "2026-03-01");
    const before = readFileSync(file, "utf8");

    await expect(
      store.putMeasured({ ...recorded, claudeTokens: 999 }, "2026-03-03", {
        replaceNote: "다시 쟀다",
      }),
    ).rejects.toThrow(UsageShrinkError);
    await expect(
      store.putMeasured(
        { ...recorded, claudeTokens: 5000, codexTokens: 1999 },
        "2026-03-03",
        { replaceNote: "다시 쟀다" },
      ),
    ).rejects.toThrow("Codex 기록 2,000, 다시 잰 값 1,999");
    await expect(
      store.putMeasured({ ...recorded, grokTokens: 99 }, "2026-03-03", {
        replaceNote: "다시 쟀다",
      }),
    ).rejects.toThrow("Grok 기록 100, 다시 잰 값 99");
    expect(readFileSync(file, "utf8")).toBe(before);
  });

  test("바꾸기 전 값은 한 단계만 남는다", async () => {
    const file = usageFile();
    const store = createUsageFileStore(file);
    await store.putMeasured(measurement("2026-02", 1000), "2026-03-01");
    await store.putMeasured(measurement("2026-02", 2000), "2026-03-02", {
      replaceNote: "첫째",
    });
    await store.putMeasured(measurement("2026-02", 3000), "2026-03-03", {
      replaceNote: "둘째",
    });
    const [snapshot] = readUsageFile(file);
    expect(snapshot?.previous).toMatchObject({
      claudeTokens: 2000,
      note: "첫째",
      measuredOn: "2026-03-02",
    });
    expect(snapshot?.previous).not.toHaveProperty("previous");
  });

  test("사유를 주고 없는 달을 쓰면 새로 만들고 사유를 함께 남긴다", async () => {
    const file = usageFile();
    const store = createUsageFileStore(file);
    expect(
      await store.putMeasured(measurement("2026-02"), "2026-03-03", {
        replaceNote: "다른 기기 합계를 더했다",
      }),
    ).toEqual({ created: true, replaced: false });
    expect(readUsageFile(file)[0]).toMatchObject({
      month: "2026-02",
      note: "다른 기기 합계를 더했다",
    });
  });

  test("에이전트 시간을 재기 전에 쓴 기록도 읽고, 그 달의 시간은 비어 있다", () => {
    const file = usageFile();
    mkdirSync(dirname(file), { recursive: true });
    const {
      agentHours: _agent,
      wallHours: _wall,
      ...old
    } = measurement("2026-02");
    writeFileSync(
      file,
      JSON.stringify({
        schemaVersion: 1,
        snapshots: [{ ...old, measuredOn: "2026-03-01", source: "MEASURED" }],
      }),
    );
    const [snapshot] = readUsageFile(file);
    expect(snapshot?.month).toBe("2026-02");
    expect(snapshot?.agentHours).toBeUndefined();
  });

  test("fillMissing 은 없던 칸만 채우고 토큰과 기존 값은 그대로 두며, 바꾸기 전 값과 사유를 남긴다", async () => {
    const file = usageFile();
    mkdirSync(dirname(file), { recursive: true });
    const {
      agentHours: _agent,
      wallHours: _wall,
      ...old
    } = measurement("2026-02", 1000);
    const oldSnapshot = {
      ...old,
      measuredOn: "2026-03-01",
      source: "MEASURED" as const,
      note: "처음 기록",
    };
    writeFileSync(
      file,
      JSON.stringify({ schemaVersion: 1, snapshots: [oldSnapshot] }),
    );
    const store = createUsageFileStore(file);

    expect(
      await store.fillMissing(measurement("2026-02", 1000), {
        note: "시간을 채운다",
      }),
    ).toEqual({ filled: ["agentHours", "wallHours"] });
    const { month: _month, ...previous } = oldSnapshot;
    expect(readUsageFile(file)).toEqual([
      {
        ...oldSnapshot,
        agentHours: 120.5,
        wallHours: 40.2,
        note: "처음 기록 / 시간을 채운다 (채운 칸: agentHours, wallHours)",
        previous,
      },
    ]);

    const filledOnce = readFileSync(file, "utf8");
    expect(
      await store.fillMissing(measurement("2026-02", 9000), { note: "다시" }),
    ).toEqual({ filled: [] });
    expect(readFileSync(file, "utf8")).toBe(filledOnce);
  });

  test("fillMissing 의 다시 잰 토큰이 기록보다 작으면 일부 세션 기록 기준이라고 note 에 남긴다", async () => {
    const file = usageFile();
    mkdirSync(dirname(file), { recursive: true });
    const { agentHours: _agent, ...old } = measurement("2026-02", 1000);
    writeFileSync(
      file,
      JSON.stringify({
        schemaVersion: 1,
        snapshots: [{ ...old, measuredOn: "2026-03-01", source: "MEASURED" }],
      }),
    );
    const store = createUsageFileStore(file);

    expect(
      await store.fillMissing(
        { ...measurement("2026-02", 10), wallHours: 1 },
        { note: "시간을 채운다" },
      ),
    ).toEqual({ filled: ["agentHours"] });
    const [snapshot] = readUsageFile(file);
    expect(snapshot).toMatchObject({
      claudeTokens: 1000,
      agentHours: 120.5,
      wallHours: 40.2,
    });
    expect(snapshot?.note).toBe(
      "시간을 채운다 (채운 칸: agentHours. 다시 잰 토큰이 기록보다 작아 일부 세션 기록 기준이다)",
    );
  });

  test("fillMissing 은 기록이 없는 달이면 던지고 파일을 만들지 않는다", async () => {
    const file = usageFile();
    await expect(
      createUsageFileStore(file).fillMissing(measurement("2026-02"), {
        note: "사유",
      }),
    ).rejects.toThrow("기록이 없어");
    expect(() => statSync(file)).toThrow();
  });

  test("깨진 JSON, 모르는 꼴, 겹친 달은 던지고 파일을 건드리지 않는다", async () => {
    for (const content of [
      "{",
      JSON.stringify({ schemaVersion: 2, snapshots: [] }),
      JSON.stringify({ schemaVersion: 1, snapshots: [{ month: "2026-13" }] }),
      JSON.stringify({
        schemaVersion: 1,
        snapshots: [1, 2].map(() => ({
          ...measurement("2026-02"),
          measuredOn: "2026-03-01",
          source: "MEASURED",
        })),
      }),
    ]) {
      const file = usageFile();
      mkdirSync(dirname(file), { recursive: true });
      writeFileSync(file, content);
      const store = createUsageFileStore(file);
      await expect(store.listMonths()).rejects.toThrow("사용량 파일");
      await expect(
        store.putMeasured(measurement("2026-03"), "2026-04-01"),
      ).rejects.toThrow("사용량 파일");
      expect(readFileSync(file, "utf8")).toBe(content);
    }
  });
});
