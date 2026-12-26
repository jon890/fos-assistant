import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import {
  chmodSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";

/**
 * 웹 이미지의 실행 단계는 추가 빌드 문맥 repo 에서 공개 문서 폴더만 복사한다(web/docs/adr/ADR-20261117-dev-docs-image.md).
 * 다른 폴더가 끼면 운영 정보가 화면에 나올 수 있으므로 단계별 복사 원본을 여기서 확인한다.
 */
const DOCKERFILE = readFileSync(
  join(import.meta.dirname, "../../web/Dockerfile"),
  "utf8",
);
const [buildStages, runner] = DOCKERFILE.split(/^FROM\s+\S+\s+AS runner$/m);

function repoCopies(stage: string) {
  return stage
    .split("\n")
    .map((line) => line.trim())
    .filter(
      (line) =>
        !line.startsWith("#") && /(?:^|\s)--from=repo(?:\s|$)/.test(line),
    );
}

test("web Dockerfile 의 실행 단계는 repo 문맥에서 공개 문서만 같은 상대 경로로 복사한다", () => {
  assert.ok(runner, "실행 단계가 있어야 한다");
  assert.deepEqual(
    repoCopies(runner),
    [
      "docs",
      "backend/docs",
      "web/docs",
      "hermes/docs",
      "browser-image/docs",
      "connectors/career/docs",
      "connectors/gmail/docs",
      "connectors/google-calendar/docs",
      "connectors/tossinvest/docs",
    ].map(
      (source) =>
        `COPY --from=repo --chmod=755 ${source} /app/dev-docs/${source}`,
    ),
  );
});

test("web Dockerfile 은 웹을 빌드하기 전에 repo 문맥에서 계약을 복사한다", () => {
  const builder = buildStages.split(/^FROM\s+\S+\s+AS builder$/m)[1];
  assert.ok(builder, "웹 빌드 단계가 있어야 한다");
  assert.deepEqual(repoCopies(buildStages), [
    "COPY --from=repo contracts /contracts",
  ]);
  assert.match(
    builder,
    /^COPY --from=repo contracts \/contracts$[\s\S]*^RUN pnpm build$/m,
  );
});

test("web Dockerfile 은 문서 위치와 배포 커밋을 실행 환경에 둔다", () => {
  assert.match(DOCKERFILE, /^ENV DEV_DOCS_ROOT=\/app\/dev-docs$/m);
  assert.match(DOCKERFILE, /^ARG SOURCE_COMMIT$/m);
  assert.match(DOCKERFILE, /^ENV SOURCE_COMMIT=\$\{SOURCE_COMMIT\}$/m);
});

/**
 * public 은 builder 의 `COPY . .` 로 들어온 checkout 권한(운영은 파일 600)을 그대로 가져오면 nextjs 가 sw.js 를 못 읽어 500 이 난다.
 * 빌더에서 runner 로 복사하는 소스 문맥 디렉터리(public)에는 --chmod 가 있어야 한다.
 */
test("web Dockerfile 은 public 복사에 읽기 권한을 연다", () => {
  assert.match(
    DOCKERFILE,
    /^COPY\s+--from=builder\s+--chmod=[0-7][0-7][57]\s+\/app\/public\s+\.\/public\s*$/m,
  );
});

/**
 * 운영 배포의 소스 checkout 은 디렉터리 700, 파일 600 이라 COPY 가 그 권한을 가져오면 nextjs 가 읽지 못한다.
 * Dockerfile 이 쓰는 COPY 옵션을 그대로 뽑아 좁은 권한의 문맥으로 작은 이미지를 만들어 nextjs 로 읽어 본다.
 */
const dockerReady =
  spawnSync("docker", ["info"], { stdio: "ignore" }).status === 0 &&
  spawnSync("docker", ["buildx", "version"], { stdio: "ignore" }).status === 0;

test(
  "좁은 권한의 repo 문맥을 복사해도 nextjs 가 문서를 읽는다",
  { skip: dockerReady ? false : "docker daemon 이나 buildx 가 없다" },
  () => {
    const option = DOCKERFILE.match(
      /^COPY\s+--from=repo\s+(--chmod=\S+)\s+docs\s/m,
    )?.[1];
    assert.ok(option, "docs COPY 에 --chmod 옵션이 있어야 한다");
    const root = mkdtempSync(join(tmpdir(), "dev-docs-perm-"));
    try {
      mkdirSync(join(root, "repo/docs/sub"), { recursive: true });
      mkdirSync(join(root, "ctx"));
      writeFileSync(join(root, "repo/docs/sub/a.md"), "a");
      writeFileSync(join(root, "repo/docs/p.md"), "p");
      for (const dir of ["repo/docs", "repo/docs/sub"])
        chmodSync(join(root, dir), 0o700);
      for (const file of ["repo/docs/p.md", "repo/docs/sub/a.md"])
        chmodSync(join(root, file), 0o600);
      writeFileSync(
        join(root, "Dockerfile"),
        [
          "FROM alpine:3.20",
          "RUN addgroup -S nodejs && adduser -S nextjs -G nodejs",
          `COPY --from=repo ${option} docs /app/docs`,
          "USER nextjs:nodejs",
          "RUN cat /app/docs/p.md /app/docs/sub/a.md",
        ].join("\n"),
      );
      const result = spawnSync(
        "docker",
        [
          "buildx",
          "build",
          "--build-context",
          `repo=${join(root, "repo")}`,
          "-f",
          join(root, "Dockerfile"),
          join(root, "ctx"),
        ],
        { encoding: "utf8" },
      );
      assert.equal(result.status, 0, result.stderr);
    } finally {
      rmSync(root, { recursive: true, force: true });
    }
  },
);
