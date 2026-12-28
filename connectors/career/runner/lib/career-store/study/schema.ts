import { z } from "zod";

const nonEmpty = z.string().trim().min(1);
const nullableHttpsUrl = z
  .url()
  .refine((value) => value.startsWith("https://"), {
    message: "HTTPS URL이어야 합니다.",
  })
  .nullable();

export const sourceKeySchema = nonEmpty.max(100);
export const cursorModeSchema = z.enum(["recent", "archive"]);

export const studySourcePutSchema = z
  .object({
    title: nonEmpty.max(255),
    category: z.enum(["techBlog", "geek", "ai", "video"]),
    url: nullableHttpsUrl,
    feedUrl: nullableHttpsUrl,
    adapter: z.enum(["feed", "page", "youtube"]),
    enabled: z.boolean(),
    note: z.string().max(500).nullable().optional(),
    expectedVersion: z.number().int().nonnegative(),
  })
  .strict()
  .superRefine((source, context) => {
    if (!source.url && !source.feedUrl) {
      context.addIssue({
        code: "custom",
        path: ["url"],
        message: "url 또는 feedUrl 중 하나가 필요합니다.",
      });
    }
    if (source.adapter === "feed" && !source.feedUrl) {
      context.addIssue({
        code: "custom",
        path: ["feedUrl"],
        message: "feed 어댑터에는 feedUrl이 필요합니다.",
      });
    }
    if (source.adapter === "page" && !source.url) {
      context.addIssue({
        code: "custom",
        path: ["url"],
        message: "page 어댑터에는 url이 필요합니다.",
      });
    }
    if (source.adapter === "youtube" && (!source.url || !source.feedUrl)) {
      context.addIssue({
        code: "custom",
        path: ["feedUrl"],
        message: "youtube 어댑터에는 채널 url과 feedUrl이 필요합니다.",
      });
    }
  });

export type StudySourcePut = z.infer<typeof studySourcePutSchema>;
export type StudySource = Omit<StudySourcePut, "expectedVersion"> & {
  sourceKey: string;
  note: string | null;
  version: number;
};

export type StudySourceUpsertResponse = {
  source: StudySource;
  version: number;
};
export type StudyCursorResult = {
  sourceKey: string;
  mode: z.infer<typeof cursorModeSchema>;
  cursor: Record<string, unknown> | null;
  version: number;
};

/** 수집 항목의 제목과 발행일 글 상한이다. 보내는 쪽(`ingestion.ts`)이 같은 값으로 자른다. */
export const INGESTION_TITLE_MAX_LENGTH = 500;
export const INGESTION_PUBLISHED_MAX_LENGTH = 100;

/** 수집 항목 하나의 계약이다. 보내는 쪽이 이 schema 로 먼저 걸러, 항목 하나가 배치 전체를 막지 않게 한다. */
export const ingestionItemSchema = z
  .object({
    contentKey: nonEmpty.max(191),
    canonicalUrl: z.url().refine((value) => value.startsWith("https://"), {
      message: "HTTPS URL이어야 합니다.",
    }),
    url: z.url().refine((value) => value.startsWith("https://"), {
      message: "HTTPS URL이어야 합니다.",
    }),
    title: nonEmpty.max(INGESTION_TITLE_MAX_LENGTH),
    published: z.string().max(INGESTION_PUBLISHED_MAX_LENGTH),
    publishedAt: z.iso.datetime().nullable(),
    excerpt: z.string().max(2_000).nullable(),
    kind: z.enum(["feed-article", "feed-video", "page-link", "page-video"]),
    tags: z.array(z.string()).max(0),
    collectedAt: z.iso.datetime(),
  })
  .strict();

const cursorJsonSchema = z
  .record(z.string(), z.unknown())
  .nullable()
  .superRefine((cursor, context) => {
    if (
      cursor &&
      Buffer.byteLength(JSON.stringify(cursor), "utf8") > 64 * 1024
    ) {
      context.addIssue({
        code: "custom",
        message: "cursor JSON은 64KiB 이하여야 합니다.",
      });
    }
  });

export const studyIngestionSchema = z
  .object({
    sourceKey: sourceKeySchema,
    mode: cursorModeSchema,
    items: z.array(ingestionItemSchema).max(100),
    cursor: cursorJsonSchema,
    expectedCursorVersion: z.number().int().nonnegative(),
    idempotencyKey: nonEmpty.max(200),
  })
  .strict()
  .superRefine((value, context) => {
    const seen = new Set<string>();
    for (const [index, item] of value.items.entries()) {
      if (seen.has(item.contentKey)) {
        context.addIssue({
          code: "custom",
          path: ["items", index, "contentKey"],
          message: "같은 배치에 중복 contentKey가 있습니다.",
        });
      }
      seen.add(item.contentKey);
    }
  });

export const studyCandidatesQuerySchema = z
  .object({
    sourceKey: sourceKeySchema.optional(),
    category: z.enum(["techBlog", "geek", "ai", "video"]).optional(),
    publishedFrom: z.iso.datetime().optional(),
    publishedTo: z.iso.datetime().optional(),
    limit: z.coerce.number().int().min(1).max(100).default(100),
    cursor: nonEmpty.optional(),
  })
  .strict();

/** 저장한 추천 실행을 최신순으로 읽는 query. 후보 query 와 달리 cursor 가 없다: 하루 한 건이라 `limit` 로 충분하다. */
export const studyRecommendationRunsQuerySchema = z
  .object({
    limit: z.coerce.number().int().min(1).max(100).default(20),
  })
  .strict();

