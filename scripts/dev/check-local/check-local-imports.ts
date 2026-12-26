// 바뀐 Java 파일에 같은 import 줄이 두 번 있는지 본다. 단계를 부르는 일은 check-local-run.ts 가 한다.
// 브랜치를 합칠 때 양쪽이 다른 자리에 더한 같은 import 를 Git 이 충돌 없이 둘 다 남기는 것을 push 전에 잡는다.
// 나머지 import 규칙은 CI 의 Checkstyle 이 본다. 여기로 옮기지 않는다.
import { lstatSync, readFileSync, writeSync } from "node:fs";
import { join } from "node:path";

/** 주석, 텍스트 블록, 문자열, 문자 리터럴이다. 먼저 시작한 것이 이겨 문자열 안의 `//` 를 주석으로 보지 않는다. */
const NOT_CODE =
  /\/\/[^\n]*|\/\*[\s\S]*?\*\/|"""(?:\\[\s\S]|[^\\])*?"""|"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])*'/g;

export type DuplicateImport = { line: number; first: number; text: string };

/** 앞에 나온 것과 같은 import 줄을 줄 번호와 함께 돌려준다. 주석과 문자열 안의 글은 세지 않는다. */
export function duplicateImports(source: string): DuplicateImport[] {
  // 줄 번호가 밀리지 않게 줄바꿈은 남긴다.
  const code = source.replace(NOT_CODE, (text) => text.replace(/[^\n]/g, " "));
  const seen = new Map<string, number>();
  const found: DuplicateImport[] = [];
  code.split("\n").forEach((raw, index) => {
    const text = raw.trim().replace(/\s+/g, " ");
    if (!/^import [^;]+;$/.test(text)) return;
    const first = seen.get(text);
    if (first === undefined) seen.set(text, index + 1);
    else found.push({ line: index + 1, first, text });
  });
  return found;
}

/** 바뀐 파일 가운데 Java 만 보고, 겹친 import 를 out 에 적은 뒤 종료 코드를 돌려준다. files 가 null 이면 비교 기준이 없는 것이다. */
export function checkJavaImports(
  ROOT: string,
  files: string[] | null,
  out: number,
): number {
  if (files === null) {
    writeSync(
      out,
      "알림: 비교 기준을 구할 수 없어 중복 import 검사를 건너뛴다. PR CI 가 확인한다.\n",
    );
    return 0;
  }
  let status = 0;
  for (const file of files) {
    if (!file.endsWith(".java")) continue;
    const target = join(ROOT, file);
    // 지운 파일도 바뀐 목록에 들어 있다.
    if (!lstatSync(target, { throwIfNoEntry: false })?.isFile()) continue;
    for (const { line, first, text } of duplicateImports(
      readFileSync(target, "utf8"),
    )) {
      writeSync(
        out,
        `${file}:${line}: ${text} (${first}번째 줄과 같다. 하나를 지운다)\n`,
      );
      status = 1;
    }
  }
  return status;
}
