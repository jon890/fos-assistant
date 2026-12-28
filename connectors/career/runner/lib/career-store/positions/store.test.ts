import { afterEach, describe, expect, test } from "bun:test";
import { contextVersion } from "../context.ts";
import {
  cleanupCareerWorkspaces,
  createCareerWorkspace,
} from "../test-support.ts";
import {
  ANALYSIS_POLICY_PATH,
  candidateIdsOf,
  legacyCase,
  materializeBody,
  PREFIX,
} from "./legacy-fixture.ts";
import type { PostingCandidate } from "./posting-candidate.ts";
import type { AnalysisQueueResponse } from "./schema.ts";
import type { StoredRunModel } from "./run-model.ts";
import { CollectionService } from "./collection-service.ts";
import { PositionStore } from "./store.ts";

afterEach(cleanupCareerWorkspaces);

const PREFERENCES = contextVersion("position-preferences", "- 백엔드 플랫폼");
const OTHER_PREFERENCES = contextVersion("position-preferences", "- AI 서비스");

type CollectionBody = {
  candidateContextVersion: string;
  candidateOrder?: string[];
  pool: {
    collectionRunId: string;
    collectedAt: string;
    candidates: Array<Record<string, unknown>>;
  };
};

const policyBody = materializeBody(
  ANALYSIS_POLICY_PATH,
  legacyCase("ok-04-put-analysis-policy").request.body,
);
const tierResultsBody = materializeBody(
  `${PREFIX}/company-tier-runs/x/results`,
  legacyCase("ok-08-post-company-tier-results").request.body,
) as {
  collectionRunId: string;
  results: Array<Record<string, unknown>>;
  failures: unknown[];
};
const analysisTemplate = (
  legacyCase("ok-10-post-analysis-results").request.body as {
    results: Array<Record<string, unknown>>;
  }
).results[0]!;

function collection(
  runId: string,
  collectedAt: string,
  change: (candidates: Array<Record<string, unknown>>) => void = () => {},
  candidateContextVersion = PREFERENCES,
): CollectionBody {
  const body = structuredClone(
    legacyCase("ok-07-post-collection-run").request.body,
  ) as CollectionBody;
  body.candidateContextVersion = candidateContextVersion;
  body.pool.collectionRunId = runId;
  body.pool.collectedAt = collectedAt;
  change(body.pool.candidates);
  body.candidateOrder = body.pool.candidates.map((item) => String(item.id));
  return body;
}

function sourceDiagnostics(
  body: CollectionBody,
): Array<Record<string, unknown>> {
  const pool = body.pool as CollectionBody["pool"] & {
    sourceDiagnostics: Array<Record<string, unknown>>;
  };
  return pool.sourceDiagnostics;
}

/** 기록의 수집이 담은 공고를 모두 목록 순서대로 고른 것이다. */
const ALL_IDS = candidateIdsOf(
  legacyCase("ok-07-post-collection-run").request.body,
);

function setup() {
  const workspace = createCareerWorkspace();
  return { ...workspace, store: new PositionStore(workspace.db) };
}

/** 수집 하나를 회사 판정과 공고 분석까지 끝내고 분석 큐를 돌려준다. */
async function runCollection(
  store: PositionStore,
  body: CollectionBody,
): Promise<AnalysisQueueResponse> {
  const runId = body.pool.collectionRunId;
  const prepared = await store.saveCollection(body, `collect:${runId}`);
  const companies = prepared.companyTierQueue.companies;
  if (companies.length > 0) {
    await store.saveCompanyTierResults(
      prepared.companyTierQueue.companyTierRunId,
      {
        ...tierResultsBody,
        collectionRunId: runId,
        results: companies.map((company) => ({
          ...tierResultsBody.results[0],
          companyKey: company.companyKey,
        })),
        failures: [],
      },
      `tiers:${runId}`,
    );
  }
  const queue = await store.createPositionAnalysisRun(
    runId,
    `analysis:${runId}`,
    ALL_IDS,
  );
  if (queue.candidates.length > 0) {
    await store.saveAnalysisResults(
      queue.analysisRunId,
      {
        schemaVersion: 2,
        collectionRunId: runId,
        results: queue.candidates.map((candidate) => ({
          ...analysisTemplate,
          positionId: candidate.positionId,
        })),
        failures: [],
      },
      `results:${runId}`,
    );
  }
  return queue;
}

