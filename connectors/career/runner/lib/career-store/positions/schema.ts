import { z } from "zod";
import { POSITION_BASIS_KEYS } from "../context.ts";
import { UNKNOWN_RUN_MODEL_LABEL } from "./run-model.ts";
import {
  postingCandidatePoolSchema,
  postingCandidateSchema,
} from "./posting-candidate.ts";

const nonEmpty = z.string().trim().min(1);
const isoDateTime = z.iso.datetime();
const dateOnly = z.iso.date();
const httpsUrl = z.string().url().startsWith("https://");

export const analysisPolicySchema = z
  .object({
    schemaVersion: z.literal(4),
    dailyAnalysisLimit: z.number().int().min(1).max(20),
    defaultCompanyTier: z.number().int().min(1).max(3),
    dailyCompanyTierLimit: z.number().int().min(1).max(20),
    companyTierStaleAfterDays: z.number().int().min(1).max(365),
  })
  .strict();

/** 사용자가 정책을 정한 적이 없을 때만 쓰는 값이다. 저장하지 않는다. */
export const DEFAULT_ANALYSIS_POLICY: z.infer<typeof analysisPolicySchema> = {
  schemaVersion: 4,
  dailyAnalysisLimit: 5,
  defaultCompanyTier: 2,
  dailyCompanyTierLimit: 5,
  companyTierStaleAfterDays: 90,
};

export const companyPreferenceSchema = z
  .object({
    companyKey: nonEmpty,
    companyName: nonEmpty,
    tier: z.number().int().min(1).max(3).nullable(),
    disposition: z.enum(["analyze", "exclude", "benchmark"]),
    techBlogFeedUrl: httpsUrl.max(2048).nullable().optional(),
    githubOrg: nonEmpty.max(191).nullable().optional(),
    dartCorpCode: z
      .string()
      .regex(/^\d{8}$/)
      .nullable()
      .optional(),
    blindCompanySlug: nonEmpty.max(191).nullable().optional(),
    updatedAt: isoDateTime,
  })
  .strict();

export const recommendationDetailSchema = z
  .object({
    title: nonEmpty.optional(),
    content: nonEmpty,
    evidenceUrls: z.array(z.string().url().startsWith("https://")).default([]),
    assumptions: z.array(nonEmpty).default([]),
  })
  .strict();

export const scoreBreakdownSchema = z
  .object({
    roleFit: z.number().int().min(0).max(40),
    scopeUpside: z.number().int().min(0).max(25),
    companyOpportunity: z.number().int().min(0).max(20),
    constraints: z.number().int().min(0).max(15),
  })
  .strict();

export const analysisUpdateSchema = z
  .object({
    positionId: nonEmpty,
    decision: z.enum(["recommend", "consider", "hold"]),
    fitScore: z.number().int().min(0).max(100),
    scoreBreakdown: scoreBreakdownSchema,
    reason: nonEmpty,
    details: z.array(recommendationDetailSchema).default([]),
    nextActions: z.array(nonEmpty).default([]),
  })
  .strict()
  .superRefine((analysis, context) => {
    const sum = Object.values(analysis.scoreBreakdown).reduce(
      (total, value) => total + value,
      0,
    );
    if (sum !== analysis.fitScore) {
      context.addIssue({
        code: "custom",
        path: ["fitScore"],
        message: "점수 합계가 맞지 않습니다.",
      });
    }
  });

export const collectionRequestSchema = z
  .object({
    schemaVersion: z.literal(2),
    analysisContractVersion: z.number().int().positive(),
    companyTierContractVersion: z.number().int().positive().default(1),
    /** 이번 실행의 기준 버전이다. 회사 판정과 공고 분석의 재사용을 이 값으로 나눈다. */
    candidateContextVersion: z
      .string()
      .regex(
        new RegExp(`^(${POSITION_BASIS_KEYS.join("|")}):sha256:[0-9a-f]{64}$`),
      ),
    /** 모델이 이번 기준에 맞을 만하다고 고른 공고의 후보 id 를 볼 순서대로 담는다. 맞는 공고가 없으면 비어 있다. */
    candidateOrder: z.array(nonEmpty),
    pool: postingCandidatePoolSchema,
  })
  .strict();

