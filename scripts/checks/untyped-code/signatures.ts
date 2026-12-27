// 코드 규칙: rule-92. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
// 백엔드의 메서드 인자와 반환, 필드, record 의 칸에 쓴 타입 없는 JSON 을 파일마다 세어 목록과 견준다. check-untyped-code.ts 가 부른다.
//
// 운영 코드는 JsonNode, ObjectNode, ArrayNode 를 세고, 테스트 코드(test, testFixtures)는 Map<String, Object> 도 센다.
// 운영 코드의 Map<String, Object> 는 baseline.json 이 센다(rule-45).
// 메서드 안의 지역 변수와 형 변환, 필드의 초기값, 익명 클래스와 enum 상수의 본문은 세지 않는다.
//
// 목록은 backend/config/untyped-code/signatures.json 이다. files 에 없는 파일의 상한은 0 이다.
// baseline.json 과 달리 다른 파일에서 줄어든 수를 이어받지 못한다. 이름 그대로 옮긴 파일만 앞 경로의 수를 이어받는다.
// 파일에서 다 없어졌는데 줄이 남아 있으면 실패한다. 수가 줄기만 한 파일은 알린다.
// exceptions 에는 바깥에서 온 JSON 을 처음 읽는 파일을 까닭과 함께 사람이 적는다.
import { existsSync, readdirSync, readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import {
  isWord,
  movedFiles,
  startsAt,
  STRING_OBJECT_MAP,
  tokensOf,
} from "./java-source.ts";

export const SIGNATURES = "backend/config/untyped-code/signatures.json";
const SOURCES = ["main", "test", "testFixtures"];
const JSON_TYPES = new Set(["JsonNode", "ObjectNode", "ArrayNode"]);

type Signatures = {
  exceptions: Record<string, string>;
  files: Record<string, number>;
};

/** 중괄호 하나의 안이다. body 는 타입의 본문인지, value 는 필드의 초기값을 지나는 중인지다. */
type Frame = {
  body: boolean;
  parens: number;
  value: boolean;
  /** 타입 선언의 머리를 지나는 중이면 그 머리가 시작한 괄호 깊이다. */
  header?: { parens: number; record: boolean };
};

const frame = (body: boolean): Frame => ({ body, parens: 0, value: false });

/** 선언에 쓴 타입 없는 JSON 의 줄 번호다. 한 줄에 여럿이면 여러 번 넣는다. */
export function signatureLines(source: string, withMaps: boolean): number[] {
  const tokens = tokensOf(source);
  const lines: number[] = [];
  const frames = [frame(false)];
  tokens.forEach((token, at) => {
    const now = frames[frames.length - 1];
    switch (token.text) {
      case "{": {
        const body =
          now.header !== undefined && now.header.parens === now.parens;
        if (body) now.header = undefined;
        frames.push(frame(body));
        return;
      }
      case "}":
        if (frames.length > 1) frames.pop();
        return;
      case "(":
        now.parens += 1;
        return;
      case ")":
        now.parens -= 1;
        return;
      case "=":
        if (now.parens === 0) now.value = true;
        return;
      case ";":
        if (now.parens === 0) {
          now.value = false;
          now.header = undefined;
        }
        return;
      case "class":
      case "interface":
      case "enum":
        // `Foo.class` 는 선언이 아니다.
        if (tokens[at - 1]?.text !== "." && isWord(tokens[at + 1]))
          now.header = { parens: now.parens, record: false };
        return;
      case "record":
        // `record` 는 변수 이름으로도 쓴다. 이름과 괄호가 이어질 때만 선언이다.
        if (
          isWord(tokens[at + 1]) &&
          ["(", "<"].includes(tokens[at + 2]?.text ?? "")
        )
          now.header = { parens: now.parens, record: true };
        return;
    }
    const declared =
      now.header === undefined
        ? now.body && !now.value
        : now.header.record && now.parens > now.header.parens;
    if (!declared) return;
    // `JsonNode.class` 와 `JsonNode::asString` 은 값이다. `JsonNode...` 는 가변 인자의 타입이다.
    const node =
      JSON_TYPES.has(token.text) &&
      (startsAt(tokens, at + 1, [".", ".", "."]) ||
        ![".", ":"].includes(tokens[at + 1]?.text));
    if (node || (withMaps && startsAt(tokens, at, STRING_OBJECT_MAP)))
      lines.push(token.line);
  });
  return lines;
}

const linesIn = (root: string, file: string): number[] =>
  signatureLines(
    readFileSync(join(root, file), "utf8"),
    !file.includes("/src/main/java/"),
  );

/** 백엔드의 Java 파일마다 센다. 옮긴 파일을 찾도록 셀 것이 없는 파일도 0 으로 넣는다. */
function countSignatures(root: string): Record<string, number> {
  const found: Record<string, number> = {};
  for (const module of readdirSync(join(root, "backend")))
    for (const source of SOURCES) {
      const path = `backend/${module}/src/${source}/java`;
      if (!existsSync(join(root, path))) continue;
      for (const name of readdirSync(join(root, path), {
        recursive: true,
        encoding: "utf8",
      }))
        if (name.endsWith(".java"))
          found[`${path}/${name}`] = linesIn(root, `${path}/${name}`).length;
    }
  return found;
}

function render({ exceptions, files }: Signatures): string {
  const sorted = <T>(record: Record<string, T>) =>
    Object.fromEntries(
      Object.entries(record).sort(([a], [b]) => (a < b ? -1 : 1)),
    );
  return `${JSON.stringify({ exceptions: sorted(exceptions), files: sorted(files) }, null, 2)}\n`;
}

/** fix 는 줄어든 만큼만 낮추고, rebuild 는 늘어난 수도 받아들인다. 둘 다 예외는 셀 것이 없어진 것만 뺀다. */
function rewritten(
  listed: Signatures,
  current: Record<string, number>,
  mode: "fix" | "rebuild",
): Signatures {
  const exceptions = Object.fromEntries(
    Object.entries(listed.exceptions).filter(([file]) => current[file] > 0),
  );
  const files: Record<string, number> = {};
  for (const [file, now] of Object.entries(current)) {
    const limit = mode === "fix" ? (listed.files[file] ?? 0) : now;
    const count = Math.min(now, limit);
    if (count > 0 && !Object.hasOwn(exceptions, file)) files[file] = count;
  }
  return { exceptions, files };
}

export function runSignatures(
  root: string,
  mode: "check" | "fix" | "rebuild",
): number {
  const path = join(root, SIGNATURES);
  const stored = JSON.parse(readFileSync(path, "utf8")) as Signatures;
  const current = countSignatures(root);
  const places = movedFiles(
    [...Object.keys(stored.files), ...Object.keys(stored.exceptions)],
    Object.keys(current),
  );
  const move = <T>(record: Record<string, T>): Record<string, T> =>
    Object.fromEntries(
      Object.entries(record).map(([file, value]) => [
        places.get(file) ?? file,
        value,
      ]),
    );
  let listed: Signatures = {
    exceptions: move(stored.exceptions),
    files: move(stored.files),
  };
  if (mode !== "check") {
    const next = rewritten(listed, current, mode);
    if (mode === "rebuild")
      for (const [file, now] of Object.entries(next.files))
        if (now > (listed.files[file] ?? 0))
          console.log(
            `rebuild 가 받아들인 선언: ${file}: ${listed.files[file] ?? 0} -> ${now}`,
          );
    listed = next;
    if (render(next) !== render(stored)) {
      writeFileSync(path, render(next));
      console.log(`${SIGNATURES} 를 고쳤다.`);
    }
  }

  const grown = Object.keys(current)
    .filter((file) => !Object.hasOwn(listed.exceptions, file))
    .filter((file) => current[file] > (listed.files[file] ?? 0))
    .sort();
  const cleared = [
    ...Object.keys(listed.files).filter(
      (file) => !current[file] || Object.hasOwn(listed.exceptions, file),
    ),
    ...Object.keys(listed.exceptions).filter((file) => !current[file]),
  ];
  const unexplained = Object.entries(listed.exceptions)
    .filter(([, reason]) => typeof reason !== "string" || reason.trim() === "")
    .map(([file]) => file);
  const lowered = Object.entries(listed.files).filter(
    ([file, limit]) => current[file] > 0 && current[file] < limit,
  );

  if (grown.length > 0) {
    console.error(
      "메서드의 인자와 반환, 필드에 타입 없는 JSON(JsonNode, ObjectNode, ArrayNode, 테스트의 Map<String, Object>)이 늘었다.",
    );
    for (const file of grown)
      console.error(
        `  ${file}: ${listed.files[file] ?? 0} -> ${current[file]}. 지금 있는 줄: ${[...new Set(linesIn(root, file))].join(", ")}`,
      );
    console.error(
      `고치는 방법:
  - 운영 코드: JSON 을 받는 곳에서 바로 record 로 읽고, 코드 사이에서는 그 record 를 주고받는다.
  - 테스트: 값을 record 나 이름 있는 만들기 함수로 만들고, 한곳에서만 JSON 으로 바꾼다.
  - 바깥에서 온 JSON 을 처음 읽는 파일만 ${SIGNATURES} 의 exceptions 에 까닭과 함께 적는다. files 의 수는 올리지 않는다.`,
    );
  }
  if (cleared.length > 0) {
    console.error(
      `타입 없는 JSON 이 없어졌거나 예외로 옮긴 파일의 줄이 ${SIGNATURES} 에 남아 있다. 같은 커밋에서 줄을 지운다. node scripts/checks/check-untyped-code.ts fix-signatures 가 지운다.`,
    );
    for (const file of cleared) console.error(`  ${file}`);
  }
  for (const file of unexplained)
    console.error(
      `${file}\n  ${SIGNATURES} 의 예외에 까닭이 비어 있다. 처음 읽는 바깥 JSON 을 적는다.`,
    );
  if (lowered.length > 0)
    console.log(
      `알림: 타입 없는 JSON 선언이 목록보다 줄어든 파일이 ${lowered.length}개다. node scripts/checks/check-untyped-code.ts fix-signatures 로 수를 낮춘다.`,
    );
  return grown.length + cleared.length + unexplained.length > 0 ? 1 : 0;
}