describe("공고 추천 저장 모듈", () => {
  test("정책을 정한 적이 없으면 기본값으로 수집을 받고 그 값을 저장하지 않는다", async () => {
    const { store, db } = setup();
    const queue = await runCollection(
      store,
      collection("run-a", "2026-09-17T00:00:00.000Z"),
    );
    expect(queue.candidates).toHaveLength(2);
    expect(await store.getAnalysisPolicy()).toEqual({
      schemaVersion: 4,
      dailyAnalysisLimit: 5,
      defaultCompanyTier: 2,
      dailyCompanyTierLimit: 5,
      companyTierStaleAfterDays: 90,
    });
    expect(await store.hasAnalysisPolicy()).toBe(false);
    expect(
      db.get("SELECT COUNT(*) AS n FROM position_analysis_policy"),
    ).toEqual({ n: 0 });
  });

  test("정책에 이제 쓰지 않는 두 자리 칸이 있거나 상한이 범위를 벗어나면 저장하지 않는다", async () => {
    const { store } = setup();
    for (const extra of [
      { prioritySlots: 3 },
      { dailyAnalysisLimit: 21 },
      { staleAfterDays: 30 },
    ])
      await expect(
        store.configureAnalysisPolicy(
          { ...(policyBody as Record<string, unknown>), ...extra },
          "policy",
        ),
      ).rejects.toMatchObject({ code: "BAD_REQUEST" });
    expect(await store.hasAnalysisPolicy()).toBe(false);
  });

  test("전에 저장된 두 자리 값은 읽지 않고, 정책을 다시 저장해도 그대로 둔다", async () => {
    const { store, db } = setup();
    await store.configureAnalysisPolicy(policyBody, "policy");
    db.run(
      "UPDATE position_analysis_policy SET priority_slots = 3, aging_slots = 2, stale_after_days = 30",
    );
    await store.configureAnalysisPolicy(
      { ...(policyBody as Record<string, unknown>), dailyAnalysisLimit: 10 },
      "policy-10",
    );
    expect((await store.getAnalysisPolicy()).dailyAnalysisLimit).toBe(10);
    expect(
      db.get(
        "SELECT priority_slots, aging_slots, stale_after_days FROM position_analysis_policy",
      ),
    ).toEqual({ priority_slots: 3, aging_slots: 2, stale_after_days: 30 });
  });

  test("저장된 정책이 깨졌으면 기본값으로 돌지 않고 멈춘다", async () => {
    const { store, db } = setup();
    await store.configureAnalysisPolicy(policyBody, "policy");
    db.run("UPDATE position_analysis_policy SET default_company_tier = 9");
    await expect(
      store.saveCollection(
        collection("run-a", "2026-09-17T00:00:00.000Z"),
        "k",
      ),
    ).rejects.toMatchObject({ code: "POLICY_NOT_CONFIGURED" });
    expect(await store.hasAnalysisPolicy()).toBe(true);
  });

  test("기준 버전이 없거나 형식이 다른 수집 요청은 받지 않는다", async () => {
    const { store } = setup();
    for (const version of [undefined, "", "learning-interests:sha256:0"]) {
      const body = {
        ...collection("run-a", "2026-09-17T00:00:00.000Z"),
        candidateContextVersion: version,
      };
      await expect(store.saveCollection(body, "k")).rejects.toMatchObject({
        code: "BAD_REQUEST",
      });
    }
  });

  test("두 번째 수집은 바뀌지 않은 공고와 평가한 회사를 다시 큐에 넣지 않는다", async () => {
    const { store } = setup();
    await store.configureAnalysisPolicy(policyBody, "policy");
    const first = await runCollection(
      store,
      collection("run-a", "2026-09-17T00:00:00.000Z"),
    );
    expect(
      first.candidates.map((candidate) => candidate.analysisStatus),
    ).toEqual(["new", "new"]);

    const prepared = await store.saveCollection(
      collection("run-b", "2026-09-18T00:00:00.000Z"),
      "collect:run-b",
    );
    expect(prepared.companyTierQueue.companies).toEqual([]);
    expect(prepared.summary).toMatchObject({
      activeCount: 2,
      reusedCount: 2,
      pendingCount: 0,
    });
    const second = await store.createPositionAnalysisRun(
      "run-b",
      "analysis:run-b",
      ALL_IDS,
    );
    expect(second.candidates).toEqual([]);

    const recommendation = await store.createRecommendation(
      second.analysisRunId,
      "recommend:run-b",
    );
    expect(recommendation.ranking).toHaveLength(2);
    expect(recommendation.analysisSummary).toMatchObject({
      analyzedNowCount: 0,
      reusedCount: 2,
      pendingCount: 0,
    });
  });

  test("상한에서 끊긴 수집은 어제 활성 공고를 내리지 않고, 목록을 끝까지 읽으면 빠진 공고를 내린다", async () => {
    const { store, db } = setup();
    await store.configureAnalysisPolicy(policyBody, "policy");
    await store.saveCollection(
      collection("run-a", "2026-09-17T00:00:00.000Z"),
      "collect:run-a",
    );

    const truncated = collection(
      "run-b",
      "2026-09-18T00:00:00.000Z",
      (candidates) => {
        candidates.pop();
      },
    );
    const truncatedDiagnostic = sourceDiagnostics(truncated)[0]!;
    truncatedDiagnostic.listComplete = false;
    truncatedDiagnostic.collectedCount = 1;
    truncatedDiagnostic.importedCount = 1;
    await store.saveCollection(truncated, "collect:run-b");

    const afterCap = await db.queryRaw<
      Array<{ identity_hash: string; lifecycle: string }>
    >`SELECT identity_hash, lifecycle FROM positions ORDER BY identity_hash`;
    expect(afterCap).toEqual([
      { identity_hash: "wanted-identity-1", lifecycle: "active" },
      { identity_hash: "wanted-identity-2", lifecycle: "active" },
    ]);

    const finished = collection(
      "run-c",
      "2026-09-19T00:00:00.000Z",
      (candidates) => {
        candidates.pop();
      },
    );
    const finishedDiagnostic = sourceDiagnostics(finished)[0]!;
    finishedDiagnostic.collectedCount = 1;
    finishedDiagnostic.importedCount = 1;
    await store.saveCollection(finished, "collect:run-c");

    const afterFull = await db.queryRaw<
      Array<{ identity_hash: string; lifecycle: string }>
    >`SELECT identity_hash, lifecycle FROM positions ORDER BY identity_hash`;
    expect(afterFull).toEqual([
      { identity_hash: "wanted-identity-1", lifecycle: "active" },
      { identity_hash: "wanted-identity-2", lifecycle: "not_seen" },
    ]);
  });

  test("목록을 끝까지 읽지 않아도 상세가 close 인 공고만 내리고, 목록에 없는 공고는 둔다", async () => {
    const { store, db } = setup();
    await store.configureAnalysisPolicy(policyBody, "policy");
    await store.saveCollection(
      collection("run-a", "2026-09-17T00:00:00.000Z"),
      "collect:run-a",
    );

    const truncated = collection(
      "run-b",
      "2026-09-18T00:00:00.000Z",
      (candidates) => {
        candidates.length = 0;
      },
    );
    const truncatedDiagnostic = sourceDiagnostics(truncated)[0]!;
    truncatedDiagnostic.listComplete = false;
    truncatedDiagnostic.collectedCount = 0;
    truncatedDiagnostic.importedCount = 0;
    truncatedDiagnostic.endedIdentityHashes = ["wanted-identity-1"];
    await store.saveCollection(truncated, "collect:run-b");

    const rows = await db.queryRaw<
      Array<{ identity_hash: string; lifecycle: string }>
    >`SELECT identity_hash, lifecycle FROM positions ORDER BY identity_hash`;
    expect(rows).toEqual([
      { identity_hash: "wanted-identity-1", lifecycle: "not_seen" },
      { identity_hash: "wanted-identity-2", lifecycle: "active" },
    ]);
  });

  test("다른 소스도 상세 마감은 오래된 후보풀로 되살리지 않고 목록 누락과 새 목록은 되살린다", async () => {
    const { store, db } = setup();
    const naverCollection = (runId: string, collectedAt: string, count = 2) => {
      const body = collection(runId, collectedAt, (candidates) => {
        candidates.splice(count);
        for (const [index, candidate] of candidates.entries()) {
          candidate.source = "naver-careers";
          candidate.id = `naver-careers:candidate-${index + 1}`;
          candidate.identityHash = `naver-identity-${index + 1}`;
        }
      });
      Object.assign(body.pool, { configuredSources: ["naver-careers"] });
      Object.assign(sourceDiagnostics(body)[0]!, {
        source: "naver-careers",
        collectedCount: count,
        importedCount: count,
      });
      return body;
    };
    const positions = () =>
      db.all(
        "SELECT lifecycle, detail_asked_at FROM positions ORDER BY identity_hash",
      );
    const closedAt = "2026-09-17T02:00:00.000Z";
    await store.configureAnalysisPolicy(policyBody, "policy");
    await store.saveCollection(
      naverCollection("naver-first", "2026-09-17T00:00:00.000Z"),
      "collect:naver-first",
    );

    const olderPool = naverCollection(
      "naver-older",
      "2026-09-17T01:00:00.000Z",
    );
    const closedPool = naverCollection("naver-closed", closedAt, 0);
    sourceDiagnostics(closedPool)[0]!.endedIdentityHashes = [
      "naver-identity-1",
    ];
    await store.saveCollection(closedPool, "collect:naver-closed");
    expect(positions()).toEqual([
      { lifecycle: "not_seen", detail_asked_at: closedAt },
      { lifecycle: "not_seen", detail_asked_at: null },
    ]);

    await store.saveCollection(olderPool, "collect:naver-older");
    expect(positions()).toEqual([
      { lifecycle: "not_seen", detail_asked_at: closedAt },
      { lifecycle: "active", detail_asked_at: null },
    ]);

    await store.saveCollection(
      naverCollection("naver-newer", "2026-09-17T03:00:00.000Z"),
      "collect:naver-newer",
    );
    expect(positions().map((position) => position.lifecycle)).toEqual([
      "active",
      "active",
    ]);
  });

  test("전체 목록에 남은 공고도 상세 마감이 확인되면 내리고 이전 수집으로 되살리지 않는다", async () => {
    const { store, db } = setup();
    const first = collection(
      "listed-first",
      "2026-09-17T00:00:00.000Z",
      (candidates) => {
        for (const number of [3, 4]) {
          candidates.push({
            ...candidates[0],
            id: `wanted:candidate-${number}`,
            identityHash: `wanted-identity-${number}`,
            url: `https://example.com/jobs/${number}`,
          });
        }
      },
    );
    Object.assign(sourceDiagnostics(first)[0]!, {
      collectedCount: 4,
      importedCount: 4,
    });
    await store.saveCollection(first, "collect:listed-first");

    const closedAt = "2026-09-17T02:00:00.000Z";
    const closed = collection("listed-closed", closedAt, (candidates) => {
      candidates.length = 0;
    });
    Object.assign(sourceDiagnostics(closed)[0]!, {
      listComplete: false,
      collectedCount: 0,
      importedCount: 0,
      listedIdentityHashes: ["wanted-identity-1", "wanted-identity-2"],
      endedIdentityHashes: ["wanted-identity-1", "wanted-identity-3"],
    });
    await store.saveCollection(closed, "collect:listed-closed");

    const positions = () =>
      db.all(
        "SELECT lifecycle, detail_asked_at FROM positions ORDER BY identity_hash",
      );
    const expected = [
      { lifecycle: "not_seen", detail_asked_at: closedAt },
      { lifecycle: "active", detail_asked_at: null },
      { lifecycle: "not_seen", detail_asked_at: closedAt },
      { lifecycle: "not_seen", detail_asked_at: null },
    ];
    expect(positions()).toEqual(expected);

    const older = collection("listed-older", "2026-09-17T01:00:00.000Z");
    sourceDiagnostics(older)[0]!.listComplete = false;
    await store.saveCollection(older, "collect:listed-older");
    expect(positions()).toEqual(expected);
  });

  test("상세 마감 전에 모은 후보풀이 나중에 저장돼도 공고를 되살리지 않고 새 목록은 되살린다", async () => {
    const { store, db } = setup();
    const service = new CollectionService(db);
    const wantedCollection = (runId: string, collectedAt: string) =>
      collection(runId, collectedAt, (candidates) => {
        candidates[0]!.identityHash = "wanted:1";
      });
    const position = () =>
      db.get(
        "SELECT lifecycle, last_seen_at FROM positions WHERE identity_hash = 'wanted:1'",
      );
    const firstSeenAt = "2026-09-17T00:00:00.000Z";
    const askedAt = "2026-09-17T02:00:00.000Z";
    await store.configureAnalysisPolicy(policyBody, "policy");
    await store.saveCollection(
      wantedCollection("run-a", firstSeenAt),
      "collect:run-a",
    );

    const olderPool = wantedCollection("run-b", "2026-09-17T01:00:00.000Z");
    expect(
      await service.reserveWantedRecheck(
        { dailyLimit: 1, excludedIdentityHashes: [] },
        askedAt,
      ),
    ).toBe("wanted:1");
    await service.applyWantedDetailResult("wanted:1", askedAt, "ended");
    await store.saveCollection(olderPool, "collect:run-b");
    expect(position()).toEqual({
      lifecycle: "not_seen",
      last_seen_at: firstSeenAt,
    });

    const seenAgainAt = "2026-09-17T03:00:00.000Z";
    await store.saveCollection(
      wantedCollection("run-c", seenAgainAt),
      "collect:run-c",
    );
    expect(position()).toEqual({
      lifecycle: "active",
      last_seen_at: seenAgainAt,
    });
  });

  test("상세 마감 없이 목록에서 빠진 공고는 늦게 저장된 목록에 있으면 되살아난다", async () => {
    const { store, db } = setup();
    const wanted = (candidates: Array<Record<string, unknown>>) => {
      candidates[0]!.identityHash = "wanted:1";
    };
    const position = () =>
      db.get(
        "SELECT lifecycle, detail_asked_at FROM positions WHERE identity_hash = 'wanted:1'",
      );
    await store.configureAnalysisPolicy(policyBody, "policy");
    await store.saveCollection(
      collection("run-a", "2026-09-17T00:00:00.000Z", wanted),
      "collect:run-a",
    );

    const latePool = collection("run-b", "2026-09-17T01:00:00.000Z", wanted);
    const service = new CollectionService(db);
    const askedAt = "2026-09-17T02:00:00.000Z";
    expect(
      await service.reserveWantedRecheck(
        { dailyLimit: 1, excludedIdentityHashes: [] },
        askedAt,
      ),
    ).toBe("wanted:1");
    expect(position()).toEqual({
      lifecycle: "active",
      detail_asked_at: askedAt,
    });
    const withoutWanted = collection(
      "run-c",
      "2026-09-17T03:00:00.000Z",
      (candidates) => candidates.shift(),
    );
    await store.saveCollection(withoutWanted, "collect:run-c");
    expect(position()).toEqual({
      lifecycle: "not_seen",
      detail_asked_at: null,
    });

    await store.saveCollection(latePool, "collect:run-b");
    expect(position()).toEqual({ lifecycle: "active", detail_asked_at: null });
  });

  test("본문이 바뀐 공고만 다시 분석 큐에 든다", async () => {
    const { store } = setup();
    await store.configureAnalysisPolicy(policyBody, "policy");
    await runCollection(store, collection("run-a", "2026-09-17T00:00:00.000Z"));
    const changed = collection(
      "run-b",
      "2026-09-18T00:00:00.000Z",
      (candidates) => {
        candidates[0]!.summary = "주요 업무가 바뀌었다";
      },
    );
    await store.saveCollection(changed, "collect:run-b");
    const queue = await store.createPositionAnalysisRun(
      "run-b",
      "analysis:run-b",
      ALL_IDS,
    );
    expect(
      queue.candidates.map((candidate) => [
        candidate.candidateId,
        candidate.analysisStatus,
      ]),
    ).toEqual([[changed.pool.candidates[0]!.id as string, "changed"]]);
  });

  test("요청의 기준 버전이 바뀌면 회사 판정과 공고 분석을 다시 하고, 같으면 재사용한다", async () => {
    const { store } = setup();
    await store.configureAnalysisPolicy(policyBody, "policy");
    await runCollection(store, collection("run-a", "2026-09-17T00:00:00.000Z"));
    await store.saveCollection(
      collection("run-b", "2026-09-18T00:00:00.000Z"),
      "collect:run-b",
    );
    expect(
      (
        await store.createPositionAnalysisRun(
          "run-b",
          "analysis:run-b",
          ALL_IDS,
        )
      ).candidates,
    ).toEqual([]);

    // 글이 같아도 이번 기준은 확정된 선호와 머리글이 달라 분석을 나눈다.
    const changed = collection(
      "run-c",
      "2026-09-19T00:00:00.000Z",
      undefined,
      contextVersion("position-run-basis", "- 백엔드 플랫폼"),
    );
    const prepared = await store.saveCollection(changed, "collect:run-c");
    expect(prepared.companyTierQueue.companies).toHaveLength(2);
    const queue = await runCollection(store, changed);
    expect(
      queue.candidates.map((candidate) => candidate.analysisStatus),
    ).toEqual(["new", "new"]);
  });

  test("제외로 등록한 회사의 공고는 저장하지 않는다", async () => {
    const { store } = setup();
    await store.configureAnalysisPolicy(policyBody, "policy");
    const body = collection("run-a", "2026-09-17T00:00:00.000Z");
    const company = body.pool.candidates[0]!.company as string;
    await store.updateCompanyPreference(
      company.toLocaleLowerCase("ko-KR"),
      {
        companyKey: company.toLocaleLowerCase("ko-KR"),
        companyName: company,
        tier: 3,
        disposition: "exclude",
      },
      "preference",
    );
    const prepared = await store.saveCollection(body, "collect:run-a");
    expect(prepared.summary.activeCount).toBe(1);
  });

  test("제외 규칙은 만료일까지 적용하고 다음 날부터 뺀다", async () => {
    const { store } = setup();
    const today = new Intl.DateTimeFormat("sv-SE", {
      timeZone: "Asia/Seoul",
    }).format(new Date());
    const yesterday = new Intl.DateTimeFormat("sv-SE", {
      timeZone: "Asia/Seoul",
    }).format(new Date(Date.now() - 24 * 60 * 60 * 1000));
    const rule = (company: string, expiresAt?: string) => ({
      scope: "company",
      company,
      decisionKind: "manual",
      reason: "재지원 간격",
      evidenceUrls: ["https://example.com/reason"],
      decidedAt: "2026-09-01",
      ...(expiresAt ? { expiresAt } : {}),
    });
    const saved = await store.replaceExclusions(
      {
        schemaVersion: 2,
        exclusions: [
          rule("오늘까지", today),
          rule("어제까지", yesterday),
          rule("기한 없음"),
        ],
      },
      "exclusions-1",
    );
    expect(
      saved
        .map((entry) => (entry.scope === "company" ? entry.company : ""))
        .sort(),
    ).toEqual(["기한 없음", "오늘까지"]);
    expect(await store.getExclusions()).toEqual(saved);

    // 목록 전체를 바꾼다. 앞의 규칙은 남지 않는다.
    await store.replaceExclusions(
      { schemaVersion: 2, exclusions: [rule("새 규칙")] },
      "exclusions-2",
    );
    expect(
      (await store.getExclusions()).map((entry) =>
        entry.scope === "company" ? entry.company : "",
      ),
    ).toEqual(["새 규칙"]);
  });

  test("같은 분석 실행의 추천은 멱등 키가 달라도 하나만 만든다", async () => {
    const { store, db } = setup();
    await store.configureAnalysisPolicy(policyBody, "policy");
    const queue = await runCollection(
      store,
      collection("run-a", "2026-09-17T00:00:00.000Z"),
    );
    const first = await store.createRecommendation(
      queue.analysisRunId,
      "recommend-1",
    );
    const second = await store.createRecommendation(
      queue.analysisRunId,
      "recommend-2",
    );
    expect(second.recommendationRunId).toBe(first.recommendationRunId);
    expect(second.ranking).toEqual(first.ranking);
    expect(
      db.all("SELECT recommendation_run_id FROM position_recommendation_runs"),
    ).toHaveLength(1);
    expect(await store.getRun(first.recommendationRunId)).toMatchObject({
      recommendationRunId: first.recommendationRunId,
    });
  });

  test("회사 근거는 같은 출처면 갱신하되 더 오래된 관측으로 덮지 않고, 유효한 것만 돌려준다", async () => {
    const { store } = setup();
    await store.configureAnalysisPolicy(policyBody, "policy");
    const prepared = await store.saveCollection(
      collection("run-a", "2026-09-17T00:00:00.000Z"),
      "collect:run-a",
    );
    const runId = prepared.companyTierQueue.companyTierRunId;
    const companyKey = prepared.companyTierQueue.companies[0]!.companyKey;
    const far = "2099-12-31";
    const evidence = (
      summary: string,
      observedAt: string,
      validUntil = far,
      url = "https://example.com/blog",
    ) => ({
      sourceType: "tech-blog",
      url,
      summary,
      payloadJson: { posts: 3 },
      observedAt,
      validUntil,
    });
    const put = (key: string, items: unknown[]) =>
      store.putCompanyEvidence(
        runId,
        { schemaVersion: 1, companies: [{ companyKey, evidence: items }] },
        key,
      );

    expect(
      (await put("e-1", [evidence("처음", "2026-09-10T00:00:00.000Z")]))
        .companies,
    ).toEqual([{ companyKey, savedCount: 1 }]);
    await put("e-2", [evidence("더 오래된 관측", "2026-09-01T00:00:00.000Z")]);
    expect(
      (await store.getCompanyEvidence(companyKey)).map((item) => item.summary),
    ).toEqual(["처음"]);
    await put("e-3", [
      evidence("같은 시각의 재전송", "2026-09-10T00:00:00.000Z"),
    ]);
    expect(
      (await store.getCompanyEvidence(companyKey)).map((item) => item.summary),
    ).toEqual(["같은 시각의 재전송"]);
    // 한 요청 안의 같은 출처는 하나로 세고, 만료된 근거는 조회에서 빠진다.
    const saved = await put("e-4", [
      evidence("새 관측", "2026-09-12T00:00:00.000Z"),
      evidence("같은 요청의 더 새 관측", "2026-09-13T00:00:00.000Z"),
      evidence(
        "만료된 근거",
        "2020-01-01T00:00:00.000Z",
        "2020-01-02",
        "https://example.com/old",
      ),
    ]);
    expect(saved.companies).toEqual([{ companyKey, savedCount: 2 }]);
    const valid = await store.getCompanyEvidence(companyKey);
    expect(valid.map((item) => item.summary)).toEqual([
      "같은 요청의 더 새 관측",
    ]);
    expect(valid[0]).toMatchObject({
      payloadJson: { posts: 3 },
      validUntil: far,
      observedAt: "2026-09-13T00:00:00.000Z",
    });
    expect(
      (await store.getActiveCompanyPostings(companyKey)).length,
    ).toBeGreaterThan(0);
    await expect(
      store.putCompanyEvidence(
        "missing-run",
        {
          schemaVersion: 1,
          companies: [
            {
              companyKey,
              evidence: [evidence("x", "2026-09-10T00:00:00.000Z")],
            },
          ],
        },
        "e-5",
      ),
    ).rejects.toMatchObject({ code: "NOT_FOUND" });
  });

  test("끝난 회사 판정 실행에는 근거를 더 저장하지 않는다", async () => {
    const { store } = setup();
    await store.configureAnalysisPolicy(policyBody, "policy");
    const body = collection("run-a", "2026-09-17T00:00:00.000Z");
    await runCollection(store, body);
    const run = await store.saveCollection(body, "collect:run-a");
    await expect(
      store.putCompanyEvidence(
        run.companyTierQueue.companyTierRunId,
        {
          schemaVersion: 1,
          companies: [
            {
              companyKey: "회사 1",
              evidence: [
                {
                  sourceType: "official",
                  url: "https://example.com/x",
                  summary: "늦은 근거",
                  payloadJson: {},
                  observedAt: "2026-09-17T00:00:00.000Z",
                  validUntil: "2099-01-01",
                },
              ],
            },
          ],
        },
        "late",
      ),
    ).rejects.toMatchObject({ code: "VERSION_CONFLICT" });
  });

  test("정책을 바꾸면 조회가 바뀐 값을 돌려주고 다음 수집이 그 값을 쓴다", async () => {
    const { store } = setup();
    await store.configureAnalysisPolicy(policyBody, "policy-1");
    const changed = {
      ...(policyBody as Record<string, unknown>),
      dailyCompanyTierLimit: 1,
    };
    await store.configureAnalysisPolicy(changed, "policy-2");
    expect(await store.getAnalysisPolicy()).toEqual(changed as never);
    // 하루 회사 평가 상한이 큐 길이를 정한다.
    const prepared = await store.saveCollection(
      collection("run-a", "2026-09-17T00:00:00.000Z"),
      "collect:run-a",
    );
    expect(prepared.companyTierQueue.companies).toHaveLength(1);
  });

  test("본문이 계약과 다르면 BAD_REQUEST 이고 아무것도 저장하지 않는다", async () => {
    const { store, db } = setup();
    await expect(
      store.configureAnalysisPolicy({ schemaVersion: 2 }, "policy"),
    ).rejects.toMatchObject({
      code: "BAD_REQUEST",
      status: 400,
    });
    expect(db.all("SELECT singleton_id FROM position_analysis_policy")).toEqual(
      [],
    );
    expect(db.all("SELECT idempotency_key FROM request_receipts")).toEqual([]);
  });
});

