// check-local.ts --no-ci 가 바뀐 파일 목록으로 어느 단계를 돌릴지 고른다. 단계를 실제로 돌리는 일은 check-local.ts 가 한다.
import { classify, needsJsQuality } from "../../ci/select/ci-paths.mjs";

/**
 * 특정 경로에 한정된 빠른 테스트와 그 입력이다. 문자열은 경로 접두, 정규식은 경로 전체에 맞춘다.
 * plugin-catalog 는 인자 카탈로그 계약 자료(test/resources/connector-argument-catalog.json)가 기대는 플러그인 파일이다.
 * contract-fragments 는 CI quality job 의 계약 변경 조각 검사(scripts/contracts/changes.ts check)가 보는 계약과 조각이다.
 */
const FAST_TEST_PATHS = {
  "purge-classification": [
    "backend/core/src/main/resources/db/migration/",
    "backend/core/src/main/java/db/migration/",
    "backend/core/src/testFixtures/resources/purge/",
  ],
  "eval-bundles": ["backend/quality/src/main/resources/quality/bundles/"],
  "profile-install": [
    "hermes/plugins/dashboard-profile-api/",
    "hermes/plugins/fos-ctx/",
  ],
  // 바뀐 점 조각(connectors/changes/)은 계약 검사의 입력이 아니다.
  "connector-contract": [/^connectors\/(?!changes\/)/],
  "plugin-catalog": [
    /^connectors\/[^/]+\/(?:\.claude-plugin\/plugin\.json|CHANGELOG\.md|assistant\.json)$/,
  ],
  "contract-fragments": ["contracts/"],
} satisfies Record<string, Array<string | RegExp>>;
export type FastTest = keyof typeof FAST_TEST_PATHS;

const matches = (input: string | RegExp, file: string) =>
  typeof input === "string" ? file.startsWith(input) : input.test(file);

/** --no-ci 가 바뀐 경로로 정한 단계별 실행 여부와, 건너뛴 단계의 까닭. */
export type FastPlan = {
  web: boolean;
  gradle: boolean;
  quality: boolean;
  jsQuality: boolean;
  tests: FastTest[];
  skipped: string[];
};

/**
 * 웹과 품질 단계는 CI 의 classify 를 쓴다. 특정 경로에 한정된 테스트는 각 입력 경로로 고른다.
 * 비교 기준이 없거나 --all 이면 경로와 관계없이 모두 돌린다.
 */
export function fastPlan(files: string[] | null, all = false): FastPlan {
  const targeted = Object.keys(FAST_TEST_PATHS) as FastTest[];
  if (all || files === null)
    return {
      web: true,
      gradle: true,
      quality: true,
      jsQuality: true,
      tests: targeted,
      skipped: [],
    };
  const result = classify(files);
  const web = result.web.run;
  const quality = result.quality.run;
  const gradle = quality && result.backend.run;
  // 품질 단계와 별도로도 lint 와 포맷을 돌린다(CI 와 같다).
  const jsQuality = needsJsQuality(files);
  const skipped: string[] = [];
  if (!web)
    skipped.push("web-typecheck, web-test (CI 의 web job 입력이 바뀌지 않음)");
  if (!gradle)
    skipped.push(
      "arch-test, 품질의 Gradle 검사 (CI 의 backend 와 quality job 입력이 함께 바뀌지 않음)",
    );
  if (!quality) skipped.push("quality (CI 의 quality job 입력이 바뀌지 않음)");
  if (!quality && !jsQuality)
    skipped.push("lint, format (검사 대상이 바뀌지 않음)");
  const tests = targeted.filter((test) => {
    const changed = FAST_TEST_PATHS[test].some((input) =>
      files.some((file) => matches(input, file)),
    );
    if (!changed) skipped.push(`${test}: 변경이 없어 건너뛴다.`);
    return changed;
  });
  return { web, gradle, quality, jsQuality, tests, skipped };
}
