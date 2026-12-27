interface CareersPage<Row> {
  rows: Row[];
  totalCount?: number;
  totalPages?: number;
  inconsistentTotals?: boolean;
}

/** 먼저 읽은 공고는 보존하고, 목록 완전성은 페이지와 공고 식별자로 확인한다. */
export async function readPagedCareers<Row, Key extends string | number>(
  maxPages: number,
  readPage: (pageNumber: number) => Promise<CareersPage<Row>>,
  keyOf: (row: Row) => Key | undefined,
) {
  const rows = new Map<Key, Row>();
  const errors: string[] = [];
  const notes = new Set<string>();
  let totalCount: number | undefined;
  let totalPages: number | undefined;
  let failedCount = 0;
  let listingFailed = false;

  for (let pageNumber = 1; pageNumber <= maxPages; pageNumber++) {
    let page: CareersPage<Row>;
    try {
      page = await readPage(pageNumber);
      if (
        pageNumber === 1 &&
        page.rows.length === 0 &&
        !(
          page.totalCount === 0 &&
          (page.totalPages === 0 || page.totalPages === 1)
        )
      ) {
        throw new Error("목록이 비어 있고 전체 0건을 확인할 수 없다");
      }
    } catch (error) {
      failedCount++;
      listingFailed = pageNumber === 1;
      errors.push(`목록 ${pageNumber}쪽: ${error}`);
      break;
    }

    if (pageNumber === 1) {
      totalCount = page.totalCount;
      totalPages = page.totalPages;
    }
    if (
      page.inconsistentTotals ||
      (page.rows.length > 0 && page.totalPages === 0) ||
      page.totalCount !== totalCount ||
      page.totalPages !== totalPages
    ) {
      notes.add("목록을 읽는 동안 전체 건수나 쪽 수가 달라졌다");
    }
    const previousSize = rows.size;
    let invalidCount = 0;
    let duplicate = false;
    for (const row of page.rows) {
      const key = keyOf(row);
      if (key === undefined) {
        invalidCount++;
      } else if (rows.has(key)) {
        duplicate = true;
      } else {
        rows.set(key, row);
      }
    }
    if (invalidCount > 0) {
      failedCount += invalidCount;
      errors.push(
        `목록 ${pageNumber}쪽: 필수 항목이 빠진 공고 ${invalidCount}건`,
      );
    }
    if (duplicate) notes.add("같은 공고가 목록에 다시 나왔다");
    if (pageNumber > 1 && page.rows.length === 0) {
      notes.add("다음 쪽에 공고가 없다");
      break;
    }
    if (duplicate && rows.size === previousSize) break;
    if (page.totalPages === undefined || pageNumber >= page.totalPages) break;
    if (pageNumber === maxPages) notes.add(`목록을 ${maxPages}쪽까지만 읽었다`);
  }

  if (!listingFailed && rows.size !== totalCount) {
    notes.add("읽은 공고 수와 전체 건수가 다르다");
  }
  const listComplete = failedCount === 0 && notes.size === 0;
  const message = [
    `listed=${rows.size}, total=${totalCount ?? "미확인"}`,
    ...notes,
    ...errors,
  ].join(", ");
  return {
    rows: [...rows.values()],
    errors,
    failedCount,
    listingFailed,
    listComplete,
    message,
  };
}
