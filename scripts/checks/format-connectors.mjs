// web 에 설치한 oxfmt 로 변경된 커넥터 TypeScript 를 검사하거나 고친다.
// 생성 계약 구간은 generator --check 가 검사하고 여기서는 수작업 구간만 포맷한다.
// 포맷 설정은 저장소 root 의 .oxfmtrc.json 을 쓴다. oxfmt 의 format 함수는 설정 파일을 찾지 않아 직접 읽어 넘긴다.
import { execFileSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { readFile, writeFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";
import { resolve } from "node:path";

const root = fileURLToPath(new URL("../../", import.meta.url));
const { format } = await import(
  new URL("../../web/node_modules/oxfmt/dist/index.js", import.meta.url).href
);
const {
  $schema: _schema,
  ignorePatterns: _ignored,
  ...formatOptions
} = JSON.parse(readFileSync(resolve(root, ".oxfmtrc.json"), "utf8"));
const mode = process.argv[2];
if (mode !== "check" && mode !== "fix") {
  console.error(
    "사용법: node scripts/checks/format-connectors.mjs <check|fix>",
  );
  process.exit(2);
}

function git(...args) {
  return execFileSync("git", args, { cwd: root, encoding: "utf8" }).trim();
}

const base = git("merge-base", "HEAD", "origin/main");
// 내용이 바뀐 파일만 본다. 내용 그대로 옮긴 파일(R100)은 옮기기 전에 이 검사를 받은 것이라 다시 보지 않는다.
// 옮기기 전 자리와 짝을 지으려고 경로를 좁히지 않고 이름 변경을 찾은 뒤 거른다.
const records = git(
  "diff",
  "--name-status",
  "-z",
  "--find-renames",
  base,
).split("\0");
const changed = [];
for (let index = 0; index < records.length - 1;) {
  const status = records[index];
  const renamed = /^[RC]/.test(status);
  const path = records[index + (renamed ? 2 : 1)];
  index += renamed ? 3 : 2;
  if (status === "D" || status === "R100" || status === "C100") continue;
  // 커리어 모듈은 이 포맷 검사 밖이다. connectors/ 로 모으기 전에도 보지 않았다.
  if (path.startsWith("connectors/") && !path.startsWith("connectors/career/"))
    changed.push(path);
}
const untracked = git(
  "ls-files",
  "--others",
  "--exclude-standard",
  "-z",
  "--",
  "connectors",
  // 커리어 모듈은 이 포맷 검사 밖이다. connectors/ 로 모으기 전에도 보지 않았다.
  ":(exclude)connectors/career",
);
const files = [...new Set([...changed, ...untracked.split("\0")])]
  .filter((file) => /\.(?:ts|tsx|mts|cts)$/.test(file))
  .sort();

let failed = false;
for (const file of files) {
  const absolute = resolve(root, file);
  const before = await readFile(absolute, "utf8");
  // 생성 구간은 보존하고 나머지 문법과 공백은 일반 포맷 규칙으로 검사한다.
  const marker = "// CONTRACT-GENERATED:PLACEHOLDER";
  let generated;
  if (file === "connectors/tossinvest/src/api-contract-generated.ts") {
    const starts = before.split("// CONTRACT-GENERATED:START").length - 1;
    const ends = before.split("// CONTRACT-GENERATED:END").length - 1;
    generated = before.match(
      /\/\/ CONTRACT-GENERATED:START[\s\S]*?\/\/ CONTRACT-GENERATED:END/,
    )?.[0];
    if (starts !== 1 || ends !== 1 || !generated || before.includes(marker)) {
      throw new Error(`생성 계약 구간 표시가 올바르지 않다: ${file}`);
    }
  }
  const source = generated ? before.replace(generated, () => marker) : before;
  const result = await format(absolute, source, formatOptions);
  if (result.errors.length > 0) {
    console.error(
      `포맷 실패: ${file}\n${result.errors.map((error) => error.message).join("\n")}`,
    );
    failed = true;
    continue;
  }
  const formatted = result.code;
  const after = generated
    ? formatted.replace(marker, () => generated)
    : formatted;
  if (before === after) continue;
  if (mode === "fix") {
    await writeFile(absolute, after);
    console.log(`포맷 수정: ${file}`);
  } else {
    console.error(`포맷 위반: ${file}`);
    failed = true;
  }
}
if (failed) process.exit(1);
console.log(`커넥터 TypeScript 포맷: ${files.length}개 파일 통과`);
