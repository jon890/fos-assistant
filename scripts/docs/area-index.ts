#!/usr/bin/env node
// 기능 목록 docs/features/README.md 와 영역 목록 docs/features/<영역>/README.md 를 기능 README 의 제목과 상태 줄에서 다시 만든다.
// 기능 문서의 양식과 목록의 모양은 scripts/docs/feature-docs.ts, 영역 id 와 제목은 scripts/docs/feature-areas.json 이 갖는다.
// 목록이 기능 README 와 같은지는 test/repo/doc-files.test.ts 가 본다.
//
// 사용법: node scripts/docs/area-index.ts
import { mkdirSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import {
  AREA_DATA,
  FEATURES_DIR,
  REPO_ROOT,
  readFeatures,
  renderAreaIndex,
  renderRootIndex,
} from "./feature-docs.ts";

const entries = readFeatures();
writeFileSync(join(REPO_ROOT, FEATURES_DIR, "README.md"), renderRootIndex());
for (const area of Object.keys(AREA_DATA.areas)) {
  mkdirSync(join(REPO_ROOT, FEATURES_DIR, area), { recursive: true });
  writeFileSync(
    join(REPO_ROOT, FEATURES_DIR, area, "README.md"),
    renderAreaIndex(area, entries),
  );
}
const missing = entries.filter((entry) => !entry.status);
console.log("영역 목록 파일을 다시 만들었다.");
if (missing.length)
  console.log(
    `상태 줄이 없는 기능 README:\n${missing.map((entry) => `${entry.area}/${entry.id}`).join("\n")}`,
  );
