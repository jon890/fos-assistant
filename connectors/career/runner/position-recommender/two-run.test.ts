import { afterEach, expect, test } from "bun:test";
import {
  existsSync,
  mkdirSync,
  mkdtempSync,
  readdirSync,
  readFileSync,
  writeFileSync,
} from "node:fs";
import { join } from "node:path";
import { memoryBodyFingerprint } from "../lib/career-store/context.ts";
import { openCareerStore } from "../lib/career-store/database.ts";
import {
  legacyCase,
  materializeBody,
  PREFIX,
} from "../lib/career-store/positions/legacy-fixture.ts";
import {
  restoreCareerWorkspaceEnv,
  useCareerWorkspaceEnv,
} from "../lib/career-store/test-support.ts";
import { collectLivePostings, parseArgs } from "./collect_live_postings.ts";
import { posting } from "./feedback/exclusions.fixture.ts";
import type { Posting } from "./live-postings/types.ts";
import {
  defaultOperations,
  runPositionCommand,
  type PositionRunOperations,
} from "./position_run.ts";
import { runDirectoryPaths } from "./run-dir.ts";

/**
 * 공고 추천을 같은 작업 폴더에서 두 번 돌린다. 외부 사이트 수집만 대역이고,
 * 제외 규칙 적용, 저장, 큐, 반영, 추천, 리포트는 실제 실행기 경로다.
 */
afterEach(restoreCareerWorkspaceEnv);

const POLICY = {
  schemaVersion: 4,
  dailyAnalysisLimit: 20,
  defaultCompanyTier: 3,
  dailyCompanyTierLimit: 5,
  companyTierStaleAfterDays: 90,
};

function listing(
  key: string,
  company: string,
  mainTasks = "LLM 서비스의 서버를 개발한다",
): Posting {
  return {
    ...posting,
    company,
    title: `Server Developer (AI Platform) ${key}`,
    url: `https://toss.im/career/job-detail?job_id=${key}`,
    identityHash: `toss-careers:${key}`,
    mainTasks,
  };
}

const tierTemplate = (
  materializeBody(
    `${PREFIX}/company-tier-runs/x/results`,
    legacyCase("ok-08-post-company-tier-results").request.body,
  ) as {
    results: Array<Record<string, unknown>>;
  }
).results[0]!;
const analysisTemplate = (
  legacyCase("ok-10-post-analysis-results").request.body as {
    results: Array<Record<string, unknown>>;
  }
).results[0]!;

function readJson<T>(path: string): T {
  return JSON.parse(readFileSync(path, "utf8")) as T;
}

function writeJson(path: string, value: unknown): void {
  writeFileSync(path, `${JSON.stringify(value, null, 2)}\n`);
}

function operationsWith(postings: Posting[]): PositionRunOperations {
  return {
    ...defaultOperations,
    // 회사 근거 수집은 외부 사이트를 부르므로 이 검사에서는 건너뛴다.
    collectEvidence: undefined,
    async collect(paths) {
      return collectLivePostings(
        parseArgs(["--source", "toss", "--output", paths.postingCandidates]),
        [
          {
            id: "toss-careers",
            name: "fixture",
            collect: async () => postings,
          },
        ],
      );
    },
  };
}

type Queue = {
  candidates: Array<{
    positionId: string;
    analysisStatus: string;
    resultStatus: string;
    posting: { title: string };
  }>;
};

/** 스킬처럼 `inputs/position-*` 폴더에 기준 파일을 쓰고 `collect` 의 인자를 돌려준다. */
function writeInputs(root: string, inputs: Record<string, string>): string[] {
  if (Object.keys(inputs).length === 0) return [];
  mkdirSync(join(root, "inputs"), { recursive: true });
  const directory = mkdtempSync(join(root, "inputs", "position-"));
  const args = Object.entries(inputs).flatMap(([option, body]) => {
    const file = join(directory, `${option.slice(2)}.md`);
    writeFileSync(file, body);
    return [option, file];
  });
  const preferences = inputs["--preferences"];
  if (preferences?.trim()) {
    args.push("--preferences-fingerprint", memoryBodyFingerprint(preferences));
  }
  return args;
}

