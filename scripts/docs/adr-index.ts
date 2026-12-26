#!/usr/bin/env node
// ADR 목록(INDEX.md)의 표를 ADR 문서의 제목, 결론, 상태에서 다시 만들고, 다시 쓴 문서를 옛 모양 목록에서 뺀다.
// 머지 충돌이 표나 옛 모양 목록에서 나면 이 스크립트를 다시 돌려 푼다. 충돌 표시를 먼저 지울 필요가 없다.
// 무엇을 ADR 로 두는지와 문서의 모양은 docs/adr/INDEX.md 가 갖고, 맞는지는 test/repo/adr-index.test.ts 가 본다.
//
// 사용법: node scripts/docs/adr-index.ts
import { readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import {
  ADR_DIRECTORIES,
  OLD_FORM_FILE,
  REPO_ROOT,
  pruneOldForm,
  readAdrs,
  readOldForm,
  renderList,
  renderOldForm,
  replaceList,
} from "./adr-docs.ts";

const files = readAdrs();
const oldForm = pruneOldForm(readOldForm(), files);
writeFileSync(join(REPO_ROOT, OLD_FORM_FILE), renderOldForm(oldForm));
for (const directory of ADR_DIRECTORIES) {
  const path = join(REPO_ROOT, directory, "INDEX.md");
  const list = renderList(directory, files, oldForm);
  writeFileSync(path, replaceList(readFileSync(path, "utf8"), list));
}
console.log(
  `ADR 목록 ${ADR_DIRECTORIES.length}개를 다시 만들었다. 아직 다시 쓰지 않은 문서는 ${oldForm.size}개다.`,
);
