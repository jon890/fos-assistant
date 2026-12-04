import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import { mkdtempSync, mkdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";
import { REQUIRED, SHARDS, judge } from "./ci-required.ts";
import { BROWSER_SCOPE, FULL_LABEL, JOBS, PURE_OUTPUT, SLOW_JOBS, classify, gate, jobsFor, mainBrowser, outsidePr, removesRoute, slowJobsToKeep, touchesGuide, touchesToolsets, withoutSlow } from "./ci-paths.mjs";

const running = (files: string[]) => JOBS.filter((job) => classify(files)[job].run);

test("문서와 계획서만 바꾸면 무거운 job 을 모두 건너뛴다", () => {
  const docs = [
    "docs/adr/INDEX.md", "docs/features/connectors/connector/README.md", "tasks/plan1/phase-01.md",
    "docs/features/chat/chat/spec.md", "docs/features/chat/chat/design.md", "docs/features/chat/chat/tasks/plan1/phase-01.md", "docs/features/chat/chat/tasks/plan1/index.json", ".claude/skills/other/SKILL.md",
    "AGENTS.md", "README.ko.md", "backend/docs/data-schema.md", "backend/AGENTS.md", "web/docs/code-architecture.md",
    "web/AGENTS.md", ".github/workflows/code-review-prompt.txt", ".github/workflows/pr-size.yml", "scripts/pr/pr-size.mjs",
    "scripts/dev/check-local.ts", "test/repo/doc-files.test.ts",
  ];
  assert.deepEqual(running(docs), []);
});

test("운영 평가의 단위 테스트는 폴더 깊이와 상관없이 무거운 job 을 돌리지 않고 평가 스크립트는 모두 돌린다", () => {
  assert.deepEqual(
    running([
      "test/model-eval/blog/blog-photo-eval-score.test.ts",
      "test/model-eval/blog/blog-photo-eval-data.test.ts",
      "test/model-eval/blog/nested/deep.test.ts",
    ]),
    [],
  );
  assert.deepEqual(running(["test/model-eval/blog/run.ts"]), JOBS);
  assert.deepEqual(running(["test/model-eval/control-plane.ts"]), JOBS);
});

test("main 에서만 도는 이미지 게시 workflow 와 묶음 조립은 무거운 job 을 돌리지 않는다", () => {
  assert.deepEqual(running([".github/workflows/publish-images.yml", "scripts/ci/release-bundle.ts", "scripts/ci/release-bundle.Dockerfile"]), []);
  // 묶음에 들어가는 대시보드 plugin 묶음 빌더는 여전히 hermes 검사의 입력이다.
  assert.ok(running(["hermes/bundle.sh"]).includes("hermes"));
});

test("플러그인 README 는 존재 여부를 확인하는 hermes 검사만 돌린다", () => {
  assert.deepEqual(running(["connectors/naver-blog/README.md"]), ["hermes"]);
  assert.deepEqual(running([".github/CODEOWNERS"]), ["hermes"]);
});

test("모듈 코드는 그 모듈과 그것을 띄우는 job 을 돌린다", () => {
  assert.deepEqual(running(["backend/src/main/java/A.java"]), ["backend", "browser", "e2e", "quality"]);
  assert.deepEqual(running(["web/src/app/page.tsx"]), ["web", "browser", "e2e", "quality"]);
  assert.deepEqual(running(["connectors/career/plugin/src/github.ts"]), ["hermes"]);
  assert.deepEqual(running(["connectors/career/scripts/plugin-local/main.ts"]), ["hermes"]);
  assert.deepEqual(running(["connectors/career/scripts/agent-usage/agent_usage.py"]), ["hermes"]);
  assert.deepEqual(running(["connectors/gmail/server.py"]), ["backend", "e2e", "hermes", "quality"]);
  assert.deepEqual(running(["connectors/gmail/skills/gmail/SKILL.md"]), ["backend", "e2e", "hermes", "quality"]);
  assert.deepEqual(running(["connectors/package.ts"]), ["backend", "e2e", "hermes", "quality"]);
  assert.deepEqual(running(["connectors/Dockerfile"]), ["backend", "e2e", "hermes", "quality"]);
  assert.deepEqual(running(["connectors/career/plugin/agent-skills/career/SKILL.md"]), ["hermes"]);
  assert.deepEqual(running(["hermes/docs/contract/INDEX.md"]), ["hermes"]);
  assert.deepEqual(running(["hermes/docs/contract/runs-api.md"]), ["hermes"]);
  assert.deepEqual(running(["web/test/node/a.test.ts"]), ["web"]);
  assert.deepEqual(running(["web/test/unit/a.test.ts"]), ["web"]);
  assert.deepEqual(running(["web/test/screenshots/tour.shots.ts"]), ["browser"]);
  assert.deepEqual(running(["web/test/browser/chat.spec.ts"]), ["browser"]);
  assert.deepEqual(running(["test/e2e/run.ts"]), ["backend", "browser", "e2e", "hermes"]);
});

test("브라우저는 backend 테스트와 플러그인 catalog 만 바꾸면 건너뛴다", () => {
  assert.deepEqual(running(["backend/src/test/java/A.java"]), ["backend", "e2e", "hermes", "quality"]);
  assert.deepEqual(running(["test/resources/connector-argument-catalog.json"]), ["backend", "hermes"]);
  assert.deepEqual(running(["test/resources/connector-argument-masked-catalog.json"]), ["backend", "hermes"]);
});

test("브라우저 서버가 쓰는 테스트 지원 API 와 리소스는 브라우저 검사도 돌린다", () => {
  for (const file of [
    "backend/src/test/java/com/bifos/assistant/testsupport/NowTestSupportController.java",
    "backend/src/test/resources/pricing/models-dev-sample.json",
  ]) assert.deepEqual(running([file]), ["backend", "browser", "e2e", "hermes", "quality"], file);
});

test("플러그인 카드가 읽는 manifest 와 아이콘 변경도 브라우저 검사를 돌린다", () => {
  for (const file of ["connectors/gmail/assistant.json", "connectors/naver-blog/icon.svg"]) {
    assert.deepEqual(running([file]), ["backend", "browser", "e2e", "hermes", "quality"], file);
  }
});

test("모듈 안의 설정과 의존 목록도 모듈 코드로 본다", () => {
  for (const file of ["web/package.json", "web/pnpm-lock.yaml", "web/Dockerfile", "backend/build.gradle.kts", "connectors/naver-blog/bun.lock"]) {
    assert.ok(running([file]).length >= 4, file);
  }
});

test("job 이 부르는 스크립트는 그 job 을 돌린다", () => {
  assert.deepEqual(jobsFor("scripts/checks/check-mysql-migration.ts"), ["backend"]);
  assert.deepEqual(jobsFor("scripts/ci/check-connector-package.ts"), ["hermes"]);
  assert.deepEqual(jobsFor("scripts/ci/check-connector-bundle-servers.ts"), ["hermes"]);
  assert.deepEqual(jobsFor("scripts/checks/quality.ts"), ["quality"]);
  assert.deepEqual(jobsFor("scripts/ci/browser-ci.mjs"), ["browser"]);
  assert.deepEqual(jobsFor("scripts/ci/e2e-ci.mjs"), ["e2e"]);
  assert.deepEqual(jobsFor("scripts/checks/new-check.sh"), JOBS);
  assert.deepEqual(jobsFor("scripts/checks/new-check.ts"), JOBS);
});

test("판정 규칙과 workflow 를 바꾸거나 규칙에 없는 파일이면 모두 돌린다", () => {
  for (const file of [
    ".github/workflows/ci.yml", "scripts/ci/ci-paths.mjs", ".github/actions/setup/action.yml", "scripts/new-script.sh",
    "test/support/pick-port.ts", "test/fixtures/a.json", "test/resources/a.json",
    "test/package.json", "package.json", "new-dir/a.ts", "new-input.md", "new-dir/runtime.md",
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
        const expected = changes === "success" && ((run === "true" && result === "success") || (run === "false" && result === "skipped"));
        assert.equal(gate({ changes, run, result }).pass, expected, JSON.stringify({ changes, run, result }));
      }
    }
  }
});

