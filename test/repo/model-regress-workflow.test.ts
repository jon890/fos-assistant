import "../../infra/local/shared/test-slot.ts";

import assert from "node:assert/strict";
import { readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";

import { STATE_NAME } from "../../scripts/ci/run/model-regress-main.ts";

/**
 * 실제 모델 회귀 workflow 는 공개 저장소에서 구독 토큰을 쓴다. 시작 조건, 권한, 토큰을 받는 단계의 자리를 지킨다.
 * 까닭은 infra/local/README.md 의 "GitHub Actions 에서 한 번 돌리기" 가 갖는다.
 */
const WORKFLOWS = join(import.meta.dirname, "../../.github/workflows");
const source = readFileSync(join(WORKFLOWS, "model-regress.yml"), "utf8");
/** 주석을 뺀 본문이다. */
const workflow = source.replace(/^\s*#.*\n/gm, "");
/** job 마다의 본문이다. */
const jobs = new Map(
  workflow
    .split(/^jobs:\n/m)[1]
    .split(/^(?= {2}\w)/m)
    .map((body) => [/^ {2}(\w+):/.exec(body)![1], body]),
);
const stepsOf = (job: string) =>
  jobs
    .get(job)!
    .split(/^ {4}steps:\n/m)[1]
    .split(/^(?= {6}- )/m)
    .filter(Boolean);
/** 스택을 띄우고 토큰을 받는 job 이다. */
const regress = jobs.get("regress")!;
const steps = stepsOf("regress");
const indexOf = (part: string) => {
  const found = steps.flatMap((step, i) => (step.includes(part) ? [i] : []));
  assert.equal(found.length, 1, `${part} 단계는 하나다`);
  return found[0];
};
const conditionOf = (job: string) =>
  /^ {4}if: (?:>-\n)?((?:.+\n)(?: {6,}.+\n)*)/m
    .exec(jobs.get(job)!)?.[1]
    .replace(/\s+/g, " ")
    .trim();
const permissionsOf = (job: string) =>
  /^ {4}permissions:\n((?: {6}.*\n)+)/m
    .exec(jobs.get(job)!)?.[1]
    .trim()
    .split(/\n\s*/);

test("사람이 PR 번호와 읽은 커밋, 시나리오를 적거나 main 의 CI 가 끝날 때, 하루 한 번의 예약으로만 시작한다", () => {
  const on = /^on:\n((?: .*\n)+)/m.exec(workflow)?.[1] ?? "";
  assert.deepEqual(
    [...on.matchAll(/^ {2}(\w+):/gm)].map((match) => match[1]),
    ["workflow_run", "schedule", "workflow_dispatch"],
  );
  // 예약은 하나고, 한국 시각 새벽이다
  assert.deepEqual(
    [...on.matchAll(/cron: "(.+)"/g)].map((match) => match[1]),
    ["37 19 * * *"],
  );
  assert.match(
    on,
    /^ {2}workflow_run:\n {4}workflows: \[CI\]\n {4}types: \[completed\]\n {4}branches: \[main\]\n/,
  );
  assert.deepEqual(
    [...on.matchAll(/^ {6}(\w+):/gm)].map((match) => match[1]),
    ["pr_number", "commit", "scenario", "force"],
  );
  assert.equal([...on.matchAll(/^ {8}required: true$/gm)].length, 3);
  assert.match(on, / {6}force:\n.*\n {8}type: boolean\n {8}default: false\n/);
});

test("토큰을 받는 job 은 기본 브랜치에서만 돌고, 시작하기로 했을 때만 돈다", () => {
  assert.deepEqual([...jobs.keys()], ["plan", "regress", "record"]);
  // CI 는 PR 에서도 끝난다. 포크의 main 브랜치에서 연 PR 은 branches 조건에 맞으므로 push 인지 본다
  assert.equal(
    conditionOf("plan"),
    "github.event_name != 'workflow_run' || github.event.workflow_run.event == 'push'",
  );
  assert.equal(
    conditionOf("regress"),
    "${{ !cancelled() && github.ref == format('refs/heads/{0}', github.event.repository.default_branch) && needs.plan.outputs.start == 'true' }}",
  );
  assert.match(regress, /^ {4}needs: plan$/m);
  // 사람이 고른 PR 의 실행은 상태를 남기지 않는다. PR 의 코드가 꾸민 통과를 main 이 믿지 않게 한다
  assert.equal(
    conditionOf("record"),
    "always() && github.event_name != 'workflow_dispatch' && needs.plan.outputs.start == 'true'",
  );
  // 이벤트가 알려 주는 커밋과 브랜치는 PR 이 정할 수 있다. 어느 단계도 쓰지 않는다
  assert.doesNotMatch(
    workflow,
    /pull_request_target|workflow_run\.(?:head|pull_requests|id)|github\.head_ref/,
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

test("토큰을 받는 job 의 권한은 읽기뿐이고, 이슈를 쓰는 권한은 토큰이 없는 job 만 갖는다", () => {
  assert.match(workflow, /^permissions: \{\}$/m);
  assert.deepEqual(permissionsOf("plan"), [
    "contents: read",
    "actions: read",
    "issues: read",
    "pull-requests: read",
  ]);
  assert.deepEqual(permissionsOf("regress"), [
    "contents: read",
    "pull-requests: read",
  ]);
  assert.deepEqual(permissionsOf("record"), [
    "contents: read",
    "issues: write",
  ]);
  assert.equal([...workflow.matchAll(/permissions:/g)].length, 4);
});

test("checkout 에 자격 증명을 남기지 않는다", () => {
  const checkouts = [...jobs.keys()]
    .flatMap(stepsOf)
    .filter((step) => step.includes("actions/checkout@"));
  assert.equal(checkouts.length, 4);
  for (const step of checkouts)
    assert.match(step, /persist-credentials: false/);
});

test("action 은 모두 커밋으로 고정하고, 토큰을 받는 job 은 캐시와 artifact 를 쓰지 않는다", () => {
  const uses = [...source.matchAll(/uses: (.+)/g)].map((match) => match[1]);
  assert.ok(uses.length > 0);
  for (const action of uses)
    assert.match(action, /^[\w-]+\/[\w-]+@[0-9a-f]{40} # v\d+$/);
  assert.doesNotMatch(workflow, /actions\/cache|setup-gradle|^\s*cache: /m);
  assert.doesNotMatch(regress, /artifact/);
  // 올리는 것은 상태 파일 하나다
  assert.deepEqual(
    [...workflow.matchAll(/upload-artifact@[\s\S]*?\n {10}path: (.+)/g)].map(
      (match) => match[1],
    ),
    ["${{ runner.temp }}/state/state.json"],
  );
  assert.equal([...workflow.matchAll(/upload-artifact@/g)].length, 1);
  assert.equal(
    [...workflow.matchAll(new RegExp(`name: ${STATE_NAME}$`, "gm"))].length,
    2,
  );
});

test("입력은 셸에 끼워 넣지 않고 환경 변수로만 넘긴다", () => {
  for (const match of workflow.matchAll(/^\s*(?:- )?run: .*$/gm))
    assert.ok(!match[0].includes("${{"), match[0]);
  assert.doesNotMatch(workflow, /run: [|>]/);
  assert.deepEqual(
    [...workflow.matchAll(/^.*\$\{\{ inputs\..*$/gm)].map((m) => m[0].trim()),
    [
      "PR_NUMBER: ${{ inputs.pr_number }}",
      "READ_COMMIT: ${{ inputs.commit }}",
      "SCENARIO: ${{ inputs.scenario }}",
      "FORCE: ${{ inputs.force }}",
      "SCENARIO: ${{ inputs.scenario }}",
      "PR_NUMBER: ${{ inputs.pr_number }}",
      "READ_COMMIT: ${{ inputs.commit }}",
    ],
  );
});

test("구독 토큰은 스택에 넣는 단계의 환경 변수로만 주고 다른 비밀값은 주지 않는다", () => {
  const secrets = [...workflow.matchAll(/secrets\b.*/g)].map((m) => m[0]);
  assert.deepEqual(secrets, ["secrets.CLAUDE_CODE_OAUTH_TOKEN }}"]);
  // indexOf 는 regress job 의 단계만 본다. 다른 job 이 받으면 여기서 찾지 못한다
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

test("커밋을 고정하고 시나리오를 확인한 뒤에만 토큰을 쓴다", () => {
  const order = [
    "path: tool",
    "model-regress.ts pin",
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
    /ref: \$\{\{ steps\.pin\.outputs\.sha \}\}/,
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

test("저절로 시작한 실행의 앞뒤 job 은 스택과 고정한 커밋의 스크립트를 돌리지 않는다", () => {
  const commands = (job: string) =>
    [...jobs.get(job)!.matchAll(/run: (.+)/g)].map((match) => match[1]);
  const tool = "node scripts/ci/run/model-regress-main.ts";
  assert.deepEqual(commands("plan"), [`${tool} previous`, `${tool} plan`]);
  // 상태를 먼저 남긴다. 이슈를 쓰지 못해도 다음 머지마다 다시 돌지 않는다
  assert.deepEqual(commands("record"), [`${tool} settle`, `${tool} issues`]);
  const record = jobs.get("record")!;
  assert.ok(
    record.indexOf("upload-artifact@") < record.indexOf(`${tool} issues`),
  );
  assert.ok(
    record.includes(
      "STATE_SAVED: ${{ needs.plan.outputs.attempt == github.run_attempt }}",
    ),
  );
  // 옛 실행의 실패한 job 만 다시 돌리면 plan 의 옛 커밋이 그대로 온다. 새 상태를 덮지 않는다
  assert.match(
    record,
    /if: needs\.plan\.outputs\.attempt == github\.run_attempt\n {8}uses: actions\/upload-artifact@/,
  );
});

test("도구는 기본 브랜치의 것을 쓰고 PR 의 스크립트를 단계에서 바로 부르지 않는다", () => {
  assert.match(steps[indexOf("path: tool")], /ref: \$\{\{ github\.sha \}\}/);
  for (const [, command] of regress.matchAll(/run: (.+)/g))
    assert.match(
      command,
      /^(?:node tool\/scripts\/ci\/run\/model-regress\.ts [a-z]+|python -m pip install 'PyYAML==[\d.]+')$/,
    );
});

test("토큰을 받는 job 은 하나뿐이고 동시에 하나만 돌며 시간 상한이 있다", () => {
  assert.match(
    regress,
    /^ {4}concurrency:\n {6}group: model-regress\n {6}cancel-in-progress: false$/m,
  );
  assert.match(regress, /^ {4}timeout-minutes: 180$/m);
  assert.doesNotMatch(workflow, /matrix:|cancel-in-progress: true/);
  // 저절로 시작한 것끼리는 앞 실행이 상태를 남긴 뒤에 다음 것이 판정한다. push 가 아닌 CI 의 완료와는 묶음을 나눈다
  assert.match(
    workflow,
    /^concurrency:\n {2}group: model-regress-\$\{\{ github\.event_name == 'schedule' && 'push' \|\| github\.event\.workflow_run\.event \|\| github\.run_id \}\}$/m,
  );
});
