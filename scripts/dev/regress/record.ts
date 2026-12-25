// 실행 한 번의 기록을 결과 자리에 남기고, 지난 기록과 견줘 새로 실패한 칸을 고른다.
import {
  existsSync,
  mkdirSync,
  readFileSync,
  readdirSync,
  renameSync,
  writeFileSync,
} from "node:fs";
import { homedir } from "node:os";
import { join } from "node:path";

import type { BlockReport } from "../../../infra/local/docker/request-block.ts";
import { cellKey, wrongCount, type Cell } from "./cells.ts";

export const RESULT_ROOT =
  process.env.FOS_LOCAL_REGRESS_HOME ??
  join(homedir(), ".local/share/fos-assistant/regress");

/**
 * 결과 폴더 이름이다. 시각 뒤에 슬롯 이름을 붙인다.
 * 두 슬롯이 같은 밀리초에 시작하면 시각만으로는 한 보고서가 다른 보고서를 덮는다(실측). 시각이 앞이라 이름순이 시간순이다.
 */
export function resultDirName(startedAt: string, slot: string): string {
  const stamp = startedAt.replace(/[:.]/g, "-");
  return slot === "default" ? stamp : `${stamp}-${slot}`;
}

export type RunRecord = {
  startedAt: string;
  commit: string;
  cells: Cell[];
  skipped: { scenario: string; reason: string }[];
  /** 실행 실패 때문에 남은 반복을 멈췄을 때만 있다 */
  stopped?: { reason: string; unfinished: string[] };
  /** 요청 막기를 켜고 돈 회차마다 하나다. 막은 것이 없어도 남긴다 */
  blocks?: BlockedRound[];
};

/** 한 회차에서 막은 요청의 경로와 횟수다. 주소의 질의 문자열은 남기지 않는다. */
export type BlockedRound = { scenario: string; round: number } & Pick<
  BlockReport,
  "blocked" | "broken"
>;

/**
 * 끝난 반복까지의 결과를 `progress.json` 에 남긴다. 밖에서 시간 상한으로 끊겨도 앞 반복을 잃지 않는다.
 * 다 돈 기록(`result.json`)과 이름을 달리해, 끊긴 실행이 다음 실행의 비교 기준이 되지 않게 한다.
 */
export function writeProgress(dir: string, record: RunRecord): void {
  mkdirSync(dir, { recursive: true });
  const draft = join(dir, "progress.json.tmp");
  writeFileSync(draft, JSON.stringify(record, null, 2) + "\n");
  renameSync(draft, join(dir, "progress.json"));
}

/** 지난 실행 기록을 오래된 것부터 읽는다. */
export function pastRecords(): RunRecord[] {
  if (!existsSync(RESULT_ROOT)) return [];
  return readdirSync(RESULT_ROOT)
    .filter((name) => existsSync(join(RESULT_ROOT, name, "result.json")))
    .sort()
    .map(
      (name) =>
        JSON.parse(
          readFileSync(join(RESULT_ROOT, name, "result.json"), "utf-8"),
        ) as RunRecord,
    );
}

/** 칸마다 가장 최근 결과다. 기록이 없으면 null 이다. */
export function latestCells(records: RunRecord[]): Cell[] | null {
  if (records.length === 0) return null;
  const latest = new Map<string, Cell>();
  for (const record of records)
    for (const cell of record.cells) {
      // 판정한 답이 하나도 없는 결과는 품질을 말해 주지 않아 앞 기준을 남긴다
      if (cell.errored && cell.passed === 0 && wrongCount(cell) === 0) continue;
      latest.set(cellKey(cell), cell);
    }
  return [...latest.values()];
}

/**
 * 이번에 한 번이라도 틀렸고 그 칸의 가장 최근 결과는 모두 통과였던 칸이다. 전에 없던 칸은 새 칸이라 넣지 않는다.
 * 실행 하나가 아니라 칸마다 가장 최근 결과와 비교한다. 낮에 일부 시나리오만 돌린 실행이 밤 실행의 기준을 가리지 않게 하려는 것이다.
 */
export function newFailures(current: Cell[], previous: Cell[] | null): Cell[] {
  if (!previous) return [];
  const before = new Map(previous.map((cell) => [cellKey(cell), cell]));
  return current.filter((cell) => {
    const old = before.get(cellKey(cell));
    return (
      wrongCount(cell) > 0 &&
      old !== undefined &&
      wrongCount(old) === 0 &&
      old.passed > 0
    );
  });
}
