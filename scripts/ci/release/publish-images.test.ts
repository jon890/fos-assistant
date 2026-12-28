// 이미지 게시 workflow 는 main 에서만 돌아 PR 에서 깨져도 드러나지 않는다. 운영 저장소가 기대는 계약을 모양으로 지킨다.
import assert from "node:assert/strict";
import { existsSync, readFileSync } from "node:fs";
import test from "node:test";

const text = readFileSync(".github/workflows/publish-images.yml", "utf8");

function jobs(): Map<string, string> {
  const body = text.slice(text.indexOf("\njobs:\n") + 7);
  const result = new Map<string, string>();
  const parts = body.split(/^ {2}([a-z0-9-]+):\n/m);
  for (let i = 1; i < parts.length; i += 2) result.set(parts[i], parts[i + 1]);
  return result;
}

test("main push 의 커밋으로만 돌고, 첫 시도는 runner 를 받지 않고 건너뛴다", () => {
  const triggers =
    /^on:\n([\s\S]*?)\n\npermissions:/m.exec(text)?.[1] ??
    assert.fail("on 절이 없다");
  // 다른 사건으로 돌면 출처 증명의 커밋이 이미지의 커밋과 달라진다. 문서만 바꾼 커밋은 publish-start.ts 가 거른다.
  // 경로로 거르면 앞의 코드 커밋을 대신 게시할 실행이 생기지 않는다.
  assert.equal(triggers, "  push:\n    branches: [main]");
  assert.match(
    jobs().get("publish") ?? "",
    /^ {4}if: github\.run_attempt > 1$/m,
  );
});

test("CI 통과를 확인한 뒤에만 빌드하고 증명과 태그를 붙이며, 쓰기 권한은 게시 job 에만 있다", () => {
  assert.match(text, /^permissions:\n {2}contents: read\n\n/m);
  const all = jobs();
  assert.deepEqual([...all.keys()], ["publish"]);
  const publish = all.get("publish") ?? assert.fail("publish job 이 없다");
  // 검사를 다시 돌리지 않고 같은 commit 의 ci.yml push 실행을 본다. 운영 배포가 그 실행을 읽는다.
  assert.doesNotMatch(publish, /uses: \.\/\.github\/workflows\/ci\.yml/);
  assert.doesNotMatch(publish, /if: always\(\)|continue-on-error/);
  assert.match(publish, /timeout-minutes: \d+/);
  assert.match(publish, /actions: read/);
  const checked = publish.indexOf(
    "run: node scripts/ci/release/publish-start.ts check\n",
  );
  assert.ok(checked > 0, "CI 통과를 확인하는 단계가 없다");
  for (const later of [
    "docker/login-action",
    "docker/build-push-action",
    "attest-build-provenance",
    "imagetools create",
  ])
    assert.ok(publish.indexOf(later) > checked, `${later} 는 확인 뒤다`);
  // 확인과 그 뒤 단계는 조건 없이 기본 success() 로 돈다. `!cancelled()` 같은 조건이 붙으면
  // CI 가 실패해도 태그가 달린다.
  const fromCheck = publish.slice(publish.lastIndexOf("      - ", checked));
  assert.doesNotMatch(fromCheck, /^ {8}if:/m, "확인 뒤 단계에 if 조건이 없다");
  for (const scope of [
    "packages: write",
    "id-token: write",
    "attestations: write",
  ]) {
    assert.ok(publish.includes(scope), scope);
    assert.equal(
      text.split(scope).length - 1,
      1,
      `${scope} 는 게시 job 한 곳에만 둔다`,
    );
  }
});

test("세 이미지를 digest 로 올리고 증명을 모두 붙인 뒤 SHA 태그를 bundle 마지막으로 단다", () => {
  const publish = jobs().get("publish") ?? "";
  const pushes = [
    ...publish.matchAll(
      /name=\$\{\{ env\.IMAGE_PREFIX \}\}-(backend|web|bundle),push-by-digest=true,name-canonical=true,push=true/g,
    ),
  ].map((m) => m[1]);
  assert.deepEqual(pushes, ["backend", "web", "bundle"]);
  assert.doesNotMatch(publish, /^ {10}tags:/m);
  const attests = [
    ...publish.matchAll(
      /subject-digest: \$\{\{ steps\.(backend|web|bundle)\.outputs\.digest \}\}/g,
    ),
  ];
  assert.deepEqual(attests.map((m) => m[1]).sort(), [
    "backend",
    "bundle",
    "web",
  ]);
  const tagging = publish.indexOf("imagetools create");
  assert.ok(tagging > 0);
  for (const attest of attests)
    assert.ok((attest.index ?? 0) < tagging, "증명이 태그보다 먼저다");
  const order = [...publish.matchAll(/^ {10}tag (backend|web|bundle) /gm)].map(
    (m) => m[1],
  );
  assert.deepEqual(order, ["backend", "web", "bundle"]);
  // 원본이 하나여도 manifest list 로 감싸면 digest 가 바뀌어 증명과 어긋난다.
  assert.match(
    publish,
    /imagetools create --prefer-index=false --tag "\$image:\$GITHUB_SHA"/,
  );
});

