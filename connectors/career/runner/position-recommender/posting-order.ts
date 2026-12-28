import { readdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { basename, dirname, extname, resolve } from "node:path";
import { z } from "zod";
import { postingCandidatePoolSchema } from "./live-postings/contracts.ts";
import type { RunDirectoryPaths } from "./run-dir.ts";

/**
 * 모델이 분석하기 전에 먼저 볼 공고를 고르는 파일이다.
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

/** 모델이 한 번에 읽는 공고 줄 수다. 넘으면 목록 파일을 나누고 공고는 줄이지 않는다. */
export const POSTING_LIST_MAX_LINES = 300;

/** 첫 파일은 `postingList` 그대로고, 다음 파일부터 이름 끝에 `-2`, `-3` 을 붙인다. */
function postingListPath(paths: OrderPaths, index: number): string {
  if (index === 0) return paths.postingList;
  const extension = extname(paths.postingList);
  const stem = basename(paths.postingList, extension);
  return resolve(
    dirname(paths.postingList),
    `${stem}-${index + 1}${extension}`,
  );
}

function readPool(paths: OrderPaths) {
  return postingCandidatePoolSchema.parse(
    JSON.parse(readFileSync(paths.postingCandidates, "utf8")),
  );
}

type ListAnalyzable = (
  postings: z.infer<typeof postingCandidatePoolSchema>["candidates"],
) => Promise<string[]>;

/**
 * 볼 수 있는 공고의 번호, 회사, 제목, 고용 형태 목록과 고른 순서를 쓸 틀을 만든다.
 *
 * 이미 분석한 공고처럼 골라도 새로 분석하지 않을 공고는 목록에서 뺀다.
 * 번호는 수집한 순서라 뺀 자리의 번호는 건너뛴다.
 */
export async function writePostingOrderTemplate(
  paths: OrderPaths,
  listAnalyzable: ListAnalyzable = async (postings) =>
    postings.map((posting) => posting.id),
): Promise<{ totalCount: number; listedCount: number; listPaths: string[] }> {
  const pool = readPool(paths);
  const analyzable = new Set(await listAnalyzable(pool.candidates));
  const oneLine = (text: string) => text.replace(/\s+/g, " ").trim();
  const lines = pool.candidates.flatMap((posting, index) =>
    analyzable.has(posting.id)
      ? [
          `${[index + 1, posting.company, posting.title, posting.employmentType]
            .filter(Boolean)
            .map((value) => oneLine(String(value)))
            .join(" | ")}\n`,
        ]
      : [],
  );
  removePostingOrder(paths);
  const listPaths: string[] = [];
  do {
    const path = postingListPath(paths, listPaths.length);
    const start = listPaths.length * POSTING_LIST_MAX_LINES;
    writeFileSync(
      path,
      lines.slice(start, start + POSTING_LIST_MAX_LINES).join(""),
      "utf8",
    );
    listPaths.push(path);
  } while (listPaths.length * POSTING_LIST_MAX_LINES < lines.length);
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
  return {
    totalCount: pool.candidates.length,
    listedCount: lines.length,
    listPaths,
  };
}

export function removePostingOrder(paths: OrderPaths): void {
  // 앞 수집이 나눠 쓴 목록이 남으면 다른 수집의 번호를 읽게 된다.
  const names = new Set(readdirSync(dirname(paths.postingList)));
  for (
    let index = 0, path = paths.postingList;
    index === 0 || names.has(basename(path));
    path = postingListPath(paths, ++index)
  )
    rmSync(path, { force: true });
  rmSync(paths.postingOrder, { force: true });
}

/** 고른 공고의 후보 id 를 순서대로 돌려준다. */
export function readPostingOrder(paths: OrderPaths): {
  candidateIds: string[];
  totalCount: number;
} {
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
