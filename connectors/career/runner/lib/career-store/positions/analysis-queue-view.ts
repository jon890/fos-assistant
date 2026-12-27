import type { DbClient } from "./client.ts";
import {
  CollectionRepository,
  type CollectionPositionRow,
} from "./collection-repository.ts";
import {
  AnalysisRepository,
  type AnalysisRunRow,
  type AnalysisRunItemRow,
} from "./analysis-repository.ts";
import {
  type AnalysisQueueResponse,
  analysisQueueResponseSchema,
} from "./schema.ts";
import { analysisStatusOf, groupAnalyses } from "./analysis-status.ts";

/** 일부나 전부를 읽지 못한 소스만 응답에 실을 모양으로 고른다. */
export function publicDiagnostics(
  diagnostics: Array<{ source: string; status: string; failedCount: number }>,
) {
  return diagnostics
    .filter(
      (diagnostic) =>
        diagnostic.status === "partial" || diagnostic.status === "failed",
    )
    .sort((left, right) => left.source.localeCompare(right.source))
    .map((diagnostic) => ({
      source: diagnostic.source,
      status: diagnostic.status as "partial" | "failed",
      failedCount: diagnostic.failedCount,
      reason: "일부 공고를 확인하지 못해 후보가 누락됐을 수 있습니다.",
    }));
}

/**
 * 분석 대기열과 그 집계를 응답 모양으로 만든다. 읽기만 한다.
 *
 * 수집 저장, 분석 실행 만들기, 실행 조회가 같은 집계를 돌려주므로 한곳에 둔다.
 */
export class AnalysisQueueView {
  private readonly collections = new CollectionRepository();
  private readonly analyses = new AnalysisRepository();

  async response(
    tx: DbClient,
    run: AnalysisRunRow,
    items: AnalysisRunItemRow[],
    generatedAt: string,
  ): Promise<AnalysisQueueResponse> {
    const positions = await this.collections.listCollectionPositions(
      run.collectionRunId,
      tx,
    );
    return analysisQueueResponseSchema.parse({
      schemaVersion: 2,
      collectionRunId: run.collectionRunId,
      analysisRunId: run.analysisRunId,
      generatedAt,
      candidates: items.map((item) => ({
        positionId: item.positionId,
        candidateId: item.candidateId,
        contentHash: item.contentHash,
        analysisStatus: item.analysisStatus,
        companyTier: item.companyTier,
        resultStatus: item.resultStatus,
        posting: item.posting,
      })),
      summary: await this.summary(
        tx,
        run.collectionRunId,
        positions,
        run.candidateContextVersion,
        run.contractVersion,
        generatedAt,
      ),
    });
  }

  /**
   * 대기열 집계를 만든다.
   *
   * 후보 문맥 버전을 인자로 받는다. 실행이 이미 있으면 그 실행 행의 값을 써야 한다.
   * 지금 정책의 값을 쓰면 정책을 바꾼 뒤 같은 실행을 조회할 때 모든 후보가
   * 유효하지 않은 것으로 집계된다.
   */
  async summary(
    tx: DbClient,
    collectionRunId: string,
    positions: CollectionPositionRow[],
    candidateContextVersion: string,
    analysisContractVersion: number,
    generatedAt: string,
  ) {
    const collection = await this.collections.findCollectionRun(
      collectionRunId,
      tx,
    );
    const diagnostics = await this.collections.listCollectionDiagnostics(
      collectionRunId,
      tx,
    );
    const analyses = groupAnalyses(
      await this.analyses.listAnalysesForCollection(collectionRunId, tx),
    );
    const statuses = positions.map((position) =>
      analysisStatusOf(
        position.contentHash,
        analyses.get(position.positionId) ?? [],
        candidateContextVersion,
        analysisContractVersion,
      ),
    );
    const analysisRun = await this.analyses.findAnalysisRunByCollection(
      collectionRunId,
      tx,
    );
    const items = analysisRun?.resultStatuses ?? [];
    return {
      activeCount: positions.length,
      reusedCount: statuses.filter((status) => status === "fresh").length,
      queuedCount: items.length,
      pendingCount: statuses.filter(
        (status) => status === "new" || status === "changed",
      ).length,
      personalExcludedCount: collection?.personalExcludedCount ?? 0,
      newCount: statuses.filter((status) => status === "new").length,
      changedCount: statuses.filter((status) => status === "changed").length,
      staleCount: 0,
      previousBasisCount: statuses.filter(
        (status) => status === "previous_basis",
      ).length,
      completedCount: items.filter(
        (status) => status === "created" || status === "reused",
      ).length,
      failedCount: items.filter((status) => status === "failed").length,
      warningSourceCount: publicDiagnostics(diagnostics).length,
    };
  }
}
