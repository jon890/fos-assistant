import { afterEach, expect, test } from "bun:test";
import {
  existsSync,
  lstatSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  symlinkSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { basename, join } from "node:path";
import type { AnalysisQueueResponse } from "../lib/career-store/positions/schema.ts";
import {
  collectPositionCandidates,
  commitAnalysesForRun,
  PositionRunUsageError,
  runPositionCommand,
  type PositionRunOperations,
} from "./position_run.ts";
import { runDirectoryPaths, type RunDirectoryPaths } from "./run-dir.ts";
import { SUBPROCESS_TEST_TIMEOUT_MS } from "../lib/test-timeouts.ts";

const directories: string[] = [];

afterEach(() => {
  while (directories.length > 0) {
    rmSync(directories.pop()!, { recursive: true, force: true });
  }
});

function workspace(): string {
  const directory = mkdtempSync(join(tmpdir(), "position-run-test-"));
  directories.push(directory);
  return directory;
}

function writeJson(path: string, value: unknown): void {
  writeFileSync(path, `${JSON.stringify(value, null, 2)}\n`, "utf8");
}

/** 기존 호출이 빈 모델로 이어 가게 붙인다. */
function withRunModel(argv: string[]): string[] {
  const command = argv[0];
  if (
    command !== "prepare" &&
    command !== "commit-company-tiers" &&
    command !== "commit-analyses"
  ) {
    return argv;
  }
  if (argv.includes("--run-model")) return argv;
  return [...argv, "--run-model", process.env.FOS_RUN_MODEL ?? ""];
}

test("수집이 실패해 후보풀이 남아도 원티드 재확인을 시작하지 않는다", async () => {
  const paths = runDirectoryPaths(workspace());
  let rechecks = 0;
  const code = await collectPositionCandidates(
    paths,
    async ({ jsonOut }) => {
      writeJson(jsonOut, { wantedListedIdentityHashes: ["wanted:99"] });
      return 1;
    },
    async () => {
      rechecks++;
      return null;
    },
  );
  expect(existsSync(paths.postingCandidates)).toBe(true);
  expect(code).toBe(1);
  expect(rechecks).toBe(0);
});

test("cleanup은 임시 실행 디렉터리를 지우고 내부 symlink 대상은 보존한다", async () => {
  const directory = mkdtempSync(join(tmpdir(), "position-recommendation-"));
  directories.push(directory);
  const preserved = workspace();
  writeFileSync(join(preserved, "keep.txt"), "보존");
  writeFileSync(join(directory, "report.html"), "보고서");
  symlinkSync(preserved, join(directory, "linked-directory"));
  const lines: string[] = [];

  expect(
    await runPositionCommand(["cleanup", "--run", directory], {
      writeLine: (line) => lines.push(line),
    }),
  ).toBe(0);
  expect(existsSync(directory)).toBe(false);
  expect(readFileSync(join(preserved, "keep.txt"), "utf8")).toBe("보존");
  expect(lines).toEqual([`정리 완료: ${basename(directory)}`]);
});

test.each([
  "outside",
  "wrong-prefix",
  "nested",
  "symlink",
  "file",
  "missing",
  "empty",
])(
  "cleanup은 안전하지 않은 경로를 보존하고 코드 2로 거절한다: %s",
  (kind) => {
    const fixture = workspace();
    const tempRoot = join(fixture, "temp");
    mkdirSync(tempRoot);
    const preserved = join(tempRoot, "position-recommendation-preserved");
    mkdirSync(preserved);
    writeFileSync(join(preserved, "keep.txt"), "보존");
    let target = join(tempRoot, "position-recommendation-target");
    if (kind === "outside")
      target = join(fixture, "position-recommendation-outside");
    if (kind === "wrong-prefix") target = join(tempRoot, "unrelated");
    if (kind === "nested")
      target = join(preserved, "position-recommendation-nested");
    if (kind === "empty") target = "";
    if (kind === "symlink") symlinkSync(preserved, target);
    else if (kind === "file") writeFileSync(target, "보존");
    else if (kind !== "missing" && kind !== "empty") {
      mkdirSync(target);
      writeFileSync(join(target, "keep.txt"), "보존");
    }

    const result = Bun.spawnSync(
      [
        process.execPath,
        join(import.meta.dir, "position_run.ts"),
        "cleanup",
        "--run",
        target,
      ],
      {
        env: { ...process.env, TMPDIR: tempRoot },
        stdout: "pipe",
        stderr: "pipe",
      },
    );

    expect(result.exitCode).toBe(2);
    expect(result.stdout.toString()).toBe("");
    expect(result.stderr.toString()).toContain("정리 경로");
    expect(readFileSync(join(preserved, "keep.txt"), "utf8")).toBe("보존");
    if (kind === "symlink")
      expect(lstatSync(target).isSymbolicLink()).toBe(true);
    else if (kind === "file") expect(readFileSync(target, "utf8")).toBe("보존");
    else if (kind !== "missing" && kind !== "empty") {
      expect(readFileSync(join(target, "keep.txt"), "utf8")).toBe("보존");
    }
  },
  SUBPROCESS_TEST_TIMEOUT_MS,
);

test(
  "cleanup은 --run 생략을 코드 2로 거절한다",
  () => {
    const result = Bun.spawnSync([
      process.execPath,
      join(import.meta.dir, "position_run.ts"),
      "cleanup",
    ]);
    expect(result.exitCode).toBe(2);
    expect(result.stderr.toString()).toContain(
      "cleanup에는 --run <RUN_DIR>이 필요합니다.",
    );
  },
  SUBPROCESS_TEST_TIMEOUT_MS,
);

function analysisQueue(
  secret = "공개하지 않을 회사명과 공고 본문",
): AnalysisQueueResponse {
  return {
    schemaVersion: 2 as const,
    collectionRunId: "collection-1",
    analysisRunId: "analysis-1",
    generatedAt: "2026-09-23T00:00:00.000Z",
    candidates: [
      {
        positionId: "position-1",
        candidateId: "wanted:1",
        contentHash: "sha256:content-1",
        analysisStatus: "new" as const,
        companyTier: 1,
        resultStatus: "pending" as const,
        posting: {
          id: "wanted:1",
          source: "wanted" as const,
          company: secret,
          title: "Backend Engineer",
          url: "https://example.com/jobs/1",
          identityHash: "wanted:1",
          linkType: "direct_posting" as const,
          postingStatus: "active" as const,
          activeEvidence: "active",
          openedAt: "",
          closesAt: "",
          daysUntilClose: "",
          closeUrgency: "normal" as const,
          category: "개발",
          summary: secret,
          tags: [],
          skills: ["Java"],
          dueTime: "",
          mainTasks: secret,
          requirements: "Java",
          preferred: "",
        },
      },
    ],
    summary: {
      activeCount: 1,
      reusedCount: 0,
      queuedCount: 1,
      pendingCount: 1,
      personalExcludedCount: 0,
      newCount: 1,
      changedCount: 0,
      staleCount: 0,
      previousBasisCount: 0,
      completedCount: 0,
      failedCount: 0,
      warningSourceCount: 0,
    },
  };
}

function companyTierQueue() {
  return {
    schemaVersion: 1 as const,
    collectionRunId: "collection-1",
    companyTierRunId: "company-tier-1",
    generatedAt: "2026-09-23T00:00:00.000Z",
    status: "pending" as const,
    companies: [
      {
        companyKey: "example",
        companyName: "예시 회사",
        assessmentStatus: "new" as const,
        activePositionCount: 1,
        representativePostingUrls: ["https://example.com/jobs/1"],
        priorTier: null,
        priorReason: null,
        priorValidUntil: null,
      },
    ],
    summary: {
      activeCompanyCount: 1,
      manualCount: 0,
      modelCount: 0,
      defaultCount: 1,
      queuedCount: 1,
      newCount: 1,
      staleCount: 0,
      completedCount: 0,
      failedCount: 0,
      pendingCount: 1,
    },
  };
}

function analysisResult(positionId: string) {
  return {
    positionId,
    decision: "recommend" as const,
    fitScore: 80,
    scoreBreakdown: {
      roleFit: 35,
      scopeUpside: 20,
      companyOpportunity: 15,
      constraints: 10,
    },
    reason: "확인된 경험과 역할이 맞는다.",
    details: [],
    nextActions: [],
  };
}

function candidateContext(candidateContextVersion: string) {
  return {
    candidateContextVersion,
    basisKey: "position-preferences" as const,
    basisEmpty: false,
    applicationStateReceived: false,
    reused: false,
  };
}

/** 수집이 끝난 실행 폴더에 빈 공고 묶음을 둔다. */
function writePool(paths: RunDirectoryPaths): void {
  writeJson(paths.postingCandidates, {
    schemaVersion: 1,
    collectionRunId: "collection-1",
    collectedAt: "2026-09-23T00:00:00.000Z",
    requestedSource: "all",
    configuredSources: ["wanted"],
    policy: {
      selection: "llm",
      activeDirectOnly: true,
      fixedPreferenceKeywordsUsed: false,
      sourcePriorityUsed: false,
    },
    candidates: [],
    sourceDiagnostics: [],
    errors: [],
  });
}

/** 수집하고, 모델 대신 빈 순서를 고른 뒤 `prepare` 까지 돌린다. */
async function collectAndPrepare(
  directory: string,
  options: Parameters<typeof runPositionCommand>[1],
): Promise<number> {
  await runPositionCommand(["collect", "--run", directory], options);
  const { postingOrder } = runDirectoryPaths(directory);
  writeJson(postingOrder, {
    ...JSON.parse(readFileSync(postingOrder, "utf8")),
    order: [],
  });
  return runPositionCommand(
    withRunModel(["prepare", "--run", directory]),
    options,
  );
}

function operations(
  overrides: Partial<PositionRunOperations> = {},
): PositionRunOperations {
  return {
    async prepareCandidateContext() {
      return candidateContext("position-preferences:v1");
    },
    async collect(paths) {
      writePool(paths);
      return 0;
    },
    async prepare(paths) {
      writeJson(paths.analysisQueue, analysisQueue());
      return {
        passed: true,
        collectionRunId: "collection-1",
        defaultPolicy: null,
        companyTierRunId: "company-tier-1",
        companyTierQueuedCount: 0,
        analysisRunId: "analysis-1",
        candidatePoolBytes: 1,
        candidateCount: 1,
        queueBodyBytes: 1,
        ...analysisQueue().summary,
        output: paths.analysisQueue,
      };
    },
    async commitCompanyTiers(paths) {
      writeJson(paths.analysisQueue, analysisQueue());
      return {
        passed: true,
        companyTierRunId: "company-tier-1",
        status: "completed",
        createdCount: 1,
        reusedCount: 0,
        failedCount: 0,
        remainingCount: 0,
        applied: true,
        analysisRunId: "analysis-1",
        analysisQueueOutput: paths.analysisQueue,
      };
    },
    async commitAnalyses() {
      return {
        passed: true,
        idempotencyKey: "analysis-results:key",
        analysisRunId: "analysis-1",
        status: "completed",
        createdCount: 1,
        reusedCount: 0,
        failedCount: 0,
        remainingCount: 0,
        applied: true,
      };
    },
    async finalize() {
      return {
        recommendationRunId: "recommendation-1",
        rankingCount: 1,
        activeCount: 1,
        analyzedNowCount: 1,
        reusedCount: 0,
        pendingCount: 0,
        previousBasisCount: 0,
        pendingSummary: "0건",
        personalExcludedCount: 0,
        failedCount: 0,
        warningSourceCount: 0,
        unknownCompanyCounts: {
          "growth-scope": 0,
          "team-growth": 0,
          "compensation-upside": 0,
        },
        collectionWarnings: [],
        outputJson: "recommendation",
        outputHtml: "report",
        saveNudge: false,
      };
    },
    ...overrides,
  };
}

test("collect는 후보자 맥락 확인이 실패하면 이유를 알리고 수집하지 않은 채 1로 끝난다", async () => {
  const directory = workspace();
  const lines: string[] = [];
  const errors: string[] = [];
  let collected = false;

  const exitCode = await runPositionCommand(["collect", "--run", directory], {
    operations: operations({
      async prepareCandidateContext() {
        throw new Error("--preferences 파일을 읽지 못했다");
      },
      async collect() {
        collected = true;
        return 0;
      },
    }),
    writeLine: (line) => lines.push(line),
    writeError: (line) => errors.push(line),
  });

  expect(exitCode).toBe(1);
  expect(collected).toBe(false);
  // 스킬은 실패를 표준 오류 첫 줄로 전한다. 이유가 표준 출력으로만 나오면 어느 파일이 문제인지 전하지 못한다.
  expect(errors).toEqual([
    "수집 전 확인 실패: --preferences 파일을 읽지 못했다",
  ]);
  expect(lines.join("\n")).not.toContain("--preferences");
  expect(existsSync(runDirectoryPaths(directory).analysisUpdates)).toBe(false);
});

test.each([
  {
    args: ["--preferences", "a.md", "--run-basis", "b.md"],
    message: "하나만",
  },
  { args: ["--preferences"], message: "파일 경로가 필요" },
  { args: ["--preferences-fingerprint"], message: "지문이 필요" },
  {
    args: ["--preferences-fingerprint", "abc"],
    message: "확정된 선호 파일",
  },
  { args: ["--preferences-missing"], message: "모르는 옵션" },
  {
    args: ["--application-state", "a.md", "--application-state", "b.md"],
    message: "한 번만",
  },
])(
  "collect는 기준 인자가 잘못되면 실행 폴더를 만들기 전에 거절한다: $args",
  async ({ args, message }) => {
    let created = false;
    await expect(
      runPositionCommand(["collect", ...args], {
        operations: operations(),
        createRunDirectory: () => {
          created = true;
          return workspace();
        },
        writeLine: () => undefined,
      }),
    ).rejects.toThrow(message);
    expect(created).toBe(false);
  },
);

test("기준 인자는 collect 만 받는다", async () => {
  await expect(
    runPositionCommand(
      ["finalize", "--run", workspace(), "--preferences", "a.md"],
      { operations: operations(), writeLine: () => undefined },
    ),
  ).rejects.toBeInstanceOf(PositionRunUsageError);
});

test("collect는 후보자 맥락 확인이 통과하면 수집한다", async () => {
  const directory = workspace();
  const lines: string[] = [];
  let preparedPath: string | undefined;
  let collected = false;

  const exitCode = await runPositionCommand(["collect", "--run", directory], {
    operations: operations({
      async prepareCandidateContext(paths) {
        preparedPath = paths.candidateContext;
        return candidateContext("position-preferences:v4");
      },
      async collect(paths) {
        writePool(paths);
        collected = true;
        return 0;
      },
    }),
    writeLine: (line) => lines.push(line),
  });

  expect(exitCode).toBe(0);
  expect(collected).toBe(true);
  expect(preparedPath).toBe(
    join(runDirectoryPaths(directory).directory, "candidate-context.json"),
  );
  expect(lines).toContain("후보자 맥락 기준 버전: position-preferences:v4");
});

test("collect는 --run이 없으면 임시 디렉터리를 만들고 첫 줄에 경로를 낸다", async () => {
  const lines: string[] = [];
  const exitCode = await runPositionCommand(["collect"], {
    operations: operations(),
    createRunDirectory: () => workspace(),
    writeLine: (line) => lines.push(line),
  });

  expect(exitCode).toBe(0);
  expect(existsSync(lines[0])).toBe(true);
  expect(lines[0]).toStartWith(tmpdir());
  expect(lines).toContain(
    `볼 순서 작성: ${runDirectoryPaths(lines[0]).postingOrder}`,
  );
  expect(lines.at(-1)).toBe("다음 명령: prepare");
});

test.each([
  { companyCount: 1, expected: "companyTierQueue", absent: "analysisQueue" },
  { companyCount: 0, expected: "analysisQueue", absent: "companyTierQueue" },
] as const)(
  "prepare는 다음 단계 큐 하나만 남긴다: $expected",
  async (current) => {
    const directory = workspace();
    const paths = runDirectoryPaths(directory);
    writeJson(paths[current.absent], { stale: true });

    await collectAndPrepare(directory, {
      operations: operations({
        async prepare(runPaths) {
          writeJson(
            runPaths[current.expected],
            current.expected === "companyTierQueue"
              ? companyTierQueue()
              : analysisQueue(),
          );
          return {
            passed: true,
            collectionRunId: "collection-1",
            defaultPolicy: null,
            companyTierRunId: "company-tier-1",
            companyTierQueuedCount: current.companyCount,
            analysisRunId: current.companyCount === 0 ? "analysis-1" : null,
            candidatePoolBytes: 1,
            candidateCount: 1,
            queueBodyBytes: 1,
            activeCount: 1,
            reusedCount: 0,
            queuedCount: 1,
            pendingCount: 1,
            personalExcludedCount: 0,
            newCount: 1,
            changedCount: 0,
            staleCount: 0,
            previousBasisCount: 0,
            completedCount: 0,
            failedCount: 0,
            warningSourceCount: 0,
            output: runPaths[current.expected],
          };
        },
      }),
      writeLine: () => undefined,
    });

    expect(existsSync(paths[current.expected])).toBe(true);
    expect(existsSync(paths[current.absent])).toBe(false);
  },
);

test("prepare는 회사 판정 큐의 실행 ID로 결과 틀을 만들고 대상 수를 알린다", async () => {
  const directory = workspace();
  const paths = runDirectoryPaths(directory);
  const lines: string[] = [];

  await collectAndPrepare(directory, {
    operations: operations({
      async prepare(runPaths) {
        writeJson(runPaths.companyTierQueue, companyTierQueue());
        return {
          passed: true,
          collectionRunId: "collection-1",
          defaultPolicy: null,
          companyTierRunId: "company-tier-1",
          companyTierQueuedCount: 1,
          analysisRunId: null,
          candidatePoolBytes: 1,
          candidateCount: 1,
          queueBodyBytes: 1,
          ...analysisQueue().summary,
          output: runPaths.companyTierQueue,
        };
      },
    }),
    writeLine: (line) => lines.push(line),
  });

  expect(JSON.parse(readFileSync(paths.companyTierUpdates, "utf8"))).toEqual({
    schemaVersion: 1,
    collectionRunId: "collection-1",
    companyTierRunId: "company-tier-1",
    results: [],
    failures: [],
  });
  expect(lines).toContain(
    "채울 항목: 회사 1곳. results 나 failures에 한 번씩 넣는다.",
  );
});

test("prepare는 실패한 수집기를 진단 코드별로 알리고 판정을 이어 가라고 안내한다", async () => {
  const directory = workspace();
  const lines: string[] = [];

  const exitCode = await collectAndPrepare(directory, {
    operations: operations({
      async prepare(runPaths) {
        writeJson(runPaths.companyTierQueue, companyTierQueue());
        return {
          passed: true,
          collectionRunId: "collection-1",
          defaultPolicy: null,
          companyTierRunId: "company-tier-1",
          companyTierQueuedCount: 1,
          analysisRunId: null,
          candidatePoolBytes: 1,
          candidateCount: 1,
          queueBodyBytes: 1,
          ...analysisQueue().summary,
          output: runPaths.companyTierQueue,
        };
      },
      async collectEvidence() {
        return {
          companyCount: 1,
          evidenceCount: 0,
          failedCollectorCount: 1,
          failedCollectors: [
            { diagnostic: "dart: 인증키 없음", companyCount: 1 },
          ],
        };
      },
    }),
    writeLine: (line) => lines.push(line),
  });

  expect(exitCode).toBe(0);
  expect(lines).toContain("실패한 수집기: dart: 인증키 없음 (회사 1곳)");
  expect(lines).toContain(
    "수집기 실패는 그 출처의 근거만 빠진 것이다. 멈추지 않고 저장된 근거로 회사 판정을 이어 간다.",
  );
  expect(lines).toContain("다음 명령: commit-company-tiers");
});

test("schema는 결과 파일의 입력 계약을 JSON Schema 로 내고 실행 디렉터리를 만들지 않는다", async () => {
  for (const [name, version] of [
    ["company-tiers", 1],
    ["analyses", 2],
  ] as const) {
    const lines: string[] = [];
    const exitCode = await runPositionCommand(["schema", name], {
      createRunDirectory: () => {
        throw new Error("실행 디렉터리를 만들면 안 됩니다.");
      },
      writeLine: (line) => lines.push(line),
    });
    expect(exitCode).toBe(0);
    const schema = JSON.parse(lines.join("\n")) as {
      properties: {
        schemaVersion: { const: number };
        results: { items: { required: string[] } };
      };
    };
    expect(schema.properties.schemaVersion.const).toBe(version);
    expect(schema.properties.results.items.required.length).toBeGreaterThan(0);
  }
});

test("schema는 모르는 이름이나 남는 인자를 거절한다", async () => {
  for (const argv of [
    ["schema"],
    ["schema", "unknown"],
    ["schema", "toString"],
    ["schema", "analyses", "--run", "x"],
  ]) {
    await expect(runPositionCommand(argv)).rejects.toBeInstanceOf(
      PositionRunUsageError,
    );
  }
});

test("prepare는 공고 분석 큐의 실행 ID로 결과 틀을 만들고 대상 수를 알린다", async () => {
  const directory = workspace();
  const paths = runDirectoryPaths(directory);
  const lines: string[] = [];

  await collectAndPrepare(directory, {
    operations: operations(),
    writeLine: (line) => lines.push(line),
  });

  expect(JSON.parse(readFileSync(paths.analysisUpdates, "utf8"))).toEqual({
    schemaVersion: 2,
    collectionRunId: "collection-1",
    analysisRunId: "analysis-1",
    results: [],
    failures: [],
  });
  expect(lines).toContain(
    "채울 항목: 공고 1건. results 나 failures에 한 번씩 넣는다.",
  );
});

test("commit-company-tiers는 분석 큐를 만든 뒤 공고 분석 결과 틀을 만든다", async () => {
  const directory = workspace();
  const paths = runDirectoryPaths(directory);
  const lines: string[] = [];
  writeJson(paths.companyTierQueue, companyTierQueue());
  writeJson(paths.companyTierUpdates, {
    schemaVersion: 1,
    collectionRunId: "collection-1",
    companyTierRunId: "company-tier-1",
    results: [],
    failures: [],
  });

  await runPositionCommand(
    withRunModel(["commit-company-tiers", "--run", directory]),
    {
      operations: operations({
        async commitCompanyTiers(runPaths) {
          writeJson(runPaths.analysisQueue, analysisQueue());
          return {
            passed: true,
            companyTierRunId: "company-tier-1",
            status: "completed",
            createdCount: 1,
            reusedCount: 0,
            failedCount: 0,
            remainingCount: 0,
            applied: true,
            analysisRunId: "analysis-1",
            analysisQueueOutput: runPaths.analysisQueue,
          };
        },
      }),
      writeLine: (line) => lines.push(line),
    },
  );

  expect(JSON.parse(readFileSync(paths.analysisUpdates, "utf8"))).toMatchObject(
    {
      collectionRunId: "collection-1",
      analysisRunId: "analysis-1",
      results: [],
      failures: [],
    },
  );
  expect(lines).toContain(
    "채울 항목: 공고 1건. results 나 failures에 한 번씩 넣는다.",
  );
});

test(
  "commit-company-tiers는 갱신 파일이 없으면 경로와 작성할 내용을 알리고 1로 끝난다",
  async () => {
    const directory = workspace();
    const child = Bun.spawn(
      [
        process.execPath,
        join(import.meta.dir, "position_run.ts"),
        "commit-company-tiers",
        "--run",
        directory,
        "--run-model",
        process.env.FOS_RUN_MODEL ?? "",
      ],
      { stdout: "pipe", stderr: "pipe" },
    );
    const [exitCode, stderr] = await Promise.all([
      child.exited,
      new Response(child.stderr).text(),
    ]);

    expect(exitCode).toBe(1);
    expect(stderr).toContain(runDirectoryPaths(directory).companyTierUpdates);
    expect(stderr).toContain("회사 판정 결과");
  },
  SUBPROCESS_TEST_TIMEOUT_MS,
);

test("commit-analyses가 partial이면 남은 건수와 같은 명령 재실행을 알린다", async () => {
  const directory = workspace();
  const paths = runDirectoryPaths(directory);
  writeJson(paths.analysisUpdates, { stale: true });
  writeJson(paths.analysisQueue, analysisQueue());
  const lines: string[] = [];

  await runPositionCommand(
    withRunModel(["commit-analyses", "--run", directory]),
    {
      operations: operations({
        async commitAnalyses() {
          return {
            passed: true,
            idempotencyKey: "analysis-results:key",
            analysisRunId: "analysis-1",
            status: "partial",
            createdCount: 1,
            reusedCount: 0,
            failedCount: 1,
            remainingCount: 2,
            applied: true,
          };
        },
      }),
      writeLine: (line) => lines.push(line),
    },
  );

  expect(lines.join("\n")).toContain("남은 2건");
  expect(lines.join("\n")).toContain("같은 명령을 다시 실행");
  expect(lines.join("\n")).toContain(paths.analysisUpdates);
  expect(JSON.parse(readFileSync(paths.analysisUpdates, "utf8"))).toMatchObject(
    {
      collectionRunId: "collection-1",
      analysisRunId: "analysis-1",
      results: [],
      failures: [],
    },
  );
  expect(lines).toContain(
    "채울 항목: 공고 1건. results 나 failures에 한 번씩 넣는다.",
  );
});

test("partial 분석 큐는 이미 처리한 공고를 채울 항목 수에서 뺀다", async () => {
  const directory = workspace();
  const paths = runDirectoryPaths(directory);
  const queue = analysisQueue();
  queue.candidates.push({
    ...structuredClone(queue.candidates[0]),
    positionId: "position-2",
    candidateId: "wanted:2",
    contentHash: "sha256:content-2",
    resultStatus: "created",
    posting: {
      ...structuredClone(queue.candidates[0].posting),
      id: "wanted:2",
    },
  });
  queue.candidates.push({
    ...structuredClone(queue.candidates[0]),
    positionId: "position-3",
    candidateId: "wanted:3",
    contentHash: "sha256:content-3",
    resultStatus: "reused",
    posting: {
      ...structuredClone(queue.candidates[0].posting),
      id: "wanted:3",
    },
  });
  writeJson(paths.analysisQueue, queue);
  writeJson(paths.analysisUpdates, { stale: true });
  const lines: string[] = [];

  await runPositionCommand(
    withRunModel(["commit-analyses", "--run", directory]),
    {
      operations: operations({
        async commitAnalyses() {
          return {
            passed: true,
            idempotencyKey: "analysis-results:key",
            analysisRunId: "analysis-1",
            status: "partial",
            createdCount: 1,
            reusedCount: 1,
            failedCount: 1,
            remainingCount: 1,
            applied: true,
          };
        },
      }),
      writeLine: (line) => lines.push(line),
    },
  );

  expect(lines).toContain(
    "채울 항목: 공고 1건. results 나 failures에 한 번씩 넣는다.",
  );
});

test("빈 분석 결과 틀은 큐와 제출 목록이 달라 반영할 수 없다", async () => {
  const directory = workspace();
  const paths = runDirectoryPaths(directory);
  writeJson(paths.analysisQueue, analysisQueue());
  writeJson(paths.analysisUpdates, {
    schemaVersion: 2,
    collectionRunId: "collection-1",
    analysisRunId: "analysis-1",
    results: [],
    failures: [],
  });

  await expect(
    commitAnalysesForRun(paths, {
      async saveAnalysisResults() {
        throw new Error("호출하면 안 됩니다.");
      },
      async getRun() {
        return analysisQueue();
      },
    }),
  ).rejects.toThrow("큐와 제출 목록이 다릅니다");
});

test("commit-analyses는 partial 뒤 최신 큐를 저장해 남은 항목만 다시 받는다", async () => {
  const directory = workspace();
  const paths = runDirectoryPaths(directory);
  const initial = analysisQueue();
  const secondCandidate = {
    ...structuredClone(initial.candidates[0]),
    positionId: "position-2",
    candidateId: "wanted:2",
    contentHash: "sha256:content-2",
    posting: {
      ...structuredClone(initial.candidates[0].posting),
      id: "wanted:2",
      url: "https://example.com/jobs/2",
      identityHash: "wanted:2",
    },
  };
  initial.candidates.push(secondCandidate);
  initial.summary.activeCount = 2;
  initial.summary.queuedCount = 2;
  initial.summary.pendingCount = 2;
  initial.summary.newCount = 2;
  writeJson(paths.analysisQueue, initial);
  writeJson(paths.analysisUpdates, {
    schemaVersion: 2,
    collectionRunId: initial.collectionRunId,
    analysisRunId: initial.analysisRunId,
    results: [analysisResult("position-1")],
    failures: [{ positionId: "position-2", failureCode: "model_unavailable" }],
  });

  const bodies: unknown[] = [];
  let attempt = 0;
  const latest: AnalysisQueueResponse = structuredClone(initial);
  latest.candidates[0].resultStatus = "created";
  latest.candidates[1].resultStatus = "failed";
  const client = {
    async saveAnalysisResults(_analysisRunId: string, body: unknown) {
      bodies.push(body);
      attempt += 1;
      return {
        analysisRunId: "analysis-1",
        status: attempt === 1 ? ("partial" as const) : ("completed" as const),
        createdCount: attempt,
        reusedCount: 0,
        failedCount: attempt === 1 ? 1 : 0,
        remainingCount: attempt === 1 ? 1 : 0,
        applied: true,
      };
    },
    async getRun() {
      return latest;
    },
  };

  await commitAnalysesForRun(paths, client);
  expect(JSON.parse(readFileSync(paths.analysisQueue, "utf8"))).toEqual(latest);

  writeJson(paths.analysisUpdates, {
    schemaVersion: 2,
    collectionRunId: initial.collectionRunId,
    analysisRunId: initial.analysisRunId,
    results: [analysisResult("position-2")],
    failures: [],
  });
  await commitAnalysesForRun(paths, client);

  expect(bodies).toHaveLength(2);
  expect(bodies[1]).toMatchObject({ results: [{ positionId: "position-2" }] });
});

test("네 하위 명령의 stdout은 회사명과 공고 본문을 내지 않는다", async () => {
  const secret = "공개하지 않을 회사명과 공고 본문";
  const directory = workspace();
  const paths = runDirectoryPaths(directory);
  writeJson(paths.companyTierQueue, { secret });
  writeJson(paths.companyTierUpdates, { secret });
  writeJson(paths.analysisQueue, analysisQueue(secret));
  writeJson(paths.analysisUpdates, { secret });
  const lines: string[] = [];
  const options = {
    operations: operations(),
    writeLine: (line: string) => lines.push(line),
  };

  await collectAndPrepare(directory, options);
  writeJson(paths.companyTierQueue, { secret });
  writeJson(paths.companyTierUpdates, { secret });
  await runPositionCommand(
    withRunModel(["commit-company-tiers", "--run", directory]),
    options,
  );
  writeJson(paths.analysisUpdates, { secret });
  await runPositionCommand(
    withRunModel(["commit-analyses", "--run", directory]),
    options,
  );
  await runPositionCommand(["finalize", "--run", directory], options);

  expect(lines.join("\n")).not.toContain(secret);
  expect(readFileSync(paths.analysisQueue, "utf8")).toContain(secret);
});

test("앞 단계가 만든 큐가 없으면 직접 만들라고 하지 않고 앞 단계 명령을 다시 하라고 알린다", async () => {
  // 실측(2026-11-23): collect 가 죽은 뒤 finalize 를 불렀고, 큐를 「작성한 뒤 다시 실행」 하라는 문구가 나왔다.
  const directory = workspace();
  writeJson(join(directory, "company-tier-updates.json"), {});
  writeJson(join(directory, "analysis-updates.json"), {});
  for (const command of [
    "commit-company-tiers",
    "commit-analyses",
    "finalize",
  ]) {
    const failure = await runPositionCommand(
      withRunModel([command, "--run", directory]),
    ).catch((error) => error);
    expect(failure, command).toBeInstanceOf(Error);
    expect((failure as Error).message, command).toContain(
      "이 파일을 직접 만들지 말고 collect 부터 다시 실행하세요.",
    );
    expect((failure as Error).message, command).not.toContain("작성한 뒤");
  }
  // 회사 판정 큐가 남아 있으면 수집은 끝난 것이다. 수집을 다시 하라고 하지 않는다.
  writeJson(join(directory, "company-tier-queue.json"), {});
  const failure = await runPositionCommand([
    "finalize",
    "--run",
    directory,
  ]).catch((error) => error);
  expect((failure as Error).message).toContain(
    "이 파일을 직접 만들지 말고 commit-company-tiers 를 다시 실행하세요.",
  );
});

test("prepare와 반영 명령은 빈 모델로 이어 가고, 인자를 빼면 파일을 보기 전에 거절한다", async () => {
  await expect(
    runPositionCommand(["prepare", "--run", "없는-폴더"]),
  ).rejects.toThrow("--run-model 값이 필요합니다.");
  const mismatch = await runPositionCommand([
    "commit-analyses",
    "--run",
    "없는-폴더",
    "--run-model",
    "HIGH:A",
  ]).catch((error: unknown) => error);
  expect(mismatch).toBeInstanceOf(Error);
  expect((mismatch as Error).message).not.toContain("FOS_RUN_MODEL");
  const empty = await runPositionCommand([
    "prepare",
    "--run",
    "없는-폴더",
    "--run-model",
    "",
  ]).catch((error: unknown) => error);
  expect(empty).toBeInstanceOf(Error);
  expect((empty as Error).message).not.toContain("기록 없음");
  expect((empty as Error).message).not.toContain("FOS_RUN_MODEL");
  await expect(
    runPositionCommand(["collect", "--run", "없는-폴더", "--run-model", ""]),
  ).rejects.toThrow("모르는 옵션입니다: --run-model");
});

test("commit-analyses는 모델이 바뀌면 반영하지 않고 결과 틀을 비운 뒤 같은 명령을 알린다", async () => {
  const directory = workspace();
  const paths = runDirectoryPaths(directory);
  writeJson(paths.analysisQueue, analysisQueue());
  writeJson(paths.analysisUpdates, {
    schemaVersion: 2,
    collectionRunId: "collection-1",
    analysisRunId: "analysis-1",
    results: [{ positionId: "position-1" }],
    failures: [],
  });
  const lines: string[] = [];

  const exitCode = await runPositionCommand(
    withRunModel(["commit-analyses", "--run", directory]),
    {
      operations: operations({
        async commitAnalyses() {
          return {
            passed: true,
            modelChanged: true,
            idempotencyKey: "",
            analysisRunId: "analysis-1",
            status: "pending",
            createdCount: 0,
            reusedCount: 0,
            failedCount: 0,
            remainingCount: 0,
            applied: false,
          };
        },
      }),
      writeLine: (line) => lines.push(line),
    },
  );

  expect(exitCode).toBe(0);
  expect(lines.join("\n")).toContain("다시 판단");
  expect(lines).toContain("다음 명령: commit-analyses");
  expect(JSON.parse(readFileSync(paths.analysisUpdates, "utf8"))).toMatchObject(
    {
      collectionRunId: "collection-1",
      analysisRunId: "analysis-1",
      results: [],
      failures: [],
    },
  );
});
