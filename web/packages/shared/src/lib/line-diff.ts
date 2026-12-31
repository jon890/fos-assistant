export type DiffKind = "same" | "added" | "removed";

/** 줄 단위 비교의 한 줄이다. */
export type DiffLine = { kind: DiffKind; text: string };

/**
 * 두 글을 줄 단위로 비교한다.
 *
 * <p>공통 지침의 한 절은 수천 자, 수십 줄이라 줄 수 곱의 표로 충분하다. 비교 라이브러리를 더하지 않는다(공통 지침 설계 DECISION11).
 */
export function diffLines(before: string, after: string): DiffLine[] {
  return diffItems(before.split("\n"), after.split("\n"), (line) => line).map(
    ({ kind, item }) => ({ kind, text: item }),
  );
}

/**
 * 두 목록을 `key` 가 같은 것끼리 맞춘다. 최장 공통 부분열 표로 같은 것을 찾고, 바뀐 자리에서는 뺀 것을 더한 것보다 먼저 낸다. 같은 것은 뒤쪽 목록의
 * 값을 낸다.
 */
export function diffItems<T>(
  before: readonly T[],
  after: readonly T[],
  key: (item: T) => string,
): { kind: DiffKind; item: T }[] {
  const left = before.map(key);
  const right = after.map(key);
  // common[i][j] 는 left[i..] 와 right[j..] 의 최장 공통 부분열 길이다.
  const common = Array.from({ length: left.length + 1 }, () =>
    new Array<number>(right.length + 1).fill(0),
  );
  for (let i = left.length - 1; i >= 0; i -= 1) {
    for (let j = right.length - 1; j >= 0; j -= 1) {
      common[i][j] =
        left[i] === right[j]
          ? common[i + 1][j + 1] + 1
          : Math.max(common[i + 1][j], common[i][j + 1]);
    }
  }
  const items: { kind: DiffKind; item: T }[] = [];
  let i = 0;
  let j = 0;
  while (i < left.length || j < right.length) {
    if (i < left.length && j < right.length && left[i] === right[j]) {
      items.push({ kind: "same", item: after[j] });
      i += 1;
      j += 1;
    } else if (
      i < left.length &&
      (j >= right.length || common[i + 1][j] >= common[i][j + 1])
    ) {
      items.push({ kind: "removed", item: before[i] });
      i += 1;
    } else {
      items.push({ kind: "added", item: after[j] });
      j += 1;
    }
  }
  return items;
}

/** 더한 줄과 뺀 줄의 수다. */
export function countChanges(lines: DiffLine[]): {
  added: number;
  removed: number;
} {
  return {
    added: lines.filter((line) => line.kind === "added").length,
    removed: lines.filter((line) => line.kind === "removed").length,
  };
}