/** `번호 | 회사 | 제목` 줄의 번호다. */
const numberOf = (line: string) => Number(line.split(" | ")[0]);

/** 실행 폴더 하나로 수집부터 리포트까지 돌리고, 분석 큐와 추천 결과를 돌려준다. */
async function runOnce(
  root: string,
  name: string,
  postings: Posting[],
  inputs: Record<string, string> = { "--preferences": "- AI 서비스 백엔드" },
  /** 모델 대신 볼 공고를 고른다. 기본은 목록 순서 그대로다. */
  choose: (titles: string[]) => number[] = (titles) => titles.map(numberOf),
  finalizeArgs: string[] = [],
) {
  const directory = join(root, "runs", `position-recommendation-${name}`);
  mkdirSync(directory, { recursive: true });
  const paths = runDirectoryPaths(directory);
  const lines: string[] = [];
  const options = {
    operations: operationsWith(postings),
    writeLine: (line: string) => lines.push(line),
  };
  const run = async (command: string, args: string[] = []) => {
    const model =
      command === "prepare" ||
      command === "commit-company-tiers" ||
      command === "commit-analyses"
        ? ["--run-model", process.env.FOS_RUN_MODEL ?? ""]
        : [];
    const code = await runPositionCommand(
      [command, "--run", directory, ...model, ...args],
      options,
    );
    expect(`${command}:${code}`, lines.join("\n")).toBe(`${command}:0`);
  };

  await run("collect", writeInputs(root, inputs));
  const titles = readFileSync(paths.postingList, "utf8")
    .split("\n")
    .filter(Boolean);
  writeJson(paths.postingOrder, {
    ...readJson<Record<string, unknown>>(paths.postingOrder),
    order: choose(titles),
  });
  await run("prepare");
  const companyCount = existsSync(paths.companyTierQueue)
    ? readJson<{ companies: Array<{ companyKey: string }> }>(
        paths.companyTierQueue,
      ).companies.length
    : 0;
  if (companyCount > 0) {
    const queue = readJson<{ companies: Array<{ companyKey: string }> }>(
      paths.companyTierQueue,
    );
    const updates = readJson<Record<string, unknown>>(paths.companyTierUpdates);
    writeJson(paths.companyTierUpdates, {
      ...updates,
      results: queue.companies.map((company) => ({
        ...tierTemplate,
        companyKey: company.companyKey,
      })),
    });
    await run("commit-company-tiers");
  }
  const queue = readJson<Queue>(paths.analysisQueue);
  const open = queue.candidates.filter(
    (candidate) => candidate.resultStatus === "pending",
  );
  if (open.length > 0) {
    const updates = readJson<Record<string, unknown>>(paths.analysisUpdates);
    writeJson(paths.analysisUpdates, {
      ...updates,
      results: open.map((candidate) => ({
        ...analysisTemplate,
        positionId: candidate.positionId,
      })),
    });
    await run("commit-analyses");
  }
  await run("finalize", finalizeArgs);
  const recommendation = readJson<{
    ranking: Array<{ candidateId: string; company: string }>;
    analysisSummary: {
      analyzedNowCount: number;
      reusedCount: number;
      pendingCount: number;
      personalExcludedCount: number;
    };
  }>(paths.recommendation);
  return { companyCount, queue, recommendation, lines, paths };
}

