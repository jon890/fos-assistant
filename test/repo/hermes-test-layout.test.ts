/**
 * Hermes plugin 의 테스트가 그 plugin 의 `tests/` 에 있고, 실행기가 모든 Python 테스트를 찾는지 본다.
 *
 * `hermes/tests/` 는 plugin 하나에 속하지 않는 것만 갖는다. 새 파일을 이곳에 두면 옮길 자리를 알려 주며 실패한다.
 */
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { basename, dirname, join } from "node:path";
import test from "node:test";
import { hermesTestDirs } from "../../scripts/checks/hermes/hermes-test-dirs.ts";
import { trackedWorktreeFiles } from "./worktree-files.ts";

const ROOT = join(import.meta.dirname, "../..");
const SHARED = "hermes/tests";
const DASHBOARD = "hermes/plugins/dashboard-profile-api/tests";
const FOS_CTX = "hermes/plugins/fos-ctx/tests";

/** `hermes/tests/` 바로 아래에 둘 수 있는 파일과 그 까닭이다. plugin 하나의 테스트는 더하지 않는다. */
const SHARED_FILES: Record<string, string> = {
  "hermes_contract.py":
    "기대는 Hermes 지점의 선언. 계약 테스트, 두 plugin 의 테스트, 배포와 로컬 스택이 읽는다",
  "plugin_loading.py": "두 plugin 의 테스트가 함께 쓰는 적재 도우미",
  "test_plugin_loading.py": "위 도우미의 테스트",
  "test_bundle.py": "설치 묶음",
  "test_claude_subscription_template.py": "profile 틀",
  "test_attachment_mpo_jpeg.py": "backend 의 첨부 자료를 Pillow 로 대조한다",
  "test_control_plane_tool_result.py":
    "Control Plane MCP 결과를 mcp 패키지로 대조한다",
};