test("배포 묶음은 commit 과 두 digest 를 받아 채우고, 운영 값은 넘기지 않는다", () => {
  const publish = jobs().get("publish") ?? "";
  assert.match(
    publish,
    /node scripts\/ci\/release\/release-bundle\.ts --out "\$RUNNER_TEMP\/release-bundle" --commit "\$GITHUB_SHA"/,
  );
  assert.match(
    publish,
    /BACKEND_DIGEST: \$\{\{ steps\.backend\.outputs\.digest \}\}/,
  );
  assert.match(publish, /WEB_DIGEST: \$\{\{ steps\.web\.outputs\.digest \}\}/);
  assert.match(publish, /--file connectors\/Dockerfile --target bundle/);
  assert.doesNotMatch(text, /mcp-url|MCP_URL|vars\./);
  // 묶음 이미지는 backend 와 web 의 digest 가 정해진 뒤 만든다.
  assert.ok(
    publish.indexOf("id: bundle") > publish.indexOf("release-bundle.ts"),
  );
});

// 글자 비교만으로는 파일을 옮긴 다른 PR 과 함께 main 에 들어갔을 때 깨진 경로를 잡지 못한다. 게시는 main 에서만 돌아
// 그때 처음 실패하므로, workflow 가 가리키는 저장소 안 경로가 실제로 있는지 본다.
test("workflow 가 가리키는 Dockerfile, build context, 스크립트가 저장소에 있다", () => {
  const publish = jobs().get("publish") ?? "";
  const referenced = [
    ...[...publish.matchAll(/--file (\S+)/g)].map((m) => m[1]),
    ...[...publish.matchAll(/^ {10}(?:context|file): ([^$\s][^\s]*)$/gm)].map(
      (m) => m[1],
    ),
    ...[...publish.matchAll(/node (scripts\/\S+\.ts)/g)].map((m) => m[1]),
  ];
  // 커넥터 묶음 Dockerfile, backend 와 web context, 묶음 Dockerfile, 묶음 조립 스크립트를 모두 찾아야 한다.
  assert.ok(
    referenced.some((entry) => /connectors\/Dockerfile$/.test(entry)),
    `찾은 경로: ${referenced.join(", ")}`,
  );
  for (const expected of [
    "backend",
    "web",
    "scripts/ci/release/release-bundle.Dockerfile",
    "scripts/ci/release/release-bundle.ts",
  ]) {
    assert.ok(
      referenced.includes(expected),
      `${expected} 를 찾지 못했다. 찾은 경로: ${referenced.join(", ")}`,
    );
  }
  for (const entry of referenced)
    assert.ok(existsSync(entry), `workflow 가 가리키는 ${entry} 가 없다`);
  // 커넥터 묶음 빌드는 같은 자리의 dockerignore 가 복사 범위를 정한다. 없으면 context 전체가 들어간다.
  for (const dockerfile of referenced.filter(
    (entry) =>
      entry.endsWith("/Dockerfile") &&
      !entry.startsWith("backend") &&
      !entry.startsWith("web"),
  )) {
    assert.ok(
      existsSync(`${dockerfile}.dockerignore`),
      `${dockerfile}.dockerignore 가 없다`,
    );
  }
});

test("main push 의 CI 와 게시는 저마다 묶음 하나를 쓰고, 도는 실행은 취소하지 않는다", () => {
  const ci = readFileSync(".github/workflows/ci.yml", "utf8");
  assert.match(ci, /^ {2}push:\n {4}branches: \[main\]\n/m);
  assert.doesNotMatch(ci, /^ {2}workflow_call:/m);
  const group =
    /^concurrency:\n {2}group: >-\n([\s\S]*?)\n {2}cancel-in-progress: (.+)$/m.exec(
      ci,
    )!;
  // commit 이 묶음에 들어가면 머지마다 실행이 쌓인다.
  assert.doesNotMatch(group[1], /github\.sha/);
  assert.match(group[1], /\|\| github\.ref \}\}$/);
  // 실행 종류를 묶음에 넣어 push 가 정기 실행이나 수동 실행을 밀어내지 않는다.
  // 정기 실행과 수동 실행은 한 묶음이라 main 의 전체 검사는 동시에 하나만 돈다.
  const kind =
    /\$\{\{ (github\.event_name == .+? \|\| github\.event_name) \}\}/.exec(
      group[1],
    )!;
  const kindOf = (event_name: string) =>
    new Function("github", `return ${kind[1]};`)({ event_name });
  assert.equal(kindOf("schedule"), kindOf("workflow_dispatch"));
  assert.equal(kindOf("push"), "push");
  assert.equal(kindOf("pull_request"), "pull_request");
  assert.equal(group[2], "${{ github.event_name == 'pull_request' }}");
  const publishGroup =
    /^concurrency:\n {2}group: \$\{\{ github\.workflow \}\}-\$\{\{ (.+) \}\}\n {2}cancel-in-progress: false$/m.exec(
      text,
    )!;
  const groupOf = (run_attempt: number, run_id: number) =>
    new Function("github", `return ${publishGroup[1]};`)({
      run_attempt,
      run_id,
      ref: "refs/heads/main",
    });
  // push 때마다 생겨 건너뛰는 첫 시도가 기다리던 게시를 밀어내지 않는다.
  assert.equal(groupOf(1, 7), 7);
  assert.equal(groupOf(2, 7), groupOf(3, 8));
});
