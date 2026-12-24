// Python 테스트를 두는 폴더의 목록이다. 실행기(run-hermes-python-tests.ts)와 배치 검사(test/repo/hermes-test-layout.test.ts)가 함께 쓴다.
import { existsSync, readdirSync } from "node:fs";
import { join } from "node:path";

/**
 * 테스트 폴더를 저장소 root 기준 경로로 낸다. 없는 폴더는 뺀다.
 * plugin 의 테스트는 그 plugin 의 `tests/` 가, 저장소 플러그인 여럿에 걸친 계약은 `hermes/tests/connectors/` 가, 나머지 plugin 하나에 속하지 않는 것은 `hermes/tests/` 가 갖는다.
 */
export function hermesTestDirs(root: string): string[] {
  const plugins = "hermes/plugins";
  const names = existsSync(join(root, plugins))
    ? readdirSync(join(root, plugins)).sort()
    : [];
  return [
    "hermes/tests",
    "hermes/tests/contract",
    "hermes/tests/connectors",
    ...names.map((name) => `${plugins}/${name}/tests`),
  ].filter((dir) => existsSync(join(root, dir)));
}
