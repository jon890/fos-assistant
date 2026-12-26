#!/usr/bin/env node
// 문서 길이 알림. 넘어도 실패하지 않고 `알림:` 만 낸다.
// 모듈 문서의 한도는 ADR-20261009 / docs-per-module 이, 기능 문서의 한도는 ADR-20261009 / feature-docs 와 ADR-20261201 / feature-areas 가 정한다.
// 코드 파일의 줄 수 상한은 두지 않는다. 함수 길이는 rule-42 의 도구가 본다.
import { existsSync, readdirSync, readFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

/** 루트와 모듈의 기본 문서 및 Hermes 계약 문서다. ADR 은 따로 관리한다. */
const MODULE_DOC =
  /^(?:(?:backend|web|hermes)\/)?docs\/[^/]+\.md$|^hermes\/docs\/contract\/[^/]+\.md$/;
/** 기능 폴더의 지금 동작 문서 `docs/features/<영역>/<id>/README.md` 다. */
const FEATURE_DOC = /^docs\/features\/[^/]+\/[^/]+\/README\.md$/;
const SCAN_DIRS = ["docs", "backend/docs", "web/docs", "hermes/docs"];

export function lineCount(text) {
  if (!text) return 0;
  const lines = text.split(/\r\n|\n|\r/);
  return lines.length - (lines.at(-1) === "" ? 1 : 0);
}

export function limitFor(file) {
  if (MODULE_DOC.test(file)) return 1000;
  if (FEATURE_DOC.test(file)) return 500;
  return null;
}

function docFiles(root, directory) {
  const result = [];
  for (const entry of readdirSync(join(root, directory), {
    withFileTypes: true,
  })) {
    const file = `${directory}/${entry.name}`;
    if (entry.isDirectory()) result.push(...docFiles(root, file));
    else if (entry.isFile() && limitFor(file) !== null) result.push(file);
  }
  return result;
}

export function checkDocLengths(root) {
  const notices = [];
  const files = SCAN_DIRS.filter((directory) =>
    existsSync(join(root, directory)),
  )
    .flatMap((directory) => docFiles(root, directory))
    .sort();
  for (const file of files) {
    const count = lineCount(readFileSync(join(root, file), "utf8"));
    const limit = limitFor(file);
    // 모듈 문서는 정해진 파일이라 나눌 수 없고 기능 문서는 새 주제를 절로 더한다. 넘으면 알리기만 한다.
    if (count > limit)
      notices.push(
        `${file}: ${count}줄 > ${limit}줄. 코드가 가진 값의 복사본을 지워 줄인다.`,
      );
  }
  return { notices, checked: files.length };
}

if (
  process.argv[1] &&
  resolve(process.argv[1]) === fileURLToPath(import.meta.url)
) {
  if (process.argv.length > 2) {
    console.error("사용법: node scripts/checks/repo/check-doc-length.mjs");
    process.exitCode = 2;
  } else {
    const result = checkDocLengths(
      resolve(dirname(fileURLToPath(import.meta.url)), "../../.."),
    );
    for (const notice of result.notices) console.log(`알림: ${notice}`);
    console.log(
      `문서 길이: ${result.checked}개 검사, ${result.notices.length}개 알림`,
    );
  }
}
