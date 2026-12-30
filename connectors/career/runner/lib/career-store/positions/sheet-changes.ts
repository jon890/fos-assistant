import { positionIdentity } from "./hash.ts";
import type { AnalysisUpdate } from "./schema.ts";

type Posting = Parameters<typeof positionIdentity>[0];
type Update = { posting: Posting } & (
  | ({
      outcome: "current";
      info: string;
      preparation: string;
      status: string;
    } & Pick<AnalysisUpdate, "fitScore" | "reason">)
  | { outcome: "closed" | "unreadable" }
);

const fields = [
  "identity",
  "url",
  "info",
  "fitScore",
  "reason",
  "preparation",
  "status",
] as const;
type Field = (typeof fields)[number];
type Cell = string | number | boolean | null;
type Sheet = {
  // 표를 만들 때 정한 비서 열의 이름만 받는다.
  labels: Record<Field, string>;
  headers: readonly string[];
  rows: readonly (readonly Cell[])[];
  // 빈 목록은 첫 갱신이고, 기록이 없어진 경우는 null이다.
  previous: readonly Posting[] | null;
};

// 행과 열은 입력 배열의 인덱스다. 추가할 줄도 사용자 열은 쓰지 않는다.
type Change = { row: number; column: number; value: string | number };

function columnsOf({ headers, labels }: Sheet) {
  const names = headers.map((name) => name.trim());
  if (names.includes("") || new Set(names).size !== names.length) return null;
  const columns = {} as Record<Field, number>;
  for (const field of fields) {
    const name = labels[field];
    const column = headers.indexOf(name);
    if (column < 0) return null;
    columns[field] = column;
  }
  return new Set(Object.values(columns)).size === fields.length
    ? columns
    : null;
}

function postingIndex(postings: readonly Posting[]) {
  const urls = new Map<string, string>();
  const identities = new Map<string, string>();
  for (const posting of postings) {
    const url = URL.parse(posting.url);
    if (url?.protocol !== "https:" || posting.identityHash?.trim() === "")
      return null;
    const id = positionIdentity(posting);
    if (urls.has(id) || identities.has(url.href)) return null;
    urls.set(id, url.href);
    identities.set(url.href, id);
  }
  return { urls, identities };
}

function indexRows(
  sheet: Sheet,
  columns: Record<Field, number>,
  previous: Map<string, string>,
) {
  const rows = new Map<string, number>();
  for (const [index, row] of sheet.rows.entries()) {
    if (
      fields.every((field) => {
        const value = row[columns[field]];
        return value == null || value === "";
      })
    )
      continue;
    const id = row[columns.identity];
    const address = row[columns.url];
    if (
      typeof id !== "string" ||
      typeof address !== "string" ||
      rows.has(id) ||
      !previous.has(id) ||
      previous.get(id) !== URL.parse(address)?.href
    )
      return null;
    rows.set(id, index);
  }
  return previous.size && !rows.size ? null : rows;
}

// null이면 표를 안전하게 대조할 수 없다. 빈 배열은 대조했지만 바뀐 칸이 없는 경우다.
export function planSheetChanges(
  sheet: Sheet,
  updates: readonly Update[],
): Change[] | null {
  const columns = columnsOf(sheet);
  const previous = sheet.previous && postingIndex(sheet.previous);
  const batch = postingIndex(updates.map((item) => item.posting));
  if (!columns || !previous || !batch) return null;
  const rows = indexRows(sheet, columns, previous.urls);
  if (!rows) return null;

  const changes: Change[] = [];
  let next = sheet.rows.length;
  for (const update of updates) {
    const id = positionIdentity(update.posting);
    const url = batch.urls.get(id)!;
    if (
      (previous.urls.has(id) && previous.urls.get(id) !== url) ||
      (previous.identities.has(url) && previous.identities.get(url) !== id)
    )
      return null;

    const existing = rows.get(id);
    if (
      existing === undefined &&
      (previous.urls.has(id) || update.outcome !== "current")
    )
      continue;
    const row = existing ?? next++;
    const set = (field: Field, value: string | number) => {
      const column = columns[field];
      if ((sheet.rows[row]?.[column] ?? "") !== value)
        changes.push({ row, column, value });
    };
    if (update.outcome === "current") {
      if (existing === undefined) {
        set("identity", id);
        set("url", url);
      }
      set("info", update.info);
      set("fitScore", update.fitScore);
      set("reason", update.reason);
      set("preparation", update.preparation);
      set("status", update.status);
    } else {
      set("status", update.outcome === "closed" ? "마감됨" : "확인 못 함");
    }
  }
  return changes;
}