test("두 번째 실행은 바뀌지 않은 공고를 다시 분석하지 않고 제외한 공고를 후보에 넣지 않는다", async () => {
  const root = useCareerWorkspaceEnv();
  const settings = join(root, "settings");
  mkdirSync(settings);
  writeJson(join(settings, "policy.json"), POLICY);
  const excluded = listing("excluded", "제외 회사");
  writeJson(join(settings, "exclusions.json"), {
    schemaVersion: 2,
    exclusions: [
      {
        scope: "posting",
        source: excluded.source,
        identityHash: excluded.identityHash,
        url: excluded.url,
        decisionKind: "manual",
        reason: "지원하지 않기로 했다",
        evidenceUrls: [excluded.url],
        decidedAt: "2026-11-01",
      },
    ],
  });
  const output: string[] = [];
  const write = (line: string) => output.push(line);
  expect(
    await runPositionCommand(
      ["configure-policy", "--input", join(settings, "policy.json")],
      {
        writeLine: write,
      },
    ),
  ).toBe(0);
  expect(
    await runPositionCommand(
      ["exclusions", "put", "--input", join(settings, "exclusions.json")],
      {
        writeLine: write,
      },
    ),
  ).toBe(0);
  expect(
    await runPositionCommand(["exclusions", "get"], { writeLine: write }),
  ).toBe(0);
  expect(JSON.parse(output.at(-1)!).exclusions).toHaveLength(1);

  const first = await runOnce(root, "first", [
    listing("a", "회사 A"),
    listing("b", "회사 B"),
    excluded,
  ]);
  expect(first.companyCount).toBe(2);
  expect(
    first.queue.candidates.map((candidate) => candidate.analysisStatus),
  ).toEqual(["new", "new"]);
  expect(
    first.recommendation.ranking.map((entry) => entry.company).sort(),
  ).toEqual(["회사 A", "회사 B"]);
  expect(first.recommendation.analysisSummary).toMatchObject({
    analyzedNowCount: 2,
    reusedCount: 0,
    personalExcludedCount: 1,
  });
  const reportLine = first.lines.find((line) =>
    line.startsWith("리포트 사본: "),
  )!;
  const reportCopy = reportLine.slice("리포트 사본: ".length);
  expect(reportCopy).toMatch(/\/reports\/\d{4}-\d{2}-\d{2}-position\.html$/);
  expect(readFileSync(reportCopy, "utf8")).toBe(
    readFileSync(first.paths.report, "utf8"),
  );

  // 두 번째 실행: A 는 그대로, B 는 주요 업무가 바뀌었다. 제외한 공고도 다시 수집된다.
  const second = await runOnce(root, "second", [
    listing("a", "회사 A"),
    listing("b", "회사 B", "에이전트 플랫폼의 서버를 개발한다"),
    excluded,
  ]);
  expect(second.companyCount).toBe(0);
  expect(
    second.queue.candidates.map((candidate) => [
      candidate.posting.title,
      candidate.analysisStatus,
    ]),
  ).toEqual([["Server Developer (AI Platform) b", "changed"]]);
  expect(
    second.recommendation.ranking.map((entry) => entry.company).sort(),
  ).toEqual(["회사 A", "회사 B"]);
  expect(second.recommendation.analysisSummary).toMatchObject({
    analyzedNowCount: 1,
    reusedCount: 1,
    pendingCount: 0,
    personalExcludedCount: 1,
  });

  const db = openCareerStore();
  expect(db.get("SELECT COUNT(*) AS n FROM position_analyses")).toEqual({
    n: 3,
  });
  expect(
    db.get("SELECT COUNT(*) AS n FROM position_recommendation_runs"),
  ).toEqual({ n: 2 });
  expect(
    db.get(
      "SELECT COUNT(*) AS n FROM positions WHERE company_name = '제외 회사'",
    ),
  ).toEqual({
    n: 0,
  });
  expect(db.get("SELECT COUNT(*) AS n FROM company_tier_assessments")).toEqual({
    n: 2,
  });
});

test("역할 선호와 분석 정책이 없는 새 저장소도 수집부터 리포트까지 끝나고 기본값을 알린다", async () => {
  const root = useCareerWorkspaceEnv();
  const run = await runOnce(root, "new", [listing("a", "회사 A")], {});
  expect(run.recommendation.ranking.map((entry) => entry.company)).toEqual([
    "회사 A",
  ]);
  expect(run.lines).toContain("후보자 기준: 받지 않음. 빈 기준으로 이어 간다");
  expect(run.lines).toContain("지원 이력: 받지 않음");
  expect(run.lines).toContain(
    "분석 정책: 정한 적이 없어 기본값을 썼다. 공고 분석 5건, 회사 판정 5곳",
  );
  expect(
    openCareerStore().get("SELECT COUNT(*) AS n FROM position_analysis_policy"),
  ).toEqual({ n: 0 });
});