/** 공고 분석 실행을 여는 요청이다. `candidateOrder` 는 수집 저장 요청과 같은 값이다. */
export const analysisRunRequestSchema = z
  .object({
    schemaVersion: z.literal(1),
    candidateOrder: z.array(nonEmpty),
  })
  .strict();

export const analysisFailureCodeSchema = z.enum([
  "posting_body_missing",
  "model_unavailable",
  "contract_rejected",
  "internal_error",
]);

export const analysisFailureSchema = z
  .object({
    positionId: nonEmpty,
    failureCode: analysisFailureCodeSchema,
  })
  .strict();

export const analysisResultsRequestSchema = z
  .object({
    schemaVersion: z.literal(2),
    collectionRunId: nonEmpty,
    results: z.array(analysisUpdateSchema).default([]),
    failures: z.array(analysisFailureSchema).default([]),
  })
  .strict();

export const analysisResultsResponseSchema = z
  .object({
    analysisRunId: nonEmpty,
    status: z.enum(["pending", "partial", "completed"]),
    createdCount: z.number().int().nonnegative(),
    reusedCount: z.number().int().nonnegative(),
    failedCount: z.number().int().nonnegative(),
    remainingCount: z.number().int().nonnegative(),
    applied: z.boolean(),
  })
  .strict();

export const companyPreferenceUpdateSchema = companyPreferenceSchema.omit({
  updatedAt: true,
});

export const analysisStatusSchema = z.enum([
  "fresh",
  "new",
  "changed",
  "previous_basis",
]);

/** 분석 큐 항목의 상태. 새 공고와 다시 보기를 한 큐에 담는다. */
export const queueAnalysisStatusSchema = z.enum([
  "new",
  "changed",
  "previous_basis",
  "model_upgrade",
]);
export type QueueAnalysisStatus = z.infer<typeof queueAnalysisStatusSchema>;

export const analysisQueueCandidateSchema = z
  .object({
    positionId: nonEmpty,
    candidateId: nonEmpty,
    contentHash: nonEmpty,
    analysisStatus: queueAnalysisStatusSchema,
    companyTier: z.number().int().min(1).max(3),
    resultStatus: z.enum(["pending", "created", "reused", "failed"]),
    posting: postingCandidateSchema,
  })
  .strict();

export const analysisQueueSummarySchema = z
  .object({
    activeCount: z.number().int().nonnegative(),
    reusedCount: z.number().int().nonnegative(),
    queuedCount: z.number().int().nonnegative(),
    pendingCount: z.number().int().nonnegative(),
    personalExcludedCount: z.number().int().nonnegative(),
    newCount: z.number().int().nonnegative(),
    changedCount: z.number().int().nonnegative(),
    /** 날짜로 빼던 자리. 더 이상 세지 않고 응답 꼴만 유지한다. */
    staleCount: z.number().int().nonnegative(),
    previousBasisCount: z.number().int().nonnegative().default(0),
    completedCount: z.number().int().nonnegative(),
    failedCount: z.number().int().nonnegative(),
    warningSourceCount: z.number().int().nonnegative(),
  })
  .strict();

export const analysisQueueResponseSchema = z
  .object({
    schemaVersion: z.literal(2),
    collectionRunId: nonEmpty,
    analysisRunId: nonEmpty,
    generatedAt: isoDateTime,
    // 새 공고 상한 20건에 다시 보기 몫(상한의 4분의 1)을 더한다.
    candidates: z.array(analysisQueueCandidateSchema).max(25),
    summary: analysisQueueSummarySchema,
  })
  .strict();

export const companyTierAssessmentStatusSchema = z.enum(["new", "stale"]);

