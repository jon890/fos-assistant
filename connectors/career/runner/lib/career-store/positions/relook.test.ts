import { describe, expect, test } from "bun:test";
import { isHigherTier } from "./model-tier.ts";
import {
  buildRelookPlan,
  parseStoredRelook,
  priorNewOnlyRunCount,
  relookShare,
  relookStillOpen,
  seoulDate,
  selectRelook,
  type RelookAnalysisRow,
  type RelookCandidate,
} from "./relook.ts";

function candidate(
  positionId: string,
  overrides: Partial<RelookCandidate> = {},
): RelookCandidate {
  return {
    positionId,
    kind: "previous_basis",
    decision: "recommend",
    fitScore: 50,
    analyzedAt: "2026-12-01T00:00:00.000Z",
    currentBasisFailures: 0,
    ...overrides,
  };
}

describe("다시 볼 몫", () => {
  test("상한 20건이면 5건이고, 상한 1건은 앞선 세 실행이 모두 새 공고일 때만 다시 본다", () => {
    expect(relookShare(20, 0)).toBe(5);
    expect(relookShare(4, 0)).toBe(1);
    expect(relookShare(3, 0)).toBe(1);
    expect(relookShare(1, 2)).toBe(0);
    expect(relookShare(1, 3)).toBe(1);
    expect(relookShare(0, 3)).toBe(0);
  });
});

describe("모델 단계", () => {
  test("선언 순서가 뒤인 단계만 더 높다. 모르거나 같으면 높지 않다", () => {
    expect(isHigherTier("HIGH", "MEDIUM")).toBe(true);
    expect(isHigherTier("MEDIUM", "HIGH")).toBe(false);
    expect(isHigherTier("HIGH", "HIGH")).toBe(false);
    expect(isHigherTier("HIGH", null)).toBe(false);
    expect(isHigherTier("FAST", "INSTANT")).toBe(false);
    expect(isHigherTier("  PRO  ", "EXTRA_HIGH")).toBe(true);
  });
});

describe("다시 보기가 큐에 남는 조건", () => {
  test("모델 상향은 목표 단계에 못 미치면 남고, 목표 단계로 끝나면 빠진다", () => {
    const compared = "2026-09-17T00:00:00.000Z";
    const later = "2026-09-18T00:00:00.000Z";
    const upgrade = {
      kind: "model_upgrade" as const,
      analyzedAt: compared,
      targetTier: "HIGH",
    };
    const row = (analyzedAt: string, tier: string | null) => ({
      analyzedAt,
      tier,
    });
    expect(relookStillOpen(upgrade, [row(compared, "MEDIUM")])).toBe(true);
    expect(relookStillOpen(upgrade, [])).toBe(true);
    expect(
      relookStillOpen(upgrade, [row(compared, "MEDIUM"), row(later, "MEDIUM")]),
    ).toBe(true);
    expect(
      relookStillOpen(upgrade, [row(compared, "MEDIUM"), row(later, "HIGH")]),
    ).toBe(false);
    expect(
      relookStillOpen(upgrade, [
        row(compared, "MEDIUM"),
        row(compared, "HIGH"),
      ]),
    ).toBe(false);
    expect(
      relookStillOpen(
        { kind: "previous_basis", analyzedAt: compared, targetTier: null },
        [row(compared, "MEDIUM")],
      ),
    ).toBe(false);
    expect(
      relookStillOpen(
        { kind: "previous_basis", analyzedAt: compared, targetTier: null },
        [],
      ),
    ).toBe(true);
  });
});

describe("다시 볼 공고 고르기", () => {
  test("이전 기준의 추천, 고려, 단계가 높은 현재 기준, 이전 기준의 보류 순이다", () => {
    const picked = selectRelook(
      [
        candidate("hold", { decision: "hold", fitScore: 99 }),
        candidate("upgrade", {
          kind: "model_upgrade",
          decision: "consider",
          fitScore: 10,
        }),
        candidate("consider", { decision: "consider", fitScore: 10 }),
        candidate("recommend", { decision: "recommend", fitScore: 10 }),
      ],
      20,
      15,
      0,
      0,
    );
    expect(picked.map((item) => item.positionId)).toEqual([
      "recommend",
      "consider",
      "upgrade",
      "hold",
    ]);
  });

  test("같은 묶음에서는 실패가 적고 점수가 높고 분석이 오래된 것을 고른다", () => {
    const picked = selectRelook(
      [
        candidate("new-high", {
          fitScore: 90,
          analyzedAt: "2026-12-02T00:00:00.000Z",
        }),
        candidate("old-high", {
          fitScore: 90,
          analyzedAt: "2026-12-01T00:00:00.000Z",
        }),
        candidate("low", { fitScore: 10 }),
        candidate("failed-once", { fitScore: 100, currentBasisFailures: 1 }),
      ],
      20,
      16,
      0,
      0,
    );
    expect(picked.map((item) => item.positionId)).toEqual([
      "old-high",
      "new-high",
      "low",
      "failed-once",
    ]);
  });

  test("세 번 실패한 공고는 빠지고, 오늘 이미 채운 몫은 더하지 않는다", () => {
    const skipped = selectRelook(
      [
        candidate("third", { currentBasisFailures: 3, fitScore: 100 }),
        candidate("ok", { fitScore: 1 }),
      ],
      20,
      0,
      0,
      0,
    );
    expect(skipped.map((item) => item.positionId)).toEqual(["ok"]);
    expect(selectRelook([candidate("ok")], 20, 0, 20, 0)).toEqual([]);
  });

  test("새 공고가 모자라면 남은 자리를 다시 보기가 쓴다", () => {
    const picked = selectRelook(
      [
        candidate("a"),
        candidate("b"),
        candidate("c"),
        candidate("d"),
        candidate("e"),
        candidate("f"),
      ],
      20,
      10,
      0,
      0,
    );
    expect(picked).toHaveLength(6);
  });

  test("상한 1건은 앞선 세 실행이 새 공고가 아니면 다시 보지 않는다", () => {
    expect(
      selectRelook([candidate("a")], 1, 0, 0, 2).map((item) => item.positionId),
    ).toEqual([]);
    expect(
      selectRelook([candidate("a")], 1, 0, 0, 3).map((item) => item.positionId),
    ).toEqual(["a"]);
  });
});