type FailureCode =
  | "posting_body_missing"
  | "model_unavailable"
  | "contract_rejected"
  | "internal_error";

const ONE_SLOT_POLICY = {
  ...(policyBody as Record<string, unknown>),
  dailyAnalysisLimit: 1,
};

/** 수집 하나의 분석 큐를 만들고, 큐에 든 공고를 모두 같은 실패로 닫는다. */
async function failQueue(
  store: PositionStore,
  runId: string,
  failureCode: FailureCode,
  key = `results:${runId}`,
): Promise<AnalysisQueueResponse> {
  const queue = await store.createPositionAnalysisRun(
    runId,
    `analysis:${runId}`,
    ALL_IDS,
  );
  await store.saveAnalysisResults(
    queue.analysisRunId,
    {
      schemaVersion: 2,
      collectionRunId: runId,
      results: [],
      failures: queue.candidates.map((candidate) => ({
        positionId: candidate.positionId,
        failureCode,
      })),
    },
    key,
  );
  return queue;
}

/** 회사 판정을 먼저 끝내 두어, 뒤의 수집이 바로 분석 큐로 이어지게 한다. */
async function collectAndJudgeCompanies(
  store: PositionStore,
  body: CollectionBody,
  model?: StoredRunModel,
): Promise<void> {
  const runId = body.pool.collectionRunId;
  const { companyTierQueue } = await store.saveCollection(
    body,
    `collect:${runId}`,
    model,
  );
  if (companyTierQueue.companies.length === 0) return;
  await store.saveCompanyTierResults(
    companyTierQueue.companyTierRunId,
    {
      ...tierResultsBody,
      collectionRunId: runId,
      results: companyTierQueue.companies.map((company) => ({
        ...tierResultsBody.results[0],
        companyKey: company.companyKey,
      })),
      failures: [],
    },
    `tiers:${runId}`,
  );
}

