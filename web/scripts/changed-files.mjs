// `origin/main` 과의 공통 조상 뒤에 바뀐 web 파일 가운데 oxfmt 가 다루는 것을 고른다.
// web/ 에서 실행하고, 경로는 web/ 기준이다.
// 인자가 없으면 한 줄에 하나씩 낸다. 인자를 주면 그 명령 뒤에 파일을 하나씩 따로 된 인자로 붙여 실행하고
// 그 종료 코드로 끝난다(`format:check`, `format:changed`). 셸과 xargs 를 거치지 않아 이름의 공백이 경로를 나누지 않는다.
// CI 의 unit job 은 의존을 설치하지 않으므로 Node 내장 모듈만 쓴다.
import { execFileSync, spawnSync } from "node:child_process";
import { extname } from "node:path";

// 마크다운은 뺀다. oxfmt 는 표의 열을 공백으로 맞추는데, 이 저장소의 문서 표는 맞추지 않고 쓴다.
// 무시할 파일은 저장소 root 의 .oxfmtrc.json 이 정한다.
const FORMAT_EXTENSIONS = new Set([
  ".js",
  ".jsx",
  ".mjs",
  ".cjs",
  ".ts",
  ".tsx",
  ".mts",
  ".cts",
  ".json",
  ".jsonc",
  ".css",
  ".scss",
  ".less",
  ".html",
  ".yml",
  ".yaml",
]);

function git(...args) {
  return execFileSync("git", args, {
    encoding: "utf8",
    stdio: ["ignore", "pipe", "pipe"],
  });
}

let base;
try {
  base = git("merge-base", "HEAD", "origin/main").trim();
} catch (error) {
  console.error(
    `origin/main 과의 공통 조상을 찾지 못했다. git fetch origin 으로 받아 온 뒤 다시 실행한다.\n${error.stderr ?? error.message}`,
  );
  process.exit(2);
}

// 삭제한 파일은 검사할 것이 없으므로 뺀다(--diff-filter=d). 이름을 바꾼 파일은 새 이름으로 나온다.
// -z 로 NUL 로 나눠 받는다. 줄바꿈으로 나누면 git 이 특수 문자가 든 이름을 따옴표로 감싸 낸다.
const changed = git(
  "diff",
  "-z",
  "--name-only",
  "--relative",
  "--diff-filter=d",
  base,
  "--",
  ".",
);
const untracked = git(
  "ls-files",
  "-z",
  "--others",
  "--exclude-standard",
  "--",
  ".",
);

const files = [...new Set(`${changed}${untracked}`.split("\0").filter(Boolean))]
  .filter((file) => FORMAT_EXTENSIONS.has(extname(file)))
  .sort();

const [command, ...args] = process.argv.slice(2);
if (!command) {
  if (files.length > 0) console.log(files.join("\n"));
} else if (files.length > 0) {
  const result = spawnSync(command, [...args, ...files], { stdio: "inherit" });
  if (result.error) {
    console.error(`${command} 를 실행하지 못했다: ${result.error.message}`);
    process.exit(2);
  }
  process.exit(result.status ?? 1);
}