describe("서울 날짜와 앞선 실행", () => {
  test("서울 자정을 기준으로 날짜를 나눈다", () => {
    expect(seoulDate("2026-09-18T14:59:59.000Z")).toBe("2026-09-18");
    expect(seoulDate("2026-09-18T15:00:00.000Z")).toBe("2026-09-19");
  });

  test("다시 보기가 없던 확정 선호만 이어 센다", () => {
    expect(
      priorNewOnlyRunCount([
        { basis: "position-run-basis", itemCount: 3, analyzedNew: true },
        { basis: "position-preferences", itemCount: 0, analyzedNew: true },
        { basis: "position-preferences", itemCount: 0, analyzedNew: true },
        { basis: "position-preferences", itemCount: 2, analyzedNew: true },
        { basis: "position-preferences", itemCount: 0, analyzedNew: true },
      ]),
    ).toBe(2);
    expect(
      priorNewOnlyRunCount([
        { basis: "position-preferences", itemCount: 0, analyzedNew: false },
        { basis: "position-preferences", itemCount: 0, analyzedNew: true },
      ]),
    ).toBe(0);
    expect(
      priorNewOnlyRunCount([
        { basis: "unknown", itemCount: 1 },
        { basis: "position-preferences", itemCount: 0, analyzedNew: true },
      ]),
    ).toBe(0);
  });

  test("기준이나 목표 단계가 없으면 저장된 다시 보기를 읽지 않는다", () => {
    expect(parseStoredRelook(null)).toBeNull();
    expect(parseStoredRelook("not-json")).toBeNull();
    expect(
      parseStoredRelook(JSON.stringify({ basis: "other", items: [] })),
    ).toBeNull();
    expect(
      parseStoredRelook(
        JSON.stringify({ basis: "position-preferences", items: [] }),
      ),
    ).toBeNull();
    expect(
      parseStoredRelook(
        JSON.stringify({
          basis: "position-preferences",
          items: [],
          targetTier: null,
        }),
      ),
    ).toEqual({ basis: "position-preferences", items: [], targetTier: null });
  });
});

function analysisRow(
  positionId: string,
  overrides: Partial<RelookAnalysisRow> = {},
): RelookAnalysisRow {
  return {
    positionId,
    positionVersionId: `${positionId}-v`,
    companyKey: "example",
    candidateId: positionId,
    contextVersion: "position-preferences:sha256:old",
    decision: "recommend",
    fitScore: 50,
    analyzedAt: "2026-09-01T00:00:00.000Z",
    analyzedModelTier: "MEDIUM",
    ...overrides,
  };
}

describe("다시 보기 계획", () => {
  const base = {
    failuresByPosition: new Map<string, number>(),
    cap: 5,
    candidateOrder: ["a"],
    newCandidateIds: new Set<string>(),
    alreadyRelookedToday: 0,
    priorNewOnlyRuns: 0,
  };

  test("이번만의 기준은 이전 기준과 다시 보기를 두지 않는다", () => {
    const plan = buildRelookPlan({
      ...base,
      rows: [analysisRow("a")],
      currentContextVersion: "position-run-basis:sha256:once",
      currentTier: "HIGH",
      newCandidateIds: new Set(["a"]),
    });
    expect(plan.stored).toEqual({
      basis: "position-run-basis",
      items: [],
      targetTier: "HIGH",
    });
    expect(plan.previousBasisCandidateIds.size).toBe(0);
  });

  test("같은 단계면 다시 고르지 않고, 더 높은 단계만 모델 상향으로 고른다", () => {
    const current = "position-preferences:sha256:now";
    const same = buildRelookPlan({
      ...base,
      rows: [
        analysisRow("a", {
          contextVersion: current,
          analyzedModelTier: "HIGH",
        }),
      ],
      currentContextVersion: current,
      currentTier: "HIGH",
    });
    expect(same.stored.items).toEqual([]);

    const higher = buildRelookPlan({
      ...base,
      rows: [
        analysisRow("a", {
          contextVersion: current,
          analyzedModelTier: "MEDIUM",
          decision: "consider",
        }),
      ],
      currentContextVersion: current,
      currentTier: "HIGH",
    });
    expect(higher.stored.items.map((item) => item.kind)).toEqual([
      "model_upgrade",
    ]);
  });

  test("고르지 않은 이전 기준 공고도 새 공고 수에서 뺀다", () => {
    const plan = buildRelookPlan({
      ...base,
      rows: [analysisRow("old")],
      currentContextVersion: "position-preferences:sha256:now",
      currentTier: null,
      cap: 1,
      candidateOrder: ["old", "fresh"],
      newCandidateIds: new Set(["old", "fresh"]),
      priorNewOnlyRuns: 0,
    });
    expect(plan.stored.items).toEqual([]);
    expect([...plan.previousBasisCandidateIds]).toEqual(["old"]);
  });
});