export const companyTierQueueCompanySchema = z
  .object({
    companyKey: nonEmpty,
    companyName: nonEmpty,
    assessmentStatus: companyTierAssessmentStatusSchema,
    activePositionCount: z.number().int().nonnegative(),
    representativePostingUrls: z.array(httpsUrl).max(3),
    disposition: z.literal("benchmark").optional(),
    priorTier: z.number().int().min(1).max(3).nullable(),
    priorReason: nonEmpty.nullable(),
    priorValidUntil: dateOnly.nullable(),
  })
  .strict()
  .superRefine((company, context) => {
    const hasPrior =
      company.priorTier !== null ||
      company.priorReason !== null ||
      company.priorValidUntil !== null;
    if (company.assessmentStatus === "new" && hasPrior) {
      context.addIssue({
        code: "custom",
        path: ["priorTier"],
        message: "첫 평가 회사에는 이전 평가를 담지 않습니다.",
      });
    }
    if (
      company.assessmentStatus === "stale" &&
      company.priorValidUntil === null
    ) {
      context.addIssue({
        code: "custom",
        path: ["priorValidUntil"],
        message: "재평가 회사에는 만료된 이전 평가 시각이 필요합니다.",
      });
    }
  });

export const companyTierQueueResponseSchema = z
  .object({
    schemaVersion: z.literal(1),
    collectionRunId: nonEmpty,
    companyTierRunId: nonEmpty,
    generatedAt: isoDateTime,
    status: z.enum(["pending", "partial", "completed"]),
    companies: z.array(companyTierQueueCompanySchema).max(20),
    summary: z
      .object({
        activeCompanyCount: z.number().int().nonnegative(),
        manualCount: z.number().int().nonnegative(),
        modelCount: z.number().int().nonnegative(),
        defaultCount: z.number().int().nonnegative(),
        queuedCount: z.number().int().nonnegative(),
        newCount: z.number().int().nonnegative(),
        staleCount: z.number().int().nonnegative(),
        completedCount: z.number().int().nonnegative(),
        failedCount: z.number().int().nonnegative(),
        pendingCount: z.number().int().nonnegative(),
      })
      .strict(),
  })
  .strict();

/** 회사 tier 판정 이유의 길이 상한이다. 이 값이 공개 리포트에 그대로 실린다. */
export const companyTierReasonMaxLength = 200;

export const companyTierSignalAxisSchema = z.enum([
  "growth-scope",
  "compensation-upside",
  "team-growth",
]);

export const companyTierSignalSchema = z
  .object({
    axis: companyTierSignalAxisSchema,
    level: z.enum(["low", "medium", "high", "unknown"]),
    evidenceIds: z.array(nonEmpty).default([]),
  })
  .strict();

export const companyTierEvidenceSchema = z
  .object({
    id: nonEmpty.optional(),
    url: httpsUrl,
    title: nonEmpty.optional(),
    publishedAt: dateOnly.optional(),
    checkedAt: dateOnly,
    validUntil: dateOnly.optional(),
  })
  .strict();

export const companyTierResultSchema = z
  .object({
    companyKey: nonEmpty,
    recommendedTier: z.number().int().min(1).max(3).nullable(),
    confidence: z.enum(["low", "medium", "high"]).nullable(),
    // 이 값이 공개 HTML 에 그대로 실리므로 들어오는 자리에서 길이를 막는다.
    reason: nonEmpty.max(companyTierReasonMaxLength),
    assessment: z.string().trim().max(2000).optional(),
    signals: z.array(companyTierSignalSchema).length(3),
    evidence: z.array(companyTierEvidenceSchema).default([]),
    assumptions: z.array(nonEmpty).default([]),
    validUntil: dateOnly.optional(),
  })
  .strict()
  .superRefine((result, context) => {
    const axes = result.signals.map((signal) => signal.axis);
    if (new Set(axes).size !== companyTierSignalAxisSchema.options.length) {
      context.addIssue({
        code: "custom",
        path: ["signals"],
        message: "성장 범위와 보상 상승과 팀 성장 신호가 한 번씩 필요합니다.",
      });
    }
    const ids = new Set(
      result.evidence.map((entry) => entry.id).filter(Boolean),
    );
    for (const [index, signal] of result.signals.entries()) {
      if (signal.level !== "unknown" && signal.evidenceIds.length === 0) {
        context.addIssue({
          code: "custom",
          path: ["signals", index, "evidenceIds"],
          message: "등급을 매긴 축에는 근거 ID가 필요합니다.",
        });
      }
      for (const id of signal.evidenceIds) {
        if (!ids.has(id)) {
          context.addIssue({
            code: "custom",
            path: ["signals", index, "evidenceIds"],
            message: "근거 ID가 evidence에 없습니다.",
          });
        }
      }
    }
  });

