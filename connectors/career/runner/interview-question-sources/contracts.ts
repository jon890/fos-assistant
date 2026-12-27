import { z } from "zod";
import {
  INTERVIEW_SOURCE_CLASSES,
  INTERVIEW_SOURCE_USAGES,
  INTERVIEW_TOPICS,
} from "../lib/career-store/interview/source-schema.ts";

const nonEmptyString = z.string().trim().min(1);
const httpsUrl = z.url().refine((value) => value.startsWith("https://"), {
  message: "HTTPS URL이어야 한다.",
});

export const interviewSourceCandidateSchema = z.object({
  id: nonEmptyString,
  sourceKey: nonEmptyString,
  sourceTitle: nonEmptyString,
  sourceClass: z.enum(INTERVIEW_SOURCE_CLASSES),
  usages: z.array(z.enum(INTERVIEW_SOURCE_USAGES)).min(1),
  topics: z.array(z.enum(INTERVIEW_TOPICS)).min(1),
  title: nonEmptyString,
  url: httpsUrl,
  published: z.string(),
  excerpt: z.string().optional(),
  kind: z.enum(["article", "video", "source-root"]),
});

export const interviewSourceCandidatePoolSchema = z
  .object({
    generatedAt: z.iso.datetime(),
    policy: z.object({
      selection: z.literal("llm"),
      discoverySourcesAreAnswerAuthority: z.literal(false),
      maxCandidatesPerSource: z.number().int().positive(),
    }),
    candidates: z.array(interviewSourceCandidateSchema),
    collectionLog: z.array(
      z.object({
        sourceKey: nonEmptyString,
        status: z.enum(["collected", "source-root", "no-candidates"]),
        candidateCount: z.number().int().nonnegative(),
      }),
    ),
  })
  .superRefine((pool, context) => {
    const ids = new Set<string>();
    pool.candidates.forEach((candidate, index) => {
      if (ids.has(candidate.id)) {
        context.addIssue({
          code: "custom",
          path: ["candidates", index, "id"],
          message: `중복 candidate id: ${candidate.id}`,
        });
      }
      ids.add(candidate.id);
    });
  });

export type InterviewSourceCandidate = z.infer<
  typeof interviewSourceCandidateSchema
>;
export type InterviewSourceCandidatePool = z.infer<
  typeof interviewSourceCandidatePoolSchema
>;
