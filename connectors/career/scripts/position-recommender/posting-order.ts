import { existsSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { basename } from "node:path";
import { z } from "zod";
import { postingCandidatePoolSchema } from "./live-postings/contracts.ts";
import type { RunDirectoryPaths } from "./run-dir.ts";

/**
 * 분석 정책이 없는 사용자의 실행에서 모델이 먼저 볼 공고를 고르는 파일이다.
 * 실행기는 직무를 낱말로 거르지 않는다. 번호가 맞는지만 보고 고른 순서를 저장 모듈에 넘긴다.
 */
const postingOrderSchema = z
  .object({
    schemaVersion: z.literal(1),
    collectionRunId: z.string().min(1),
    /** `postingList` 의 번호다. `null` 은 아직 고르지 않음, 빈 배열은 맞는 공고가 없음이다. */
    order: z.array(z.number().int().positive()).nullable(),
  })
  .strict();

type OrderPaths = Pick<
  RunDirectoryPaths,
  "postingCandidates" | "postingList" | "postingOrder"
>;

function readPool(paths: OrderPaths) {
  return postingCandidatePoolSchema.parse(
    JSON.parse(readFileSync(paths.postingCandidates, "utf8")),
  );
}

/** 수집한 공고의 번호, 회사, 제목 목록과 고른 순서를 쓸 틀을 만들고 공고 수를 돌려준다. */
export function writePostingOrderTemplate(paths: OrderPaths): number {
  const pool = readPool(paths);
  const oneLine = (text: string) => text.replace(/\s+/g, " ").trim();
  const lines = pool.candidates.map(
    (posting, index) =>
      `${index + 1} | ${oneLine(posting.company)} | ${oneLine(posting.title)}`,
  );
  writeFileSync(paths.postingList, `${lines.join("\n")}\n`, "utf8");
  const template: z.infer<typeof postingOrderSchema> = {
    schemaVersion: 1,
    collectionRunId: pool.collectionRunId,
    order: null,
  };
  writeFileSync(
    paths.postingOrder,
    `${JSON.stringify(template, null, 2)}\n`,
    "utf8",
  );
  return pool.candidates.length;
}

export function removePostingOrder(paths: OrderPaths): void {
  rmSync(paths.postingList, { force: true });
  rmSync(paths.postingOrder, { force: true });
}

/** 고른 공고의 후보 id 를 순서대로 돌려준다. 고르는 단계가 없는 실행이면 `undefined` 다. */
export function readPostingOrder(
  paths: OrderPaths,
): { candidateIds: string[]; totalCount: number } | undefined {
  if (!existsSync(paths.postingOrder)) return undefined;
  const name = basename(paths.postingOrder);
  let parsed: z.infer<typeof postingOrderSchema>;
  try {
    parsed = postingOrderSchema.parse(
      JSON.parse(readFileSync(paths.postingOrder, "utf8")),
    );
  } catch (error) {
    throw new Error(
      `${name} 을 읽지 못했다. order 에 목록의 번호만 배열로 쓴다.`,
      { cause: error },
    );
  }
  const pool = readPool(paths);
  if (parsed.collectionRunId !== pool.collectionRunId)
    throw new Error(`${name} 의 collectionRunId 가 이번 수집과 다르다.`);
  const { order } = parsed;
  if (order === null)
    throw new Error(
      `볼 공고를 아직 고르지 않았다. ${name} 의 order 에 번호를 순서대로 쓴다. 맞는 공고가 없으면 빈 배열로 둔다.`,
    );
  const unknown = order.filter((number) => number > pool.candidates.length);
  const repeated = order.filter(
    (number, index) => order.indexOf(number) !== index,
  );
  if (unknown.length > 0 || repeated.length > 0)
    throw new Error(
      `${name} 의 번호가 틀렸다. 목록에 없는 번호: ${unknown.join(", ") || "없음"}, 겹친 번호: ${repeated.join(", ") || "없음"}`,
    );
  return {
    candidateIds: order.map((number) => pool.candidates[number - 1]!.id),
    totalCount: pool.candidates.length,
  };
}