export const companyTierFailureCodeSchema = z.enum([
  "research_unavailable",
  "model_unavailable",
  "contract_rejected",
  "internal_error",
]);

export const companyTierFailureSchema = z
  .object({
    companyKey: nonEmpty,
    failureCode: companyTierFailureCodeSchema,
  })
  .strict();

export const companyTierResultsRequestSchema = z
  .object({
    schemaVersion: z.literal(1),
    collectionRunId: nonEmpty,
    results: z.array(companyTierResultSchema).default([]),
    failures: z.array(companyTierFailureSchema).default([]),
  })
  .strict();

export const companyTierResultsResponseSchema = z
  .object({
    companyTierRunId: nonEmpty,
    status: z.enum(["pending", "partial", "completed"]),
    createdCount: z.number().int().nonnegative(),
    reusedCount: z.number().int().nonnegative(),
    failedCount: z.number().int().nonnegative(),
    remainingCount: z.number().int().nonnegative(),
    applied: z.boolean(),
  })
  .strict();

export const companyTierSourceSchema = z.enum(["manual", "model", "default"]);

/** 추천과 대기 항목이 함께 담는 회사 tier 출처 필드다. 모델 평가일 때만 근거가 붙는다. */
export const companyTierProvenanceShape = {
  companyTierSource: companyTierSourceSchema,
  companyTierAssessmentId: nonEmpty.optional(),
  companyTierAssessedAt: isoDateTime.optional(),
  companyTierValidUntil: dateOnly.optional(),
  companyTierConfidence: z.enum(["low", "medium", "high"]).optional(),
  companyTierReason: nonEmpty.max(companyTierReasonMaxLength).optional(),
  companyTierEvidenceUrls: z.array(httpsUrl).max(3).default([]),
};

type CompanyTierProvenance = {
  companyTierSource: "manual" | "model" | "default";
  companyTierAssessmentId?: string;
  companyTierAssessedAt?: string;
  companyTierValidUntil?: string;
  companyTierConfidence?: "low" | "medium" | "high";
  companyTierReason?: string;
  companyTierEvidenceUrls: string[];
};

export function refineCompanyTierProvenance(
  value: CompanyTierProvenance,
  context: z.RefinementCtx,
): void {
  const modelOnly = [
    ["companyTierAssessmentId", value.companyTierAssessmentId],
    ["companyTierAssessedAt", value.companyTierAssessedAt],
    ["companyTierValidUntil", value.companyTierValidUntil],
    ["companyTierReason", value.companyTierReason],
  ] as const;
  if (value.companyTierSource === "model") {
    for (const [path, field] of modelOnly) {
      if (field === undefined) {
        context.addIssue({
          code: "custom",
          path: [path],
          message:
            "모델 평가 tier에는 평가 ID와 시각과 만료일과 신뢰도와 이유가 필요합니다.",
        });
      }
    }
    return;
  }
  for (const [path, field] of modelOnly) {
    if (field !== undefined) {
      context.addIssue({
        code: "custom",
        path: [path],
        message:
          "사람 override와 기본 tier에는 모델 평가 정보를 담지 않습니다.",
      });
    }
  }
  if (value.companyTierConfidence !== undefined) {
    context.addIssue({
      code: "custom",
      path: ["companyTierConfidence"],
      message: "사람 override와 기본 tier에는 모델 평가 정보를 담지 않습니다.",
    });
  }
  if (value.companyTierEvidenceUrls.length > 0) {
    context.addIssue({
      code: "custom",
      path: ["companyTierEvidenceUrls"],
      message: "사람 override와 기본 tier에는 모델 평가 정보를 담지 않습니다.",
    });
  }
}

