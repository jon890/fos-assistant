/** 줄 단위 비교의 한 줄이다. */
export type DiffLine = { kind: "same" | "added" | "removed"; text: string };

/**
 * 두 글을 줄 단위로 비교한다. 최장 공통 부분열 표로 같은 줄을 찾고, 바뀐 자리에서는 뺀 줄을 더한 줄보다 먼저 낸다.
 *
 * <p>공통 지침의 한 절은 수천 자, 수십 줄이라 줄 수 곱의 표로 충분하다. 비교 라이브러리를 더하지 않는다(공통 지침 설계 DECISION11).
 */
export function diffLines(before: string, after: string): DiffLine[] {
  const left = before.split("\n");
  const right = after.split("\n");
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
  const lines: DiffLine[] = [];
  let i = 0;
  let j = 0;
  while (i < left.length || j < right.length) {
    if (i < left.length && j < right.length && left[i] === right[j]) {
      lines.push({ kind: "same", text: left[i] });
      i += 1;
      j += 1;
    } else if (
      i < left.length &&
      (j >= right.length || common[i + 1][j] >= common[i][j + 1])
    ) {
      lines.push({ kind: "removed", text: left[i] });
      i += 1;
    } else {
      lines.push({ kind: "added", text: right[j] });
      j += 1;
    }
  }
  return lines;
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