test("확정, 이번 기준, 확정 순서로 돌면 마지막은 첫 분석만 다시 쓰고 기준 글은 HTML 에 없다", async () => {
  const root = useCareerWorkspaceEnv();
  const postings = [listing("a", "회사 A")];
  const confirmed = { "--preferences": "- 표지확정선호 백엔드" };
  const first = await runOnce(root, "first", postings, confirmed);
  const assumed = await runOnce(root, "assumed", postings, {
    "--run-basis": "- 표지이번기준 백엔드와 프론트엔드",
    "--application-state": "- 표지지원이력",
  });
  const last = await runOnce(root, "last", postings, confirmed);

  expect(
    [first, assumed, last].map((run) => run.queue.candidates.length),
  ).toEqual([1, 1, 0]);
  expect(last.companyCount).toBe(0);
  expect(last.recommendation.analysisSummary).toMatchObject({
    analyzedNowCount: 0,
    reusedCount: 1,
  });
  const versions = openCareerStore()
    .all<{ version: string }>(
      "SELECT candidate_context_version AS version FROM position_analyses ORDER BY rowid",
    )
    .map((row) => row.version.split(":")[0]);
  expect(versions).toEqual(["position-preferences", "position-run-basis"]);
  for (const run of [first, assumed, last]) {
    const html = readFileSync(run.paths.report, "utf8");
    expect(html).not.toContain("표지");
  }
  expect(readdirSync(join(root, "inputs"))).toEqual([]);
});

test("수집이 실패한 실행 폴더를 파일 없이 다시 부르면 같은 기준으로 이어 간다", async () => {
  const root = useCareerWorkspaceEnv();
  const directory = join(root, "runs", "position-recommendation-retry");
  const lines: string[] = [];
  const collect = (args: string[], operations: PositionRunOperations) =>
    runPositionCommand(["collect", "--run", directory, ...args], {
      operations,
      writeLine: (line) => lines.push(line),
    });
  const operations = operationsWith([listing("a", "회사 A")]);
  expect(
    await collect(writeInputs(root, { "--run-basis": "- 판교" }), {
      ...operations,
      collect: async () => 1,
    }),
  ).toBe(1);
  expect(await collect([], operations)).toBe(0);
  const versions = lines.filter((line) =>
    line.startsWith("후보자 맥락 기준 버전: position-run-basis:sha256:"),
  );
  expect(versions).toHaveLength(2);
  expect(versions[0]).toBe(versions[1]!);
  expect(lines).toContain(
    "후보자 기준: 이번에 따를 기준(이 실행 폴더에 남은 글을 다시 쓴다)",
  );
});

/** 찾는 직무가 수집 순서의 맨 뒤에 있는 공고 목록이다. 앞의 여덟 회사가 기본 상한 5건을 먼저 채운다. */
function postingsWithRoleAtTheEnd(): Posting[] {
  return [
    ...Array.from({ length: 8 }, (_, index) =>
      listing(`server-${index}`, `가 회사 ${index}`),
    ),
    { ...listing("front-1", "하 회사 1"), title: "Frontend Developer 1" },
    { ...listing("front-2", "하 회사 2"), title: "Frontend Developer 2" },
  ];
}

const frontendFirst = (titles: string[]) =>
  titles.filter((title) => title.includes("Frontend")).map(numberOf);

test("정책이 없으면 찾는 직무가 목록 뒤쪽에 있어도 모델이 고른 공고와 그 회사만 분석한다", async () => {
  const root = useCareerWorkspaceEnv();
  const run = await runOnce(
    root,
    "ordered",
    postingsWithRoleAtTheEnd(),
    { "--run-basis": "- 프론트엔드 공고만 본다" },
    (titles) => frontendFirst(titles).reverse(),
  );
  expect(
    run.queue.candidates.map((candidate) => candidate.posting.title),
  ).toEqual(["Frontend Developer 2", "Frontend Developer 1"]);
  expect(run.companyCount).toBe(2);
  expect(run.recommendation.analysisSummary).toMatchObject({
    analyzedNowCount: 2,
    pendingCount: 8,
  });
  expect(run.lines).toContain("고른 공고: 수집한 10건 가운데 2건");
});

