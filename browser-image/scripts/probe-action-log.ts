// 동작 기록에 정한 칸만 있고 문서 내용이 남지 않는지 확인한다.

/** 기록 줄마다 정한 칸 밖의 칸이 있거나 JSON 이 아닌 줄을 찾는다. */
export function logLineProblems(
  lines: string[],
  fields: readonly string[],
): string[] {
  const problems: string[] = [];
  for (const [index, line] of lines.entries()) {
    let parsed: unknown;
    try {
      parsed = JSON.parse(line);
    } catch {
      problems.push(`log line ${index} is not json`);
      continue;
    }
    const extra = Object.keys(parsed as object).filter(
      (name) => !fields.includes(name),
    );
    if (extra.length)
      problems.push(`log line ${index} has fields ${extra.join(",")}`);
  }
  return problems;
}
