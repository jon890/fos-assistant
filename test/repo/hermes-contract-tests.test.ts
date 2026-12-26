// Hermes 소스를 대조하는 테스트는 HERMES_SOURCE 가 없으면 건너뛰고, 그 값은 check-hermes-contract.ts 가 목록의 파일에만 준다.
// 목록에서 빠진 파일은 CI 에서 늘 건너뛴 채 통과하므로 여기서 막는다.
import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import test from "node:test";
import { hermesTestDirs } from "../../scripts/checks/hermes/hermes-test-dirs.ts";
import { CONTRACT_TESTS } from "../../scripts/checks/hermes/check-hermes-contract.ts";

const ROOT = fileURLToPath(new URL("../..", import.meta.url));
const CONTRACT_DIR = "hermes/tests/contract";

test("HERMES_SOURCE 를 읽는 테스트는 모두 hermes/tests/contract/ 에 있고 check-hermes-contract.ts 의 CONTRACT_TESTS 에 있다", () => {
  // 설명 글에 적은 이름은 세지 않고, 환경 변수 이름으로 쓴 따옴표 문자열만 본다.
  const readers = hermesTestDirs(ROOT)
    .flatMap((dir) =>
      readdirSync(join(ROOT, dir)).map((name) => `${dir}/${name}`),
    )
    .filter((file) => file.endsWith(".py"))
    .filter((file) =>
      /["']HERMES_SOURCE["']/.test(readFileSync(join(ROOT, file), "utf8")),
    );
  assert.notEqual(
    readers.length,
    0,
    "HERMES_SOURCE 를 읽는 파일을 하나도 찾지 못했다. 환경 변수 이름이 바뀌었으면 이 검사도 고친다",
  );
  assert.deepEqual(
    readers.sort(),
    CONTRACT_TESTS.map((name) => `${CONTRACT_DIR}/${name}`).sort(),
    "Hermes 소스를 읽는 테스트는 hermes/tests/contract/ 에 두고 scripts/checks/hermes/check-hermes-contract.ts 의 CONTRACT_TESTS 에 넣는다. 빠지면 CI 에서 늘 건너뛴다",
  );
});