export const companyTierRecommendationSummarySchema = z
  .object({
    manualCount: z.number().int().nonnegative(),
    modelCount: z.number().int().nonnegative(),
    defaultCount: z.number().int().nonnegative(),
    assessmentFailedCount: z.number().int().nonnegative(),
  })
  .strict();

export const positionPreparationResponseSchema = z
  .object({
    schemaVersion: z.literal(2),
    collectionRunId: nonEmpty,
    generatedAt: isoDateTime,
    companyTierQueue: companyTierQueueResponseSchema,
    summary: analysisQueueSummarySchema,
  })
  .strict();

/** 추천에서 분석 대기 공고의 상태다. 이전 기준은 대기가 아니다. */
export const pendingAnalysisStatusSchema = z.enum(["new", "changed"]);
export type PendingAnalysisStatus = z.infer<typeof pendingAnalysisStatusSchema>;

/** 공고가 이번 추천에서 분석 없이 남은 까닭이다. */
export const pendingReasonSchema = z.enum([
  "not_selected",
  "body_missing",
  "analysis_failed",
]);
export type PendingReason = z.infer<typeof pendingReasonSchema>;

const recommendationPositionSchema = z
  .object({
    candidateId: nonEmpty,
    company: nonEmpty,
    title: nonEmpty,
    postingUrl: z.string().url().startsWith("https://"),
    companyTier: z.number().int().min(1).max(3),
    ...companyTierProvenanceShape,
    decision: z.enum(["recommend", "consider", "hold"]),
    fitScore: z.number().int().min(0).max(100),
    reason: nonEmpty,
    details: z.array(recommendationDetailSchema),
    nextActions: z.array(nonEmpty),
    analyzedModel: nonEmpty.default(UNKNOWN_RUN_MODEL_LABEL),
    analyzedAt: z
      .string()
      .regex(/^\d{4}-\d{2}-\d{2}$/)
      .default("1970-01-01"),
  })
  .strict()
  .superRefine(refineCompanyTierProvenance);

export const publicCompanyAssessmentSchema = z
  .object({
    companyKey: nonEmpty,
    companyName: nonEmpty,
    disposition: z.enum(["analyze", "benchmark"]),
    reason: z.string().max(companyTierReasonMaxLength).nullable(),
    signals: z.array(companyTierSignalSchema).length(3),
    evidence: z.array(companyTierEvidenceSchema),
  })
  .strict();
export type PublicCompanyAssessment = z.infer<
  typeof publicCompanyAssessmentSchema
>;

export const recommendationResponseSchema = z
  .object({
    schemaVersion: z.literal(1),
    recommendationRunId: nonEmpty,
    analysisRunId: nonEmpty,
    reportDate: z.string().regex(/^\d{4}-\d{2}-\d{2}$/),
    generatedAt: isoDateTime,
    sourceSnapshot: z.object({ collectionRunId: nonEmpty }).strict(),
    ranking: z.array(recommendationPositionSchema),
    recommendations: z.array(recommendationPositionSchema),
    companyAssessments: z.array(publicCompanyAssessmentSchema),
    pendingCandidates: z.array(
      z
        .object({
          candidateId: nonEmpty,
          company: nonEmpty,
          title: nonEmpty,
          postingUrl: z.string().url().startsWith("https://"),
          companyTier: z.number().int().min(1).max(3),
          ...companyTierProvenanceShape,
          analysisStatus: pendingAnalysisStatusSchema,
          pendingReason: pendingReasonSchema,
        })
        .strict()
        .superRefine(refineCompanyTierProvenance),
    ),
    previousBasis: z
      .array(
        z
          .object({
            candidateId: nonEmpty,
            company: nonEmpty,
            title: nonEmpty,
            postingUrl: z.string().url().startsWith("https://"),
            companyTier: z.number().int().min(1).max(3),
            decision: z.enum(["recommend", "consider", "hold"]),
            analyzedModel: nonEmpty.default(UNKNOWN_RUN_MODEL_LABEL),
            analyzedAt: z
              .string()
              .regex(/^\d{4}-\d{2}-\d{2}$/)
              .default("1970-01-01"),
          })
          .strict(),
      )
      .default([]),
    analysisSummary: z
      .object({
        activeCount: z.number().int().nonnegative(),
        analyzedNowCount: z.number().int().nonnegative(),
        reusedCount: z.number().int().nonnegative(),
        pendingCount: z.number().int().nonnegative(),
        previousBasisCount: z.number().int().nonnegative().default(0),
        personalExcludedCount: z.number().int().nonnegative(),
      })
      .strict(),
    companyTierSummary: companyTierRecommendationSummarySchema,
    collectionHealth: z
      .object({
        candidateCount: z.number().int().nonnegative(),
        configuredSourceCount: z.number().int().nonnegative(),
        warningSources: z.array(
          z
            .object({
              source: nonEmpty,
              status: z.enum(["partial", "failed"]),
              failedCount: z.number().int().nonnegative(),
              reason: nonEmpty,
            })
            .strict(),
        ),
      })
      .strict(),
  })
  .strict();