test("changes 명령은 PR 밖에서 전체를 고르고, PR 은 merge 부모 기준으로 삭제와 이름 변경을 본다", () => {
  const dir = mkdtempSync(join(tmpdir(), "ci-path-filter-"));
  const script = fileURLToPath(new URL("./ci-paths.mjs", import.meta.url));
  const output = join(dir, "output");
  const summary = join(dir, "summary");
  const run = (event: string, fullLabel = "false", scope = "") => {
    writeFileSync(output, "");
    writeFileSync(summary, "");
    return spawnSync(process.execPath, [script, "changes"], {
      cwd: dir, encoding: "utf8",
      env: { ...process.env, GITHUB_EVENT_NAME: event, GITHUB_OUTPUT: output, GITHUB_STEP_SUMMARY: summary, FULL_LABEL: fullLabel, CI_SCOPE: scope },
    });
  };
  const selected = () => Object.fromEntries(readFileSync(output, "utf8").trim().split("\n").map((line) => line.split("=")));
  const git = (...args: string[]) => execFileSync("git", args, { cwd: dir, encoding: "utf8", stdio: ["ignore", "pipe", "pipe"] });
  const commit = (message: string) => {
    git("add", ".");
    git("-c", "user.name=CI test", "-c", "user.email=ci@example.invalid", "-c", "commit.gpgsign=false", "commit", "-m", message);
  };
  try {
    assert.equal(run("push").status, 0, "push");
    assert.deepEqual(selected(), {
      backend: "false", web: "true", browser: "false", e2e: "false", hermes: "false", quality: "true", [PURE_OUTPUT]: "false",
    });
    for (const [event, scope] of [["schedule", ""], ["workflow_dispatch", ""], ["workflow_dispatch", "all"]]) {
      assert.equal(run(event, "false", scope).status, 0, event);
      assert.deepEqual(selected(), Object.fromEntries([...JOBS, PURE_OUTPUT].map((job) => [job, "true"])));
    }
    // 브라우저 범위 수동 실행은 브라우저 shard 와 서버 없는 브라우저 spec 만 돈다.
    assert.equal(run("workflow_dispatch", "false", BROWSER_SCOPE).status, 0);
    assert.deepEqual(selected(), {
      backend: "false", web: "false", browser: "true", e2e: "false", hermes: "false", quality: "false", [PURE_OUTPUT]: "true",
    });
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
    git("-c", "user.name=CI test", "-c", "user.email=ci@example.invalid", "-c", "commit.gpgsign=false", "merge", "--no-ff", "pr", "-m", "merge");
    const valid = run("pull_request");
    assert.equal(valid.status, 0, valid.stderr);
    // PR 은 브라우저 shard 와 E2E 를 정기 실행으로 미루고, 서버 없는 브라우저 spec 은 경로 판정대로 돌린다.
    assert.deepEqual(selected(), {
      backend: "true", web: "false", browser: "false", e2e: "false", hermes: "false", quality: "true", [PURE_OUTPUT]: "true",
    });
    assert.match(readFileSync(summary, "utf8"), /backend\/A.java/);
    // 전체 검사 라벨이 붙으면 경로 판정대로 브라우저와 E2E 도 돈다.
    const full = run("pull_request", "true");
    assert.equal(full.status, 0, full.stderr);
    assert.deepEqual(selected(), {
      backend: "true", web: "false", browser: "true", e2e: "true", hermes: "false", quality: "true", [PURE_OUTPUT]: "true",
    });
    // 컨트롤러를 지운 PR 은 라벨이 없어도 브라우저와 E2E 를 돌린다. 이름만 바꿔도 옛 경로가 지워진 것이고, 수정만 하면 건너뛴다.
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
      git("-c", "user.name=CI test", "-c", "user.email=ci@example.invalid", "-c", "commit.gpgsign=false", "merge", "--no-ff", `${name}-pr`, "-m", `merge ${name}`);
      assert.equal(run("pull_request").status, 0, name);
      return selected();
    };
    const deleted = scenario("delete", () => git("rm", controller));
    assert.equal(deleted.browser, "true");
    assert.equal(deleted.e2e, "true");
    const renamed = scenario("rename", () => git("mv", controller, `${dirName}/BarController.java`));
    assert.equal(renamed.browser, "true");
    assert.equal(renamed.e2e, "true");
    const edited = scenario("edit", () => writeFileSync(join(dir, controller), "edited\n"));
    assert.equal(edited.browser, "false");
    assert.equal(edited.e2e, "false");
    assert.equal(edited[PURE_OUTPUT], "true");

    // 모델 지시문을 만드는 파일은 수정만 해도 라벨 없이 E2E 를 돌린다. 브라우저는 읽지 않으므로 건너뛴다.
    const assembler = "backend/src/main/java/com/bifos/assistant/context/application/ContextAssembler.java";
    const fixtures = "test/e2e/fake-hermes/scenario-fixtures.ts";
    git("checkout", "-b", "guide-base", "main");
    for (const file of [assembler, fixtures]) {
      mkdirSync(join(dir, file, ".."), { recursive: true });
      writeFileSync(join(dir, file), "synthetic\n");
    }
    commit("guide files added");
    for (const file of [assembler, fixtures]) {
      const guide = scenario(`guide-${file.split("/").at(-1)}`, () => writeFileSync(join(dir, file), "edited\n"), "guide-base");
      assert.equal(guide.e2e, "true", file);
      assert.equal(guide.browser, "false", file);
    }
  } finally {
    rmSync(dir, { recursive: true, force: true });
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

test("모델 지시문을 만드는 파일을 바꾸면 E2E 만 라벨 없이 돌린다", () => {
  const guide = [
    "backend/src/main/java/com/bifos/assistant/context/application/ContextAssembler.java",
    "backend/src/main/java/com/bifos/assistant/context/application/AnswerFormatInstructions.java",
    "backend/src/main/java/com/bifos/assistant/context/application/VerifyBeforeAnswerInstructions.java",
    "test/e2e/fake-hermes/scenario-fixtures.ts",
  ];
  for (const file of guide) {
    assert.equal(touchesGuide([file]), true, file);
    assert.equal(touchesGuide(["docs/prd.md", file]), true, file);
    const kept = withoutSlow(classify([file]), false, ["e2e"]);
    assert.equal(kept.e2e.run, true, file);
    assert.equal(kept.browser.run, false, file);
    assert.match(kept.browser.because ?? "", new RegExp(FULL_LABEL), file);
  }
  // 같은 폴더의 다른 파일과 이름이 비슷한 테스트는 지침 파일이 아니다.
  for (const file of [
    "backend/src/main/java/com/bifos/assistant/context/application/ContextSelection.java",
    "backend/src/test/java/com/bifos/assistant/context/application/ContextAssemblerTest.java",
    "test/e2e/fake-hermes/other.ts", "docs/features/memory/memory/README.md",
  ]) assert.equal(touchesGuide([file]), false, file);
  assert.equal(touchesGuide([]), false);
  // keep 에 없는 느린 job 은 그대로 건너뛰고, 판정에서 돌지 않는 job 은 keep 에 들어도 돌지 않는다.
  assert.equal(withoutSlow(classify(["web/src/app.tsx"]), false, ["e2e"]).browser.run, false);
  assert.equal(withoutSlow(classify(["docs/prd.md"]), false, ["e2e"]).e2e.run, false);
});

test("Hermes toolset 목록을 정하거나 받는 파일을 바꾸면 E2E 와 브라우저를 라벨 없이 돌린다", () => {
  const toolset = [
    "backend/src/main/java/com/bifos/assistant/agent/domain/AgentToolPolicy.java",
    "backend/src/main/java/com/bifos/assistant/agent/application/AgentToolService.java",
    "backend/src/main/java/com/bifos/assistant/agent/application/AgentDefaultToolsets.java",
    "backend/src/main/java/com/bifos/assistant/hermes/infra/HttpHermesToolsetClient.java",
    "test/e2e/fake-hermes/dashboard.ts",
    "test/e2e/fake-hermes/runtime-fixtures.ts",
  ];
  for (const file of toolset) {
    assert.equal(touchesToolsets([file]), true, file);
    assert.deepEqual(slowJobsToKeep(["docs/prd.md", file]).sort(), [...SLOW_JOBS].sort(), file);
    const kept = withoutSlow(classify([file]), false, slowJobsToKeep([file]));
    assert.equal(kept.e2e.run, true, file);
    assert.equal(kept.browser.run, true, file);
  }
  // 같은 패키지의 다른 클래스와 테스트, 다른 가짜 Hermes 파일은 대상이 아니다.
  for (const file of [
    "backend/src/main/java/com/bifos/assistant/agent/application/AgentService.java",
    "backend/src/test/java/com/bifos/assistant/agent/AgentToolPolicyTest.java",
    "test/e2e/fake-hermes/connectors.ts", "hermes/plugins/dashboard-profile-api/toolconfig.py",
  ]) assert.equal(touchesToolsets([file]), false, file);
  // 지시문 파일만 바꾸면 E2E 만, 둘 다 아니면 아무것도 남기지 않는다.
  assert.deepEqual(slowJobsToKeep(["test/e2e/fake-hermes/scenario-fixtures.ts"]), ["e2e"]);
  assert.deepEqual(slowJobsToKeep(["web/src/app.tsx"]), []);
});

test("API 컨트롤러와 웹 경로 파일을 지우면 경로 삭제로 본다", () => {
  for (const file of [
    "backend/src/main/java/com/bifos/assistant/admin/agent/presentation/AgentAdminController.java",
    "backend/src/main/java/com/bifos/assistant/x/presentation/sub/FooController.java",
    "web/src/app/api/chat/route.ts", "web/src/app/now/page.tsx", "web/src/app/page.tsx", "web/src/components/Card.tsx",
  ]) assert.equal(removesRoute([file]), true, file);
  for (const file of [
    "backend/src/main/java/com/bifos/assistant/x/application/FooService.java",
    "backend/src/test/java/com/bifos/assistant/x/presentation/FooController.java",
    "web/src/lib/a.ts", "web/src/app/layout.tsx", "docs/prd.md",
  ]) assert.equal(removesRoute([file]), false, file);
  assert.equal(removesRoute([]), false);
});

test("workflow 는 전체 검사 라벨을 판정에 넘기고, 다른 라벨이 CI 를 다시 돌리지 않게 labeled 를 받지 않는다", () => {
  const text = readFileSync(".github/workflows/ci.yml", "utf8");
  assert.match(text, /types: \[opened, synchronize, reopened\]/);
  assert.ok(text.includes(`FULL_LABEL: \${{ contains(github.event.pull_request.labels.*.name, '${FULL_LABEL}') }}`));
});

// ci.yml 을 job 단위 본문으로 나눈다. 들여쓰기 두 칸의 `<id>:` 줄이 job 의 시작이다.
function workflowJobs(): Map<string, string> {
  const text = readFileSync(".github/workflows/ci.yml", "utf8");
  const body = text.slice(text.indexOf("\njobs:\n") + 7);
  const jobs = new Map<string, string>();
  const parts = body.split(/^ {2}([a-z0-9-]+):\n/m);
  for (let i = 1; i < parts.length; i += 2) jobs.set(parts[i], parts[i + 1]);
  return jobs;
}

// 무거운 검사 job 과 그 결과를 판정하는 필수 검사 이름이다. 판정은 required job 하나가 ci-required.ts 로 한다.
test("무거운 job 은 자기 판정 값으로만 돌고, required job 은 판정 값과 그 job 들의 결과를 모두 받는다", () => {
  const jobs = workflowJobs();
  const required = jobs.get("required") ?? assert.fail("required job 이 없다");
  const needs = /^ {4}needs: \[(.+)\]\n {4}if: always\(\)/m.exec(required)?.[1].split(", ") ?? assert.fail("required 의 needs 가 없다");
  assert.equal(needs[0], "changes");
  for (const { flag, works } of REQUIRED) {
    for (const work of works) {
      assert.ok(needs.includes(work), `required 가 ${work} 를 기다리지 않는다`);
      const workBody = jobs.get(work) ?? assert.fail(`${work} job 이 없다`);
      if (work === "quality") continue;
      // 같은 판정의 앞 job 결과를 받아 쓰는 job(browser 가 browser-backend 의 묶음을 받는다)은 그 job 도 needs 에 둔다.
      assert.match(workBody, /^ {4}needs: (changes|\[changes, [a-z0-9, -]+\])\n {4}if: needs\.changes\.outputs\.([a-z0-9]+) == 'true'\n/m, work);
      assert.equal(/needs\.changes\.outputs\.([a-z0-9]+) == 'true'/.exec(workBody)?.[1], flag, work);
    }
    assert.ok(JOBS.includes(flag), flag);
  }
  assert.match(required, /NEEDS: \$\{\{ toJSON\(needs\) \}\}/);
  // 이름마다 job 하나가 돌고 그 job 의 결과가 필수 검사가 된다. API 로 check run 을 만들지 않는다.
  assert.match(required, /^ {4}name: \$\{\{ matrix\.check \}\}$/m);
  assert.deepEqual(/check: \[(.+)\]/.exec(required)?.[1].split(", "), REQUIRED.map((entry) => entry.name));
  assert.match(required, /run: node scripts\/ci\/ci-required\.ts \$\{\{ matrix\.check \}\}/);
  assert.doesNotMatch(required, /checks: write/);
  // 브라우저 shard 결과를 읽는다.
  assert.match(required, /actions: read/);
  for (const job of JOBS) assert.match(jobs.get("changes") ?? "", new RegExp(`${job}: \\$\\{\\{ steps\\.paths\\.outputs\\.${job} \\}\\}`), job);
});

test("필수 검사 이름 hermes 는 나눈 두 job 이 모두 있어야 하고 Python 테스트 job 은 커넥터 entry 를 직접 만든다", () => {
  const jobs = workflowJobs();
  assert.equal(jobs.has("hermes-tests"), false);
  const python = jobs.get("hermes-python") ?? assert.fail("hermes-python job 이 없다");
  // 새 checkout 에서 도는 Python 테스트는 커넥터의 dist 와 node_modules 를 읽으므로 설치와 빌드가 unittest 보다 앞서야 한다.
  const unittest = python.indexOf("run-hermes-python-tests.ts");
  assert.ok(unittest >= 0, "Python 테스트 단계가 없다");
  for (const step of ["bun install --cwd", "bun run --cwd"]) {
    const index = python.indexOf(step);
    assert.ok(index >= 0 && index < unittest, `${step} 가 unittest 앞에 없다`);
  }
  assert.match(python, /check-hermes-contract\.ts/);
  assert.doesNotMatch(python, /check-connector-package\.ts/);
  const connectors = jobs.get("hermes-connectors") ?? assert.fail("hermes-connectors job 이 없다");
  assert.match(connectors, /check-connector-package\.ts/);
  assert.doesNotMatch(connectors, /run-hermes-python-tests|python -m unittest/);
});

test("quality 는 판정 job 이 실패해도 생략되지 않고, 무거운 단계만 판정 값으로 건너뛴다", () => {
  const body = workflowJobs().get("quality") ?? assert.fail("quality job 이 없다");
  assert.match(body, /^ {4}needs: changes\n {4}if: always\(\) && inputs\.scope != 'browser'\n/m);
  assert.match(body, /test "\$CHANGES_RESULT" = success/);
  assert.match(body, /SHOULD_RUN: \$\{\{ needs\.changes\.outputs\.quality \}\}/);
  assert.match(body, /test "\$SHOULD_RUN" = true \|\| test "\$SHOULD_RUN" = false/);
  const steps = body.split(/^ {6}- /m).slice(1);
  const always = steps.filter((step) => !/^ {8}if:/m.test(step));
  // 언제나 도는 단계는 판정 확인, checkout, 파일 길이 검사뿐이다.
  assert.equal(always.length, 3, always.join("\n---\n"));
  assert.ok(always.some((step) => step.includes("check-file-length.mjs")));
});

test("unit 과 경로 판정에 합친 public-safe 는 경로와 무관하게 항상 돈다", () => {
  for (const job of ["unit", "changes"]) {
    const body = workflowJobs().get(job) ?? assert.fail(`${job} job 이 없다`);
    assert.doesNotMatch(body, /^ {4}needs:/m, job);
  }
  // unit 은 브라우저 범위 수동 실행에서만 건너뛴다. PR 과 push 에는 inputs 가 없어 언제나 돈다.
  assert.match(workflowJobs().get("unit")!, /^ {4}if: inputs\.scope != 'browser'\n/m);
  assert.doesNotMatch(workflowJobs().get("changes")!, /^ {4}if:/m);
  const changes = workflowJobs().get("changes")!;
  assert.match(changes, /^ {4}name: public-safe$/m);
  assert.match(changes, /run: node scripts\/ci\/ci-paths.mjs changes/);
  assert.match(changes, /PUBLIC_REPO_DENYLIST.*scripts\/checks\/check-public-safe\.ts/);
  assert.equal(changes.match(/uses: actions\/checkout@/g)?.length, 1);
  const publicSafe = changes.split("      - name: 공개 정보 검사\n")[1];
  assert.doesNotMatch(publicSafe, /^ {8}(if|continue-on-error):/m);
  assert.match(publicSafe, /DENYLIST_PATTERNS: \$\{\{ secrets.PUBLIC_REPO_DENYLIST \}\}/);
  assert.match(publicSafe, /scripts\/checks\/check-public-safe\.ts > "\$work\/check.log" 2>&1/);
  assert.match(publicSafe, /status=\$\?\n[\s\S]*exit "\$status"/);
});

test("브라우저 shard 는 폭마다 5개이고 ci-required.ts 가 같은 수로 결과를 조회한다", () => {
  const work = workflowJobs().get("browser")!;
  assert.match(work, /project: \[mobile, desktop\]/);
  assert.match(work, new RegExp(`shard: \\[${Array.from({ length: SHARDS }, (_, index) => index + 1).join(", ")}\\]`));
  assert.equal(work.match(new RegExp(`--shard=\\$\\{\\{ matrix.shard \\}\\}/${SHARDS}`, "g"))?.length, 2);
  assert.deepEqual(REQUIRED.filter((entry) => entry.shards).map((entry) => entry.shards), ["mobile", "desktop"]);
});

test("웹 검사는 quality와 설치를 공유하되 변경 여부와 실제 단계 결과로 판정한다", () => {
  const jobs = workflowJobs();
  const quality = jobs.get("quality")!;
  assert.equal(jobs.has("web-build"), false);
  assert.match(quality, /web-result: \$\{\{ steps\.web-tests\.outcome \}\}/);
  const webStep = quality.split("        id: web-tests\n")[1];
  assert.match(webStep, /^ {8}if: \$\{\{ !cancelled\(\) && needs.changes.outputs.web == 'true' && steps.install.outcome == 'success' \}\}\n/);
  assert.match(quality, /run: cd web && pnpm install --frozen-lockfile\n {8}id: install/);
  const condition = /^ {8}if: \$\{\{ (.*) \}\}/.exec(webStep)![1];
  const runWeb = new Function("needs", "steps", "cancelled", `return ${condition};`);
  for (const cancelled of [false, true]) {
    for (const web of ["true", "false"]) {
      for (const install of ["success", "failure", "cancelled", "skipped"]) {
        // 앞의 quality 검사 실패는 조건에 넣지 않아 설치가 성공했으면 웹도 검사한다.
        assert.equal(runWeb({ changes: { outputs: { web } } }, { install: { outcome: install } }, () => cancelled), !cancelled && web === "true" && install === "success");
      }
    }
  }
  for (const command of ["pnpm test:node", "pnpm typecheck", "pnpm build"]) assert.ok(webStep.includes(command));
  const shared = quality.split(/^ {6}- /m).filter((step) => /uses: (pnpm\/action-setup|actions\/setup-node)|run: cd web && pnpm install/.test(step));
  assert.equal(shared.length, 3);
  for (const step of shared) assert.match(step, /if: needs.changes.outputs.quality == 'true' \|\| needs.changes.outputs.web == 'true'/);
  const web = REQUIRED.find((entry) => entry.name === "web") ?? assert.fail("web 판정이 없다");
  for (const changes of ["success", "failure", "cancelled", "skipped"]) {
    for (const quality of ["success", "failure", "cancelled", "skipped"]) {
      for (const run of ["true", "false"]) {
        for (const result of ["success", "failure", "cancelled", "skipped", ""]) {
          const needs = { changes: { result: changes, outputs: { web: run } }, quality: { result: quality, outputs: { "web-result": result } } };
          const actual = judge(needs).find((verdict) => verdict.name === web.name)!.pass;
          assert.equal(actual, changes === "success" && quality === "success" && ((run === "true" && result === "success") || (run === "false" && result === "skipped")));
        }
      }
    }
  }
});

test("필수 검사 이름은 job 이름과 required 의 matrix 를 합쳐 브랜치 보호 목록과 같고 한 번씩만 나온다", () => {
  const jobs = workflowJobs();
  const names = [...jobs.values()].flatMap((body) => {
    const name = /^ {4}name: (.+)$/m.exec(body)?.[1];
    if (name === "${{ matrix.check }}") return /check: \[(.+)\]/.exec(body)![1].split(", ");
    return name ? [name] : [];
  });
  // merge-hold 는 다른 workflow 가 낸다. 브랜치 보호의 필수 검사 목록을 바꾸면 이 목록도 바꾼다.
  for (const name of ["backend", "web", "e2e", "unit", "hermes", "quality", "public-safe", "browser-mobile", "browser-desktop"]) {
    assert.equal(names.filter((candidate) => candidate === name).length, 1, name);
  }
});

test("서버 없는 브라우저 spec 은 자기 판정 값으로 돌고 Control Plane 없이 test:browser:pure 만 부른다", () => {
  const jobs = workflowJobs();
  assert.match(jobs.get("changes") ?? "", /browser-pure: \$\{\{ steps\.paths\.outputs\.browser-pure \}\}/);
  const body = jobs.get(PURE_OUTPUT) ?? assert.fail("browser-pure job 이 없다");
  assert.match(body, /^ {4}needs: changes\n {4}if: needs\.changes\.outputs\.browser-pure == 'true'\n/m);
  assert.match(body, /run: pnpm test:browser:pure/);
  assert.doesNotMatch(body, /setup-java|setup-gradle|test:browser(?!:pure)/);
});

test("bun-audit 은 정기 실행과 수동 실행에서만 돌고, bun.lock 이 있는 패키지마다 high 이상을 실패로 본다", () => {
  const audit = workflowJobs().get("bun-audit") ?? assert.fail("bun-audit job 이 없다");
  // PR CI 를 느리게 하지 않는다. needs 없이 이벤트 조건만 둔다.
  assert.match(audit, /^ {4}if: \(github\.event_name == 'schedule' \|\| github\.event_name == 'workflow_dispatch'\) && inputs\.scope != 'browser'\n/m);
  assert.doesNotMatch(audit, /needs:/);
  assert.match(audit, /bun-version-file: \.tool-versions/);
  assert.match(audit, /git ls-files '\*bun\.lock'/);
  assert.match(audit, /bun audit --audit-level=high/);
});

test("job 이 부르는 스크립트는 그 job 을 돌리는 규칙에 있다", () => {
  const jobs = workflowJobs();
  const owners = [...REQUIRED.filter(({ works }) => !works.includes("quality")).flatMap(({ flag, works }) => works.map((work) => [flag, work])), ["quality", "quality"]];
  for (const [flag, work] of owners) {
    for (const [file] of (jobs.get(work) ?? "").matchAll(/scripts\/[\w./-]+\.(?:mjs|sh)/g)) {
      assert.ok(jobsFor(file).includes(flag), `${work} 가 부르는 ${file} 이 ${flag} 를 돌리지 않는다`);
    }
  }
});

test("main push 는 가벼운 검사만 돌고 전체 검사는 정기 실행과 수동 실행이 돈다", () => {
  const ci = readFileSync(".github/workflows/ci.yml", "utf8");
  const triggers = /^on:\n([\s\S]*?)\n\npermissions:/m.exec(ci)?.[1] ?? "";
  for (const trigger of ["pull_request:", "push:", "workflow_dispatch:", "schedule:"]) assert.match(triggers, new RegExp(`^  ${trigger}`, "m"), trigger);
  assert.match(triggers, /cron: '\d+ \d+ \* \* \*'/);
  // push 에서 생략된 browser 로 실패 이슈를 열지 않는다. 정기 실행과 수동 실행의 main 실패만 이슈로 모은다.
  const failures = workflowJobs().get("browser-failures") ?? "";
  assert.doesNotMatch(failures, /github\.event_name == 'push'/);
  assert.match(failures, /github\.event_name == 'schedule'/);
  assert.match(failures, /github\.event_name == 'workflow_dispatch'/);
});

test("정기와 수동 실행의 main E2E 실패만 이슈로 모으고, 실패한 시나리오 이름을 올린다", () => {
  const jobs = workflowJobs();
  const failures = jobs.get("e2e-failures") ?? assert.fail("e2e-failures job 이 없다");
  // push 에서는 e2e 를 돌리지 않고, 취소된 실행은 테스트 실패가 아니다.
  assert.doesNotMatch(failures, /github\.event_name == 'push'/);
  assert.doesNotMatch(failures, /github\.event_name == 'pull_request'/);
  assert.match(failures, /github\.event_name == 'schedule'/);
  assert.match(failures, /github\.event_name == 'workflow_dispatch'/);
  assert.match(failures, /github\.ref == 'refs\/heads\/main'/);
  assert.match(failures, /needs: e2e-tests\n/);
  assert.match(failures, /needs\.e2e-tests\.result == 'failure'/);
  assert.match(failures, /issues: write/);
  assert.match(failures, /run: node scripts\/ci\/e2e-ci\.mjs issues "\$RUNNER_TEMP\/e2e-failure"/);
  assert.match(failures, /pattern: e2e-failure-attempt-\$\{\{ github\.run_attempt \}\}/);
  // e2e-tests 는 종료 코드를 잃지 않고 출력을 남기며, 실패한 줄 하나만 올린다.
  const tests = jobs.get("e2e-tests") ?? assert.fail("e2e-tests job 이 없다");
  assert.match(tests, /set -o pipefail\n\s+node test\/e2e\/run\.ts 2>&1 \| tee "\$RUNNER_TEMP\/e2e\.log"/);
  assert.match(tests, /grep -m1 '\^실패: ' "\$RUNNER_TEMP\/e2e\.log"/);
  assert.match(tests, /name: e2e-failure-attempt-\$\{\{ github\.run_attempt \}\}/);
});

test("PR 밖 실행은 main push 에 가벼운 검사만, 브라우저 범위 수동 실행에 브라우저만, 그 밖에 전체를 돌린다", () => {
  const ran = (event: string, scope?: string) => JOBS.filter((job) => outsidePr(event, scope)[job].run);
  assert.deepEqual(ran("push"), ["web", "quality"]);
  // push 에 범위 값이 와도 배포가 기다리는 push 실행에 브라우저를 넣지 않는다.
  assert.deepEqual(ran("push", BROWSER_SCOPE), ["web", "quality"]);
  assert.deepEqual(ran("workflow_dispatch", BROWSER_SCOPE), ["browser"]);
  assert.deepEqual(ran("workflow_dispatch", "all"), JOBS);
  assert.deepEqual(ran("workflow_dispatch"), JOBS);
  // 정기 실행은 범위 입력이 없다. 값이 와도 전체를 돈다.
  assert.deepEqual(ran("schedule", BROWSER_SCOPE), JOBS);
});

test("main push 는 웹이나 Control Plane 처럼 브라우저 검사의 입력을 바꿨을 때만 브라우저를 부른다", () => {
  assert.equal(mainBrowser(["web/src/app/page.tsx"]).run, true);
  assert.equal(mainBrowser(["backend/src/main/java/A.java"]).run, true);
  assert.equal(mainBrowser(["docs/prd.md", "web/test/browser/chat.spec.ts"]).because, "web/test/browser/chat.spec.ts");
  for (const files of [["docs/prd.md"], ["hermes/plugin/a.py"], ["web/test/unit/a.test.ts"], ["backend/src/test/java/A.java"]]) {
    assert.equal(mainBrowser(files).run, false, files.join());
  }
  // 바뀐 파일을 읽지 못하면 판정을 믿지 않고 부른다.
  assert.equal(mainBrowser([]).run, true);
});

test("main-browser 명령은 merge 와 squash 커밋 모두 첫 부모 기준으로 바뀐 파일을 본다", () => {
  const dir = mkdtempSync(join(tmpdir(), "ci-main-browser-"));
  const script = fileURLToPath(new URL("./ci-paths.mjs", import.meta.url));
  const output = join(dir, "output");
  const git = (...args: string[]) => execFileSync("git", args, { cwd: dir, encoding: "utf8", stdio: ["ignore", "pipe", "pipe"] });
  const commit = (message: string) => {
    git("add", ".");
    git("-c", "user.name=CI test", "-c", "user.email=ci@example.invalid", "-c", "commit.gpgsign=false", "commit", "-m", message);
  };
  const run = () => {
    writeFileSync(output, "");
    const result = spawnSync(process.execPath, [script, "main-browser"], { cwd: dir, encoding: "utf8", env: { ...process.env, GITHUB_OUTPUT: output, GITHUB_STEP_SUMMARY: "" } });
    assert.equal(result.status, 0, result.stderr);
    return readFileSync(output, "utf8").trim();
  };
  try {
    git("init", "-b", "main");
    writeFileSync(join(dir, ".gitignore"), "output\n");
    mkdirSync(join(dir, "web"));
    mkdirSync(join(dir, "docs"));
    writeFileSync(join(dir, "docs/a.md"), "synthetic\n");
    commit("base");
    // squash 머지처럼 부모가 하나인 문서 커밋은 부르지 않는다.
    writeFileSync(join(dir, "docs/a.md"), "edited\n");
    commit("docs only");
    assert.equal(run(), "browser=false");
    // PR 브랜치가 웹을 고친 merge 커밋은 첫 부모(직전 main)와 비교해 부른다.
    git("checkout", "-b", "pr");
    writeFileSync(join(dir, "web/a.tsx"), "synthetic\n");
    commit("web");
    git("checkout", "main");
    git("-c", "user.name=CI test", "-c", "user.email=ci@example.invalid", "-c", "commit.gpgsign=false", "merge", "--no-ff", "pr", "-m", "merge");
    assert.equal(run(), "browser=true");
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test("main-browser workflow 는 main push 마다 판정하고 브라우저 범위로만 CI 를 부른다", () => {
  const body = readFileSync(".github/workflows/main-browser.yml", "utf8");
  assert.match(body, /^on:\n {2}push:\n {4}branches: \[main\]\n/m);
  assert.match(body, /run: node scripts\/ci\/ci-paths\.mjs main-browser/);
  assert.match(body, /if: steps\.paths\.outputs\.browser == 'true'/);
  assert.match(body, new RegExp(`gh workflow run ci\\.yml .*--ref main -f scope=${BROWSER_SCOPE}`));
  assert.match(body, /actions: write/);
  // 배포가 기다리는 ci.yml push 실행과 나뉜다. wait-ci 는 push 실행만 읽는다.
  assert.match(readFileSync("scripts/ci/wait-ci.ts", "utf8"), /event=push/);
  const ci = readFileSync(".github/workflows/ci.yml", "utf8");
  assert.match(ci, /^ {2}workflow_dispatch:\n {4}inputs:\n {6}scope:\n[\s\S]*?options: \[all, browser\]/m);
  assert.match(ci, /CI_SCOPE: \$\{\{ inputs\.scope \}\}/);
  assert.match(ci, /group: .*-\$\{\{ inputs\.scope \|\| 'all' \}\}\n/);
  // 브라우저 범위 실행은 PR 판정용 job 을 건너뛴다.
  for (const job of ["unit", "quality", "required", "bun-audit"]) {
    assert.match(workflowJobs().get(job) ?? assert.fail(`${job} job 이 없다`), /^ {4}if: .*inputs\.scope != 'browser'\n/m, job);
  }
  assert.deepEqual(jobsFor(".github/workflows/main-browser.yml"), []);
});