const queuedIds = (queue: AnalysisQueueResponse) =>
  queue.candidates.map((candidate) => candidate.candidateId);

const TWO_SLOT_POLICY = {
  ...(policyBody as Record<string, unknown>),
  dailyAnalysisLimit: 2,
};

function storedRelookItems(
  db: ReturnType<typeof setup>["db"],
  runId: string,
): unknown[] {
  const row = db.get(
    "SELECT relook_json FROM position_collection_runs WHERE run_id = ?",
    [runId],
  ) as { relook_json: string | null } | null;
  if (!row?.relook_json) return [];
  const parsed = JSON.parse(row.relook_json) as { items?: unknown[] };
  return parsed.items ?? [];
}

describe("본문이 부족한 공고의 분석 보류", () => {
  test("같은 버전이 본문 부족으로 실패했으면 다음 실행의 자리를 다른 공고가 받는다", async () => {
    const { store } = setup();
    await store.configureAnalysisPolicy(ONE_SLOT_POLICY, "policy");
    await collectAndJudgeCompanies(
      store,
      collection("run-a", "2026-09-17T00:00:00.000Z"),
    );
    const first = await failQueue(store, "run-a", "posting_body_missing");
    expect(first.candidates).toHaveLength(1);

    await collectAndJudgeCompanies(
      store,
      collection("run-b", "2026-09-18T00:00:00.000Z"),
    );
    const second = await store.createPositionAnalysisRun(
      "run-b",
      "analysis:run-b",
      ALL_IDS,
    );
    expect(second.candidates).toHaveLength(1);
    expect(queuedIds(second)).not.toEqual(queuedIds(first));
    // 보류한 공고도 활성 공고와 대기 집계에 그대로 남는다.
    expect(second.summary).toMatchObject({ activeCount: 2, pendingCount: 2 });
  });

  test("본문이나 파서가 바뀌어 읽은 본문이 달라지면 다시 큐에 넣고, 다시 부족하면 그 버전도 보류한다", async () => {
    const { store } = setup();
    await store.configureAnalysisPolicy(policyBody, "policy");
    await collectAndJudgeCompanies(
      store,
      collection("run-a", "2026-09-17T00:00:00.000Z"),
    );
    await failQueue(store, "run-a", "posting_body_missing");

    const fixed = (runId: string, collectedAt: string) =>
      collection(runId, collectedAt, (candidates) => {
        candidates[0]!.requirements = "파서가 새로 읽은 자격 요건";
      });
    const changed = fixed("run-b", "2026-09-18T00:00:00.000Z");
    await collectAndJudgeCompanies(store, changed);
    const reopened = await failQueue(store, "run-b", "posting_body_missing");
    expect(queuedIds(reopened)).toEqual([
      changed.pool.candidates[0]!.id as string,
    ]);

    await collectAndJudgeCompanies(
      store,
      fixed("run-c", "2026-09-19T00:00:00.000Z"),
    );
    expect(
      (
        await store.createPositionAnalysisRun(
          "run-c",
          "analysis:run-c",
          ALL_IDS,
        )
      ).candidates,
    ).toEqual([]);
  });

  test.each([
    "model_unavailable",
    "contract_rejected",
    "internal_error",
  ] as const)(
    "일시적인 실패(%s)는 보류하지 않고 다음 실행에서 다시 분석한다",
    async (failureCode) => {
      const { store } = setup();
      await store.configureAnalysisPolicy(policyBody, "policy");
      await collectAndJudgeCompanies(
        store,
        collection("run-a", "2026-09-17T00:00:00.000Z"),
      );
      const first = await failQueue(store, "run-a", failureCode);
      await collectAndJudgeCompanies(
        store,
        collection("run-b", "2026-09-18T00:00:00.000Z"),
      );
      const second = await store.createPositionAnalysisRun(
        "run-b",
        "analysis:run-b",
        ALL_IDS,
      );
      expect(queuedIds(second)).toEqual(queuedIds(first));
    },
  );

  test("본문 부족 뒤 같은 실행에서 분석에 성공한 공고는 기준이 바뀌면 다시 분석한다", async () => {
    const { store } = setup();
    await store.configureAnalysisPolicy(policyBody, "policy");
    await collectAndJudgeCompanies(
      store,
      collection("run-a", "2026-09-17T00:00:00.000Z"),
    );
    const queue = await failQueue(store, "run-a", "posting_body_missing");
    await store.saveAnalysisResults(
      queue.analysisRunId,
      {
        schemaVersion: 2,
        collectionRunId: "run-a",
        results: queue.candidates.map((candidate) => ({
          ...analysisTemplate,
          positionId: candidate.positionId,
        })),
        failures: [],
      },
      "results:run-a:retry",
    );
    await collectAndJudgeCompanies(
      store,
      collection(
        "run-b",
        "2026-09-18T00:00:00.000Z",
        undefined,
        OTHER_PREFERENCES,
      ),
    );
    expect(
      (
        await store.createPositionAnalysisRun(
          "run-b",
          "analysis:run-b",
          ALL_IDS,
        )
      ).candidates,
    ).toHaveLength(2);
  });
});

