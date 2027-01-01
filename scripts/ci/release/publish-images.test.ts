// 이미지 게시 workflow 는 main 에서만 돌아 PR 에서 깨져도 드러나지 않는다. 운영 저장소가 기대는 계약을 모양으로 지킨다.
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import {
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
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

test("backend 와 web 의 빌드 인자와 OCI 라벨은 확인한 게시 SHA 하나다", () => {
  const publish = jobs().get("publish") ?? "";
  const verified = publish.indexOf("name: 빌드 커밋 확인");
  assert.ok(verified > 0);
  for (const component of ["backend", "web"]) {
    const start = publish.indexOf(`id: ${component}\n`);
    assert.ok(start > verified);
    const end = publish.indexOf("\n      - name:", start);
    const step = publish.slice(start, end);
    assert.match(
      step,
      /^ {10}build-args: SOURCE_COMMIT=\$\{\{ github\.sha \}\}$/m,
    );
    assert.match(
      step,
      /^ {10}labels: org\.opencontainers\.image\.revision=\$\{\{ github\.sha \}\}$/m,
    );
  }
  const docker = readFileSync("backend/Dockerfile", "utf8");
  assert.match(
    docker,
    /ARG SOURCE_COMMIT\nRUN gradle :app:bootJar --no-daemon "-PsourceCommit=\$SOURCE_COMMIT"/,
  );
  const gradle = readFileSync("backend/build.gradle.kts", "utf8");
  assert.match(
    gradle,
    /providers\.gradleProperty\("sourceCommit"\)\.orElse\(""\)\.get\(\)/,
  );
  assert.match(gradle, /Regex\("\[0-9a-f\]\{40\}"\)\.matches\(sourceCommit\)/);
  assert.match(gradle, /inputs\.property\("sourceCommit", sourceCommit\)/);
  assert.match(gradle, /filesMatching\("META-INF\/fos-source-commit\.txt"\)/);
  assert.equal(
    readFileSync(
      "backend/app/src/main/resources/META-INF/fos-source-commit.txt",
      "utf8",
    ),
    "${sourceCommit}\n",
  );
});

test("게시 SHA 검사는 실제 checkout 과 다르거나 파일이 바뀌었으면 막는다", (t) => {
  const directory = mkdtempSync(join(tmpdir(), "fos-build-commit-"));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  const git = (...args: string[]) => {
    const result = spawnSync("git", ["-C", directory, ...args], {
      encoding: "utf8",
    });
    assert.equal(result.status, 0, result.stderr);
    return result.stdout.trim();
  };
  git("init", "-q");
  git(
    "-c",
    "user.name=fixture",
    "-c",
    "user.email=fixture@example.invalid",
    "-c",
    "commit.gpgSign=false",
    "commit",
    "--allow-empty",
    "-qm",
    "fixture",
  );
  const sha = git("rev-parse", "HEAD");
  const script =
    /^ {6}- name: 빌드 커밋 확인\n {8}run: \|\n((?: {10}[^\n]*\n)+)/m.exec(
      text,
    )?.[1];
  assert.ok(script);
  const check = (value: string) =>
    spawnSync("bash", ["-e", "-c", script], {
      cwd: directory,
      env: { ...process.env, GITHUB_SHA: value },
    }).status;
  assert.equal(check(sha), 0);
  assert.notEqual(check("f".repeat(40)), 0);
  assert.notEqual(check(""), 0);
  assert.notEqual(check(sha.toUpperCase()), 0);
  writeFileSync(join(directory, "untracked"), "fixture");
  assert.notEqual(check(sha), 0);
});

test("web 빌드 산출물의 커밋은 다음 빌드 때 바뀌며 실행 환경에서는 바뀌지 않는다", (t) => {
  const directory = mkdtempSync(join(tmpdir(), "fos-web-revision-"));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  const docker = readFileSync("web/Dockerfile", "utf8");
  const script = /ARG SOURCE_COMMIT\nRUN ([\s\S]*?)\n\n/.exec(docker)?.[1];
  assert.ok(script);
  assert.match(docker, /COPY --from=builder \/app\/\.next\/standalone \.\//);
  assert.doesNotMatch(docker, /^ENV SOURCE_COMMIT/m);
  // 실제 Next 빌드 뒤 생기는 디렉터리를 대신 만들고, SHA 기록 층만 그대로 실행한다.
  assert.ok(
    docker.indexOf("RUN pnpm build") < docker.indexOf("ARG SOURCE_COMMIT"),
  );
  mkdirSync(join(directory, ".next/standalone"), { recursive: true });
  const artifact = join(directory, ".next/standalone/fos-source-commit.txt");
  const build = (value: string) =>
    spawnSync("sh", ["-e", "-c", script], {
      cwd: directory,
      env: {
        ...process.env,
        SOURCE_COMMIT: value,
      },
      encoding: "utf8",
    });
  for (const sha of ["a".repeat(40), "b".repeat(40), ""]) {
    const result = build(sha);
    assert.equal(result.status, 0, result.stderr);
    assert.equal(readFileSync(artifact, "utf8"), `${sha}\n`);
    const read = spawnSync("cat", [artifact], {
      env: { ...process.env, SOURCE_COMMIT: "c".repeat(40) },
      encoding: "utf8",
    });
    assert.equal(read.status, 0);
    assert.equal(read.stdout, `${sha}\n`);
  }
  for (const invalid of [
    "a".repeat(39),
    "A".repeat(40),
    "a".repeat(40) + "\n",
  ]) {
    assert.notEqual(build(invalid).status, 0);
    assert.equal(readFileSync(artifact, "utf8"), "\n");
  }
});

test("실제 웹 이미지 출처 검사는 관련 PR 에서만 로컬 이미지로 돈다", () => {
  const proof = readFileSync(
    ".github/workflows/web-build-revision.yml",
    "utf8",
  );
  assert.match(
    proof,
    /^on:\n  pull_request:\n    paths:\n      - 'web\/Dockerfile'\n      - '\.github\/workflows\/publish-images\.yml'\n      - '\.github\/workflows\/web-build-revision\.yml'\n      - 'scripts\/ci\/release\/publish-images\.test\.ts'\n\npermissions:\n  contents: read\n/m,
  );
  assert.doesNotMatch(
    proof,
    /workflow_dispatch:|workflow_run:|schedule:|push:|pull_request_target:|secrets\.|docker\/login-action|--push|docker push|ghcr\.io/,
  );
  assert.match(proof, /persist-credentials: false/);
  assert.match(proof, /runs-on: ubuntu-latest/);
  assert.match(proof, /for sha in "\$first" "\$second"; do/);
  assert.match(proof, /docker buildx build --load --build-context repo=\./);
  assert.match(proof, /--build-arg "SOURCE_COMMIT=\$sha"/);
  assert.match(proof, /--label "org\.opencontainers\.image\.revision=\$sha"/);
  assert.match(proof, /test "\$label" = "\$sha"/);
  assert.match(proof, /docker cp "\$container:\/app\/fos-source-commit\.txt"/);
  assert.match(
    proof,
    /docker run --rm --network none --read-only --env "SOURCE_COMMIT=\$forged"/,
  );
  assert.match(
    proof,
    /cmp "\$RUNNER_TEMP\/expected-web-revision" "\$RUNNER_TEMP\/actual-web-revision"/,
  );
  assert.match(
    proof,
    /docker buildx build --load --build-context repo=\. --tag web-revision-probe:local web/,
  );
  for (const match of proof.matchAll(/^ {8}run: \|\n((?: {10}[^\n]*\n)+)/gm)) {
    const syntax = spawnSync("bash", ["-n"], {
      input: match[1],
      encoding: "utf8",
    });
    assert.equal(syntax.status, 0, syntax.stderr);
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