test("고른 공고가 상한보다 많으면 고른 순서로 5건만 분석하고, 다시 돌리면 그다음 공고로 이어 간다", async () => {
  const root = useCareerWorkspaceEnv();
  const postings = postingsWithRoleAtTheEnd();
  const inputs = { "--run-basis": "- 서버와 프론트엔드" };
  const order = [10, 8, 7, 6, 5, 4, 3];
  const first = await runOnce(root, "one", postings, inputs, () => order);
  const second = await runOnce(root, "two", postings, inputs, () => order);
  const titles = (run: typeof first) =>
    run.queue.candidates.map((candidate) => candidate.posting.title);
  const expected = order.map((number) => postings[number - 1]!.title);
  expect(titles(first)).toEqual(expected.slice(0, 5));
  expect(titles(second)).toEqual(expected.slice(5));
});

test("맞는 공고가 한 번에 고를 20건보다 많아도, 분석한 공고가 목록에서 빠져 다시 돌리면 그다음 공고를 분석한다", async () => {
  const root = useCareerWorkspaceEnv();
  const postings = Array.from({ length: 23 }, (_, index) =>
    listing(`many-${index}`, "한 회사"),
  );
  mkdirSync(join(root, "settings"));
  writeJson(join(root, "settings", "policy.json"), {
    ...POLICY,
    dailyAnalysisLimit: 20,
  });
  await runPositionCommand(
    ["configure-policy", "--input", join(root, "settings", "policy.json")],
    { writeLine: () => undefined },
  );
  // 모델은 목록에 보이는 순서로 늘 앞의 20건을 고른다
  const top20 = (titles: string[]) => titles.slice(0, 20).map(numberOf);
  const inputs = { "--run-basis": "- 서버" };
  const first = await runOnce(root, "many-1", postings, inputs, top20);
  const second = await runOnce(root, "many-2", postings, inputs, top20);
  const titles = (run: typeof first) =>
    run.queue.candidates.map((candidate) => candidate.posting.title);
  expect(titles(first)).toHaveLength(20);
  expect(titles(second)).toEqual(
    postings.slice(20).map((posting) => posting.title),
  );
  expect(second.lines).toContain(
    "목록에서 뺀 공고: 20건. 이미 분석했거나 본문이 부족하거나 제외한 회사의 공고다",
  );
  expect(second.recommendation.analysisSummary).toMatchObject({
    analyzedNowCount: 3,
    reusedCount: 20,
  });
  // 기준이 바뀌면 앞 분석을 쓸 수 없으므로 모두 다시 보인다
  const other = await runOnce(
    root,
    "many-3",
    postings,
    { "--run-basis": "- 다른 기준" },
    top20,
  );
  expect(
    readFileSync(other.paths.postingList, "utf8").split("\n"),
  ).toHaveLength(24);
});

test("회사 상한에 걸려 판정받지 못한 회사는, 공고 분석이 끝났어도 다음 실행에서 고른 회사 뒤에 판정한다", async () => {
  const root = useCareerWorkspaceEnv();
  mkdirSync(join(root, "settings"));
  writeJson(join(root, "settings", "policy.json"), {
    ...POLICY,
    dailyCompanyTierLimit: 2,
  });
  await runPositionCommand(
    ["configure-policy", "--input", join(root, "settings", "policy.json")],
    { writeLine: () => undefined },
  );
  const postings = ["가", "나", "다"].map((name) =>
    listing(`tier-${name}`, `${name} 회사`),
  );
  const inputs = { "--run-basis": "- 서버" };
  const first = await runOnce(root, "tier-1", postings, inputs);
  expect(first.companyCount).toBe(2);
  expect(first.queue.candidates).toHaveLength(3);
  // 새 공고 하나가 생겼다. 고른 회사가 먼저이고, 남은 자리에 앞에서 밀린 회사가 든다
  const second = await runOnce(
    root,
    "tier-2",
    [...postings, listing("tier-new", "하 회사")],
    inputs,
  );
  const companies = readJson<{ companies: Array<{ companyName: string }> }>(
    second.paths.companyTierQueue,
  ).companies.map((company) => company.companyName);
  expect(companies).toEqual(["하 회사", "다 회사"]);
  expect(second.recommendation.analysisSummary).toMatchObject({
    analyzedNowCount: 1,
    reusedCount: 3,
  });
  const third = await runOnce(root, "tier-3", postings, inputs, () => []);
  expect(third.companyCount).toBe(0);
});