/**
 * 개인 공고 제외 규칙의 계약이다.
 *
 * `scope` 마다 요구하는 칸이 다르다. 아래 스키마가 정한다.
 * 수집기 쪽 `position-recommender/feedback/exclusion-match.ts` 와 같은 판정이어야 한다.
 */
const exclusionEvidenceShape = {
  decisionKind: z.enum(["career-downside", "manual"]),
  reason: nonEmpty,
  evidenceUrls: z.array(httpsUrl).min(1),
  confidence: z.enum(["low", "medium", "high"]).optional(),
  decidedAt: dateOnly,
  expiresAt: dateOnly.optional(),
};

const postingExclusionSchema = z
  .object({
    scope: z.literal("posting"),
    source: nonEmpty,
    identityHash: nonEmpty.optional(),
    url: httpsUrl.optional(),
    ...exclusionEvidenceShape,
  })
  .strict();

const companyExclusionSchema = z
  .object({
    scope: z.literal("company"),
    company: nonEmpty,
    ...exclusionEvidenceShape,
  })
  .strict();

const companyRoleExclusionSchema = z
  .object({
    scope: z.literal("company-role"),
    company: nonEmpty,
    titleKeywords: z.array(nonEmpty).min(1),
    ...exclusionEvidenceShape,
  })
  .strict();

export const positionExclusionSchema = z
  .discriminatedUnion("scope", [
    postingExclusionSchema,
    companyExclusionSchema,
    companyRoleExclusionSchema,
  ])
  .superRefine((rule, context) => {
    if (rule.scope === "posting" && !rule.identityHash && !rule.url) {
      context.addIssue({
        code: "custom",
        path: ["identityHash"],
        message: "공고 제외에는 identityHash나 url 중 하나가 필요합니다.",
      });
    }
    if (
      rule.decisionKind === "career-downside" &&
      rule.scope === "company" &&
      rule.evidenceUrls.length < 2
    ) {
      context.addIssue({
        code: "custom",
        path: ["evidenceUrls"],
        message: "회사 전체 제외에는 공개 근거 URL이 두 개 이상 필요합니다.",
      });
    }
  });

export const exclusionsRequestSchema = z
  .object({
    schemaVersion: z.literal(2),
    exclusions: z.array(positionExclusionSchema),
  })
  .strict();

/**
 * 회사 근거 한 건의 계약이다.
 *
 * 아래 스키마가 칸과 `sourceType` 의 값을 정한다.
 * 수집기가 모아 보내고 모델은 이 근거만 읽고 세 축을 판정한다.
 */
export const companyEvidenceSourceTypeSchema = z.enum([
  "dart-employment",
  "dart-financial",
  "tech-blog",
  "github",
  "conference",
  "review",
  "job-posting",
  "official",
  "other",
]);

/** 한 줄 요약의 길이 상한이다. 이보다 긴 것은 `payloadJson` 에 둔다. */
export const companyEvidenceSummaryMaxLength = 500;

