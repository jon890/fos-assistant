import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";

// 2026-12-14 main 정기 실행의 두 폭 평균 초다. 반복문으로 시나리오를 만들거나
// 응답을 오래 기다려 선언 수만으로는 시간을 가늠하기 어려운 파일만 보정한다.
const seconds = new Map([
  ["chat-send-network-safety.spec.ts", 53],
  ["login-card.spec.ts", 45],
  ["approval-card.spec.ts", 34],
  ["observe-running.spec.ts", 30],
  ["model-choice.spec.ts", 28],
  ["ask-card.spec.ts", 27],
  ["handoff-card.spec.ts", 25],
  ["task-card.spec.ts", 24],
  ["work-card.spec.ts", 24],
  ["skills.spec.ts", 24],
  ["my-files.spec.ts", 23],
  ["chat-queue.spec.ts", 23],
]);

/** 긴 파일부터 지금까지 예상 시간이 가장 짧은 묶음에 넣는다. 새 파일도 빠지지 않는다. */
export function shardFiles(
  dir: string,
  shard: string | undefined,
  ignore: string[] = [],
) {
  if (!shard) return "*.spec.ts";
  const [index, count] = shard.split("/").map(Number);
  if (!/^\d+\/\d+$/.test(shard) || index < 1 || index > count)
    throw new Error(`브라우저 shard 번호가 잘못됐다: ${shard}`);
  const names = readdirSync(dir, { recursive: true }).filter(
    (name) => name.endsWith(".spec.ts") && !ignore.includes(name),
  );
  return splitFiles(dir, names, count)[index - 1].map(
    (name) => new RegExp(filePattern(dir, name)),
  );
}

export function filePattern(dir: string, name: string) {
  return `^${RegExp.escape(join(dir, name))}$`;
}

export function splitFiles(dir: string, names: string[], count: number) {
  const files = names
    .toSorted()
    .map((name) => ({
      name,
      weight:
        seconds.get(name) ??
        Math.max(
          1,
          readFileSync(join(dir, name), "utf8").split("test(").length - 1,
        ),
    }))
    .sort((a, b) => b.weight - a.weight);
  const groups = Array.from({ length: count }, () => ({
    weight: 0,
    files: [] as string[],
  }));
  for (const file of files) {
    const group = groups.reduce((a, b) => (a.weight <= b.weight ? a : b));
    group.files.push(file.name);
    group.weight += file.weight;
  }
  return groups.map((group) => group.files);
}
