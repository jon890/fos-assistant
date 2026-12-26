// 코드 규칙: rule-50. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
/**
 * 까닭을 적지 않은 네이티브 쿼리가 새로 늘지 않는지 본다.
 *
 * 전부터 있던 것은 기준 파일(native-query-baseline.json)이 갖고 줄이기만 한다. 쿼리는 `클래스.메서드` 로 적는다.
 * 메서드 이름을 갖지 않는 EntityManager 호출은 `클래스.createNativeQuery` 이고, 같은 이름이 여럿이면 그 수만큼 적는다.
 */
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { basename, join } from "node:path";
import test from "node:test";
import { trackedWorktreeFiles } from "./worktree-files.ts";

const ROOT = join(import.meta.dirname, "../..");
const BASELINE = "test/repo/native-query-baseline.json";
const REASON = /^\s*\/\/ 네이티브: \S/;

interface NativeQuery {
  name: string;
  explained: boolean;
}

/** 문자열과 주석을 같은 길이의 빈칸으로 바꾼다. SQL 이나 설명 안의 괄호와 낱말을 코드로 읽지 않게 한다. */
function withoutTexts(source: string): string {
  return source.replace(
    /"""[\s\S]*?(?<!\\)"""|"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])*'|\/\/[^\n]*|\/\*[\s\S]*?\*\//g,
    (text) => text.replace(/[^\n]/g, " "),
  );
}

/** 여는 괄호의 자리를 받아 짝이 되는 닫는 괄호 다음 자리를 돌려준다. */
function afterParentheses(code: string, open: number): number {
  let depth = 0;
  for (let i = open; i < code.length; i++) {
    if (code[i] === "(") depth++;
    else if (code[i] === ")" && --depth === 0) return i + 1;
  }
  return code.length;
}

/** 그 자리 뒤에 처음 선언된 메서드의 이름이다. 사이의 다른 애너테이션은 지나간다. */
function methodAfter(code: string, from: number): string {
  const call = /(@?)([\w.]+)\s*\(/g;
  call.lastIndex = from;
  for (let match = call.exec(code); match; match = call.exec(code)) {
    if (match[1] === "") return match[2];
    call.lastIndex = afterParentheses(code, call.lastIndex - 1);
  }
  return "?";
}

/** 쿼리가 시작하는 줄 바로 위의 주석 줄들에 까닭이 있는가. */
function explainedAt(source: string, position: number): boolean {
  const above = source.slice(0, position).split("\n").slice(0, -1);
  while (above.at(-1)?.trimStart().startsWith("//")) {
    if (REASON.test(above.pop()!)) return true;
  }
  return false;
}

export function nativeQueriesOf(file: string, source: string): NativeQuery[] {
  const code = withoutTexts(source);
  const type = basename(file, ".java");
  const found: NativeQuery[] = [];
  for (const match of code.matchAll(
    /@(?:[\w.]+\.)?(Query|NativeQuery)\s*\(|\bcreateNativeQuery\s*\(/g,
  )) {
    const end = afterParentheses(code, match.index + match[0].length - 1);
    if (
      match[1] === "Query" &&
      !/\bnativeQuery\s*=\s*true\b/.test(code.slice(match.index, end))
    )
      continue;
    const name =
      match[1] === undefined ? "createNativeQuery" : methodAfter(code, end);
    found.push({
      name: `${type}.${name}`,
      explained: explainedAt(source, match.index),
    });
  }
  return found;
}

/** 까닭이 없는 쿼리와 기준을 견줘 새로 생긴 것과 기준에만 남은 것을 돌려준다. */
export function compare(
  queries: NativeQuery[],
  baseline: string[],
): { added: string[]; stale: string[] } {
  const stale = [...baseline];
  const added: string[] = [];
  for (const { name, explained } of queries) {
    if (explained) continue;
    const at = stale.indexOf(name);
    if (at < 0) added.push(name);
    else stale.splice(at, 1);
  }
  return { added, stale };
}

test("새 네이티브 쿼리는 까닭을 적고, 기준 파일은 줄이기만 한다", () => {
  const files = trackedWorktreeFiles(ROOT, ["backend"]).filter((file) =>
    /^backend\/\w+\/src\/main\/java\/.+\.java$/.test(file),
  );
  const queries = files.flatMap((file) =>
    nativeQueriesOf(file, readFileSync(join(ROOT, file), "utf8")),
  );
  assert.ok(queries.length > 0, "네이티브 쿼리를 하나도 찾지 못했다");
  const baseline = JSON.parse(
    readFileSync(join(ROOT, BASELINE), "utf8"),
  ) as string[];
  const { added, stale } = compare(queries, baseline);

  assert.deepEqual(
    added,
    [],
    `까닭 없는 네이티브 쿼리가 늘었다: ${added.join(", ")}
JPA 로 바꾼다.
  - 조건 조회와 있는지, 몇 개인지: 메서드 이름 쿼리(findBy…, existsBy…, countBy…)
  - 칸 하나 읽기, 여러 줄 고치기와 지우기: JPQL 의 select, update, delete (@Modifying)
  - SELECT … FOR UPDATE: @Lock(LockModeType.PESSIMISTIC_WRITE) 를 단 JPQL
  - 한 줄 넣기: save 나 JPQL 의 insert … values
MySQL 전용 문법이 꼭 필요하거나 JPQL 이 느린 것을 쟀을 때만 네이티브로 두고, 쿼리 바로 위 줄에 "// 네이티브: <까닭>" 을 적는다.
기준 파일(${BASELINE})에는 더하지 않는다. 기준은 docs/code-rules/rule-50.md 에 있다.`,
  );
  assert.deepEqual(
    stale,
    [],
    `없어졌거나 까닭을 적은 쿼리를 ${BASELINE} 에서 지운다: ${stale.join(", ")}`,
  );
});

test("네이티브 쿼리의 이름과 까닭을 읽고 JPQL 과 주석, 문자열은 지나간다", () => {
  const source = `
/** nativeQuery = true 를 설명하는 주석 */
interface A {
    @Query("select a from A a where a.x = ')' and a.y = 'nativeQuery = true'")
    A jpql();
    @Modifying(flushAutomatically = true)
    @Query(nativeQuery = true, value = "UPDATE a SET x = CONCAT('(', :x)")
    @Transactional(timeout = 1)
    int plain(@Param("x") String x);
    // 네이티브: ON DUPLICATE KEY UPDATE 가 JPQL 에 없다.
    // 둘째 줄이다.
    @Query(value = """
        INSERT INTO a VALUES (1) ON DUPLICATE KEY UPDATE x = "1"
        """, nativeQuery = true)
    int explained();
    // 네이티브:
    @NativeQuery("SELECT 1")
    int empty();
    void run() {
        entities.createNativeQuery("SELECT 1");
    }
}`;
  assert.deepEqual(nativeQueriesOf("x/A.java", source), [
    { name: "A.plain", explained: false },
    { name: "A.explained", explained: true },
    { name: "A.empty", explained: false },
    { name: "A.createNativeQuery", explained: false },
  ]);
});

test("기준에 없는 쿼리와 기준에만 남은 쿼리를 나눠 돌려준다", () => {
  const plain = (name: string) => ({ name, explained: false });
  assert.deepEqual(
    compare(
      [plain("A.old"), plain("A.old"), { name: "A.why", explained: true }],
      ["A.old", "A.gone", "A.why"],
    ),
    { added: ["A.old"], stale: ["A.gone", "A.why"] },
  );
});
