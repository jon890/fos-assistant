import assert from "node:assert/strict";
import { readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";

/**
 * 실제 모델 회귀 workflow 는 공개 저장소에서 구독 토큰을 쓴다. 시작 조건, 권한, 토큰을 받는 단계의 자리를 지킨다.
 * 까닭은 infra/local/README.md 의 "GitHub Actions 에서 한 번 돌리기" 가 갖는다.
 */
const WORKFLOWS = join(import.meta.dirname, "../../.github/workflows");
const source = readFileSync(join(WORKFLOWS, "model-regress.yml"), "utf8");
/** 주석을 뺀 본문이다. */
const workflow = source.replace(/^\s*#.*\n/gm, "");
const steps = workflow
  .split(/^ {4}steps:\n/m)[1]
  .split(/^(?= {6}- )/m)
  .filter(Boolean);
const indexOf = (part: string) => {
  const found = steps.flatMap((step, i) => (step.includes(part) ? [i] : []));
  assert.equal(found.length, 1, `${part} 단계는 하나다`);
  return found[0];
};

test("실제 모델 회귀는 사람이 PR 번호와 읽은 커밋, 시나리오를 적어 시작할 때만 돈다", () => {
  const on = /^on:\n((?: .*\n)+)/m.exec(workflow)?.[1] ?? "";
  assert.deepEqual(
    [...on.matchAll(/^ {2}(\w+):/gm)].map((match) => match[1]),
    ["workflow_dispatch"],
  );
  assert.deepEqual(
    [...on.matchAll(/^ {6}(\w+):/gm)].map((match) => match[1]),
    ["pr_number", "commit", "scenario"],
  );
  assert.equal([...on.matchAll(/^ {8}required: true$/gm)].length, 3);
  assert.ok(!workflow.includes("pull_request_target"));
  assert.match(
    workflow,
    /^ {4}if: github\.ref == format\('refs\/heads\/\{0\}', github\.event\.repository\.default_branch\)$/m,
  );
});

test("다른 workflow 는 실제 모델 회귀를 부르지 않는다", () => {
  for (const file of readdirSync(WORKFLOWS))
    if (file !== "model-regress.yml")
      assert.ok(
        !readFileSync(join(WORKFLOWS, file), "utf8").includes("model-regress"),
        file,
      );
});

test("권한은 읽기뿐이고 checkout 에 자격 증명을 남기지 않는다", () => {
  assert.match(workflow, /^permissions: \{\}$/m);
  assert.deepEqual(
    /^ {4}permissions:\n((?: {6}.*\n)+)/m
      .exec(workflow)?.[1]
      .trim()
      .split(/\n\s*/),
    ["contents: read", "pull-requests: read"],
  );
  assert.equal([...workflow.matchAll(/permissions:/g)].length, 2);
  const checkouts = steps.filter((step) => step.includes("actions/checkout@"));
  assert.equal(checkouts.length, 2);
  for (const step of checkouts)
    assert.match(step, /persist-credentials: false/);
});

test("action 은 모두 커밋으로 고정하고, 캐시와 artifact 를 쓰지 않는다", () => {
  const uses = [...source.matchAll(/uses: (.+)/g)].map((match) => match[1]);
  assert.ok(uses.length > 0);
  for (const action of uses)
    assert.match(action, /^[\w-]+\/[\w-]+@[0-9a-f]{40} # v\d+$/);
  assert.doesNotMatch(
    workflow,
    /artifact|actions\/cache|setup-gradle|^\s*cache: /m,
  );
});

test("입력은 셸에 끼워 넣지 않고 환경 변수로만 넘긴다", () => {
  for (const match of workflow.matchAll(/^\s*(?:- )?run: .*$/gm))
    assert.ok(!match[0].includes("${{"), match[0]);
  assert.doesNotMatch(workflow, /run: [|>]/);
  assert.deepEqual(
    [...workflow.matchAll(/^.*\$\{\{ inputs\..*$/gm)].map((m) => m[0].trim()),
    [
      "SCENARIO: ${{ inputs.scenario }}",
      "PR_NUMBER: ${{ inputs.pr_number }}",
      "READ_COMMIT: ${{ inputs.commit }}",
    ],
  );
});

test("구독 토큰은 스택에 넣는 단계의 환경 변수로만 주고 다른 비밀값은 주지 않는다", () => {
  const secrets = [...workflow.matchAll(/secrets\b.*/g)].map((m) => m[0]);
  assert.deepEqual(secrets, ["secrets.CLAUDE_CODE_OAUTH_TOKEN }}"]);
  const step = steps[indexOf("secrets.")];
  assert.match(
    step,
    /env:\n {10}CLAUDE_CODE_OAUTH_TOKEN: \$\{\{ secrets\.CLAUDE_CODE_OAUTH_TOKEN \}\}\n/,
  );
  assert.match(
    step,
    /run: node tool\/scripts\/ci\/run\/model-regress\.ts token\n/,
  );
});

test("PR 과 시나리오를 확인하고 커밋을 고정한 뒤에만 토큰을 쓴다", () => {
  const order = [
    "path: tool",
    "model-regress.ts pull",
    "path: target",
    "model-regress.ts scenario",
    "model-regress.ts up",
    "model-regress.ts token",
    "model-regress.ts run",
    "model-regress.ts report",
  ].map(indexOf);
  assert.deepEqual(
    order,
    order.toSorted((a, b) => a - b),
  );
  assert.match(
    steps[indexOf("path: target")],
    /ref: \$\{\{ steps\.pull\.outputs\.sha \}\}/,
  );
  // 앞 단계가 멈추면 뒤 단계가 돌지 않게, 조건은 결과를 남기는 단계에만 둔다
  const conditional = steps.filter((step) => /^\s+(?:- )?if:/m.test(step));
  assert.deepEqual(conditional, [steps[indexOf("model-regress.ts report")]]);
  assert.match(
    conditional[0],
    /if: "!cancelled\(\) && steps\.scenario\.outcome == 'success'"/,
  );
  assert.doesNotMatch(workflow, /continue-on-error/);
});

test("도구는 기본 브랜치의 것을 쓰고 PR 의 스크립트를 단계에서 바로 부르지 않는다", () => {
  assert.match(steps[indexOf("path: tool")], /ref: \$\{\{ github\.sha \}\}/);
  for (const [, command] of workflow.matchAll(/run: (.+)/g))
    assert.match(
      command,
      /^(?:node tool\/scripts\/ci\/run\/model-regress\.ts [a-z]+|python -m pip install 'PyYAML==[\d.]+')$/,
    );
});

test("동시에 하나만 돌고 시간 상한이 있다", () => {
  assert.match(
    workflow,
    /^concurrency:\n {2}group: model-regress\n {2}cancel-in-progress: false$/m,
  );
  assert.match(workflow, /^ {4}timeout-minutes: 180$/m);
});
