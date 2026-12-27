#!/usr/bin/env bun

import { mkdirSync, writeFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { openCareerStore } from "../lib/career-store/database.ts";
import { careerStoreFailureLine } from "../lib/career-store/errors.ts";
import type { InterviewSource } from "../lib/career-store/interview/source-schema.ts";
import { InterviewSourceStore } from "../lib/career-store/interview/source-store.ts";
import { parseArgs, type OptionSpec } from "../lib/cli.ts";
import { collectInterviewSourceCandidatePool } from "./candidate_pool.ts";

export type InterviewSourcesResult =
  | string
  | InterviewSource[]
  | { source: InterviewSource }
  | { status: "ok"; output: string; candidates: number; sources: number };

const usage = `사용법: interview-sources <list | add | disable | enable | collect>

  list
  add --key <sourceKey> --title <title> --source-class <class> --usages <usage,...> --topics <topic,...> --adapter <adapter> --url <url> [--feed-url <feedUrl>] --note <note>
  disable --key <sourceKey> --note <note>
  enable --key <sourceKey> --note <note>
  collect --output <path> --cache-dir <path>`;

const COMMAND_OPTIONS: Record<string, readonly string[]> = {
  list: [],
  add: [
    "key",
    "title",
    "source-class",
    "usages",
    "topics",
    "adapter",
    "url",
    "feed-url",
    "note",
  ],
  disable: ["key", "note"],
  enable: ["key", "note"],
  collect: ["output", "cache-dir"],
};

type Options = (name: string) => string | undefined;

/** 모르는 옵션은 거절한다. 오타 난 `--feed-url` 을 버리고 저장하면 다른 출처가 된다. */
function readOptions(command: string, args: readonly string[]): Options {
  const { positional, options } = parseArgs([...args], {
    name: `interview-sources ${command}`,
    summary: "",
    options: Object.fromEntries(
      COMMAND_OPTIONS[command]!.map((name): [string, OptionSpec] => [
        `--${name}`,
        { value: true, description: "" },
      ]),
    ),
  });
  // 남은 인자는 토큰이 든 주소일 수 있어 값을 싣지 않는다.
  if (positional.length > 0)
    throw new Error(
      `옵션 이름 없이 남은 인자가 ${positional.length}개 있습니다. 값은 옵션 이름 바로 뒤에 적고, 띄어쓰기가 있으면 따옴표로 묶습니다.`,
    );
  return (name) => options[`--${name}`] as string | undefined;
}

function required(option: Options, name: string): string {
  const found = option(name);
  if (!found?.trim()) throw new Error(`--${name} 값이 필요하다.`);
  return found;
}

function requiredList(option: Options, name: string): string[] {
  return required(option, name)
    .split(",")
    .map((item) => item.trim());
}

async function collect(option: Options): Promise<InterviewSourcesResult> {
  const output = option("output");
  const cacheDir = option("cache-dir");
  if (!output || !cacheDir) {
    throw new Error("collect에는 --output과 --cache-dir가 필요하다.");
  }
  const sources = new InterviewSourceStore(openCareerStore())
    .list()
    .filter((source) => source.enabled);
  if (sources.length === 0) throw new Error("켜진 면접 출처가 없다.");

  const outputPath = resolve(output);
  const cachePath = resolve(cacheDir);
  mkdirSync(dirname(outputPath), { recursive: true });
  mkdirSync(cachePath, { recursive: true });
  const pool = await collectInterviewSourceCandidatePool({
    sources,
    cacheDir: cachePath,
  });
  writeFileSync(outputPath, `${JSON.stringify(pool, null, 2)}\n`, "utf8");
  return {
    status: "ok",
    output: outputPath,
    candidates: pool.candidates.length,
    sources: pool.collectionLog.length,
  };
}

export async function runInterviewQuestionSources(
  args: readonly string[],
): Promise<InterviewSourcesResult> {
  const [command, ...rest] = args;
  if (!command || ["help", "--help", "-h"].includes(command)) return usage;
  if (!Object.hasOwn(COMMAND_OPTIONS, command)) throw new Error(usage);
  const option = readOptions(command, rest);
  if (command === "collect") return collect(option);
  if (command === "list")
    return new InterviewSourceStore(openCareerStore()).list();

  const sourceKey = required(option, "key");
  const note = required(option, "note");
  if (command === "add") {
    const body = {
      sourceKey,
      title: required(option, "title"),
      sourceClass: required(option, "source-class"),
      usages: requiredList(option, "usages"),
      topics: requiredList(option, "topics"),
      adapter: required(option, "adapter"),
      url: required(option, "url"),
      feedUrl: option("feed-url") ?? null,
      note,
    };
    return new InterviewSourceStore(openCareerStore()).add(body);
  }
  return new InterviewSourceStore(openCareerStore()).setEnabled(
    sourceKey,
    command === "enable",
    note,
  );
}

/** 결과와 오류를 `study-sources` 와 같은 모양으로 내고 종료 코드를 돌려준다. */
export async function runInterviewSourcesCommand(
  args: readonly string[],
): Promise<number> {
  try {
    const result = await runInterviewQuestionSources(args);
    console.log(
      typeof result === "string" ? result : JSON.stringify(result, null, 2),
    );
    return 0;
  } catch (error) {
    console.error(
      careerStoreFailureLine(error) ??
        (error instanceof Error ? error.message : String(error)),
    );
    return 1;
  }
}

if (import.meta.main)
  process.exitCode = await runInterviewSourcesCommand(process.argv.slice(2));