describe("추천의 분석 대기 까닭", () => {
  test("본문 보완 필요와 큐에 뽑히지 않음을 나누고, 보류한 공고도 다음 추천에 남긴다", async () => {
    const { store } = setup();
    await store.configureAnalysisPolicy(ONE_SLOT_POLICY, "policy");
    await collectAndJudgeCompanies(
      store,
      collection("run-a", "2026-09-17T00:00:00.000Z"),
    );
    const first = await failQueue(store, "run-a", "posting_body_missing");
    const heldId = queuedIds(first)[0]!;
    const reasons = async (analysisRunId: string, key: string) =>
      Object.fromEntries(
        (
          await store.createRecommendation(analysisRunId, key)
        ).pendingCandidates.map((item) => [
          item.candidateId,
          item.pendingReason,
        ]),
      );
    const firstReasons = await reasons(first.analysisRunId, "recommend:run-a");
    expect(firstReasons[heldId]).toBe("body_missing");
    expect(Object.values(firstReasons).sort()).toEqual([
      "body_missing",
      "not_selected",
    ]);

    await collectAndJudgeCompanies(
      store,
      collection("run-b", "2026-09-18T00:00:00.000Z"),
    );
    const second = await failQueue(store, "run-b", "model_unavailable");
    expect(await reasons(second.analysisRunId, "recommend:run-b")).toEqual({
      [heldId]: "body_missing",
      [queuedIds(second)[0]!]: "analysis_failed",
    });
  });

  test("날짜가 지난 같은 기준은 순위에 남고, 확정 선호가 바뀌면 이전 기준으로 남긴다", async () => {
    const { store, db } = setup();
    await store.configureAnalysisPolicy(policyBody, "policy");
    await runCollection(store, collection("run-a", "2026-09-17T00:00:00.000Z"));
    db.run("UPDATE position_analyses SET valid_until = '2026-09-17'");

    await collectAndJudgeCompanies(
      store,
      collection("run-b", "2026-09-18T00:00:00.000Z"),
    );
    const sameBasis = await store.createPositionAnalysisRun(
      "run-b",
      "analysis:run-b",
      ALL_IDS,
    );
    expect(sameBasis.candidates).toEqual([]);
    const sameRecommendation = await store.createRecommendation(
      sameBasis.analysisRunId,
      "recommend:run-b",
    );
    expect(sameRecommendation.ranking).toHaveLength(2);
    expect(sameRecommendation.pendingCandidates).toEqual([]);
    expect(sameRecommendation.previousBasis).toEqual([]);

    await collectAndJudgeCompanies(
      store,
      collection(
        "run-c",
        "2026-09-19T00:00:00.000Z",
        undefined,
        OTHER_PREFERENCES,
      ),
    );
    const changed = await failQueue(store, "run-c", "model_unavailable");
    expect(
      changed.candidates.map((candidate) => candidate.analysisStatus),
    ).toEqual(["previous_basis", "previous_basis"]);
    const changedRecommendation = await store.createRecommendation(
      changed.analysisRunId,
      "recommend:run-c",
    );
    expect(changedRecommendation.pendingCandidates).toEqual([]);
    expect(changedRecommendation.ranking).toEqual([]);
    expect(changedRecommendation.previousBasis).toHaveLength(2);
    expect(changedRecommendation.analysisSummary).toMatchObject({
      activeCount: 2,
      pendingCount: 0,
      previousBasisCount: 2,
    });
  });

  test("높은 모델의 보류는 새 줄로 앞의 추천을 대신하고, 같은 단계는 기존 줄을 잇는다", async () => {
    const { store, db } = setup();
    const medium: StoredRunModel = { model: "Sonnet", tier: "MEDIUM" };
    const high: StoredRunModel = { model: "Opus", tier: "HIGH" };
    const open = async (runId: string, at: string, model: StoredRunModel) => {
      await collectAndJudgeCompanies(store, collection(runId, at), model);
      return store.createPositionAnalysisRun(
        runId,
        `analysis:${runId}`,
        ALL_IDS,
        model,
      );
    };
    const save = (
      runId: string,
      queue: AnalysisQueueResponse,
      decision: string,
      key: string,
    ) =>
      store.saveAnalysisResults(
        queue.analysisRunId,
        {
          schemaVersion: 2,
          collectionRunId: runId,
          results: queue.candidates.map((candidate) => ({
            ...analysisTemplate,
            positionId: candidate.positionId,
            decision,
          })),
          failures: [],
        },
        key,
      );
    const analysisRows = () =>
      db.all(
        `SELECT analysis_id AS analysisId, decision, analyzed_model_tier AS tier,
                valid_until AS validUntil
         FROM position_analyses
         ORDER BY analyzed_at ASC, analysis_id ASC`,
      ) as Array<{
        analysisId: string;
        decision: string;
        tier: string | null;
        validUntil: string | null;
      }>;

    // 두 실행을 결과를 쓰기 전에 연다. 먼저 저장한 뒤 열면 같은 단계는 큐에 다시 들어오지 않는다.
    const first = await open("run-a", "2026-09-17T00:00:00.000Z", medium);
    const second = await open("run-b", "2026-09-18T00:00:00.000Z", medium);
    expect(first.candidates).toHaveLength(2);
    expect(second.candidates.map((item) => item.analysisStatus)).toEqual([
      "new",
      "new",
    ]);

    expect(
      await save("run-a", first, "recommend", "results:run-a"),
    ).toMatchObject({ createdCount: 2, reusedCount: 0 });
    expect(await save("run-b", second, "hold", "results:run-b")).toMatchObject({
      createdCount: 0,
      reusedCount: 2,
    });
    const kept = analysisRows();
    expect(kept.map((row) => row.decision)).toEqual(["recommend", "recommend"]);
    expect(
      kept.every((row) => row.tier === "MEDIUM" && row.validUntil === null),
    ).toBe(true);
    const sameTier = await store.createRecommendation(
      second.analysisRunId,
      "recommend:run-b",
    );
    expect(sameTier.ranking.map((item) => item.decision)).toEqual([
      "recommend",
      "recommend",
    ]);

    const third = await open("run-c", "2026-09-19T00:00:00.000Z", high);
    expect(third.candidates.map((item) => item.analysisStatus)).toEqual([
      "model_upgrade",
      "model_upgrade",
    ]);
    expect(await save("run-c", third, "hold", "results:run-c")).toMatchObject({
      createdCount: 2,
      reusedCount: 0,
    });
    const appended = analysisRows();
    expect(appended.slice(0, 2)).toEqual(kept);
    expect(appended.slice(2).map((row) => row.decision)).toEqual([
      "hold",
      "hold",
    ]);
    expect(
      appended
        .slice(2)
        .every((row) => row.tier === "HIGH" && row.validUntil === null),
    ).toBe(true);
    const replaced = await store.createRecommendation(
      third.analysisRunId,
      "recommend:run-c",
    );
    expect(replaced.ranking).toHaveLength(2);
    expect(replaced.ranking.every((item) => item.decision === "hold")).toBe(
      true,
    );
    expect(replaced.recommendations).toEqual([]);
    expect(replaced.ranking.map((item) => item.analyzedModel)).toEqual([
      "Opus",
      "Opus",
    ]);
  });

  test("저장한 선호가 없으면 권유는 처음 한 번만 표시하고, 모델을 모르면 기록 없음으로 보인다", async () => {
    const { store, db } = setup();
    const nudgeOf = (analysisRunId: string) =>
      (
        db.get(
          `SELECT save_nudge_shown AS shown
           FROM position_recommendation_runs WHERE analysis_run_id = ?`,
          [analysisRunId],
        ) as { shown: number }
      ).shown;
    const first = await runCollection(
      store,
      collection("run-a", "2026-09-17T00:00:00.000Z"),
    );
    const plain = await store.createRecommendation(
      first.analysisRunId,
      "recommend:run-a",
    );
    expect(plain.ranking[0]?.analyzedModel).toBe("기록 없음");
    expect(plain.ranking[0]?.analyzedAt).toMatch(/^\d{4}-\d{2}-\d{2}$/);
    expect(nudgeOf(first.analysisRunId)).toBe(0);
    expect(await store.saveNudgeShown(first.analysisRunId)).toBe(false);

    const openDone = async (runId: string, at: string) => {
      await collectAndJudgeCompanies(store, collection(runId, at));
      return store.createPositionAnalysisRun(
        runId,
        `analysis:${runId}`,
        ALL_IDS,
      );
    };
    const second = await openDone("run-b", "2026-09-18T00:00:00.000Z");
    await store.createRecommendation(
      second.analysisRunId,
      "recommend:run-b",
      true,
    );
    expect(nudgeOf(second.analysisRunId)).toBe(1);
    expect(await store.saveNudgeShown(second.analysisRunId)).toBe(true);

    const third = await openDone("run-c", "2026-09-19T00:00:00.000Z");
    await store.createRecommendation(
      third.analysisRunId,
      "recommend:run-c",
      true,
    );
    expect(nudgeOf(third.analysisRunId)).toBe(0);
    expect(await store.saveNudgeShown(third.analysisRunId)).toBe(false);
  });

  test("분석 날짜는 서울 날짜이고, 저장 권유 옵션만 바꿔 다시 불러도 같은 추천을 준다", async () => {
    const { store, db } = setup();
    const queue = await runCollection(
      store,
      collection("run-a", "2026-09-17T00:00:00.000Z"),
    );
    const [first, second] = queue.candidates;
    const setAnalyzedAt = (positionId: string, at: string) =>
      db.run(
        "UPDATE position_analyses SET analyzed_at = ? WHERE position_id = ?",
        [at, positionId],
      );
    setAnalyzedAt(first!.positionId, "2026-09-17T14:59:59.000Z");
    setAnalyzedAt(second!.positionId, "2026-09-17T15:00:00.000Z");

    const plain = await store.createRecommendation(
      queue.analysisRunId,
      "recommend:run-a",
    );
    expect(
      Object.fromEntries(
        plain.ranking.map((item) => [item.candidateId, item.analyzedAt]),
      ),
    ).toEqual({
      [first!.candidateId]: "2026-09-17",
      [second!.candidateId]: "2026-09-18",
    });
    expect(
      await store.createRecommendation(
        queue.analysisRunId,
        "recommend:run-a",
        true,
      ),
    ).toEqual(plain);
  });

  test("분석 실행의 모델은 멱등 본문 밖에 두고, 새 분석에만 옮긴다", async () => {
    const { store, db } = setup();
    const firstModel: StoredRunModel = { model: "Sonnet 4.5", tier: "HIGH" };
    const opened = async (runId: string, model?: StoredRunModel) => {
      const body = collection(runId, "2026-09-17T00:00:00.000Z");
      const prepared = await store.saveCollection(body, `collect:${runId}`);
      const companies = prepared.companyTierQueue.companies;
      if (companies.length > 0) {
        await store.saveCompanyTierResults(
          prepared.companyTierQueue.companyTierRunId,
          {
            ...tierResultsBody,
            collectionRunId: runId,
            results: companies.map((company) => ({
              ...tierResultsBody.results[0],
              companyKey: company.companyKey,
            })),
            failures: [],
          },
          `tiers:${runId}`,
        );
      }
      return store.createPositionAnalysisRun(
        runId,
        `analysis:${runId}`,
        ALL_IDS,
        model,
      );
    };
    const modelOf = (analysisRunId: string) =>
      db.get(
        `SELECT analyzed_model AS model, analyzed_model_tier AS tier
         FROM position_analysis_runs WHERE analysis_run_id = ?`,
        [analysisRunId],
      );

    const fresh = await opened("run-empty");
    expect(modelOf(fresh.analysisRunId)).toEqual({ model: null, tier: null });
    expect(
      await store.syncAnalysisRunModel(fresh.analysisRunId, {
        model: "기록 없음",
        tier: null,
      }),
    ).toBe("recorded");
    expect(
      await store.syncAnalysisRunModel(fresh.analysisRunId, {
        model: "기록 없음",
        tier: null,
      }),
    ).toBe("same");
    expect(modelOf(fresh.analysisRunId)).toEqual({
      model: "기록 없음",
      tier: null,
    });

    const queue = await opened("run-model", firstModel);
    const replay = await opened("run-model", {
      model: "다른 이름",
      tier: "PRO",
    });
    expect(replay.analysisRunId).toBe(queue.analysisRunId);
    expect(modelOf(queue.analysisRunId)).toEqual({
      model: "Sonnet 4.5",
      tier: "HIGH",
    });
    await store.recordAnalysisRunModel(queue.analysisRunId, {
      model: "Opus",
      tier: "PRO",
    });
    expect(modelOf(queue.analysisRunId)).toEqual({
      model: "Opus",
      tier: "PRO",
    });
    expect(
      await store.syncAnalysisRunModel(queue.analysisRunId, {
        model: "Opus",
        tier: "PRO",
      }),
    ).toBe("same");
    expect(
      await store.syncAnalysisRunModel(queue.analysisRunId, {
        model: "다른 모델",
        tier: "EXTRA_HIGH",
      }),
    ).toBe("changed");

    await expect(
      store.saveAnalysisResults(
        queue.analysisRunId,
        {
          schemaVersion: 2,
          collectionRunId: "run-model",
          results: queue.candidates.map((candidate) => ({
            ...analysisTemplate,
            positionId: candidate.positionId,
          })),
          failures: [],
        },
        "results:run-model-stale",
        { model: "Opus", tier: "PRO" },
      ),
    ).rejects.toMatchObject({ code: "RUN_MODEL_CHANGED" });
    expect(
      db.get(
        "SELECT COUNT(*) AS n FROM position_analyses WHERE created_by_analysis_run_id = ?",
        [queue.analysisRunId],
      ),
    ).toEqual({ n: 0 });
    await store.saveAnalysisResults(
      queue.analysisRunId,
      {
        schemaVersion: 2,
        collectionRunId: "run-model",
        results: queue.candidates.map((candidate) => ({
          ...analysisTemplate,
          positionId: candidate.positionId,
        })),
        failures: [],
      },
      "results:run-model",
      { model: "다른 모델", tier: "EXTRA_HIGH" },
    );
    expect(
      db.get(
        `SELECT analyzed_model AS model, analyzed_model_tier AS tier
         FROM position_analyses WHERE created_by_analysis_run_id = ?`,
        [queue.analysisRunId],
      ),
    ).toEqual({ model: "다른 모델", tier: "EXTRA_HIGH" });
    expect(
      await store.syncAnalysisRunModel(queue.analysisRunId, {
        model: "Sonnet 4.5",
        tier: "HIGH",
      }),
    ).toBe("finished");
    expect(modelOf(queue.analysisRunId)).toEqual({
      model: "다른 모델",
      tier: "EXTRA_HIGH",
    });
  });
});

