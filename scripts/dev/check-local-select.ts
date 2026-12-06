// check-local.ts --fast 가 바뀐 파일 목록으로 어느 단계를 돌릴지 고른다. 단계를 실제로 돌리는 일은 check-local.ts 가 한다.
import { classify } from "../ci/ci-paths.mjs";

/** --fast 가 바뀐 경로로 정한 단계별 실행 여부와, 건너뛴 단계의 까닭. */
export type FastPlan = { web: boolean; gradle: boolean; quality: boolean; skipped: string[] };

/**
 * 바뀐 파일 목록으로 --fast 의 단계를 고른다. files 가 null(비교 기준 없음)이거나 비면 모두 돈다.
 * 판정은 CI 의 classify 를 그대로 쓴다. CI 가 돌리지 않을 검사를 로컬에서도 기다리지 않게 하려는 것이다.
 */
export function fastPlan(files: string[] | null, all = false): FastPlan {
  if (all || files === null) return { web: true, gradle: true, quality: true, skipped: [] };
  const result = classify(files);
  const web = result.web.run;
  const quality = result.quality.run;
  const gradle = quality && result.backend.run;
  const skipped: string[] = [];
  if (!web) skipped.push("web-install, web-typecheck, web-test, 품질의 ESLint 와 Prettier (CI 의 web job 입력이 바뀌지 않음)");
  if (!gradle) skipped.push("arch-test, 품질의 Gradle 검사 (CI 의 backend 와 quality job 입력이 함께 바뀌지 않음)");
  if (!quality) skipped.push("quality (CI 의 quality job 입력이 바뀌지 않음)");
  return { web, gradle, quality, skipped };
}

// 인자 카탈로그 계약 자료(test/resources/connector-argument-catalog.json)가 기대는 플러그인 파일이다.
const CATALOG_INPUT = /^connectors\/[^/]+\/(?:\.claude-plugin\/plugin\.json|CHANGELOG\.md|assistant\.json)$/;
export const CATALOG_TEST = "test_connector_argument_labels.ConnectorArgumentLabelsTest.test_consumer_fixture_matches_actual_python_producer";

/** 바뀐 파일 가운데 인자 카탈로그 계약 자료를 낡게 할 수 있는 플러그인 파일이 있는가. 비교 기준이 없으면(null) 돌린다. */
export function catalogInputsChanged(files: string[] | null): boolean {
  return files === null || files.some(file => CATALOG_INPUT.test(file));
}
