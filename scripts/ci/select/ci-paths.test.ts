import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import {
  existsSync,
  mkdtempSync,
  mkdirSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";
import { REQUIRED, SHARDS, judge } from "../run/ci-required.ts";
import { WEB_CHECK, checksFor } from "../run/quality-checks.ts";
import {
  ALREADY_PASSED_OUTPUT,
  ANSWER_FIELD,
  FULL_LABEL,
  GRADLE_QUALITY_OUTPUT,
  JOBS,
  JS_QUALITY_OUTPUT,
  LIGHT_OUTPUT,
  PLUGIN_VERSION_OUTPUT,
  PURE_OUTPUT,
  SLOW_JOBS,
  changesAnswerFields,
  classify,
  forVersionOnly,
  gate,
  jobsFor,
  needsGradleQuality,
  needsJsQuality,
  withoutSlow,
} from "./ci-paths.mjs";
import { LABEL as BROWSER_ISSUE_LABEL } from "../browser/browser-ci.mjs";
import { LABEL as E2E_ISSUE_LABEL } from "../browser/e2e-ci.mjs";
import { RISK_LABELS } from "../../pr/verification-record.ts";

const running = (files: string[]) =>
  JOBS.filter((job) => classify(files)[job].run);

test("로컬 검증 스택은 예전 위치처럼 무거운 job 을 건너뛰고, 다른 인프라 경로는 기본 검사를 적용한다", () => {
  assert.deepEqual(
    running(["infra/local/local-stack.ts", "infra/local/compose.yml"]),
    running([
      "scripts/dev/local-stack.ts",
      "scripts/dev/local-stack/compose.yml",
    ]),
  );
  assert.deepEqual(running(["infra/other/example.yml"]), JOBS);
});

test("로컬 Hermes 이미지의 Dockerfile 이나 Claude Code 버전을 바꾸면 그 파일을 읽는 hermes 검사를 돌린다", () => {
  for (const file of [
    "infra/local/hermes.Dockerfile",
    "infra/local/claude-code/package.json",
  ])
    assert.deepEqual(running([file]), ["hermes"], file);
});

test("문서와 계획서만 바꾸면 무거운 job 을 모두 건너뛴다", () => {
  const docs = [
    "docs/adr/INDEX.md",
    "docs/features/connectors/connector/README.md",
    "tasks/plan1/phase-01.md",
    "docs/features/chat/chat/spec.md",
    "docs/features/chat/chat/design.md",
    "docs/features/chat/chat/tasks/plan1/phase-01.md",
    "docs/features/chat/chat/tasks/plan1/index.json",
    ".claude/skills/other/SKILL.md",
    "AGENTS.md",
    "README.en.md",
    "backend/docs/data-schema.md",
    "backend/AGENTS.md",
    "web/docs/code-architecture.md",
    "web/AGENTS.md",
    "browser/docs/adr/INDEX.md",
    "connectors/docs/adr/INDEX.md",
    ".github/prompts/architecture-audit.md",
    ".github/workflows/claude-review.yml",
    ".github/prompts/claude-review.md",
    "scripts/pr/pr-size.mjs",
    "scripts/dev/check-local.ts",
    "test/repo/doc-files.test.ts",
  ];
  assert.deepEqual(running(docs), []);
});

test("운영 평가의 단위 테스트는 폴더 깊이와 상관없이 무거운 job 을 돌리지 않고 평가 스크립트는 모두 돌린다", () => {
  assert.deepEqual(
    running([
      "test/model-eval/example/score.test.ts",
      "test/model-eval/example/data.test.ts",
      "test/model-eval/example/nested/deep.test.ts",
    ]),
    [],
  );
  assert.deepEqual(running(["test/model-eval/example/run.ts"]), JOBS);
  assert.deepEqual(running(["test/model-eval/shared.ts"]), JOBS);
});

test("main 에서만 도는 이미지 게시, 의존성 감사, 캐시 정리 workflow 와 묶음 조립은 무거운 job 을 돌리지 않는다", () => {
  assert.deepEqual(
    running([
      ".github/workflows/publish-images.yml",
      ".github/workflows/publish-start.yml",
      "scripts/ci/release/publish-start.ts",
      ".github/workflows/bun-audit.yml",
      ".github/workflows/trim-gradle-cache.yml",
      "scripts/ci/release/release-bundle.ts",
      "scripts/ci/release/release-bundle.Dockerfile",
    ]),
    [],
  );
  // 묶음에 들어가는 대시보드 plugin 묶음 빌더는 여전히 hermes 검사의 입력이다.
  assert.ok(running(["hermes/bundle.sh"]).includes("hermes"));
});

test("손으로 부르는 고른 테스트 workflow 와 스크립트는 무거운 job 을 돌리지 않는다", () => {
  assert.deepEqual(
    running([
      ".github/workflows/pick-tests.yml",
      "scripts/ci/run/pick-tests.ts",
    ]),
    [],
  );
});

test("실제 모델 회귀 workflow 와 그 도구는 무거운 job 을 돌리지 않는다", () => {
  assert.deepEqual(
    running([
      ".github/workflows/model-regress.yml",
      "scripts/ci/run/model-regress.ts",
      "scripts/ci/run/model-regress-main.ts",
      "scripts/ci/run/model-regress.test.ts",
    ]),
    [],
  );
});

test("테스트용 mcp SDK 버전을 적은 파일을 바꾸면 그 버전을 비교하는 hermes 검사를 돌린다", () => {
  assert.deepEqual(
    running(["scripts/dev/check-local/check-local-actions.ts"]),
    ["hermes"],
  );
});

test("브라우저 이미지와 그 workflow 는 CI 의 무거운 job 을 돌리지 않는다", () => {
  assert.deepEqual(
    running([
      ".github/workflows/browser-image.yml",
      "browser/Dockerfile",
      "browser/entrypoint.ts",
      "browser/tests/entrypoint/entrypoint.test.ts",
    ]),
    [],
  );
});

test("모의 가게와 그 workflow 는 CI 의 무거운 job 을 돌리지 않는다", () => {
  assert.deepEqual(
    running([
      ".github/workflows/mock-store.yml",
      "infra/local/mock-store/check-screens.ts",
    ]),
    [],
  );
});

test("지시문의 사본과 변경 파일은 서버의 입력이고 그 README 는 아니다", () => {
  for (const file of [
    "backend/core/src/main/resources/db/instructions/connected-facts.md",
    "backend/core/src/main/resources/db/instructions/changes/connected-facts/2.md",
  ])
    assert.deepEqual(running([file]), ["backend", "browser", "e2e", "quality"]);
  assert.deepEqual(
    running(["backend/core/src/main/resources/db/instructions/README.md"]),
    [],
  );
});

test("합성 판매처 자료만 바꿔도 같은 파일을 읽는 서버 검사가 돈다", () => {
  assert.deepEqual(
    running(["browser/service/synthetic/synthetic-stores.json"]),
    ["backend"],
  );
});

test("브라우저 서비스의 응답 견본이 바뀌면 그 견본을 읽는 backend 테스트가 돈다", () => {
  assert.deepEqual(running(["browser/tests/fixtures/service/responses.json"]), [
    "backend",
  ]);
  assert.deepEqual(
    running([
      "browser/service/server/server.ts",
      "browser/tests/server/service.test.ts",
    ]),
    [],
  );
});

test("계약만 바뀌어도 backend, web, quality 가 돈다", () => {
  assert.deepEqual(running(["contracts/control-plane/chat/turn.yaml"]), [
    "backend",
    "web",
    "quality",
  ]);
  assert.deepEqual(running(["contracts/changes/add-field.minor.md"]), [
    "backend",
    "web",
    "quality",
  ]);
  assert.deepEqual(running(["contracts/.redocly.yaml"]), [
    "backend",
    "web",
    "quality",
  ]);
  assert.deepEqual(running(["contracts/README.md"]), []);
  assert.deepEqual(running(["contracts/control-plane/chat/README.md"]), []);
  assert.deepEqual(
    running([
      "scripts/contracts/changes.ts",
      "scripts/contracts/changes.test.ts",
    ]),
    [],
  );
});

test("플러그인 바뀐 점 조각만 바뀌면 언제나 도는 저장소 단위 검사 밖의 검사는 돌지 않는다", () => {
  // connectors/ 의 넓은 규칙에 걸리면 플러그인 테스트와 E2E 가 돈다. 더하거나 지운 조각은 경로가 같아 판정도 같다.
  const fragments = [
    "connectors/changes/gmail/search.minor.md",
    "connectors/changes/career/fix.patch.md",
  ];
  assert.deepEqual(running(fragments), []);
  assert.equal(needsGradleQuality(fragments), false);
  assert.equal(needsJsQuality(fragments), false);
});

test("공용 playbook 사본만 바뀌면 언제나 도는 저장소 단위 검사 밖의 검사는 돌지 않는다", () => {
  assert.deepEqual(
    running([
      "playbook/browser/PLAYBOOK.md",
      "playbook/example-org/references/flow.md",
    ]),
    [],
  );
});

test("플러그인 README 는 존재 여부를 확인하는 hermes 검사만 돌린다", () => {
  assert.deepEqual(running(["connectors/gmail/README.md"]), ["hermes"]);
  assert.deepEqual(running([".github/CODEOWNERS"]), ["hermes"]);
});

test("런타임 결합 검사와 기준선만 바꾸면 품질 검사만 돌고 운영 코드의 검사 선택은 그대로다", () => {
  const checks = [
    "scripts/checks/runtime-coupling.ts",
    "scripts/checks/runtime-coupling-baseline.json",
  ];
  for (const path of checks) {
    assert.deepEqual(running([path]), ["quality"], path);
    assert.equal(needsGradleQuality([path]), true, path);
  }
  const production =
    "backend/core/src/main/java/com/bifos/assistant/chat/Agent.java";
  assert.deepEqual(running([...checks, production]), running([production]));
  assert.deepEqual(running(["scripts/checks/runtime-coupling-other.ts"]), JOBS);
});

test("모듈 코드는 그 모듈과 그것을 띄우는 job 을 돌린다", () => {
  assert.deepEqual(running(["backend/src/main/java/A.java"]), [
    "backend",
    "browser",
    "e2e",
    "quality",
  ]);
  assert.deepEqual(running(["web/src/app/page.tsx"]), [
    "web",
    "browser",
    "e2e",
    "quality",
  ]);
  assert.deepEqual(running(["connectors/career/src/github.ts"]), [
    "backend",
    "e2e",
    "hermes",
    "quality",
  ]);
  assert.deepEqual(running(["connectors/career/runner/plugin-local/main.ts"]), [
    "hermes",
  ]);
  assert.deepEqual(
    running(["connectors/career/runner/agent-usage/agent_usage.py"]),
    ["hermes"],
  );
  assert.deepEqual(running(["connectors/gmail/server.py"]), [
    "backend",
    "e2e",
    "hermes",
    "quality",
  ]);
  assert.deepEqual(running(["connectors/gmail/skills/gmail/SKILL.md"]), [
    "backend",
    "e2e",
    "hermes",
    "quality",
  ]);
  assert.deepEqual(running(["connectors/core/bundle/package.ts"]), [
    "backend",
    "e2e",
    "hermes",
    "quality",
  ]);
  assert.deepEqual(running(["connectors/Dockerfile"]), [
    "backend",
    "e2e",
    "hermes",
    "quality",
  ]);
  assert.deepEqual(
    running(["connectors/career/agent-skills/career/SKILL.md"]),
    ["backend", "e2e", "hermes", "quality"],
  );
  assert.deepEqual(running(["hermes/docs/contract/INDEX.md"]), ["hermes"]);
  assert.deepEqual(running(["hermes/docs/contract/runs-api.md"]), ["hermes"]);
  assert.deepEqual(running(["web/test/node/a.test.ts"]), ["web"]);
  assert.deepEqual(running(["web/test/unit/a.test.ts"]), ["web"]);
  assert.deepEqual(running(["web/test/screenshots/tour.shots.ts"]), [
    "browser",
  ]);
  assert.deepEqual(running(["web/test/browser/chat.spec.ts"]), ["browser"]);
  assert.deepEqual(running(["web/test/browser/shard-files.ts"]), [
    "web",
    "browser",
  ]);
  assert.deepEqual(running(["web/test/browser/web-server.ts"]), [
    "web",
    "browser",
  ]);
  assert.deepEqual(running(["test/e2e/run.ts"]), [
    "backend",
    "browser",
    "e2e",
    "hermes",
  ]);
});

test("브라우저는 backend 테스트와 플러그인 catalog 만 바꾸면 건너뛴다", () => {
  assert.deepEqual(running(["backend/src/test/java/A.java"]), [
    "backend",
    "e2e",
    "quality",
  ]);
  assert.deepEqual(
    running(["test/resources/connector-argument-catalog.json"]),
    ["backend", "hermes"],
  );
  assert.deepEqual(
    running(["test/resources/connector-argument-masked-catalog.json"]),
    ["backend", "hermes"],
  );
});

test("브라우저 서버가 쓰는 테스트 지원 API 와 리소스는 브라우저 검사도 돌린다", () => {
  for (const file of [
    "backend/src/test/java/com/bifos/assistant/testsupport/NowTestSupportController.java",
    "backend/src/test/resources/pricing/models-dev-sample.json",
    "backend/core/src/testFixtures/java/com/bifos/assistant/testsupport/NowTestSupportController.java",
    "backend/core/src/testFixtures/resources/pricing/models-dev-sample.json",
    "backend/shared/src/testFixtures/java/com/bifos/assistant/testsupport/CapturedLogs.java",
  ])
    assert.deepEqual(
      running([file]),
      ["backend", "browser", "e2e", "hermes", "quality"],
      file,
    );
});

test("모듈로 나눈 backend 테스트는 브라우저와 hermes 를 타지 않는다", () => {
  for (const module of ["shared", "user", "core", "quality", "admin", "app"])
    for (const file of ["java/A.java", "resources/a.json"])
      assert.deepEqual(
        running([`backend/${module}/src/test/${file}`]),
        ["backend", "e2e", "quality"],
        module,
      );
});

test("화면이 쓰지 않는 backend fixtures 는 브라우저만 타지 않는다", () => {
  for (const file of [
    "backend/core/src/testFixtures/java/com/bifos/assistant/chat/Helper.java",
    "backend/shared/src/testFixtures/java/com/bifos/assistant/shared/contract/ContractFiles.java",
  ])
    assert.deepEqual(
      running([file]),
      ["backend", "e2e", "hermes", "quality"],
      file,
    );
});

test("커리어 플러그인 테스트가 읽는 흐름 문서만 바꿔도 hermes 를 돌린다", () => {
  assert.deepEqual(running(["docs/features/connectors/connector/flow.md"]), [
    "hermes",
  ]);
});

// 한 줄에 `backend/….확장자` 로 적은 경로만 찾는다. `"backend" / "core"` 처럼 나눠 적은 경로는 찾지 못한다.
// 지금 그렇게 적은 코드는 칸 이름 계약 테스트뿐이고 changesAnswerFields 가 맡는다.
test("hermes job 의 코드가 경로로 적은 backend 파일을 바꾸면 hermes 를 돌린다", () => {
  const root = fileURLToPath(new URL("../../../", import.meta.url));
  const sources = execFileSync(
    "git",
    ["ls-files", "-z", "hermes", "connectors"],
    {
      cwd: root,
      encoding: "utf8",
      maxBuffer: 64 * 1024 * 1024,
    },
  )
    .split("\0")
    .filter(
      (file) => /\.(?:py|[cm]?[jt]s)$/.test(file) && !file.includes("/dist/"),
    );
  const read = new Set<string>();
  for (const source of sources) {
    if (!existsSync(join(root, source))) continue;
    for (const line of readFileSync(join(root, source), "utf8").split("\n")) {
      // 같은 값을 적은 짝을 알리는 주석은 파일을 읽지 않는다.
      if (/^\s*(?:#|\/\/|\*|\/\*)/.test(line)) continue;
      for (const [file] of line.matchAll(/backend\/[\w./-]+\.\w+/g))
        if (existsSync(join(root, file))) read.add(file);
    }
  }
  // 모으는 법이 깨져 비면 아래 확인이 저절로 통과한다. 지금 읽는 두 종류가 모두 잡혔는지 먼저 본다.
  for (const kind of ["/src/main/", "/src/test/"])
    assert.ok(
      [...read].some((file) => file.includes(kind)),
      kind,
    );
  for (const file of read) assert.ok(running([file]).includes("hermes"), file);
});

test("모델이 답하는 JSON 칸 이름의 목록이 달라질 때만 hermes 계약 테스트의 입력이 바뀐 것으로 본다", () => {
  const changed = (
    before: Record<string, string>,
    after: Record<string, string>,
  ) =>
    changesAnswerFields(
      [...new Set([...Object.keys(before), ...Object.keys(after)])],
      {
        before: (file: string) => before[file] ?? null,
        after: (file: string) => after[file] ?? null,
      },
    );
  const java = "backend/core/src/main/java/A.java";
  const text = "backend/app/src/main/resources/a.txt";
  assert.equal(
    changed({ [java]: 'a("\\"now\\": 1")' }, { [java]: 'b("\\"now\\": 2")' }),
    false,
  );
  assert.equal(
    changed({ [java]: "class A {}" }, { [java]: '"\\"token\\": 1"' }),
    true,
  );
  assert.equal(changed({ [java]: '"\\"gone\\": 1"' }, { [java]: "" }), true);
  assert.equal(changed({}, { [text]: '{"token": 1}' }), true);
  assert.equal(changed({ [text]: '{"token": 1}' }, {}), true);
  // 이름을 바꾼 파일은 목록이 그대로다.
  assert.equal(
    changed({ [java]: '"\\"now\\": 1"' }, { [text]: '{"now": 1}' }),
    false,
  );
  // 테스트 소스와 다른 확장자는 그 계약 테스트가 읽지 않는다.
  for (const file of [
    "backend/core/src/test/java/A.java",
    "backend/core/src/main/resources/a.yml",
    "web/src/a.txt",
  ])
    assert.equal(changed({}, { [file]: '{"token": 1}' }), false, file);

  const contract = readFileSync(
    new URL(
      "../../../hermes/tests/contract/test_answer_redaction_contract.py",
      import.meta.url,
    ),
    "utf8",
  );
  assert.ok(
    contract.includes(`re.compile(r'${ANSWER_FIELD.source}')`),
    "칸 이름의 모양",
  );
  assert.ok(
    contract.includes('BACKEND.glob("*/src/main")') &&
      contract.includes('{".java", ".txt"}'),
    "읽는 파일의 범위",
  );
});

test("플러그인 카드가 읽는 manifest 와 아이콘 변경도 브라우저 검사를 돌린다", () => {
  for (const file of [
    "connectors/gmail/assistant.json",
    "connectors/gmail/icon.svg",
  ]) {
    assert.deepEqual(
      running([file]),
      ["backend", "browser", "e2e", "hermes", "quality"],
      file,
    );
  }
});

test("모듈 안의 설정과 의존 목록도 모듈 코드로 본다", () => {
  for (const file of [
    "web/package.json",
    "web/pnpm-lock.yaml",
    "web/Dockerfile",
    "backend/build.gradle.kts",
    "connectors/gmail/bun.lock",
  ]) {
    assert.ok(running([file]).length >= 4, file);
  }
});

test("job 이 부르는 스크립트는 그 job 을 돌린다", () => {
  assert.deepEqual(
    jobsFor("scripts/checks/migrations/check-mysql-migration.ts"),
    ["backend"],
  );
  assert.deepEqual(jobsFor("scripts/dev/check-login-icon-image.ts"), [
    "backend",
  ]);
  assert.deepEqual(jobsFor("scripts/ci/release/check-connector-package.ts"), [
    "hermes",
  ]);
  assert.deepEqual(
    jobsFor("scripts/ci/release/check-connector-bundle-servers.ts"),
    ["hermes"],
  );
  assert.deepEqual(jobsFor("scripts/checks/repo/quality.ts"), ["quality"]);
  assert.deepEqual(jobsFor("scripts/ci/browser/browser-ci.mjs"), ["browser"]);
  assert.deepEqual(jobsFor("scripts/ci/browser/e2e-ci.mjs"), ["e2e"]);
  assert.deepEqual(jobsFor("scripts/checks/new-check.sh"), JOBS);
  assert.deepEqual(jobsFor("scripts/checks/new-check.ts"), JOBS);
});

test("판정 규칙과 workflow 를 바꾸거나 규칙에 없는 파일이면 모두 돌린다", () => {
  for (const file of [
    ".github/workflows/ci.yml",
    ".github/workflows/ci-backend.yml",
    ".github/workflows/ci-browser.yml",
    "scripts/ci/select/ci-paths.mjs",
    ".github/actions/setup/action.yml",
    "scripts/new-script.sh",
    "test/support/pick-port.ts",
    "test/fixtures/a.json",
    "test/resources/a.json",
    "test/package.json",
    "package.json",
    "new-dir/a.ts",
    "new-input.md",
    "new-dir/runtime.md",
  ]) {
    assert.deepEqual(running([file]), JOBS, file);
  }
});

test("바뀐 파일이 하나도 없으면 판정을 믿지 않고 모두 돌린다", () => {
  assert.deepEqual(running([]), JOBS);
});

test("문서와 코드를 함께 바꾸면 코드 쪽 job 을 돌리고 처음 맞은 파일을 남긴다", () => {
  const result = classify(["docs/prd.md", "web/src/a.ts"]);
  assert.equal(result.web.because, "web/src/a.ts");
  assert.equal(result.backend.run, false);
  assert.equal(result.backend.because, null);
});

test("필수 검사는 돌려야 했으면 성공만, 건너뛰기로 했으면 생략만 통과한다", () => {
  const results = ["success", "failure", "cancelled", "skipped", "", undefined];
  for (const changes of results) {
    for (const run of ["true", "false", "", "invalid", undefined]) {
      for (const result of results) {
        const expected =
          changes === "success" &&
          ((run === "true" && result === "success") ||
            (run === "false" && result === "skipped"));
        assert.equal(
          gate({ changes, run, result }).pass,
          expected,
          JSON.stringify({ changes, run, result }),
        );
      }
    }
  }
});

test("JavaScript, TypeScript 또는 웹 포맷 대상이 바뀌면 별도로 lint 와 포맷을 검사한다", () => {
  // web 밖의 스크립트와 테스트도 lint 대상이다. job 규칙이 아무 job 도 고르지 않아도 lint 는 돈다.
  for (const file of [
    "scripts/pr/pr-size.mjs",
    "test/repo/a.test.ts",
    "browser/service/a.ts",
    "web/src/a.tsx",
    "connectors/gmail/src/a.mts",
    "web/test/browser/fixture/fixture.yaml",
    "web/package.json",
  ]) {
    assert.equal(needsJsQuality([file]), true, file);
  }
  for (const file of ["docs/prd.md", "backend/A.java", "hermes/a.py"])
    assert.equal(needsJsQuality([file]), false, file);
  // 바뀐 파일을 찾지 못하면 판정이 잘못됐을 수 있어 돌린다.
  assert.equal(needsJsQuality([]), true);
});

test("저장소 lint 와 포맷 설정은 web 의 규칙 표본 테스트와 quality 를 돌린다", () => {
  for (const file of ["oxlint.config.ts", ".oxfmtrc.json"])
    assert.deepEqual(jobsFor(file), ["web", "quality"], file);
});

test("화면 소스와 문서, 웹 테스트만 바뀌면 품질 검사에서 Gradle만 뺀다", () => {
  const files = [
    "web/src/app/page.tsx",
    "docs/prd.md",
    "web/test/unit/a.test.ts",
  ];
  assert.equal(needsGradleQuality(files), false);
  assert.equal(classify(files).quality.run, true);
  assert.equal(classify(files).web.run, true);
  assert.equal(needsJsQuality(files), true);
  for (const other of [
    "backend/core/src/main/java/A.java",
    "contracts/control-plane/openapi.yaml",
    "web/package.json",
    "test/spotless-jdt.test.ts",
    ".github/workflows/ci.yml",
    "new-file",
  ])
    assert.equal(needsGradleQuality([...files, other]), true, other);
  assert.equal(needsGradleQuality([]), true);
});

test("changes 명령은 PR 밖에서 전체를 고르고, PR 은 merge 부모 기준으로 삭제와 이름 변경을 본다", () => {
  const dir = mkdtempSync(join(tmpdir(), "ci-path-filter-"));
  const script = fileURLToPath(new URL("./ci-paths.mjs", import.meta.url));
  const output = join(dir, "output");
  const summary = join(dir, "summary");
  const run = (event: string, fullLabel = "false", draft = "false") => {
    writeFileSync(output, "");
    writeFileSync(summary, "");
    return spawnSync(process.execPath, [script, "changes"], {
      cwd: dir,
      encoding: "utf8",
      env: {
        ...process.env,
        GITHUB_EVENT_NAME: event,
        GITHUB_OUTPUT: output,
        GITHUB_STEP_SUMMARY: summary,
        FULL_LABEL: fullLabel,
        PR_DRAFT: draft,
      },
    });
  };
  const selected = () =>
    Object.fromEntries(
      readFileSync(output, "utf8")
        .trim()
        .split("\n")
        .map((line) => line.split("=")),
    );
  const git = (...args: string[]) =>
    execFileSync("git", args, {
      cwd: dir,
      encoding: "utf8",
      stdio: ["ignore", "pipe", "pipe"],
    });
  const commit = (message: string) => {
    git("add", ".");
    git(
      "-c",
      "user.name=CI test",
      "-c",
      "user.email=ci@example.invalid",
      "-c",
      "commit.gpgsign=false",
      "commit",
      "-m",
      message,
    );
  };
  try {
    assert.equal(run("push").status, 0, "push");
    assert.deepEqual(selected(), {
      backend: "false",
      web: "true",
      browser: "false",
      e2e: "false",
      hermes: "false",
      quality: "true",
      [GRADLE_QUALITY_OUTPUT]: "true",
      [PURE_OUTPUT]: "false",
      [JS_QUALITY_OUTPUT]: "true",
      [PLUGIN_VERSION_OUTPUT]: "false",
      [LIGHT_OUTPUT]: "false",
      [ALREADY_PASSED_OUTPUT]: "false",
    });
    for (const event of ["schedule", "workflow_dispatch"]) {
      assert.equal(run(event).status, 0, event);
      assert.deepEqual(selected(), {
        ...Object.fromEntries(
          [...JOBS, PURE_OUTPUT, JS_QUALITY_OUTPUT, GRADLE_QUALITY_OUTPUT].map(
            (job) => [job, "true"],
          ),
        ),
        [PLUGIN_VERSION_OUTPUT]: "false",
        [LIGHT_OUTPUT]: "false",
        [ALREADY_PASSED_OUTPUT]: "false",
      });
    }
    // PR checkout 이 merge 커밋이 아니면 판정을 성공시키지 않는다.
    git("init", "-b", "main");
    writeFileSync(join(dir, ".gitignore"), "output\nsummary\n");
    mkdirSync(join(dir, "backend"));
    mkdirSync(join(dir, "docs"));
    writeFileSync(join(dir, "backend/A.java"), "synthetic\n");
    commit("base");
    const invalid = run("pull_request");
    assert.notEqual(invalid.status, 0);
    assert.equal(readFileSync(output, "utf8"), "");
    git("checkout", "-b", "pr");
    git("mv", "backend/A.java", "docs/prd.md");
    commit("rename");
    git("checkout", "main");
    writeFileSync(join(dir, "web-only-on-main.ts"), "synthetic\n");
    commit("main advances");
    git(
      "-c",
      "user.name=CI test",
      "-c",
      "user.email=ci@example.invalid",
      "-c",
      "commit.gpgsign=false",
      "merge",
      "--no-ff",
      "pr",
      "-m",
      "merge",
    );
    const valid = run("pull_request");
    assert.equal(valid.status, 0, valid.stderr);
    // PR 은 브라우저 shard 와 E2E 를 정기 실행으로 미루고, 서버 없는 브라우저 spec 은 경로 판정대로 돌린다.
    assert.deepEqual(selected(), {
      backend: "true",
      web: "false",
      browser: "false",
      e2e: "false",
      hermes: "false",
      quality: "true",
      [GRADLE_QUALITY_OUTPUT]: "true",
      [PURE_OUTPUT]: "true",
      [JS_QUALITY_OUTPUT]: "false",
      [PLUGIN_VERSION_OUTPUT]: "false",
      [LIGHT_OUTPUT]: "false",
      [ALREADY_PASSED_OUTPUT]: "false",
    });
    assert.match(readFileSync(summary, "utf8"), /backend\/A.java/);
    // 전체 검사 라벨이 붙으면 경로 판정대로 브라우저와 E2E 도 돈다.
    const full = run("pull_request", "true");
    assert.equal(full.status, 0, full.stderr);
    assert.deepEqual(selected(), {
      backend: "true",
      web: "false",
      browser: "true",
      e2e: "true",
      hermes: "false",
      quality: "true",
      [GRADLE_QUALITY_OUTPUT]: "true",
      [PURE_OUTPUT]: "true",
      [JS_QUALITY_OUTPUT]: "false",
      [PLUGIN_VERSION_OUTPUT]: "false",
      [LIGHT_OUTPUT]: "false",
      [ALREADY_PASSED_OUTPUT]: "false",
    });
    // Draft 여도 전체 검사 라벨이 있으면 같은 판정을 쓴다.
    const labeled = selected();
    assert.equal(run("pull_request", "true", "true").status, 0);
    assert.deepEqual(selected(), labeled);
    // 라벨이 없는 Draft 는 백엔드와 서버 없는 브라우저 spec 도 미루고, 가벼운 실행이라고 알린다.
    assert.equal(run("pull_request", "false", "true").status, 0);
    assert.deepEqual(selected(), {
      ...labeled,
      backend: "false",
      browser: "false",
      e2e: "false",
      [PURE_OUTPUT]: "false",
      [LIGHT_OUTPUT]: "true",
    });
    // main push 는 Draft 값이 남아 있어도 바뀌지 않는다.
    assert.equal(run("push", "false", "true").status, 0);
    assert.equal(selected()[LIGHT_OUTPUT], "false");
    // 컨트롤러를 지우거나 이름을 바꿔도 라벨이 없으면 느린 검사를 돌리지 않는다. 매시간 도는 정기 실행이 잡는다.
    const dirName = "backend/src/main/java/a/presentation";
    const controller = `${dirName}/FooController.java`;
    git("checkout", "-b", "ctrl-base", "main");
    mkdirSync(join(dir, dirName), { recursive: true });
    writeFileSync(join(dir, controller), "synthetic\n");
    commit("controller added");
    const scenario = (name: string, change: () => void, base = "ctrl-base") => {
      git("checkout", "-b", `${name}-pr`, base);
      change();
      commit(name);
      git("checkout", "-b", `${name}-merge`, base);
      writeFileSync(join(dir, `${name}.txt`), "synthetic\n");
      commit(`${name} base advances`);
      git(
        "-c",
        "user.name=CI test",
        "-c",
        "user.email=ci@example.invalid",
        "-c",
        "commit.gpgsign=false",
        "merge",
        "--no-ff",
        `${name}-pr`,
        "-m",
        `merge ${name}`,
      );
      assert.equal(run("pull_request").status, 0, name);
      return selected();
    };
    const webOnly = scenario("web-only", () => {
      mkdirSync(join(dir, "web/src"), { recursive: true });
      writeFileSync(join(dir, "web/src/page.tsx"), "synthetic\n");
    });
    assert.equal(webOnly[GRADLE_QUALITY_OUTPUT], "false");
    assert.equal(webOnly.quality, "true");
    assert.equal(webOnly.web, "true");
    const deleted = scenario("delete", () => git("rm", controller));
    assert.equal(deleted.browser, "false");
    assert.equal(deleted.e2e, "false");
    assert.equal(deleted.backend, "true");
    const renamed = scenario("rename", () =>
      git("mv", controller, `${dirName}/BarController.java`),
    );
    assert.equal(renamed.browser, "false");
    assert.equal(renamed.e2e, "false");
    const edited = scenario("edit", () =>
      writeFileSync(join(dir, controller), "edited\n"),
    );
    assert.equal(edited.browser, "false");
    assert.equal(edited.e2e, "false");
    assert.equal(edited[PURE_OUTPUT], "true");
    assert.equal(edited.hermes, "false");
    // 모델이 답하는 JSON 칸 이름이 늘면 그 이름을 보는 Hermes 계약 테스트를 돌린다. Draft 는 그대로 가벼운 검사만 돈다.
    const prompt = "backend/core/src/main/java/a/Prompt.java";
    const answer = scenario("answer-field", () => {
      mkdirSync(join(dir, prompt, ".."), { recursive: true });
      writeFileSync(join(dir, prompt), '"\\"token\\": 1"\n');
    });
    assert.equal(answer.hermes, "true");
    assert.match(readFileSync(summary, "utf8"), /JSON 칸 이름이 바뀜/);
    assert.equal(run("pull_request", "false", "true").status, 0);
    assert.equal(selected().hermes, "false");

    // 모델 지시문을 만드는 파일도 라벨이 없으면 E2E 를 돌리지 않는다.
    const assembler =
      "backend/src/main/java/com/bifos/assistant/context/application/ContextAssembler.java";
    const fixtures = "test/e2e/fake-hermes/scenario-fixtures.ts";
    git("checkout", "-b", "guide-base", "main");
    for (const file of [assembler, fixtures]) {
      mkdirSync(join(dir, file, ".."), { recursive: true });
      writeFileSync(join(dir, file), "synthetic\n");
    }
    commit("guide files added");
    for (const file of [assembler, fixtures]) {
      const guide = scenario(
        `guide-${file.split("/").at(-1)}`,
        () => writeFileSync(join(dir, file), "edited\n"),
        "guide-base",
      );
      assert.equal(guide.e2e, "false", file);
      assert.equal(guide.browser, "false", file);
    }

    // 플러그인과 계약의 버전 줄만 바꾸면 백엔드와 Hermes 를 건너뛰고, 다른 줄이 섞이거나 라벨이 있으면 경로대로 돌린다.
    const plugin = "connectors/demo-notes";
    const contract = "contracts/control-plane/openapi.yaml";
    const versioned = (version: string, records = "") => {
      for (const [file, text] of Object.entries({
        [`${plugin}/.claude-plugin/plugin.json`]: `{\n  "name": "demo-notes",\n  "version": "${version}"\n}\n`,
        [`${plugin}/CHANGELOG.md`]: `# 바뀐 점\n\n${records && "## 새 항목\n\n- 줄\n\n"}## 옛 항목\n`,
        [contract]: `openapi: 3.0.3\ninfo:\n  version: ${version}\n  description: |\n${records}    0.1.0 은 처음이다.\npaths: {}\n`,
      })) {
        mkdirSync(join(dir, file, ".."), { recursive: true });
        writeFileSync(join(dir, file), text);
      }
    };
    git("checkout", "-b", "version-base", "main");
    versioned("0.1.0");
    commit("versioned files added");
    const bump = () => versioned("0.2.0", "    0.2.0 은 다음이다.\n");
    const version = scenario("version", bump, "version-base");
    assert.deepEqual(version, {
      backend: "false",
      web: "true",
      browser: "false",
      e2e: "false",
      hermes: "false",
      quality: "true",
      [GRADLE_QUALITY_OUTPUT]: "false",
      [PURE_OUTPUT]: "false",
      [JS_QUALITY_OUTPUT]: "false",
      [PLUGIN_VERSION_OUTPUT]: "true",
      [LIGHT_OUTPUT]: "false",
      [ALREADY_PASSED_OUTPUT]: "false",
    });
    assert.match(readFileSync(summary, "utf8"), /버전 줄과 바뀐 점만 바뀜/);
    assert.equal(run("pull_request", "true").status, 0);
    for (const job of ["backend", "hermes", "e2e", GRADLE_QUALITY_OUTPUT])
      assert.equal(selected()[job], "true", job);
    assert.equal(selected()[PLUGIN_VERSION_OUTPUT], "false");
    const mixed = scenario(
      "version-mixed",
      () => {
        bump();
        writeFileSync(join(dir, plugin, "server.ts"), "synthetic\n");
      },
      "version-base",
    );
    for (const job of ["backend", "hermes", GRADLE_QUALITY_OUTPUT])
      assert.equal(mixed[job], "true", job);
    assert.equal(mixed[PLUGIN_VERSION_OUTPUT], "false");
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test("전체 검사는 이미 통과한 커밋의 표시를 받으면 아무 검사도 고르지 않고, push 는 표시가 있어도 그대로 돈다", () => {
  const dir = mkdtempSync(join(tmpdir(), "ci-already-passed-"));
  const script = fileURLToPath(new URL("./ci-paths.mjs", import.meta.url));
  const outputs = (event: string, passed: string) => {
    const output = join(dir, `${event}-${passed}`);
    execFileSync(process.execPath, [script, "changes"], {
      cwd: dir,
      stdio: "ignore",
      env: {
        ...process.env,
        GITHUB_EVENT_NAME: event,
        GITHUB_OUTPUT: output,
        GITHUB_STEP_SUMMARY: "",
        ALREADY_PASSED: passed,
      },
    });
    return Object.fromEntries(
      readFileSync(output, "utf8")
        .trim()
        .split("\n")
        .map((line) => line.split("=")),
    );
  };
  try {
    for (const event of ["schedule", "workflow_dispatch"]) {
      const { [ALREADY_PASSED_OUTPUT]: already, ...skipped } = outputs(
        event,
        "true",
      );
      assert.equal(already, "true", event);
      assert.deepEqual([...new Set(Object.values(skipped))], ["false"], event);
      // 조회하지 못했거나 표시가 없으면 돌린다. 실패한 커밋에는 표시가 없고, 사람이 시작한 실행은 표시를 찾지 않는다.
      for (const passed of ["", "false"]) {
        const full = outputs(event, passed);
        assert.equal(full[ALREADY_PASSED_OUTPUT], "false", passed);
        for (const job of JOBS) assert.equal(full[job], "true", job);
      }
    }
    assert.deepEqual(outputs("push", "true"), outputs("push", ""));
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test("전체 검사를 통과한 main 커밋에만 표시를 남기고, 정기 실행은 같은 표시를 찾아 quality 와 required 까지 건너뛴다", () => {
  const jobs = workflowJobs();
  const steps = (id: string) =>
    jobs
      .get(id)!
      .split(/^ {4}steps:\n/m)[1]
      .split(/^ {6}- /m);
  const lookup = steps("changes").find((step) =>
    /^ {8}id: passed$/m.test(step),
  )!;
  const required = steps("required");
  const save = required.at(-1)!;
  // 사람이 시작한 수동 실행은 skip-passed 의 기본값이 거짓이라 표시를 찾지 않는다.
  assert.match(
    lookup,
    /if: github\.event_name == 'schedule' \|\| inputs\.skip-passed\n/,
  );
  assert.match(
    readFileSync(".github/workflows/ci.yml", "utf8"),
    /^ {6}skip-passed:\n(?: {8}.*\n)* {8}default: false\n/m,
  );
  assert.match(lookup, /uses: actions\/cache\/restore@/);
  assert.match(lookup, /lookup-only: true/);
  assert.match(lookup, /continue-on-error: true/);
  assert.ok(
    jobs
      .get("changes")!
      .includes("ALREADY_PASSED: ${{ steps.passed.outputs.cache-hit }}"),
  );
  // GitHub 은 key 와 path 가 모두 같아야 같은 캐시로 본다.
  assert.match(save, /uses: actions\/cache\/save@/);
  for (const field of ["path", "key"]) {
    const value = (step: string) =>
      new RegExp(`^ {10}${field}: (.+)$`, "m").exec(step)?.[1];
    assert.ok(value(save), field);
    assert.equal(value(lookup), value(save), field);
  }
  assert.match(save, /key: \S+-\$\{\{ github\.sha \}\}/);
  // 판정 뒤의 단계이고 always() 나 failure() 가 없어, 판정이 실패하면 표시를 남기지 않는다.
  const judged = required.findIndex((step) => step.includes("ci-required.ts"));
  assert.equal(judged, required.length - 3);
  for (const step of required.slice(judged + 1))
    assert.match(step, /^ {8}if: github\.ref == 'refs\/heads\/main'$/m);
  const runs = (id: string, event_name: string, passed?: string) =>
    new Function(
      "always",
      "cancelled",
      "github",
      "needs",
      `return ${/^ {4}if: \$\{\{ (.+) \}\}$/m
        .exec(jobs.get(id)!)![1]
        .replace("outputs.already-passed", "outputs.passed")};`,
    )(
      () => true,
      () => false,
      { event_name },
      { changes: { outputs: { passed } } },
    );
  for (const id of ["quality", "required"]) {
    assert.equal(runs(id, "schedule", "true"), false, id);
    assert.equal(runs(id, "schedule", "false"), true, id);
    // 경로 판정이 실패해 값이 없으면 건너뛰지 않는다.
    assert.equal(runs(id, "pull_request"), true, id);
  }
});

test("PR 은 느린 검사를 기본으로 건너뛰고 전체 검사 라벨이 있으면 경로 판정을 그대로 쓴다", () => {
  const judged = classify(["web/src/app.tsx"]);
  assert.equal(judged.browser.run, true);
  const skipped = withoutSlow(judged, false);
  for (const job of SLOW_JOBS) {
    assert.equal(skipped[job].run, false, job);
    assert.match(skipped[job].because ?? "", new RegExp(FULL_LABEL));
  }
  assert.equal(skipped.web.run, true);
  assert.deepEqual(withoutSlow(judged, true), judged);
  // 원래 판정 결과는 바꾸지 않는다.
  assert.equal(judged.browser.run, true);
});

test("CI 는 PR 열기, 새 커밋, Ready 전환에서 실행하며, 라벨과 Draft 로 되돌리기는 기존 실행을 바꾸지 않는다", () => {
  const text = readFileSync(".github/workflows/ci.yml", "utf8");
  const triggers = /^on:\n([\s\S]*?)\n\npermissions:/m.exec(text)?.[1] ?? "";
  assert.match(
    triggers,
    /types: \[opened, synchronize, reopened, ready_for_review\]/,
  );
  assert.doesNotMatch(triggers, /labeled|unlabeled|converted_to_draft/);
  const group = text.slice(text.indexOf("concurrency:"), text.indexOf("jobs:"));
  // main push 는 취소하지 않는다.
  assert.match(
    group,
    /^ {2}cancel-in-progress: \$\{\{ github\.event_name == 'pull_request' \}\}$/m,
  );
  const expression = /\$\{\{\n([\s\S]*?)\}\}/.exec(group)![1];
  // GitHub 은 run_attempt 를 문자열로 준다.
  const key = (sha: string, run_attempt = "1", event_name = "pull_request") =>
    new Function("github", "format", `return (${expression.trim()});`)(
      {
        event_name,
        run_attempt,
        ref: "refs/heads/main",
        event:
          event_name === "pull_request"
            ? { pull_request: { number: 7, head: { sha } } }
            : {},
      },
      (template: string, ...values: string[]) =>
        template.replace(/\{(\d)\}/g, (_, index) => values[index]),
    );
  // 첫 시도는 커밋과 이벤트에 상관없이 한 묶음이라 새 커밋의 실행이 옛 커밋의 실행을 취소한다.
  assert.equal(key("a"), 7);
  assert.equal(key("b"), key("a"));
  // 다시 돌린 실행은 커밋마다 묶음이 달라 새 커밋의 실행을 취소하지 않는다.
  assert.equal(key("a", "2"), "7-a");
  assert.equal(key("a", "10"), "7-a");
  assert.equal(key("b", "2"), "7-b");
  // main push 는 다시 돌려도 묶음이 그대로다.
  assert.equal(key("a", "1", "push"), "refs/heads/main");
  assert.equal(key("a", "2", "push"), "refs/heads/main");
});

test("CI 는 최초 이벤트의 값 대신 각 시도에서 조회한 라벨과 Draft 여부로 돌릴 검사를 정한다", () => {
  const changes = workflowJobs().get("changes")!;
  assert.match(
    changes,
    /id: pr-label\n +if: github.event_name == 'pull_request'/,
  );
  assert.ok(
    changes.includes(
      `--jq '"full=\\(any(.labels[]; .name == "${FULL_LABEL}"))", "draft=\\(.draft)"'`,
    ),
  );
  assert.ok(changes.includes("PR_DRAFT: ${{ steps.pr-label.outputs.draft }}"));
  assert.match(changes, /draft: \$\{\{ steps\.pr-label\.outputs\.draft \}\}/);
  assert.ok(changes.includes("FULL_LABEL: ${{ steps.pr-label.outputs.full }}"));
  assert.doesNotMatch(
    readFileSync(".github/workflows/ci.yml", "utf8"),
    /github\.event\.pull_request\.(?:labels|draft)/,
  );
});

const prRequest = readFileSync(".github/workflows/ci-pr-requests.yml", "utf8");

test("전체 검사 라벨, 위험 PR 의 라벨과 본문 수정만 관리 작업을 시작하고, 포크 PR 과 막힌 pull_request_target 은 쓰지 않는다", () => {
  const condition = /^ {4}if: >-\n((?: {6}[^\n]+\n)+)/m.exec(prRequest)?.[1];
  assert.ok(condition);
  // 테스트에서는 `labels.*.name` 을 이름의 배열로 넘긴다.
  const evaluate = new Function(
    "github",
    "contains",
    `return (${condition.replaceAll("labels.*.name", "labelNames")});`,
  );
  const canRequest = (github: unknown) =>
    evaluate(github, (list: string[], item: string) => list.includes(item));
  for (const [fork, label, expected] of [
    [false, FULL_LABEL, true],
    [false, "다른 라벨", false],
    [true, FULL_LABEL, false],
  ] as const)
    assert.equal(
      canRequest({
        event: {
          action: "labeled",
          label: { name: label },
          pull_request: {
            base: { repo: { id: 1 } },
            head: { repo: { id: fork ? 2 : 1 } },
          },
        },
      }),
      expected,
      `${fork}, ${label}`,
    );
  const risky = (
    action: string,
    { label = "", labels = [] as string[], body = false, draft = false } = {},
  ) =>
    canRequest({
      event: {
        action,
        label: { name: label },
        changes: body ? { body: { from: "" } } : {},
        pull_request: {
          draft,
          labelNames: labels,
          base: { repo: { id: 1 } },
          head: { repo: { id: 1 } },
        },
      },
    });
  for (const label of RISK_LABELS) {
    for (const action of ["labeled", "unlabeled"]) {
      assert.equal(risky(action, { label }), true, `${action} ${label}`);
      assert.equal(risky(action, { label, draft: true }), false);
    }
    const labels = [label, "다른 라벨"];
    assert.equal(risky("edited", { labels, body: true }), true, label);
    assert.equal(risky("edited", { labels, body: true, draft: true }), false);
    // 제목만 고쳤다.
    assert.equal(risky("edited", { labels }), false);
  }
  assert.equal(
    risky("edited", { labels: ["위험:배포설정"], body: true }),
    false,
  );
  assert.equal(risky("unlabeled", { label: FULL_LABEL }), false);
  assert.equal(risky("unlabeled", { label: "다른 라벨" }), false);
  // 새 커밋이 오면 ci.yml 의 concurrency 가 옛 실행을 취소한다. 이 작업은 새 커밋마다 runner 를 쓰지 않는다.
  assert.match(prRequest, /^ {4}types: \[labeled, unlabeled, edited\]$/m);
  assert.doesNotMatch(prRequest, /synchronize/);
  // 기록 재검사는 실행마다 묶음이 달라 기다리던 요청을 밀어내지 않는다.
  assert.match(
    prRequest,
    /github\.event\.label\.name != '검사:전체' && github\.run_id/,
  );
  // GitHub 이 공개 저장소에서 이 이벤트를 막아, 두면 실행마다 startup_failure 가 남는다.
  assert.doesNotMatch(prRequest, /^ {2}pull_request_target:/m);
  assert.doesNotMatch(prRequest, /(?:contents|checks|pull-requests): write/);
  // 쓰기 토큰이 있는 작업이라 PR 코드는 받지 않고, 본문을 비교할 판정 함수만 기본 브랜치에서 받는다.
  assert.equal(prRequest.split("actions/checkout@").length, 2);
  assert.match(
    prRequest,
    /if: github\.event\.action == 'edited'\n\s+uses: actions\/checkout@.*\n\s+with:\n\s+ref: \$\{\{ github\.event\.repository\.default_branch \}\}\n\s+persist-credentials: false\n/,
  );
});

async function simulatePrRequest({
  full = false,
  // public-safe 가 라벨을 읽을 때까지 기다린 횟수. 그전에는 결론이 없다.
  decidedAfter = 0,
  status = "in_progress",
  conclusion = null as string | null,
  // 라벨을 떼거나 새 커밋이 오는 때. 취소 요청 앞이거나 뒤, 또는 다시 돌린 직후다.
  unlabeled = "" as "" | "before" | "after",
  pushed = "" as "" | "before" | "after" | "rerun",
  rerunFailures = 0,
  rerunByOther = false,
  // 취소를 요청한 뒤 Ready 전환이 같은 커밋의 새 실행을 만든다.
  readyAfterCancel = false,
  // 뒷정리 job 이 runner 를 기다려 보통 취소로는 끝나지 않는다.
  stuckCancel = false,
  // 취소를 요청하는 사이 실행이 끝나 거절된다. 끝난 상태는 이만큼 기다린 뒤에야 조회된다.
  finishedBeforeCancel = 0,
} = {}) {
  const script = prRequest.split("          script: |\n")[1];
  const runScript = new Function(
    "github",
    "context",
    "core",
    "setTimeout",
    `return (async () => {${script}})();`,
  );
  const head = { sha: "current", repo: { id: 3 } };
  const repo = { owner: "owner", repo: "repo" };
  const run = {
    id: 42,
    run_attempt: 1,
    status,
    conclusion,
    display_title: "PR #7: 변경",
    head_repository: head.repo,
    head_sha: head.sha,
  };
  const reruns: unknown[] = [];
  const cancellations: unknown[] = [];
  let forced = 0;
  const failures: string[] = [];
  let waits = 0;
  const reached = (when: string) =>
    when === "before" ||
    (when === "after" && cancellations.length > 0) ||
    (when === "rerun" && reruns.length > 0);
  const github = {
    async request(route: string, input: Record<string, unknown>) {
      if (route.includes("/pulls/")) {
        const sha = reached(pushed) ? "newer" : head.sha;
        return {
          data: {
            state: "open",
            head: { ...head, sha },
            labels: reached(unlabeled) ? [] : [{ name: FULL_LABEL }],
          },
        };
      }
      if (route.includes("/workflows/")) {
        assert.deepEqual(input, {
          ...repo,
          workflow_id: "ci.yml",
          event: "pull_request",
          head_sha: run.head_sha,
        });
        return {
          data: {
            workflow_runs: [
              { ...run, id: 99, display_title: "PR #70: 다른 변경" },
              { ...run, id: 98, head_sha: "다른 커밋" },
              { ...run, id: 97, head_repository: { id: 4 } },
              ...(readyAfterCancel && cancellations.length > 0
                ? [{ ...run, id: 43, status: "pending" }]
                : []),
              { ...run },
            ],
          },
        };
      }
      if (route.endsWith("/jobs"))
        return {
          data: {
            jobs: [
              {
                name: "public-safe",
                steps: [
                  {
                    name: "전체 검사 선택",
                    conclusion:
                      waits < decidedAfter
                        ? null
                        : full
                          ? "success"
                          : "skipped",
                  },
                ],
              },
            ],
          },
        };
      if (route === "GET /repos/{owner}/{repo}/actions/runs/{run_id}") {
        assert.equal(input.run_id, run.id);
        return { data: { ...run } };
      }
      if (route.endsWith("/force-cancel")) forced += 1;
      else if (route.endsWith("/cancel")) {
        cancellations.push(input);
        if (finishedBeforeCancel > 0)
          throw Object.assign(new Error("이미 끝난 실행이다"), { status: 409 });
      } else {
        assert.match(route, /^POST .*\/rerun$/);
        assert.equal(run.status, "completed", "끝나지 않은 실행을 다시 돌렸다");
        if (rerunFailures > 0) {
          rerunFailures -= 1;
          throw new Error("아직 다시 돌릴 수 없다");
        }
        reruns.push(input);
      }
    },
  };
  await runScript(
    github,
    {
      repo,
      payload: {
        action: "labeled",
        label: { name: FULL_LABEL },
        pull_request: { head, number: 7 },
      },
    },
    {
      notice() {},
      setFailed(message: string) {
        failures.push(message);
      },
    },
    (resume: () => void) => {
      waits += 1;
      // 취소를 요청해야만 끝난다. 요청하지 않고 기다리면 한도까지 가서 실패한다.
      if (
        cancellations.length > 0 &&
        waits >= finishedBeforeCancel &&
        (!stuckCancel || forced > 0)
      ) {
        run.status = "completed";
        run.conclusion = "cancelled";
        if (rerunByOther) run.run_attempt = 2;
      }
      resume();
    },
  );
  return { waits, reruns, cancellations, failures, forced };
}

const target = { owner: "owner", repo: "repo", run_id: 42 };

test("라벨을 붙이면 끝나기를 기다리지 않고 같은 커밋의 CI 만 취소한 뒤 바로 다시 돌린다", async () => {
  assert.deepEqual(await simulatePrRequest(), {
    waits: 1,
    reruns: [target],
    cancellations: [target],
    failures: [],
    forced: 0,
  });
});

test("취소하는 사이 끝난 실행이 조회에 잠시 진행 중으로 나와도 실패하지 않고 끝난 것을 확인해 다시 돌린다", async () => {
  const finished = await simulatePrRequest({ finishedBeforeCancel: 3 });
  assert.deepEqual([finished.reruns, finished.failures], [[target], []]);
  // 끝내 끝나지 않으면 거절된 까닭을 그대로 알린다.
  await assert.rejects(
    simulatePrRequest({ finishedBeforeCancel: 1000 }),
    /이미 끝난 실행이다/,
  );
});

test("취소한 실행의 뒷정리가 runner 를 오래 기다리면 한 번만 강제로 취소하고 다시 돌린다", async () => {
  const stuck = await simulatePrRequest({ stuckCancel: true });
  assert.deepEqual(
    [stuck.cancellations, stuck.forced, stuck.reruns, stuck.failures],
    [[target], 1, [target], []],
  );
});

test("라벨을 붙이고 바로 Ready 로 바꿔 새 실행이 생겼으면 앞 실행을 다시 돌려 같은 커밋을 두 번 검사하지 않는다", async () => {
  const { reruns, failures } = await simulatePrRequest({
    readyAfterCancel: true,
  });
  assert.deepEqual([reruns, failures], [[], []]);
});

test("막 시작한 CI 는 라벨을 스스로 읽을 때까지 잠깐 기다리고, 전체 검사를 고르면 취소하지 않는다", async () => {
  const chosen = await simulatePrRequest({ full: true, decidedAfter: 3 });
  assert.deepEqual([chosen.waits, chosen.cancellations], [3, []]);
  const fast = await simulatePrRequest({ decidedAfter: 3 });
  assert.deepEqual([fast.cancellations, fast.reruns], [[target], [target]]);
  // runner 를 오래 기다리는 실행은 1분만 기다리고 취소한 뒤 다시 돌린다.
  const queued = await simulatePrRequest({ full: true, decidedAfter: 1000 });
  assert.deepEqual([queued.cancellations, queued.reruns], [[target], [target]]);
  assert.ok(queued.waits <= 21, String(queued.waits));
});

test("이미 끝난 CI 는 취소 없이 다시 돌리고, 재시도를 잠깐 거절당하면 다시 요청한다", async () => {
  const done = { status: "completed", conclusion: "success" };
  assert.deepEqual(await simulatePrRequest(done), {
    waits: 0,
    reruns: [target],
    cancellations: [],
    failures: [],
    forced: 0,
  });
  const retried = await simulatePrRequest({ ...done, rerunFailures: 2 });
  assert.deepEqual(retried.reruns, [target]);
  const refused = await simulatePrRequest({ ...done, rerunFailures: 1000 });
  assert.deepEqual(refused.reruns, []);
  assert.match(refused.failures[0], /다시 돌리지 못했다/);
});

test("전체 검사를 이미 선택했거나 라벨을 뗐거나 새 커밋이 왔으면 CI 를 취소하지도 다시 돌리지도 않는다", async () => {
  for (const options of [
    { full: true },
    { unlabeled: "before" },
    { pushed: "before" },
  ] as const) {
    const { cancellations, reruns } = await simulatePrRequest(options);
    assert.deepEqual([cancellations, reruns], [[], []], String(options));
  }
  // 전체 검사를 골랐어도 취소된 실행이면 결과가 없으므로 다시 돌린다.
  const cancelled = await simulatePrRequest({
    full: true,
    status: "completed",
    conclusion: "cancelled",
  });
  assert.deepEqual(cancelled.reruns, [target]);
});

test("취소한 뒤 라벨을 떼도 현재 커밋의 CI 는 다시 돌리고, 새 커밋이 왔거나 다른 요청이 먼저 돌렸으면 두 번 돌리지 않는다", async () => {
  const unlabeled = await simulatePrRequest({ unlabeled: "after" });
  assert.deepEqual(unlabeled.reruns, [target]);
  for (const options of [
    { pushed: "after" },
    { rerunByOther: true },
  ] as const) {
    const { cancellations, reruns, failures } =
      await simulatePrRequest(options);
    assert.deepEqual([cancellations, reruns, failures], [[target], [], []]);
  }
});

test("다시 돌리는 사이 새 커밋이 왔으면 다시 돌린 옛 커밋의 실행을 취소한다", async () => {
  const { cancellations, reruns } = await simulatePrRequest({
    status: "completed",
    conclusion: "success",
    pushed: "rerun",
  });
  assert.deepEqual([reruns, cancellations], [[target], [target]]);
});

const RECORD_STEP = "실제 검증 기록 확인";
const EDITED_AT = "2026-12-26T01:00:00Z";
const BEFORE_EDIT = "2026-12-26T00:50:00Z";
const AFTER_EDIT = "2026-12-26T01:00:05Z";

/** 위험 라벨이나 본문을 고친 뒤 기록 확인을 다시 하는 흐름. 다시 돌린 것을 순서대로 낸다. */
async function simulateRecheck({
  action = "edited",
  from = "",
  body = "## 로컬 실제 검증\n\n3/3 통과",
  // 기록 확인 단계의 결론이다. null 이면 아직 돌지 않았다.
  record = "failure" as string | null,
  startedAt = BEFORE_EDIT,
  status = "completed",
  conclusion = null as string | null,
  fullLabel = false,
  fullDecision = "skipped",
  draft = false,
  noRun = false,
  // 같은 커밋에서 다시 돌린 앞 실행. 도는 중이거나, 새 실행보다 먼저 또는 늦게 끝났다.
  older = "" as "" | "running" | "endedBefore" | "endedAfter",
  // 취소한 앞 실행이 끝날 때까지 기다리는 횟수. 강제로 취소하면 바로 끝난다.
  olderWaits = 1,
  // 앞 실행을 기다리는 사이 새 실행도 끝난다.
  endsMeanwhile = false,
  jobRerunFailures = 0,
} = {}) {
  const runScript = new Function(
    "github",
    "context",
    "core",
    "setTimeout",
    `return (async () => {${prRequest.split("          script: |\n")[1]}})();`,
  );
  const head = { sha: "current", repo: { id: 3 } };
  const labels = [RISK_LABELS[0], ...(fullLabel ? [FULL_LABEL] : [])];
  const run = {
    id: 42,
    run_attempt: 1,
    status,
    conclusion,
    display_title: "PR #7: 변경",
    head_repository: head.repo,
    head_sha: head.sha,
    updated_at: "2026-12-26T01:01:00Z",
  };
  const olderRun = {
    ...run,
    id: 41,
    status: older === "running" ? "in_progress" : "completed",
    updated_at:
      older === "endedBefore" ? "2026-12-26T01:00:30Z" : "2026-12-26T01:02:00Z",
  };
  let olderCancelled = false;
  // 스크립트가 저장소의 판정 함수를 이 자리에서 불러온다.
  process.env.GITHUB_WORKSPACE = process.cwd();
  const calls: string[] = [];
  const failures: string[] = [];
  const github = {
    async request(route: string, input: Record<string, unknown>) {
      if (route.includes("/pulls/"))
        return {
          data: {
            state: "open",
            draft,
            head,
            labels: labels.map((name) => ({ name })),
          },
        };
      if (route.includes("/workflows/"))
        return {
          data: {
            workflow_runs: noRun
              ? []
              : [{ ...run }, ...(older ? [{ ...olderRun }] : [])],
          },
        };
      if (route.startsWith("GET") && route.endsWith("/jobs"))
        return {
          data: {
            jobs: [
              // 앞 시도의 결과가 함께 나와도 마지막 시도를 본다.
              { name: "quality", id: 1, run_attempt: 0, steps: [] },
              {
                name: "quality",
                id: 2,
                run_attempt: 1,
                steps: [
                  {
                    name: RECORD_STEP,
                    status: record ? "completed" : "queued",
                    conclusion: record,
                    started_at: record && startedAt,
                  },
                ],
              },
              {
                name: "public-safe",
                id: 3,
                run_attempt: 1,
                steps: [{ name: "전체 검사 선택", conclusion: fullDecision }],
              },
            ],
          },
        };
      if (route.startsWith("GET")) return { data: { ...run } };
      if (route.endsWith("/jobs/{job_id}/rerun") && jobRerunFailures > 0) {
        jobRerunFailures -= 1;
        throw new Error("아직 다시 돌릴 수 없다");
      }
      calls.push(`${route.split("/").at(-1)} ${input.job_id ?? input.run_id}`);
      if (input.run_id === olderRun.id) {
        olderCancelled = true;
        if (route.endsWith("/force-cancel")) olderWaits = 0;
      } else if (route.endsWith("/cancel")) {
        run.status = "completed";
        run.conclusion = "cancelled";
      }
    },
  };
  await runScript(
    github,
    {
      repo: { owner: "owner", repo: "repo" },
      payload: {
        action,
        ...(action === "edited"
          ? { changes: { body: { from } } }
          : { label: { name: RISK_LABELS[0] } }),
        pull_request: {
          head,
          number: 7,
          body,
          labels: labels.map((name) => ({ name })),
          updated_at: EDITED_AT,
        },
      },
    },
    {
      notice() {},
      info() {},
      setFailed: (message: string) => failures.push(message),
    },
    (resume: () => void) => {
      if (olderCancelled && (olderWaits -= 1) <= 0) {
        olderRun.status = "completed";
        if (endsMeanwhile) run.status = "completed";
      }
      resume();
    },
  );
  return { calls, failures };
}

test("위험 PR 의 기록을 고치면 끝난 CI 에서 quality 만 다시 돌리고, 도는 CI 는 취소한 뒤 다시 돌린다", async () => {
  const done = { calls: ["rerun 2"], failures: [] };
  assert.deepEqual(await simulateRecheck(), done);
  // 채웠던 기록을 지워도 다시 본다.
  assert.deepEqual(
    await simulateRecheck({
      from: "## 로컬 실제 검증\n\n3/3 통과",
      body: "",
      record: "success",
    }),
    done,
  );
  assert.deepEqual(
    await simulateRecheck({ action: "labeled", record: "success" }),
    done,
  );
  assert.deepEqual(await simulateRecheck({ action: "unlabeled" }), done);
  // 절 앞의 코드 블록을 닫으면 절을 찾을 수 있게 된다.
  const section = "## 로컬 실제 검증\n\n3/3 통과";
  assert.deepEqual(
    await simulateRecheck({
      from: `\`\`\`bash\nls\n${section}`,
      body: `\`\`\`bash\nls\n\`\`\`\n${section}`,
    }),
    done,
  );
  // 끝난 직후의 거절은 다시 요청한다.
  assert.deepEqual(await simulateRecheck({ jobRerunFailures: 2 }), done);
  const refused = await simulateRecheck({ jobRerunFailures: 1000 });
  assert.equal(refused.calls.length, 0);
  assert.equal(refused.failures.length, 1);
  assert.deepEqual(await simulateRecheck({ status: "in_progress" }), {
    calls: ["cancel 42", "rerun 42"],
    failures: [],
  });
  // 다른 요청이 취소해 둔 실행은 quality 만 다시 돌리면 나머지 검사가 취소된 채 남는다.
  assert.deepEqual(await simulateRecheck({ conclusion: "cancelled" }), {
    calls: ["rerun 42"],
    failures: [],
  });
  assert.deepEqual(
    await simulateRecheck({ fullLabel: true, fullDecision: "success" }),
    done,
  );
});

test("기록을 고칠 때 같은 커밋의 앞 실행이 돌면 끝까지 취소하고, 앞 실행이 더 늦게 끝났으면 새 실행의 판정을 다시 낸다", async () => {
  const recheck = async (options: Parameters<typeof simulateRecheck>[0]) => {
    const { calls, failures } = await simulateRecheck(options);
    assert.deepEqual(failures, []);
    return calls;
  };
  const older = "running";
  const both = ["cancel 41", "rerun 2"];
  assert.deepEqual(await recheck({ older }), both);
  assert.deepEqual(await recheck({ older, jobRerunFailures: 2 }), both);
  assert.deepEqual(await recheck({ older, startedAt: AFTER_EDIT }), both);
  // 뒷정리가 오래 걸리면 한 번만 강제로 취소한다.
  assert.deepEqual(await recheck({ older, olderWaits: 1000 }), [
    "cancel 41",
    "force-cancel 41",
    "rerun 2",
  ]);
  // 새 실행이 아직 돌면 그 판정이 뒤에 나오므로 앞 실행만 취소한다.
  const fresh = {
    older,
    status: "in_progress",
    startedAt: AFTER_EDIT,
  } as const;
  assert.deepEqual(await recheck({ ...fresh, record: null }), ["cancel 41"]);
  assert.deepEqual(await recheck(fresh), ["cancel 41"]);
  // 기다리는 사이 새 실행이 먼저 끝났으면 취소된 앞 실행의 실패가 뒤에 남는다.
  assert.deepEqual(await recheck({ ...fresh, endsMeanwhile: true }), both);
  // 요청이 늦어 앞 실행이 이미 끝났어도 어느 쪽이 뒤에 끝났는지 본다.
  assert.deepEqual(
    await recheck({ older: "endedAfter", startedAt: AFTER_EDIT }),
    ["rerun 2"],
  );
  assert.deepEqual(
    await recheck({ older: "endedBefore", startedAt: AFTER_EDIT }),
    [],
  );
  // 판정이 그대로면 앞 실행도 두어, 취소가 새 실행의 성공을 덮지 않게 한다.
  assert.deepEqual(
    await recheck({ older, action: "unlabeled", record: "success" }),
    [],
  );
});

test("판정이 바뀔 수 없거나 CI 가 고친 뒤의 글을 읽으면 위험 PR 의 CI 를 다시 돌리지 않는다", async () => {
  const section = "## 로컬 실제 검증\n\n3/3 통과";
  for (const [name, options] of Object.entries({
    "절 앞의 글만 고침": { from: `앞\n${section}`, body: `뒤\n${section}` },
    "절을 고쳤지만 판정이 같음": { from: section, body: `${section}\n더 적음` },
    "아직 확인하지 않음": { record: null, status: "in_progress" },
    "확인을 건너뜀": { record: "skipped" },
    "고친 뒤에 확인함": { startedAt: AFTER_EDIT },
    "이미 실패한 PR 에 라벨을 더함": { action: "labeled" },
    "이미 통과한 PR 에서 라벨을 뗌": { action: "unlabeled", record: "success" },
    "전체 검사 요청이 통째로 다시 돌림": { fullLabel: true },
    "Draft 로 되돌림": { draft: true },
    "CI 실행이 아직 없음": { noRun: true },
  }))
    assert.deepEqual(
      await simulateRecheck(options),
      { calls: [], failures: [] },
      name,
    );
});

test("quality 는 앞 검사의 결과와 상관없이 PR 의 실제 검증 기록을 보고, 재검사 요청이 같은 단계 이름을 찾는다", () => {
  const steps = workflowJobs()
    .get("quality")!
    .split(/^ {6}- /m);
  const step = steps.find((body) => body.startsWith(`name: ${RECORD_STEP}\n`))!;
  assert.match(
    step,
    /if: \$\{\{ !cancelled\(\) && github\.event_name == 'pull_request' \}\}/,
  );
  assert.match(step, /run: node scripts\/pr\/verification-record\.ts\n/);
  assert.doesNotMatch(step, /continue-on-error|pull_request\.body/);
  assert.ok(prRequest.includes(`'${RECORD_STEP}'`));
});

// workflow 를 job 단위 본문으로 나눈다. 들여쓰기 두 칸의 `<id>:` 줄이 job 의 시작이다.
function workflowJobs(file = "ci.yml"): Map<string, string> {
  const text = readFileSync(`.github/workflows/${file}`, "utf8");
  const body = text.slice(text.indexOf("\njobs:\n") + 7);
  const jobs = new Map<string, string>();
  const parts = body.split(/^ {2}([a-z0-9-]+):\n/m);
  for (let i = 1; i < parts.length; i += 2) jobs.set(parts[i], parts[i + 1]);
  return jobs;
}

// ci.yml 의 job 이 부르는 재사용 workflow 다. 부르는 job 의 id 가 판정 값의 이름과 같다.
const CALLED = ["backend", "hermes", "browser", "e2e"];
const BROWSER_SHARDS = Object.entries(SHARDS).flatMap(([project, length]) =>
  Array.from({ length }, (_, index) => `browser-${project}-shard-${index + 1}`),
);
// browser 는 실패 이슈에 쓸 browser-pure 의 결과를 기다린다. 그것이 실패해도 shard 는 자기 판정 값으로 돈다.
const startsWhen = (id: string) =>
  id === "browser"
    ? "    needs: [changes, browser-pure]\n    if: ${{ !cancelled() && needs.changes.outputs.browser == 'true' && needs.changes.outputs.reuse-browser != 'true' }}\n"
    : `    needs: changes\n    if: needs.changes.outputs.${id} == 'true'${CALLED.includes(id) ? ` && needs.changes.outputs.reuse-${id} != 'true'` : ""}\n`;

test("PR 에서 고르지 않은 무거운 검사는 재사용 workflow 를 부르는 job 한 줄로 남고, 그 안의 job 은 스스로 건너뛰지 않는다", () => {
  const jobs = workflowJobs();
  for (const id of CALLED) {
    const caller = jobs.get(id) ?? assert.fail(id);
    assert.ok(
      caller.startsWith(
        `${startsWhen(id)}    uses: ./.github/workflows/ci-${id}.yml\n`,
      ),
      id,
    );
    const text = readFileSync(`.github/workflows/ci-${id}.yml`, "utf8");
    assert.match(text, /^on:\n {2}workflow_call:\n/m);
    // needs 는 부르는 쪽의 job 을 읽지 못한다. 남아 있으면 조건이 늘 거짓이 되어 검사 없이 통과한다.
    assert.doesNotMatch(text, /needs\.changes/, id);
    // 부르는 쪽의 env 는 넘어오지 않는다. Gradle 캐시 이름이 빠지면 main 이 저장한 캐시를 찾지 못한다.
    if (text.includes("setup-gradle@"))
      for (const line of [
        "GRADLE_BUILD_ACTION_CACHE_KEY_JOB: ci-gradle",
        "GRADLE_BUILD_ACTION_CACHE_KEY_JOB_INSTANCE: shared",
      ])
        assert.ok(text.includes(`\n  ${line}\n`), `${id} ${line}`);
    for (const [work, body] of workflowJobs(`ci-${id}.yml`)) {
      const condition = /^ {4}if: ([\s\S]*?)\n {4}\w/m.exec(body)?.[1];
      // browser 의 job 은 밖의 browser-pure 가 실패해도 돌도록 조건을 적는다. 준비 job 의 결과 말고는 보지 않는다.
      const expected = work.endsWith("-failures")
        ? condition
        : id !== "browser"
          ? undefined
          : work === "browser-backend"
            ? "${{ !cancelled() }}"
            : "${{ !cancelled() && needs.browser-backend.result == 'success' }}";
      assert.equal(condition, expected, `${work} 의 조건`);
      if (work.endsWith("-failures")) assert.ok(condition, work);
    }
  }
  // PR 에서 돌 수 없는 검사는 PR 이 부르는 workflow 에 두지 않는다.
  for (const id of ["bun-audit", "browser-failures", "e2e-failures"])
    assert.equal(jobs.has(id), false, id);
});

test("required 는 PR 의 모든 검사 job 을 기다려 판정하고, 무거운 job 은 자기 판정 값으로만 돈다", () => {
  const jobs = workflowJobs();
  const body = jobs.get("required") ?? assert.fail("required job 이 없다");
  const needs = [
    ...(/^ {4}needs:\n((?: {6}- .+\n)+)/m.exec(body)?.[1] ?? "").matchAll(
      /- (.+)/g,
    ),
  ].map((match) => match[1]);
  assert.equal(new Set(needs).size, needs.length, "needs 가 겹친다");
  // 새 검사 job 을 더하고 판정에 빠뜨리면 여기서 실패한다.
  assert.deepEqual(
    needs.toSorted(),
    [...jobs.keys()].filter((id) => id !== "required").toSorted(),
  );
  assert.deepEqual(
    needs.toSorted(),
    [
      ...new Set(["changes", ...REQUIRED.flatMap(({ works }) => works)]),
    ].toSorted(),
  );
  // 검사나 변경 판정이 실패하거나 CI 자체가 취소돼도 실행하고, main push 면 건너뛴다.
  assert.match(
    body,
    /^ {4}if: \$\{\{ always\(\) && github\.event_name != 'push' && /m,
  );
  assert.match(body, /run: node scripts\/ci\/run\/ci-required\.ts\n/);
  assert.match(body, /NEEDS: \$\{\{ toJSON\(needs\) \}\}/);
  // 브라우저 shard 결과를 읽기만 하고, API 로 check run 을 만들지 않는다.
  assert.match(body, /actions: read/);
  assert.doesNotMatch(body, /checks: write|continue-on-error/);
  // 앞 단계의 값이 증거가 아니다. 같은 base 의 판정기를 두 번 읽고, 새 권한 없이 현재 작업과 따로 대조한다.
  const changes = jobs.get("changes")!;
  assert.match(changes, /id: ready-reuse/);
  assert.match(
    changes,
    /git show HEAD\^1:scripts\/ci\/run\/ci-ready-reuse\.mjs/,
  );
  assert.match(changes, /node "\$verifier" select/);
  assert.doesNotMatch(changes, /actions: read|checks: write/);
  assert.match(body, /git show HEAD\^1:scripts\/ci\/run\/ci-ready-reuse\.mjs/);
  assert.match(body, /node "\$verifier" verify/);
  assert.match(
    body,
    /VERIFIED_REUSE: \$\{\{ steps\.verified-reuse\.outputs\.verified-groups \}\}/,
  );
  assert.doesNotMatch(jobs.get("quality")!, /reuse-/);
  assert.doesNotMatch(jobs.get("browser-pure")!, /reuse-/);
  assert.doesNotMatch(jobs.get("browser-related")!, /reuse-/);

  for (const { flag, works } of REQUIRED) {
    if (!flag) continue;
    assert.ok([...JOBS, PURE_OUTPUT, "browser-related"].includes(flag), flag);
    for (const work of works) {
      if (work === "quality") continue;
      assert.equal(work, flag, "job 의 id 는 판정 값의 이름과 같다");
      assert.ok(jobs.get(work)!.includes(startsWhen(flag)), work);
    }
  }
  for (const job of JOBS)
    assert.match(
      jobs.get("changes") ?? "",
      new RegExp(`${job}: \\$\\{\\{ steps\\.paths\\.outputs\\.${job} \\}\\}`),
      job,
    );
});

test("백엔드 단위 검사는 모든 모듈과 app 의 모든 묶음을 job 사이에서 빠짐없이 한 번씩 돌린다", () => {
  const units = [...workflowJobs("ci-backend.yml").values()];
  const body = units[0];
  const envOf = (job: string, name: string) =>
    new RegExp(`^ {6}${name}: "?([^"\\n]+)"?$`, "m").exec(job)?.[1];
  // job 이 실제로 부르는 Gradle 인자다. 모든 job 은 첫 job 의 단계를 함께 쓴다.
  for (const job of units.slice(1)) assert.match(job, /steps: \*backend-steps/);
  const appTasks = /gradlew --continue --parallel (:app.+)$/m.exec(body)![1];
  assert.match(
    body,
    /gradlew --continue --parallel \$\{\{ env\.BACKEND_MODULE_TASKS \}\}$/m,
  );
  const tasks = units.flatMap((job) => [
    envOf(job, "BACKEND_MODULE_TASKS") ?? "",
    appTasks.replace(
      "${{ env.BACKEND_APP_SHARD }}",
      envOf(job, "BACKEND_APP_SHARD") ?? "",
    ),
  ]);
  // MySQL 검사의 hash 갈래도 빠짐없이 한 번씩 돈다.
  assert.match(
    body,
    /check-mysql-migration\.ts -PtestShard=\$\{\{ env\.BACKEND_MYSQL_SHARD \}\}$/m,
  );
  const mysql = units
    .flatMap((job) => envOf(job, "BACKEND_MYSQL_SHARD") ?? [])
    .toSorted();
  assert.deepEqual(
    mysql,
    mysql.map((_, i) => `${i + 1}/${mysql.length}`),
  );
  assert.ok(mysql.length > 0);
  const build = readFileSync("backend/build.gradle.kts", "utf8");
  const packages = /val testShardPackages = mapOf\(([\s\S]*?)\n {4}\)/.exec(
    build,
  )![1];
  const shards = [
    ...[...packages.matchAll(/"(\w+)" to listOf/g)].map(([, name]) => name),
    "rest",
  ].toSorted();
  const modules = [
    ...readFileSync("backend/settings.gradle.kts", "utf8").matchAll(
      /"([a-z]+)"/g,
    ),
  ].map(([, name]) => name);
  assert.ok(modules.includes("core") && modules.includes("app"));
  // 이름 묶음은 app 과 admin 만 나눈다. 다른 모듈은 어느 job 하나에서 통째로 돈다.
  for (const module of modules) {
    const running = tasks.filter((task) =>
      task.split(" ").includes(`:${module}:test`),
    );
    const shard = running.map((task) => /-PtestShard=(\w+)/.exec(task)?.[1]);
    if (module === "app" || module === "admin")
      assert.deepEqual(shard.toSorted(), shards, module);
    else assert.equal(running.length, 1, module);
  }
});

test("실제 플러그인을 띄우는 테스트에 필요한 Python과 금융 플러그인을 모든 job 이 준비한다", () => {
  const body = [...workflowJobs("ci-backend.yml").values()][0];
  for (const command of [
    "setup-python@",
    "pip install",
    "bun install --cwd connectors/tossinvest",
  ])
    assert.doesNotMatch(stepWith(body, command), /^ {8}if:/m, command);
});

/** 단계의 if 를 앞 단계의 결과와 env 로 계산한다. if 가 없으면 GitHub 처럼 앞 단계가 모두 성공했을 때만 돈다. */
function stepRuns(
  step: string,
  outcomes: Record<string, string>,
  env: Record<string, string> = {},
): boolean {
  const condition = /^ {8}if: (?:\$\{\{ )?(.+?)(?: \}\})?$/m.exec(step)?.[1];
  // GitHub 은 상태 함수가 없는 if 에도 success() 를 붙인다.
  if (
    !/\b(?:cancelled|always|failure|success)\(\)/.test(condition ?? "") &&
    Object.values(outcomes).includes("failure")
  )
    return false;
  if (!condition) return true;
  // GitHub 식은 하이픈이 든 id 도 점으로 읽는다.
  const expression = condition.replace(
    /steps\.([\w-]+)\.outcome/g,
    'steps["$1"].outcome',
  );
  return new Function(
    "cancelled",
    "github",
    "steps",
    "env",
    `return ${expression}`,
  )(
    () => false,
    { event_name: "schedule" },
    new Proxy({}, { get: (_, id: string) => ({ outcome: outcomes[id] }) }),
    env,
  );
}

const stepsOf = (body: string) =>
  body
    .slice(body.indexOf("    steps:"))
    .split(/^ {6}- /m)
    .slice(1);
const stepWith = (body: string, text: string) =>
  stepsOf(body).find((step) => step.includes(text)) ??
  assert.fail(`${text} 단계가 없다`);

test("hermes job 하나가 커넥터와 Python 검사를 모두 돌리고, 하나가 실패해도 나머지를 돌려 결과를 요약에 낸다", () => {
  const jobs = workflowJobs("ci-hermes.yml");
  assert.deepEqual([...jobs.keys()], ["hermes-python"]);
  const body = jobs.get("hermes-python")!;
  const checks = {
    chrome: "/usr/bin/google-chrome --version",
    "career-local": "working-directory: connectors/career/runner",
    package: "check-connector-package.ts",
    entries: "bun run --cwd",
    unittest: "run-hermes-python-tests.ts",
    contract: "check-hermes-contract.ts",
    live: "claude_subscription/run.py",
  };
  const order = Object.values(checks).map((text) => body.indexOf(text));
  // Python 테스트는 커넥터의 dist 와 node_modules 를 읽어 entry 준비 뒤에, 배포 묶음 비교는 Python 이 캐시를 남기기 전에 돈다.
  assert.deepEqual(
    order,
    order.toSorted((a, b) => a - b),
  );
  assert.doesNotMatch(body, /continue-on-error/);
  const last = stepsOf(body).at(-1)!;
  assert.match(last, /name: 검사별 결과 요약/);
  for (const [id, text] of Object.entries(checks)) {
    const step = stepWith(body, text);
    assert.ok(step.includes(`id: ${id}\n`), id);
    assert.ok(last.includes(`steps.${id}.outcome`), `${id} 가 요약에 없다`);
    for (const failed of Object.keys(checks)) {
      if (failed === id) continue;
      const outcomes = Object.fromEntries(
        Object.keys(checks).map((key) => [
          key,
          key === failed ? "failure" : "success",
        ]),
      );
      // Python 테스트만 커넥터 entry 가 있어야 돈다.
      assert.equal(
        stepRuns(step, { ready: "success", ...outcomes }),
        !(id === "unittest" && failed === "entries"),
        `${failed} 실패 뒤 ${id}`,
      );
    }
    assert.equal(
      stepRuns(step, { ready: "failure", entries: "skipped" }),
      false,
    );
  }
  assert.equal(stepRuns(last, { ready: "failure" }), true);
});

test("백엔드 job 은 앞 검사가 실패해도 나머지를 돌리고, 파비콘 검사는 한 job 에서만 돌며, 결과를 요약에 낸다", () => {
  const jobs = workflowJobs("ci-backend.yml");
  assert.equal(
    [...jobs.values()].filter((job) =>
      job.includes('BACKEND_LOGIN_ICON_IMAGE: "true"'),
    ).length,
    1,
  );
  const body = [...jobs.values()][0];
  assert.doesNotMatch(
    body.replace(
      / {6}- name: 테스트 시간 기록\n[\s\S]*?(?=\n {6}(?:- |#))/,
      "",
    ),
    /continue-on-error/,
  );
  const env = {
    BACKEND_MODULE_TASKS: ":core:test",
    BACKEND_APP_SHARD: "chat",
    BACKEND_MYSQL_SHARD: "1/2",
    BACKEND_FIRST_MYSQL: "true",
    BACKEND_LOGIN_ICON_IMAGE: "true",
  };
  const checks = {
    modules: "env.BACKEND_MODULE_TASKS }}",
    "link-race": ":core:linkRaceTest",
    app: ":app:test :admin:test",
    mysql: "check-mysql-migration.ts",
    "icon-node": "actions/setup-node@",
    "icon-jar": './gradlew :app:bootJar "-PsourceCommit=$source_commit"',
    icon: "check-login-icon-image.ts --image",
  };
  const passed = Object.fromEntries(
    ["gradle", "ready", ...Object.keys(checks)].map((id) => [id, "success"]),
  );
  const summary = stepWith(body, "name: 검사별 결과 요약");
  for (const [id, text] of Object.entries(checks)) {
    const step = stepWith(body, text);
    assert.ok(step.includes(`id: ${id}\n`), id);
    if (id !== "icon-node")
      assert.ok(summary.includes(`steps.${id}.outcome`), id);
    for (const failed of ["modules", "app", "mysql"])
      if (failed !== id)
        assert.equal(
          stepRuns(step, { ...passed, [failed]: "failure" }, env),
          true,
          `${failed} 실패 뒤 ${id}`,
        );
  }
  assert.equal(
    stepRuns(
      stepWith(body, "migration-test-prune.ts"),
      { ...passed, app: "failure" },
      env,
    ),
    true,
  );
  // ready 가 사라지거나 앞 단계로 옮겨지면 검사를 모두 건너뛴 job 이 성공한다. 첫 검사 바로 앞의 준비 단계가 갖는다.
  const steps = stepsOf(body);
  const first = steps.findIndex((step) => step.includes("id: modules\n"));
  assert.match(steps[first - 1], /^ {8}id: ready$/m);
  assert.match(steps[first - 1], /bun install --cwd connectors\/tossinvest/);
  assert.ok(
    steps
      .slice(0, first)
      .every((step) => !/\bif: .*(?:cancelled|always|failure)\(/.test(step)),
  );
  // 준비가 실패하면 테스트를 돌리지 않는다. job 은 준비의 실패로 이미 실패한다.
  for (const id of ["modules", "link-race", "app", "mysql"] as const)
    assert.equal(
      stepRuns(
        stepWith(body, checks[id]),
        { ...passed, ready: "skipped" },
        env,
      ),
      false,
      id,
    );
  // 값을 주지 않은 job 은 그 검사를 건너뛴다. GitHub 은 없는 env 를 빈 글로 읽는다.
  for (const [id, name] of [
    ["modules", "BACKEND_MODULE_TASKS"],
    ["mysql", "BACKEND_MYSQL_SHARD"],
    ["icon", "BACKEND_LOGIN_ICON_IMAGE"],
  ] as const)
    assert.equal(
      stepRuns(stepWith(body, checks[id]), passed, { ...env, [name]: "" }),
      false,
      id,
    );
  assert.equal(stepRuns(summary, { ready: "failure" }), true);
});

test("quality 는 판정 job 이 실패해도 생략되지 않고, 무거운 단계만 판정 값으로 건너뛴다", () => {
  const body =
    workflowJobs().get("quality") ?? assert.fail("quality job 이 없다");
  // 이미 통과한 커밋의 정기 실행에서만 건너뛴다. 판정 job 이 실패하면 그 값이 비어 돈다.
  assert.match(
    body,
    /^ {4}needs: changes\n(?: {4}#.*\n)*? {4}if: \$\{\{ !cancelled\(\) && needs\.changes\.outputs\.already-passed != 'true' \}\}$/m,
  );
  assert.match(body, /test "\$CHANGES_RESULT" = success/);
  assert.match(
    body,
    /SHOULD_RUN: \$\{\{ needs\.changes\.outputs\.quality \}\}/,
  );
  assert.match(
    body,
    /test "\$SHOULD_RUN" = true \|\| test "\$SHOULD_RUN" = false/,
  );
  const steps = body.split(/^ {6}- /m).slice(1);
  const always = steps.filter((step) => !/^ {8}if:/m.test(step));
  // 조건 없이 도는 단계는 판정 확인과 문서 길이 알림뿐이다.
  assert.equal(always.length, 2, always.join("\n---\n"));
  assert.ok(always.some((step) => step.includes("check-doc-length.mjs")));
});

test("저장소 단위 검사는 경로 판정이 실패하거나 의존을 설치하지 않아도 돌고, 그때 품질과 웹 검사는 시작하지 않는다", () => {
  const body = workflowJobs().get("quality")!;
  const steps = body.split(/^ {6}- /m);
  // 단위 검사에 필요한 단계는 앞 단계의 실패와 경로를 보지 않는다.
  for (const text of [
    "uses: actions/checkout@",
    "uses: actions/setup-node@",
    "name: 마이그레이션 비교 기준\n",
    "run: exec node scripts/ci/run/quality-checks.ts\n",
  ]) {
    const step =
      steps.find((candidate) => candidate.includes(text)) ?? assert.fail(text);
    assert.match(step, /^ {8}if: \$\{\{ !cancelled\(\) \}\}$/m, text);
    assert.doesNotMatch(step, /continue-on-error/, text);
  }
  const value = (name: string, install: string, flag: string) =>
    new Function(
      "needs",
      "steps",
      `return ${new RegExp(`^ {10}${name}: \\$\\{\\{ (.+) \\}\\}$`, "m").exec(body)![1].replace("outputs.js-quality", "outputs['js-quality']")};`,
    )(
      {
        changes: { outputs: { quality: flag, "js-quality": flag, web: flag } },
      },
      { install: { outcome: install } },
    );
  for (const name of ["RUN_QUALITY", "RUN_JS_QUALITY", "RUN_WEB"])
    for (const install of ["success", "failure", "cancelled", "skipped"])
      for (const flag of ["true", "false", ""])
        assert.equal(
          value(name, install, flag),
          install === "success" && flag === "true",
          `${name} ${install} ${flag}`,
        );
});

test("PR 크기는 경로 판정 job 이 재고, 라벨만 다는 job 은 따로 두지 않는다", () => {
  const jobs = workflowJobs();
  const changes = jobs.get("changes")!;
  const size =
    changes.split(/^ {6}- /m).find((step) => step.includes("pr-size.mjs")) ??
    assert.fail("크기를 재는 단계가 없다");
  // 깊이 2 로 받은 merge 커밋에서 비교하고, D 인 PR 만 이력을 더 받는다. 재지 못하거나 늘어져도 다른 job 을 막지 않는다.
  assert.match(size, /run: node scripts\/pr\/pr-size\.mjs HEAD\^1 HEAD\n/);
  assert.match(size, /continue-on-error: true/);
  assert.match(size, /timeout-minutes: 1\n/);
  assert.match(size, /if: .*github\.event_name == 'pull_request'/);
  assert.doesNotMatch(changes, /: write$/m);
  // 라벨은 PR 코드를 받지 않는 claude-review 의 게시 단계가 단다.
  assert.equal(jobs.has("size-label"), false);
  assert.equal(existsSync(".github/workflows/pr-size.yml"), false);
});

test("플러그인 버전만 바꾼 PR 은 quality 가 Python 을 준비해 버전과 바뀐 점을 읽는 테스트를 돌리고, 건너뛴 백엔드와 Hermes 를 required 가 통과로 본다", () => {
  const jobs = workflowJobs();
  assert.match(
    jobs.get("changes")!,
    /plugin-version-only: \$\{\{ steps\.paths\.outputs\.plugin-version-only \}\}/,
  );
  const quality = jobs.get("quality")!;
  assert.match(
    quality.split(/^ {6}- /m).find((step) => step.includes("setup-python@")) ??
      "",
    /if: needs\.changes\.outputs\.plugin-version-only == 'true'\n/,
  );
  assert.ok(
    quality.includes(
      "PLUGIN_VERSION_ONLY: ${{ needs.changes.outputs.plugin-version-only }}\n",
    ),
  );
  const commands = checksFor({ PLUGIN_VERSION_ONLY: "true" })
    .find(({ name }) => name === "플러그인 버전과 바뀐 점 읽기")!
    .commands.map(({ args }) => args.at(-1)!);
  assert.ok(existsSync(commands.at(-1)!), "부르는 테스트가 없다");

  // 버전 봇의 두 PR 이 고른 판정 그대로 required 의 결과를 낸다.
  for (const files of [
    ["connectors/career/.claude-plugin/plugin.json"],
    ["contracts/control-plane/openapi.yaml"],
  ]) {
    const judged = withoutSlow(forVersionOnly(classify(files)), false);
    const outputs = Object.fromEntries([
      ...JOBS.map((job) => [job, String(judged[job].run)]),
      [PURE_OUTPUT, String(judged.browser.run)],
      ["browser-related", "false"],
    ]);
    const needs = Object.fromEntries([
      ["changes", { result: "success", outputs }],
      [
        "quality",
        {
          result: "success",
          outputs: { "web-result": judged.web.run ? "success" : "skipped" },
        },
      ],
      ...[
        "backend",
        "hermes",
        "e2e",
        "browser",
        "browser-pure",
        "browser-related",
      ].map((job) => [job, { result: "skipped" }]),
    ]);
    assert.equal(judged.backend.run, false);
    assert.equal(judged.quality.run, true);
    assert.deepEqual(
      judge(needs).filter(({ pass }) => !pass),
      [],
      files[0],
    );
    // 건너뛰기로 하지 않은 실행에서 같은 job 이 생략되면 실패다.
    assert.equal(
      judge({
        ...needs,
        changes: {
          result: "success",
          outputs: { ...outputs, backend: "true" },
        },
      }).find(({ name }) => name === "backend")!.pass,
      false,
    );
  }
});

test("Gradle을 뺄 때만 Java 준비와 포맷 회귀, 패키지 크기·런타임 결합 알림을 함께 빼고 계약과 웹 품질 검사는 유지한다", () => {
  const jobs = workflowJobs();
  assert.match(
    jobs.get("changes")!,
    /gradle-quality: \$\{\{ steps\.paths\.outputs\.gradle-quality \}\}/,
  );
  const steps = jobs.get("quality")!.split(/^ {6}- /m);
  for (const command of ["setup-java@", "setup-gradle@"])
    assert.match(
      steps.find((step) => step.includes(command)) ?? "",
      /if: needs\.changes\.outputs\.quality == 'true' && needs\.changes\.outputs\.gradle-quality != 'false'/,
      command,
    );
  assert.ok(
    jobs
      .get("quality")!
      .includes("RUN_GRADLE: ${{ needs.changes.outputs.gradle-quality }}\n"),
  );
  const names = (gradle: string) =>
    checksFor({ RUN_QUALITY: "true", RUN_WEB: "true", RUN_GRADLE: gradle }).map(
      ({ name }) => name,
    );
  assert.deepEqual(
    names("true").filter((name) => !names("false").includes(name)),
    ["패키지 크기 알림", "런타임 결합 알림", "포맷 회귀 테스트"],
  );
  for (const name of ["계약 lint", "품질 검사", WEB_CHECK])
    assert.ok(names("false").includes(name), name);
});

test("경로 판정에 합친 public-safe 는 경로와 무관하게 항상 돈다", () => {
  assert.doesNotMatch(workflowJobs().get("changes")!, /^ {4}(needs|if):/m);
  const changes = workflowJobs().get("changes")!;
  assert.match(changes, /^ {4}name: public-safe$/m);
  assert.match(changes, /run: node scripts\/ci\/select\/ci-paths.mjs changes/);
  assert.match(
    changes,
    /PUBLIC_REPO_DENYLIST.*scripts\/checks\/repo\/check-public-safe\.ts/,
  );
  assert.equal(changes.match(/uses: actions\/checkout@/g)?.length, 1);
  const publicSafe = changes.split("      - name: 공개 정보 검사\n")[1];
  assert.doesNotMatch(publicSafe, /^ {8}(if|continue-on-error):/m);
  assert.match(
    publicSafe,
    /DENYLIST_PATTERNS: \$\{\{ secrets.PUBLIC_REPO_DENYLIST \}\}/,
  );
  assert.match(
    publicSafe,
    /scripts\/checks\/repo\/check-public-safe\.ts > "\$work\/check.log" 2>&1/,
  );
  assert.match(publicSafe, /status=\$\?\n[\s\S]*exit "\$status"/);
});

test("건너뛴 검사도 이름에 식이 보이지 않고 각 브라우저 shard 는 다른 shard 를 기다리지 않는다", () => {
  // required 만 이름을 바꾼다. 취소된 실행에서도 돌아 식이 그대로 남지 않는다.
  for (const [id, body] of [
    "ci.yml",
    ...CALLED.map((name) => `ci-${name}.yml`),
  ].flatMap((file) => [...workflowJobs(file)]))
    if (id !== "required")
      assert.doesNotMatch(body, /^ {4}name: .*[\$]\{\{/m, id);
  const jobs = workflowJobs("ci-browser.yml");
  const work = jobs.get(BROWSER_SHARDS[0])!;
  assert.match(work, /steps: &browser-steps/);
  for (const [index, id] of BROWSER_SHARDS.entries()) {
    const shard = jobs.get(id)!;
    assert.ok(shard.includes(`name: ${id}\n`));
    assert.match(shard, /^ {4}needs: browser-backend$/m);
    if (index > 0) assert.match(shard, /steps: \*browser-steps/);
  }
});

test("브라우저 실행 명령과 폭별 필수 검사가 같은 shard 수를 쓴다", () => {
  const jobs = workflowJobs("ci-browser.yml");
  const work = jobs.get(BROWSER_SHARDS[0])!;
  const shard =
    "\${{ env.BROWSER_SHARD_NUMBER }}/\${{ env.BROWSER_SHARD_COUNT }}";
  assert.ok(work.includes(`BROWSER_SHARD: ${shard}\n`));
  assert.ok(work.includes(`--shard=${shard}\n`));
  for (const { shards } of REQUIRED.filter((entry) => entry.shards)) {
    const ids = [...jobs.keys()].filter((job) =>
      job.startsWith(`browser-${shards}-shard-`),
    );
    assert.equal(ids.length, SHARDS[shards!]);
    for (const [index, id] of ids.entries()) {
      const env = `      BROWSER_PROJECT: ${shards}\n      BROWSER_SHARD_NUMBER: "${index + 1}"\n      BROWSER_SHARD_COUNT: "${SHARDS[shards!]}"\n`;
      assert.ok(jobs.get(id)!.includes(env), `${id} 의 폭과 번호, 나눈 수`);
    }
  }
});

test("웹 검사는 quality와 설치를 공유하되 변경 여부와 실제 단계 결과로 판정한다", () => {
  const jobs = workflowJobs();
  const quality = jobs.get("quality")!;
  assert.equal(jobs.has("web-build"), false);
  // 웹 검사를 고르지 않았으면 결과가 비어 건너뜀으로 판정한다.
  assert.match(
    quality,
    /web-result: \$\{\{ steps\.checks\.outputs\.web \|\| 'skipped' \}\}/,
  );
  assert.match(
    quality,
    /run: cd web && pnpm install --frozen-lockfile\n {8}id: install/,
  );
  const web = checksFor({ RUN_WEB: "true" }).find(
    ({ name }) => name === WEB_CHECK,
  )!;
  for (const command of ["pnpm test:node", "pnpm typecheck"])
    assert.ok(web.commands.some(({ args }) => args.join(" ") === command));
  const shared = quality
    .split(/^ {6}- /m)
    .filter((step) =>
      /uses: pnpm\/action-setup|run: cd web && pnpm install/.test(step),
    );
  assert.equal(shared.length, 2);
  for (const step of shared)
    assert.match(
      step,
      /if: needs.changes.outputs.quality == 'true' \|\| needs.changes.outputs.web == 'true'/,
    );
  const verdictName =
    REQUIRED.find((entry) => entry.name === "web")?.name ??
    assert.fail("web 판정이 없다");
  for (const changes of ["success", "failure", "cancelled", "skipped"]) {
    for (const quality of ["success", "failure", "cancelled", "skipped"]) {
      for (const run of ["true", "false"]) {
        for (const result of [
          "success",
          "failure",
          "cancelled",
          "skipped",
          "",
        ]) {
          const needs = {
            changes: { result: changes, outputs: { web: run } },
            quality: { result: quality, outputs: { "web-result": result } },
          };
          const actual = judge(needs).find(
            (verdict) => verdict.name === verdictName,
          )!.pass;
          assert.equal(
            actual,
            changes === "success" &&
              quality === "success" &&
              ((run === "true" && result === "success") ||
                (run === "false" && result === "skipped")),
          );
        }
      }
    }
  }
});

test("웹 빌드는 같은 입력의 캐시를 쓰고 캐시가 비면 각 검사에서 직접 빌드한다", () => {
  const jobs = workflowJobs();
  const changes = jobs.get("changes")!;
  const quality = jobs.get("quality")!;
  const browser = workflowJobs("ci-browser.yml").get(BROWSER_SHARDS[0])!;
  assert.match(
    jobs.get("browser")!,
    /with:\n +web-build-key: \$\{\{ needs\.changes\.outputs\.web-build-key \}\}/,
  );
  assert.match(
    changes,
    /git ls-tree -r -z HEAD -- .tool-versions contracts web/,
  );
  assert.match(browser, /^ {4}needs: browser-backend$/m);
  for (const [work, key] of [
    [quality, "needs.changes.outputs.web-build-key"],
    [browser, "inputs.web-build-key"],
  ]) {
    assert.match(work, /uses: actions\/cache\/restore@/);
    assert.match(work, /path: web\/\.next\/standalone\n +key: /);
    assert.ok(work.includes(`key: \${{ ${key} }}\n`), key);
  }
  assert.match(
    browser,
    /BROWSER_REUSE_SHARD_BUILD: \$\{\{ steps\.web-build\.outputs\.cache-hit == 'true' && '1' \|\| '0' \}\}/,
  );
  assert.doesNotMatch(browser, /uses: actions\/cache\/save@/);
  assert.ok(
    quality.includes(
      "WEB_BUILD_CACHED: ${{ steps.web-build.outputs.cache-hit }}\n",
    ),
  );
  assert.match(
    quality,
    /steps\.checks\.outputs\.web == 'success' && steps\.web-build\.outputs\.cache-hit != 'true'\n +&& github\.event_name != 'push' && github\.ref == 'refs\/heads\/main'\n +uses: actions\/cache\/save@/,
  );
});

test("Draft 실행은 전체 검사 라벨이 있어도 필수 체크 required 를 만들지 않고, 판정 값이 없거나 Ready 면 required 이름으로 판정한다", () => {
  const body = workflowJobs().get("required")!;
  const expression =
    /^ {4}name: \$\{\{ (.+) \}\}$/m.exec(body)?.[1] ??
    assert.fail("required 의 이름 식이 없다");
  // GitHub 식의 needs.*.result 를 쓰면 이 테스트의 배열로 바꿔 계산한다.
  const nameFor = (draft?: string, ...results: string[]) =>
    new Function(
      "needs",
      "results",
      "contains",
      `return ${expression.replaceAll("needs.*.result", "results")};`,
    )(
      { changes: { outputs: { draft } } },
      results,
      (list: string[], item: string) => list.includes(item),
    );
  assert.equal(nameFor("false"), "required");
  assert.equal(nameFor(""), "required");
  assert.equal(nameFor(undefined), "required");
  // 성공이나 건너뜀으로 required 를 내면 Ready 직후 새 실행이 생기기 전에 머지될 수 있다.
  assert.equal(nameFor("true"), "draft-checks");
  assert.equal(nameFor("true", "cancelled"), "draft-checks");
  // GitHub 은 시간을 넘긴 job 도 cancelled 로 낸다. 이름을 바꾸면 같은 커밋의 앞선 required 성공이 그대로 남아 머지된다.
  for (const result of ["success", "failure", "skipped", "cancelled"])
    assert.equal(nameFor("false", "success", result), "required", result);
  assert.equal(nameFor(undefined, "cancelled"), "required");
  // 취소된 실행에서도 돌아야 이름 식이 풀리지 않은 체크가 남지 않고 required 가 실패로 끝난다.
  assert.match(
    body,
    /^ {4}if: \$\{\{ always\(\) && github\.event_name != 'push' && needs\.changes\.outputs\.already-passed != 'true' \}\}$/m,
  );
});

test("브랜치 보호의 나머지 필수 검사 이름은 식을 풀지 않아도 CI 에 한 번씩 나온다", () => {
  const names = [...workflowJobs().values()].map(
    (body) => /^ {4}name: (.+)$/m.exec(body)?.[1],
  );
  // 브랜치 보호의 필수 검사 목록을 바꾸면 이 목록도 바꾼다.
  for (const name of ["quality", "public-safe"]) {
    assert.equal(
      names.filter((candidate) => candidate === name).length,
      1,
      name,
    );
  }
});

test("Ready PR 만 관련 브라우저 테스트를 고르고, 전체 검사 라벨이 있으면 고르지 않으며, 못 고른 화면 파일이 있으면 실패한다", () => {
  const jobs = workflowJobs();
  const changes = jobs.get("changes")!;
  const condition = /id: related\n +if: >-\n +(.+)\n +(.+)\n/.exec(changes);
  assert.equal(
    `${condition?.[1]} ${condition?.[2]}`,
    "github.event_name == 'pull_request' && steps.paths.outputs.light != 'true' && steps.pr-label.outputs.full != 'true'",
  );
  // PR 밖의 실행에서도 판정 값이 비지 않아야 required 가 건너뜀을 통과로 본다.
  assert.ok(
    changes.includes(
      "browser-related: ${{ steps.related.outputs.run || 'false' }}",
    ),
  );
  const body = jobs.get("browser-related")!;
  const guard = /run: \|\n((?: {10}.*\n)+)/.exec(body)![1];
  const status = (missed: string) =>
    spawnSync("bash", ["-e", "-c", guard], {
      env: { ...process.env, MISSED: missed },
      encoding: "utf8",
    });
  assert.equal(status("").status, 0);
  const failed = status("web/src/lib/alone.ts");
  assert.equal(failed.status, 1);
  assert.match(failed.stdout, /alone\.ts.*검사:전체/);
  // 고른 목록이 비었는데 Playwright 를 부르면 모든 spec 이 돈다.
  assert.match(
    body,
    /\[ "\$\{#specs\[@\]\}" -gt 0 \]\n +pnpm test:browser "\$\{specs\[@\]\}"/,
  );
});

test("서버 없는 브라우저 spec 은 자기 판정 값으로 돌고 Control Plane 없이 test:browser:pure 만 부른다", () => {
  const jobs = workflowJobs();
  assert.match(
    jobs.get("changes") ?? "",
    /browser-pure: \$\{\{ steps\.paths\.outputs\.browser-pure \}\}/,
  );
  const body = jobs.get(PURE_OUTPUT) ?? assert.fail("browser-pure job 이 없다");
  assert.match(
    body,
    /^ {4}needs: changes\n {4}if: needs\.changes\.outputs\.browser-pure == 'true'\n/m,
  );
  assert.match(body, /run: pnpm test:browser:pure/);
  assert.doesNotMatch(body, /setup-java|setup-gradle|test:browser(?!:pure)/);
});

test("서버 없는 브라우저 spec 의 실패도 보고서와 결과를 넘겨 정기 실행의 실패 이슈로 모은다", () => {
  const jobs = workflowJobs();
  const pure = jobs.get(PURE_OUTPUT)!;
  // 실패 이슈는 이름이 browser-report-*-attempt-<시도> 인 산출물만 받아 browser-report-pure.json 을 읽는다.
  assert.match(pure, /run: pnpm test:browser:pure --reporter=list,json\n/);
  assert.match(
    pure,
    /if: always\(\)\n +uses: actions\/upload-artifact@.+\n +with:\n +name: browser-report-pure-attempt-\$\{\{ github\.run_attempt \}\}\n +path: .+\/browser-report-pure\.json\n/,
  );
  assert.ok(
    jobs
      .get("browser")!
      .includes("      pure-result: ${{ needs.browser-pure.result }}\n"),
  );
  const called = workflowJobs("ci-browser.yml");
  const failures = called.get("browser-failures")!;
  // shard 가 모두 통과하고 browser-pure 만 실패해도 이슈를 연다.
  for (const result of ["failure", "cancelled"])
    assert.ok(failures.includes(`inputs.pure-result == '${result}'`), result);
  assert.deepEqual(
    /^ {4}needs: \[(.+)\]$/m.exec(failures)?.[1].split(", "),
    BROWSER_SHARDS,
  );
});

test("서버 없는 브라우저 spec 이 실패했을 때만 설정의 결과 폴더에서 trace 와 화면 사진을 올린다", () => {
  const pure = workflowJobs().get(PURE_OUTPUT)!;
  const upload =
    /\n {8}if: (.+)\n {8}uses: actions\/upload-artifact@.+\n {8}with:\n {10}name: browser-results-pure-attempt-\$\{\{ github\.run_attempt \}\}\n(?: {10}#.+\n)? {10}path: \/tmp\/(.+)\*\n/.exec(
      pure,
    ) ?? assert.fail("실패한 결과를 올리는 단계가 없다");
  assert.equal(upload[1], "failure()");
  const config = readFileSync(
    "web/test/browser/playwright.pure.config.ts",
    "utf8",
  );
  // 폴더 이름이 설정과 어긋나면 올릴 것이 없어도 CI 가 조용히 지나간다.
  assert.ok(config.includes(`\`${upload[2]}\${process.pid}\``), upload[2]);
  assert.match(config, /trace: "retain-on-failure"/);
  assert.match(config, /screenshot: "only-on-failure"/);
  assert.match(config, /retries: 0/);
  // 공개 산출물이다. job 에 비밀값을 넘기지 않는다.
  assert.doesNotMatch(pure, /secrets\./);
});

test("bun-audit 은 정기 실행과 수동 실행에서만 돌고, bun.lock 이 있는 패키지마다 high 이상을 실패로 본다", () => {
  const audit =
    workflowJobs("bun-audit.yml").get("bun-audit") ??
    assert.fail("bun-audit job 이 없다");
  const text = readFileSync(".github/workflows/bun-audit.yml", "utf8");
  assert.match(
    text,
    /^on:\n {2}workflow_dispatch:\n {2}schedule:\n {4}- cron: .+\n\n/m,
  );
  assert.match(audit, /bun-version-file: \.tool-versions/);
  assert.match(audit, /git ls-files '\*bun\.lock'/);
  assert.match(audit, /bun audit --audit-level=high/);
});

test("job 이 부르는 스크립트는 그 job 을 돌리는 규칙에 있다", () => {
  const jobs = workflowJobs();
  const owners = [
    // 서버 없는 브라우저 spec 은 browser 의 경로 규칙을 쓴다.
    ...REQUIRED.filter(({ works }) => !works.includes("quality")).flatMap(
      ({ flag, works }) =>
        flag
          ? works.map((work) => [flag === PURE_OUTPUT ? "browser" : flag, work])
          : [],
    ),
    ["quality", "quality"],
  ];
  for (const [flag, work] of owners) {
    const body = CALLED.includes(work)
      ? readFileSync(`.github/workflows/ci-${work}.yml`, "utf8")
      : (jobs.get(work) ?? "");
    for (const [file] of body.matchAll(/scripts\/[\w./-]+\.(?:mjs|sh)/g)) {
      assert.ok(
        jobsFor(file).includes(flag),
        `${work} 가 부르는 ${file} 이 ${flag} 를 돌리지 않는다`,
      );
    }
  }
});

test("main push 는 가벼운 검사만 돌고 전체 검사는 정기 실행과 수동 실행이 돈다", () => {
  const ci = readFileSync(".github/workflows/ci.yml", "utf8");
  const triggers = /^on:\n([\s\S]*?)\n\npermissions:/m.exec(ci)?.[1] ?? "";
  for (const trigger of [
    "pull_request:",
    "push:",
    "workflow_dispatch:",
    "schedule:",
  ])
    assert.match(triggers, new RegExp(`^  ${trigger}`, "m"), trigger);
  // 정기 실행은 매시간 돈다. 느린 검사가 PR 과 main push 에서 빠져, 머지된 회귀는 이 실행이 잡는다.
  assert.match(triggers, /cron: '\d+ \* \* \* \*'/);
  // push 에서 생략된 browser 로 실패 이슈를 열지 않는다. 정기 실행과 수동 실행의 main 실패만 이슈로 모은다.
  const failures = workflowJobs("ci-browser.yml").get("browser-failures") ?? "";
  assert.doesNotMatch(failures, /github\.event_name == 'push'/);
  assert.match(failures, /github\.event_name == 'schedule'/);
  assert.match(failures, /github\.event_name == 'workflow_dispatch'/);
});

// 저장하는 job 이 라이브러리를 모두 받아 두지 않으면, 의존성을 올린 뒤 PR job 마다 빠진 것을 새로 받다 Maven Central 의 429 로 막힌다.
test("main 의 Gradle 캐시를 저장하는 job 은 저장 전에 서버 job 이 쓰는 라이브러리를 모두 받는다", () => {
  const jobs = new Map([
    ...workflowJobs(),
    ...CALLED.flatMap((id) => [...workflowJobs(`ci-${id}.yml`)]),
  ]);
  // 첫 backend job 이 setup-gradle 단계를 갖고 나머지 backend job 이 그 단계를 함께 쓴다.
  const savers = [...jobs].filter(
    ([, body]) =>
      body.includes("gradle/actions/setup-gradle@") &&
      !/cache-read-only: true/.test(body),
  );
  assert.ok(savers.length > 0, "Gradle 캐시를 저장하는 job 이 없다");
  for (const [id, body] of savers) {
    const step =
      /- name: main 캐시에 담을 라이브러리 받기\n([\s\S]*?)(?=\n {6}(?:- |#))/.exec(
        body,
      )?.[1] ?? assert.fail(`${id} 가 라이브러리를 받지 않고 캐시를 저장한다`);
    assert.match(step, /if: github\.ref == 'refs\/heads\/main'/, id);
    assert.match(step, /run: \.\/gradlew resolveCiDependencies/, id);
    assert.doesNotMatch(step, /continue-on-error/, id);
    assert.ok(
      body.indexOf("setup-gradle@") < body.indexOf(step),
      `${id} 는 캐시를 읽은 뒤에 받아야 한다`,
    );
  }
  // 저장하는 backend job 의 조건과 받는 단계의 조건이 같은 값을 본다.
  const backend = jobs.get("backend-common-chat") ?? "";
  assert.equal(
    [...backend.matchAll(/env\.BACKEND_SAVE_CACHE [!=]= 'true'/g)].length,
    2,
  );
});

// 실패한 Gradle 빌드가 하나라도 있으면 setup-gradle 이 저장 전 청소를 건너뛰어 쓰지 않는 빌드 결과가 push 마다 쌓인다.
test("일부러 실패하는 포맷 회귀 테스트의 Gradle 결과는 캐시 청소 판단에 넣지 않는다", () => {
  // 다른 검사까지 빼면 실제 빌드가 실패해도 청소가 돌아 라이브러리 캐시가 빠진 채 저장될 수 있다.
  const skipping = checksFor({ RUN_QUALITY: "true", RUN_WEB: "true" }).filter(
    ({ commands }) =>
      commands.some(({ env }) => env?.GRADLE_ACTIONS_SKIP_BUILD_RESULT_CAPTURE),
  );
  assert.deepEqual(
    skipping.map(({ commands }) => commands[0].args),
    [["node", "test/spotless-jdt.test.ts"]],
  );
  assert.doesNotMatch(
    readFileSync(".github/workflows/ci.yml", "utf8"),
    /GRADLE_ACTIONS_SKIP_BUILD_RESULT_CAPTURE/,
  );
  for (const file of [
    "ci.yml",
    "ci-backend.yml",
    "ci-browser.yml",
    "ci-e2e.yml",
  ])
    assert.doesNotMatch(
      readFileSync(`.github/workflows/${file}`, "utf8"),
      /^ +cache-cleanup:/m,
      file,
    );
});

test("정기와 수동 실행의 main E2E 실패만 이슈로 모으고, 실패한 시나리오 이름을 올린다", () => {
  const jobs = workflowJobs("ci-e2e.yml");
  const failures =
    jobs.get("e2e-failures") ?? assert.fail("e2e-failures job 이 없다");
  // push 에서는 e2e 를 돌리지 않고, 취소된 실행은 테스트 실패가 아니다.
  assert.doesNotMatch(failures, /github\.event_name == 'push'/);
  assert.doesNotMatch(failures, /github\.event_name == 'pull_request'/);
  assert.match(failures, /github\.event_name == 'schedule'/);
  assert.match(failures, /github\.event_name == 'workflow_dispatch'/);
  assert.match(failures, /github\.ref == 'refs\/heads\/main'/);
  assert.match(failures, /needs: e2e-tests\n/);
  assert.match(failures, /needs\.e2e-tests\.result == 'failure'/);
  assert.match(failures, /issues: write/);
  assert.match(
    failures,
    /run: node scripts\/ci\/browser\/e2e-ci\.mjs issues "\$RUNNER_TEMP\/e2e-failure"/,
  );
  assert.match(
    failures,
    /pattern: e2e-failure-attempt-\$\{\{ github\.run_attempt \}\}/,
  );
  // e2e-tests 는 종료 코드를 잃지 않고 출력을 남기며, 실패한 줄 하나만 올린다.
  const tests = jobs.get("e2e-tests") ?? assert.fail("e2e-tests job 이 없다");
  assert.match(
    tests,
    /set -o pipefail\n\s+node test\/e2e\/run\.ts 2>&1 \| tee "\$RUNNER_TEMP\/e2e\.log"/,
  );
  assert.match(tests, /grep -m1 '\^실패: ' "\$RUNNER_TEMP\/e2e\.log"/);
  assert.match(
    tests,
    /name: e2e-failure-attempt-\$\{\{ github\.run_attempt \}\}/,
  );
});

test("PR 은 경로와 상관없이 라벨이 없으면 브라우저 shard 와 E2E 를 돌리지 않는다", () => {
  for (const file of [
    "backend/src/main/java/com/bifos/assistant/context/application/ContextAssembler.java",
    "backend/src/main/java/com/bifos/assistant/agent/domain/AgentToolPolicy.java",
    "test/e2e/fake-hermes/scenario-fixtures.ts",
    "web/src/app/page.tsx",
  ]) {
    const judged = withoutSlow(classify([file]), false);
    for (const job of SLOW_JOBS)
      assert.equal(judged[job].run, false, `${file} ${job}`);
  }
});

test("정기 실행의 실패 이슈는 루프가 찾을 수 있게 라벨 이름을 고정한다", () => {
  // 상주 루프와 사람이 열린 이슈를 라벨로 찾는다. 이름을 바꾸면 기존 이슈의 재발 댓글도 끊긴다.
  assert.equal(BROWSER_ISSUE_LABEL, "브라우저 실패");
  assert.equal(E2E_ISSUE_LABEL, "E2E 실패");
});
