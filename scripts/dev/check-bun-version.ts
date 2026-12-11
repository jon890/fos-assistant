#!/usr/bin/env node
// 저장소 root .tool-versions 의 bun 버전을 읽어 로컬 버전과 다르면 알린다. 경고만 하고 검사를 멈추지 않는다.
// CI 의 setup-bun 도 같은 파일을 읽는다(bun-version-file).
import { readFileSync } from "node:fs";
import { basename } from "node:path";
import { fileURLToPath } from "node:url";
import { spawnSync } from "node:child_process";

const versionsFile =
  process.argv[2] ??
  fileURLToPath(new URL("../../.tool-versions", import.meta.url));
let source: string;
try {
  source = readFileSync(versionsFile, "utf8");
} catch {
  console.log(`알림: ${versionsFile} 를 읽지 못해 bun 버전 비교를 건너뛴다.`);
  process.exit(0);
}
const wanted = source.match(/^bun\s+(\S+)/m)?.[1];
if (!wanted) {
  console.log(
    `알림: ${basename(versionsFile)} 에서 bun 버전을 찾지 못해 bun 버전 비교를 건너뛴다.`,
  );
} else {
  const result = spawnSync("bun", ["--version"], { encoding: "utf8" });
  if (result.error || result.status !== 0) {
    console.log("알림: 로컬 bun 버전을 구하지 못해 비교를 건너뛴다.");
  } else {
    const local = result.stdout.trim();
    if (wanted !== local) {
      console.log(
        `알림: 로컬 bun ${local} 이 .tool-versions 의 bun ${wanted} 과 다르다. ` +
          "손대지 않은 금융 왕복 검사가 실패할 수 있다. 저장소 root 에서 `mise install`(또는 `asdf install`)로 맞춘다.",
      );
    }
  }
}
