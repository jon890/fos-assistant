type Suite = {
  specs: {
    id: string;
    title: string;
    tests: { projectName: string; results: unknown[] }[];
  }[];
  suites?: Suite[];
};

// 중첩된 describe와 화면 폭을 구별한다. 같은 테스트의 재시도는 한 건으로 센다.
function testNames(
  suites: Suite[],
  requireResults: boolean,
  names = new Map<string, string>(),
) {
  for (const suite of suites) {
    for (const spec of suite.specs) {
      for (const test of spec.tests) {
        // 의도적으로 건너뛴 검사도 Playwright가 skipped 결과를 한 건 남긴다.
        if (requireResults && !test.results.length)
          throw new Error(`실행 결과가 없는 브라우저 검사: ${spec.title}`);
        const key = `${test.projectName}:${spec.id}`;
        if (names.has(key))
          throw new Error(`중복된 브라우저 검사: ${spec.title}`);
        names.set(key, `[${test.projectName}] ${spec.title}`);
      }
    }
    if (suite.suites) testNames(suite.suites, requireResults, names);
  }
  return names;
}

export function checkTests(planned: Suite[], merged: Suite[]) {
  const missing = testNames(planned, false);
  if (!missing.size) throw new Error("브라우저 shard 목록이 비어 있다.");
  for (const [key, name] of testNames(merged, true)) {
    if (!missing.delete(key))
      throw new Error(`목록에 없던 브라우저 검사: ${name}`);
  }
  if (missing.size)
    throw new Error(
      `누락된 브라우저 검사: ${[...missing.values()].join(", ")}`,
    );
}