export type StudyIngestion = z.infer<typeof studyIngestionSchema>;
export type StudyCandidatesQuery = z.infer<typeof studyCandidatesQuerySchema>;
export type StudyIngestionResult = {
  idempotencyKey: string;
  acceptedCount: number;
  cursorVersion: number;
};
export type StudyCandidatePage = {
  candidates: Array<{
    id: string;
    contentKey: string;
    canonicalUrl: string;
    sourceKey: string;
    sourceName: string;
    category: "techBlog" | "geek" | "ai" | "video";
    title: string;
    url: string;
    published: string;
    excerpt?: string;
    kind: "feed-article" | "feed-video" | "page-link" | "page-video";
    previouslyRecommended: false;
  }>;
  recentStudyTopicKeys: string[];
  nextCursor: string | null;
  historyVersion: number;
  /** `learning-interests:sha256:<hex>`. 추천 저장 요청이 이 값을 그대로 돌려보낸다. ADR-20261202 / career-context-basis 를 따른다. */
  candidateContextVersion: string;
  /** 추천 판단에 쓰는 학습 관심사 문서. `candidateContextVersion` 과 같은 시점의 본문이다. */
  learningInterests: { version: string; body: string };
};

const studyRecommendationItemSchema = z
  .object({
    contentKey: nonEmpty.max(191),
    summary: z.string().trim().min(1).max(300).nullable(),
    reason: z.string().trim().min(1).max(300).nullable(),
    careerValue: z
      .enum([
        "current-work",
        "target-role",
        "engineering-judgment",
        "product-business",
      ])
      .nullable(),
  })
  .strict();

const studyRecommendationTopicSchema = z
  .object({
    topicKey: nonEmpty.max(191),
    title: nonEmpty.max(500),
    careerQuestion: z.string().trim().min(1).max(300).nullable(),
    items: z.array(studyRecommendationItemSchema).min(1).max(100),
  })
  .strict();

export const studyRecommendationRunSchema = z
  .object({
    reportId: nonEmpty.max(40),
    generatedAt: z.iso.datetime(),
    candidateContextVersion: nonEmpty.max(191),
    topics: z.array(studyRecommendationTopicSchema).max(20),
    rejections: z
      .array(
        z
          .object({
            contentKey: nonEmpty.max(191),
            reason: nonEmpty.max(300),
          })
          .strict(),
      )
      .max(2_000)
      .default([]),
  })
  .strict()
  .superRefine((value, context) => {
    const topicKeys = new Set<string>();
    const selectedContentKeys = new Set<string>();
    for (const [topicIndex, topic] of value.topics.entries()) {
      if (topicKeys.has(topic.topicKey)) {
        context.addIssue({
          code: "custom",
          path: ["topics", topicIndex, "topicKey"],
          message: "같은 topicKey가 있습니다.",
        });
      }
      topicKeys.add(topic.topicKey);
      for (const [itemIndex, item] of topic.items.entries()) {
        if (selectedContentKeys.has(item.contentKey)) {
          context.addIssue({
            code: "custom",
            path: ["topics", topicIndex, "items", itemIndex, "contentKey"],
            message: "같은 추천 자료가 있습니다.",
          });
        }
        selectedContentKeys.add(item.contentKey);
      }
    }
    const rejectionKeys = new Set<string>();
    for (const [index, rejection] of value.rejections.entries()) {
      if (rejectionKeys.has(rejection.contentKey)) {
        context.addIssue({
          code: "custom",
          path: ["rejections", index, "contentKey"],
          message: "같은 제외 자료가 있습니다.",
        });
      }
      if (selectedContentKeys.has(rejection.contentKey)) {
        context.addIssue({
          code: "custom",
          path: ["rejections", index, "contentKey"],
          message: "추천 자료와 제외 자료가 겹칩니다.",
        });
      }
      rejectionKeys.add(rejection.contentKey);
    }
  });

export const studyPublicationSchema = z
  .object({
    reportId: nonEmpty.max(40),
    channel: nonEmpty.max(50),
    url: nullableHttpsUrl,
    externalId: nonEmpty.max(255),
    publishedAt: z.iso.datetime(),
    idempotencyKey: nonEmpty.max(200),
  })
  .strict();

export type StudyRecommendationRun = z.infer<
  typeof studyRecommendationRunSchema
>;
export type StudyPublication = z.infer<typeof studyPublicationSchema>;
export type StudyRecommendationRunsQuery = z.infer<
  typeof studyRecommendationRunsQuerySchema
>;
/** 저장한 추천 한 건. 자료 제목과 주소는 후보 저장소(`study_materials`)에서 읽는다. */
export type StudyRecommendationRunView = {
  reportId: string;
  generatedAt: string;
  topics: Array<{
    topicKey: string;
    title: string;
    careerQuestion: string | null;
    items: Array<{ contentKey: string; title: string; url: string }>;
  }>;
  /** 사용자가 자기 게시 수단으로 올린 뒤 기록한 링크다. 비서가 직접 게시하지 않는다. */
  publications: Array<{
    channel: string;
    url: string | null;
    externalId: string | null;
    publishedAt: string;
  }>;
};
export type StudyRecommendationRunPage = { runs: StudyRecommendationRunView[] };
export type StudyRecommendationRunResult = {
  reportId: string;
  historyVersion: number;
};
export type StudyPublicationResult = { publicationId: string };