test("맞는 공고가 없다고 빈 순서를 넘기면 다른 직무로 채우지 않고 리포트까지 끝난다", async () => {
  const root = useCareerWorkspaceEnv();
  const run = await runOnce(
    root,
    "none",
    postingsWithRoleAtTheEnd(),
    { "--run-basis": "- 프론트엔드 공고만 본다" },
    () => [],
  );
  expect(run.queue.candidates).toEqual([]);
  expect(run.companyCount).toBe(0);
  expect(run.recommendation.analysisSummary).toMatchObject({
    analyzedNowCount: 0,
    pendingCount: 10,
  });
});

test("순서를 고르지 않았거나 목록에 없는 번호와 겹친 번호를 쓰면 저장하기 전에 거절한다", async () => {
  const root = useCareerWorkspaceEnv();
  const directory = join(root, "runs", "position-recommendation-bad-order");
  const paths = runDirectoryPaths(directory);
  const options = {
    operations: operationsWith([listing("a", "회사 A")]),
    writeLine: () => undefined,
  };
  const prepare = () =>
    runPositionCommand(
      [
        "prepare",
        "--run",
        directory,
        "--run-model",
        process.env.FOS_RUN_MODEL ?? "",
      ],
      options,
    );
  expect(
    await runPositionCommand(["collect", "--run", directory], options),
  ).toBe(0);
  expect(existsSync(paths.companyTierQueue)).toBe(false);
  await expect(prepare()).rejects.toThrow("아직 고르지 않았다");
  // 고르기 전에 멈춘 실행이다. 수집을 다시 하라고 하면 가장 느린 단계를 또 지난다.
  await expect(
    runPositionCommand(["finalize", "--run", directory], options),
  ).rejects.toThrow("prepare 를 다시 실행");
  const template = readJson<Record<string, unknown>>(paths.postingOrder);
  for (const order of [[2], [0], [1, 1]]) {
    writeJson(paths.postingOrder, { ...template, order });
    await expect(prepare()).rejects.toThrow("posting-order.json");
  }
  expect(openCareerStore().get("SELECT COUNT(*) AS n FROM positions")).toEqual({
    n: 0,
  });
});

test("저장한 선호 없이 이틀을 돌리면 권유는 첫날만 나온다", async () => {
  const root = useCareerWorkspaceEnv();
  const postings = [listing("a", "회사 A")];
  const choose = (titles: string[]) => titles.map(numberOf);
  const first = await runOnce(root, "nudge-1", postings, {}, choose, [
    "--preferences-missing",
  ]);
  const second = await runOnce(root, "nudge-2", postings, {}, choose, [
    "--preferences-missing",
  ]);
  expect(first.lines).toContain("저장하면 다음 날부터 이어 쓴다");
  expect(second.lines).not.toContain("저장하면 다음 날부터 이어 쓴다");
});

test("대화에서 건수를 바꿔 정책이 저장된 사용자도 모델이 고른 공고만 정한 상한까지 분석한다", async () => {
  const root = useCareerWorkspaceEnv();
  const settings = join(root, "settings");
  mkdirSync(settings);
  const inputs = { "--run-basis": "- 프론트엔드 공고만 본다" };
  const order = [10, 8, 9];
  writeJson(join(settings, "policy.json"), {
    ...POLICY,
    dailyAnalysisLimit: 2,
  });
  await runPositionCommand(
    ["configure-policy", "--input", join(settings, "policy.json")],
    { writeLine: () => undefined },
  );
  const postings = postingsWithRoleAtTheEnd();
  const run = await runOnce(root, "policy", postings, inputs, () => order);
  expect(
    run.queue.candidates.map((candidate) => candidate.posting.title),
  ).toEqual([postings[9]!.title, postings[7]!.title]);
  expect(run.lines.some((line) => line.startsWith("분석 정책:"))).toBe(false);
});