/** 잘못 놓인 파일을 옮길 자리다. 옛 이름의 앞부분을 먼저 보고, 없으면 불러오는 코드로 정한다. */
export function destination(file: string, text: string): string {
  const name = basename(file);
  if (name.startsWith("toss-"))
    return `connectors/tossinvest/tests/fixtures/${name}`;
  if (/["']HERMES_SOURCE["']/.test(text)) return `${SHARED}/contract/${name}`;
  const inside = file.startsWith(`${SHARED}/fixtures/`)
    ? file.slice(SHARED.length + 1)
    : name;
  if (/^test_fos_ctx_/.test(name))
    return `${FOS_CTX}/${name.replace("test_fos_ctx_", "test_")}`;
  if (/^test_dashboard_profile_api_/.test(name))
    return `${DASHBOARD}/${name.replace("test_dashboard_profile_api_", "test_")}`;
  if (/\btest_fos_ctx\b|plugins\/fos-ctx/.test(text))
    return `${FOS_CTX}/${inside}`;
  if (
    /\bdashboard_profile_api_support\b|\btest_connector_|plugins\/dashboard-profile-api/.test(
      text,
    )
  )
    return `${DASHBOARD}/${inside}`;
  return `그 테스트가 보는 plugin 의 hermes/plugins/<plugin>/tests/${inside}(여러 플러그인에 걸친 계약이면 hermes/tests/connectors/)`;
}

/** 자리를 어긴 파일마다 옮길 곳을 적은 문구를 돌려준다. */
export function misplacedHermesTests(
  files: readonly string[],
  testDirs: readonly string[],
  read: (file: string) => string,
): string[] {
  return files.flatMap((file) => {
    if (file.startsWith(`${SHARED}/`)) {
      const inside = file.slice(SHARED.length + 1);
      if (inside.startsWith("live/") || Object.hasOwn(SHARED_FILES, inside))
        return [];
      if (/^connectors\/test_[^/]+\.py$/.test(inside)) return [];
      if (/^contract\/[^/]+$/.test(inside)) {
        if (
          inside === "contract/shared_path.py" ||
          /["']HERMES_SOURCE["']/.test(read(file))
        )
          return [];
      }
      return [`${file}: ${destination(file, read(file))} 로 옮긴다`];
    }
    if (
      /^test.*\.py$/.test(basename(file)) &&
      !testDirs.includes(dirname(file))
    )
      return [
        `${file}: 실행기가 찾지 못하는 자리다. ${testDirs.join(", ")} 가운데 맞는 폴더 바로 아래로 옮긴다`,
      ];
    return [];
  });
}

test("plugin 의 테스트는 그 plugin 의 tests/ 에 있고 실행기가 모든 테스트를 찾는다", () => {
  const files = trackedWorktreeFiles(ROOT, ["hermes", "connectors"]);
  const problems = misplacedHermesTests(files, hermesTestDirs(ROOT), (file) =>
    readFileSync(join(ROOT, file), "utf8"),
  );
  assert.deepEqual(
    problems,
    [],
    `Hermes 테스트의 자리가 다르다:\n${problems.join("\n")}`,
  );
  const present = new Set(files);
  assert.deepEqual(
    Object.keys(SHARED_FILES).filter(
      (name) => !present.has(`${SHARED}/${name}`),
    ),
    [],
    "SHARED_FILES 에 없어진 파일이 남았다",
  );
});

test("옛 자리에 들어온 테스트는 새 자리를 알려 준다", () => {
  const texts: Record<string, string> = {
    "hermes/tests/test_fos_ctx_new.py": "",
    "hermes/tests/test_dashboard_profile_api_new.py": "",
    "hermes/tests/test_connector_new.py":
      "from test_connector_manifest import ConnectorGateCase",
    "hermes/tests/test_new_image.py": "import test_fos_ctx as base",
    "hermes/tests/test_new_contract.py": 'SOURCE_ENV = "HERMES_SOURCE"',
    "hermes/tests/contract/test_plugin_only.py": "import test_fos_ctx as base",
    "hermes/tests/fixtures/toss-new.py": "",
    "hermes/tests/fixtures/new/a.py":
      "from dashboard_profile_api_support import DEMO",
    "hermes/plugins/fos-ctx/test_beside_code.py": "",
    "hermes/plugins/fos-ctx/tests/nested/test_deep.py": "",
    "hermes/plugins/fos-ctx/tests/test_right.py": "",
    "hermes/tests/live/claude_subscription/run.py": "",
    "hermes/tests/plugin_loading.py": "",
    "hermes/tests/connectors/test_right.py": "",
  };
  const problems = misplacedHermesTests(
    Object.keys(texts),
    [SHARED, FOS_CTX],
    (file) => texts[file]!,
  );
  const lost = `실행기가 찾지 못하는 자리다. ${SHARED}, ${FOS_CTX} 가운데 맞는 폴더 바로 아래로 옮긴다`;
  assert.deepEqual(problems, [
    `hermes/tests/test_fos_ctx_new.py: ${FOS_CTX}/test_new.py 로 옮긴다`,
    `hermes/tests/test_dashboard_profile_api_new.py: ${DASHBOARD}/test_new.py 로 옮긴다`,
    `hermes/tests/test_connector_new.py: ${DASHBOARD}/test_connector_new.py 로 옮긴다`,
    `hermes/tests/test_new_image.py: ${FOS_CTX}/test_new_image.py 로 옮긴다`,
    "hermes/tests/test_new_contract.py: hermes/tests/contract/test_new_contract.py 로 옮긴다",
    `hermes/tests/contract/test_plugin_only.py: ${FOS_CTX}/test_plugin_only.py 로 옮긴다`,
    "hermes/tests/fixtures/toss-new.py: connectors/tossinvest/tests/fixtures/toss-new.py 로 옮긴다",
    `hermes/tests/fixtures/new/a.py: ${DASHBOARD}/fixtures/new/a.py 로 옮긴다`,
    `hermes/plugins/fos-ctx/test_beside_code.py: ${lost}`,
    `hermes/plugins/fos-ctx/tests/nested/test_deep.py: ${lost}`,
  ]);
});