export const companyEvidenceSchema = z
  .object({
    sourceType: companyEvidenceSourceTypeSchema,
    url: httpsUrl,
    title: nonEmpty.max(500).optional(),
    summary: nonEmpty.max(companyEvidenceSummaryMaxLength),
    // 수집기마다 모양이 다르다. Backend 는 내용을 해석하지 않고 그대로 담았다가 그대로 준다.
    payloadJson: z.record(z.string(), z.unknown()),
    observedAt: isoDateTime,
    validUntil: dateOnly,
  })
  .strict()
  .superRefine((evidence, context) => {
    // DB 의 `CHECK` 가 같은 조건을 막는다. 여기서 먼저 걸러 500 대신 400 으로 돌려준다.
    if (evidence.validUntil < evidence.observedAt.slice(0, 10)) {
      context.addIssue({
        code: "custom",
        path: ["validUntil"],
        message: "만료일이 수집 시각보다 이를 수 없습니다.",
      });
    }
  });

/**
 * 한 요청이 여러 회사의 근거를 함께 담는다.
 *
 * 회사 하나씩 저장하면 회사가 스물이면 요청이 스물이 된다.
 * 회사 tier 실행 하나를 경로로 삼아 한 요청으로 끝낸다.
 */
export const companyEvidenceRequestSchema = z
  .object({
    schemaVersion: z.literal(1),
    companies: z
      .array(
        z
          .object({
            companyKey: nonEmpty,
            evidence: z.array(companyEvidenceSchema).min(1),
          })
          .strict(),
      )
      .min(1),
  })
  .strict();

export const companyEvidenceSaveResponseSchema = z
  .object({
    companyTierRunId: nonEmpty,
    companies: z.array(
      z
        .object({
          companyKey: nonEmpty,
          savedCount: z.number().int().nonnegative(),
        })
        .strict(),
    ),
  })
  .strict();

export type CompanyEvidence = z.infer<typeof companyEvidenceSchema>;
export const storedCompanyEvidenceSchema = companyEvidenceSchema.safeExtend({
  id: nonEmpty,
});
export type StoredCompanyEvidence = z.infer<typeof storedCompanyEvidenceSchema>;
export const companyActivePostingSchema = z
  .object({
    title: nonEmpty,
    url: httpsUrl,
    firstSeenAt: isoDateTime,
  })
  .strict();
export type CompanyActivePosting = z.infer<typeof companyActivePostingSchema>;
export type CompanyEvidenceSourceType = z.infer<
  typeof companyEvidenceSourceTypeSchema
>;
export type CompanyEvidenceRequest = z.infer<
  typeof companyEvidenceRequestSchema
>;
export type CompanyEvidenceSaveResponse = z.infer<
  typeof companyEvidenceSaveResponseSchema
>;

export type PositionExclusion = z.infer<typeof positionExclusionSchema>;
export type ExclusionsRequest = z.infer<typeof exclusionsRequestSchema>;

export type AnalysisPolicy = z.infer<typeof analysisPolicySchema>;
export type CompanyPreference = z.infer<typeof companyPreferenceSchema>;
export type AnalysisUpdate = z.infer<typeof analysisUpdateSchema>;
export type CollectionRequest = z.infer<typeof collectionRequestSchema>;
export type AnalysisResultsRequest = z.infer<
  typeof analysisResultsRequestSchema
>;
export type AnalysisResultsResponse = z.infer<
  typeof analysisResultsResponseSchema
>;
export type AnalysisFailureCode = z.infer<typeof analysisFailureCodeSchema>;
export type AnalysisQueueResponse = z.infer<typeof analysisQueueResponseSchema>;
export type CompanyTierQueueResponse = z.infer<
  typeof companyTierQueueResponseSchema
>;
export type CompanyTierResult = z.infer<typeof companyTierResultSchema>;
export type CompanyTierResultsRequest = z.infer<
  typeof companyTierResultsRequestSchema
>;
export type CompanyTierResultsResponse = z.infer<
  typeof companyTierResultsResponseSchema
>;
export type PositionPreparationResponse = z.infer<
  typeof positionPreparationResponseSchema
>;
export type RecommendationResponse = z.infer<
  typeof recommendationResponseSchema
>;