describe("다시 볼 공고의 하루 몫", () => {
  test("같은 서울 날짜에 상한만큼 다시 봤으면 다음 실행은 다시 보지 않는다", async () => {
    const { store, db } = setup();
    await store.configureAnalysisPolicy(TWO_SLOT_POLICY, "policy");
    await runCollection(store, collection("run-a", "2026-09-17T00:00:00.000Z"));

    // 01:00Z 와 02:00Z 는 서울에서 같은 날이다. 15:00Z 는 다음 날이라 쓰지 않는다.
    await collectAndJudgeCompanies(
      store,
      collection(
        "run-b",
        "2026-09-18T01:00:00.000Z",
        undefined,
        OTHER_PREFERENCES,
      ),
    );
    expect(storedRelookItems(db, "run-b")).toHaveLength(2);
    await failQueue(store, "run-b", "model_unavailable");

    const third = contextVersion("position-preferences", "- 데이터 플랫폼");
    await collectAndJudgeCompanies(
      store,
      collection("run-c", "2026-09-18T02:00:00.000Z", undefined, third),
    );
    expect(storedRelookItems(db, "run-c")).toEqual([]);
    expect(
      (
        await store.createPositionAnalysisRun(
          "run-c",
          "analysis:run-c",
          ALL_IDS,
        )
      ).candidates,
    ).toEqual([]);
  });

  test("고르기만 하고 끊긴 다시 보기는 하루 몫을 쓰지 않는다", async () => {
    const { store, db } = setup();
    await store.configureAnalysisPolicy(TWO_SLOT_POLICY, "policy");
    await runCollection(store, collection("run-a", "2026-09-17T00:00:00.000Z"));
    for (const [runId, at] of [
      ["run-b", "2026-09-18T01:00:00.000Z"],
      ["run-c", "2026-09-18T02:00:00.000Z"],
    ] as const) {
      await collectAndJudgeCompanies(
        store,
        collection(runId, at, undefined, OTHER_PREFERENCES),
      );
      expect(storedRelookItems(db, runId)).toHaveLength(2);
    }
  });

  test("본문 부족으로 보류한 이전 기준 공고는 다시 보기에서 빠진다", async () => {
    const { store, db } = setup();
    await store.configureAnalysisPolicy(TWO_SLOT_POLICY, "policy");
    await runCollection(store, collection("run-a", "2026-09-17T00:00:00.000Z"));
    for (const [runId, at] of [
      ["run-b", "2026-09-18T00:00:00.000Z"],
      ["run-open", "2026-09-18T01:00:00.000Z"],
    ] as const) {
      await collectAndJudgeCompanies(
        store,
        collection(runId, at, undefined, OTHER_PREFERENCES),
      );
      expect(storedRelookItems(db, runId)).toHaveLength(2);
    }
    await failQueue(store, "run-b", "posting_body_missing");

    // 이미 골라 둔 실행의 대기열에서도, 다음 날 새로 고를 때도 빠진다.
    const queue = await store.createPositionAnalysisRun(
      "run-open",
      "analysis:run-open",
      ALL_IDS,
    );
    expect(queue.candidates).toEqual([]);
    await collectAndJudgeCompanies(
      store,
      collection(
        "run-c",
        "2026-09-19T00:00:00.000Z",
        undefined,
        OTHER_PREFERENCES,
      ),
    );
    expect(storedRelookItems(db, "run-c")).toEqual([]);
  });

  test("다른 실행이 지금 기준으로 끝낸 공고는 대기열에서 빠지고 다시 고르지 않는다", async () => {
    const { store, db } = setup();
    await store.configureAnalysisPolicy(TWO_SLOT_POLICY, "policy");
    await runCollection(store, collection("run-a", "2026-09-17T00:00:00.000Z"));
    await collectAndJudgeCompanies(
      store,
      collection(
        "run-b",
        "2026-09-18T00:00:00.000Z",
        undefined,
        OTHER_PREFERENCES,
      ),
    );
    await collectAndJudgeCompanies(
      store,
      collection(
        "run-c",
        "2026-09-19T00:00:00.000Z",
        undefined,
        OTHER_PREFERENCES,
      ),
    );
    expect(storedRelookItems(db, "run-b")).toHaveLength(2);
    expect(storedRelookItems(db, "run-c")).toHaveLength(2);

    const finished = await store.createPositionAnalysisRun(
      "run-b",
      "analysis:run-b",
      ALL_IDS,
    );
    await store.saveAnalysisResults(
      finished.analysisRunId,
      {
        schemaVersion: 2,
        collectionRunId: "run-b",
        results: finished.candidates.map((candidate) => ({
          ...analysisTemplate,
          positionId: candidate.positionId,
        })),
        failures: [],
      },
      "results:run-b",
    );

    expect(
      (
        await store.createPositionAnalysisRun(
          "run-c",
          "analysis:run-c",
          ALL_IDS,
        )
      ).candidates,
    ).toEqual([]);
    expect(storedRelookItems(db, "run-c")).toHaveLength(2);
  });

  test("새 공고는 남은 다시 보기 자리를 빼고, 빈 순서는 저장한 다시 보기만 담는다", async () => {
    const { store } = setup();
    await store.configureAnalysisPolicy(TWO_SLOT_POLICY, "policy");
    await collectAndJudgeCompanies(
      store,
      collection("run-new", "2026-09-17T00:00:00.000Z"),
    );
    const onlyNew = await store.createPositionAnalysisRun(
      "run-new",
      "analysis:run-new",
      ALL_IDS,
    );
    expect(onlyNew.candidates).toHaveLength(2);
    expect(
      onlyNew.candidates.every(
        (candidate) => candidate.analysisStatus !== "previous_basis",
      ),
    ).toBe(true);

    await runCollection(
      store,
      collection("run-a", "2026-09-17T01:00:00.000Z", (candidates) => {
        candidates.splice(1);
      }),
    );
    const both = collection(
      "run-b",
      "2026-09-18T00:00:00.000Z",
      (candidates) => {
        const extra = structuredClone(candidates[0]!);
        extra.id = "wanted:candidate-3";
        extra.url = "https://example.com/jobs/3";
        extra.identityHash = "wanted-identity-3";
        extra.title = "Backend Engineer 3";
        candidates.push(extra);
      },
      OTHER_PREFERENCES,
    );
    await collectAndJudgeCompanies(store, both);
    const mixed = await store.createPositionAnalysisRun(
      "run-b",
      "analysis:run-b",
      both.candidateOrder ?? [],
    );
    expect(mixed.candidates).toHaveLength(2);
    expect(
      mixed.candidates.some(
        (candidate) => candidate.analysisStatus === "previous_basis",
      ),
    ).toBe(true);

    await collectAndJudgeCompanies(
      store,
      collection(
        "run-c",
        "2026-09-19T00:00:00.000Z",
        () => {},
        OTHER_PREFERENCES,
      ),
    );
    const relookOnly = await store.createPositionAnalysisRun(
      "run-c",
      "analysis:run-c",
      [],
    );
    expect(relookOnly.candidates.length).toBeGreaterThan(0);
    expect(
      relookOnly.candidates.every(
        (candidate) => candidate.analysisStatus === "previous_basis",
      ),
    ).toBe(true);
  });

  test("분석을 하지 않은 실행은 상한 1건의 앞선 새 공고로 세지 않는다", async () => {
    const { store, db } = setup();
    await store.configureAnalysisPolicy(ONE_SLOT_POLICY, "policy");
    await runCollection(
      store,
      collection("run-seen", "2026-09-17T00:00:00.000Z", (candidates) => {
        candidates.splice(1);
      }),
    );
    for (const runId of ["run-empty-1", "run-empty-2", "run-empty-3"]) {
      const body = collection(
        runId,
        "2026-09-18T00:00:00.000Z",
        (candidates) => {
          candidates.splice(1);
        },
        OTHER_PREFERENCES,
      );
      body.candidateOrder = [];
      await store.saveCollection(body, `collect:${runId}`);
      expect(storedRelookItems(db, runId)).toEqual([]);
    }
    const next = collection(
      "run-next",
      "2026-09-19T00:00:00.000Z",
      (candidates) => {
        candidates.splice(1);
      },
      OTHER_PREFERENCES,
    );
    next.candidateOrder = [];
    await store.saveCollection(next, "collect:run-next");
    expect(storedRelookItems(db, "run-next")).toEqual([]);
  });

  test("상세로 마감된 공고는 다시 보기 큐에서 빠지고 지난 추천은 남는다", async () => {
    const { store, db } = setup();
    await store.configureAnalysisPolicy(policyBody, "policy");
    const first = await runCollection(
      store,
      collection("run-a", "2026-09-17T00:00:00.000Z"),
    );
    const remembered = await store.createRecommendation(
      first.analysisRunId,
      "recommend:run-a",
    );
    expect(remembered.ranking.length).toBeGreaterThan(0);

    await collectAndJudgeCompanies(
      store,
      collection(
        "run-b",
        "2026-09-18T00:00:00.000Z",
        () => {},
        OTHER_PREFERENCES,
      ),
    );
    expect(storedRelookItems(db, "run-b")).toHaveLength(2);
    const closed = db.run(
      `UPDATE positions SET lifecycle = 'not_seen', detail_asked_at = ?
       WHERE normalized_url = ?`,
      ["2026-09-18T01:00:00.000Z", "https://example.com/jobs/1"],
    );
    expect(closed).toBe(1);
    const queue = await store.createPositionAnalysisRun(
      "run-b",
      "analysis:run-b",
      [],
    );
    expect(queue.candidates.map((candidate) => candidate.candidateId)).toEqual([
      "wanted:candidate-2",
    ]);
    const again = await store.createRecommendation(
      first.analysisRunId,
      "recommend:run-a-again",
    );
    expect(again.ranking).toEqual(remembered.ranking);
  });

  test("목표보다 낮은 중간 분석은 높은 단계의 다시 보기를 빼지 않는다", async () => {
    const { store, db } = setup();
    await store.configureAnalysisPolicy(policyBody, "policy");
    const medium: StoredRunModel = { model: "Sonnet", tier: "MEDIUM" };
    const high: StoredRunModel = { model: "Opus", tier: "HIGH" };
    await collectAndJudgeCompanies(
      store,
      collection("run-low", "2026-09-17T00:00:00.000Z", (candidates) => {
        candidates.splice(1);
      }),
      medium,
    );
    const low = await store.createPositionAnalysisRun(
      "run-low",
      "analysis:run-low",
      ALL_IDS,
      medium,
    );
    await store.saveAnalysisResults(
      low.analysisRunId,
      {
        schemaVersion: 2,
        collectionRunId: "run-low",
        results: low.candidates.map((candidate) => ({
          ...analysisTemplate,
          positionId: candidate.positionId,
        })),
        failures: [],
      },
      "results:run-low",
      medium,
    );
    const later = async (analysisId: string, tier: string) => {
      db.run(
        `INSERT INTO position_analyses (
           analysis_id, position_id, position_version_id, candidate_context_version,
           contract_version, created_by_analysis_run_id, analyzed_at, valid_until,
           company_tier_at_analysis, decision, fit_score, role_fit, scope_upside,
           company_opportunity, constraints_score, reason, details_json, next_actions_json,
           analyzed_model, analyzed_model_tier
         )
         SELECT ?, position_id, position_version_id, candidate_context_version,
           contract_version, created_by_analysis_run_id, '2099-01-01T00:00:00.000Z',
           valid_until, company_tier_at_analysis, decision, fit_score, role_fit,
           scope_upside, company_opportunity, constraints_score, reason, details_json,
           next_actions_json, ?, ?
         FROM position_analyses WHERE created_by_analysis_run_id = ? LIMIT 1`,
        [
          analysisId,
          tier === "HIGH" ? "Opus" : "Sonnet",
          tier,
          low.analysisRunId,
        ],
      );
    };

    await collectAndJudgeCompanies(
      store,
      collection("run-high", "2026-09-18T00:00:00.000Z", (candidates) => {
        candidates.splice(1);
      }),
      high,
    );
    await later("later-medium", "MEDIUM");
    const kept = await store.createPositionAnalysisRun(
      "run-high",
      "analysis:run-high",
      [],
    );
    expect(
      kept.candidates.map((candidate) => candidate.analysisStatus),
    ).toEqual(["model_upgrade"]);

    await collectAndJudgeCompanies(
      store,
      collection("run-high-2", "2026-09-19T00:00:00.000Z", (candidates) => {
        candidates.splice(1);
      }),
      high,
    );
    await later("later-high", "HIGH");
    const dropped = await store.createPositionAnalysisRun(
      "run-high-2",
      "analysis:run-high-2",
      [],
    );
    expect(dropped.candidates).toEqual([]);
  });

  test("이전 기준 공고는 새로 고를 목록에 없다", async () => {
    const { store } = setup();
    await store.configureAnalysisPolicy(policyBody, "policy");
    const first = collection("run-a", "2026-09-17T00:00:00.000Z");
    await runCollection(store, first);
    const postings = first.pool.candidates as PostingCandidate[];

    expect(
      await store.listAnalyzableCandidateIds(postings, PREFERENCES),
    ).toEqual([]);
    expect(
      await store.listAnalyzableCandidateIds(postings, OTHER_PREFERENCES),
    ).toEqual([]);
  });
});
