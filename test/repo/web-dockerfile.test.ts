import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";

/** PR CI 는 web 이미지를 만들지 않으므로 Dockerfile 의 복사 원본과 권한을 여기서 확인한다. */
const DOCKERFILE = readFileSync(
  join(import.meta.dirname, "../../web/Dockerfile"),
  "utf8",
);

test("web Dockerfile 은 repo 문맥에서 계약만, 웹을 빌드하기 전에 복사한다", () => {
  const copies = DOCKERFILE.split("\n")
    .map((line) => line.trim())
    .filter(
      (line) =>
        !line.startsWith("#") && /(?:^|\s)--from=repo(?:\s|$)/.test(line),
    );
  assert.deepEqual(copies, ["COPY --from=repo contracts /contracts"]);
  const builder = DOCKERFILE.split(/^FROM\s+\S+\s+AS builder$/m)[1];
  assert.ok(builder, "웹 빌드 단계가 있어야 한다");
  assert.match(
    builder,
    /^COPY --from=repo contracts \/contracts$[\s\S]*^RUN pnpm build$/m,
  );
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
