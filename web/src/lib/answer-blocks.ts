/**
 * 에이전트의 답을 마크다운 조각과 블록 조각으로 나눈다.
 *
 * 블록마다의 파서는 각자 파일(`ask.ts`, `result-block.ts`)에 있다. 이 파일은 블록이 어디서 열리고 닫히는지만 본다.
 * 블록은 쓴 순서대로 그 자리에 조각으로 남는다.
 * 서버 짝은 backend `AnswerBlocks` 이고 사례 표 `test/fixtures/ask-answered.json`, `test/fixtures/result-block.json` 을 두 쪽 테스트가
 * 함께 읽는다.
 */
import { ASK_CLOSE, ASK_OPEN, parseAsk, type Ask } from "./ask.ts";
import { asCodeBlock } from "./block-text.ts";
import {
  parseResult,
  RESULT_CLOSE,
  RESULT_OPEN,
  type ResultBlock,
} from "./result-block.ts";

export type AnswerSegment =
  | { kind: "markdown"; text: string }
  | { kind: "ask"; ask: Ask }
  | { kind: "result"; result: ResultBlock };

/** 열린 블록의 종류와 지금까지 모은 줄이다 */
type OpenBlock = { kind: "ask" | "result"; lines: string[] };

/**
 * 답을 마크다운 조각과 카드 조각으로 나눈다.
 *
 * 코드 블록 안의 `<ask>` 와 `<result>` 는 예시로 적은 것이라 카드로 읽지 않는다.
 * 스트리밍 중에 닫히지 않은 블록은 그 자리부터 그리지 않는다. 반쯤 온 태그가 글자로 번쩍이지 않게 한다.
 */
export function splitAnswer(
  content: string,
  streaming = false,
): AnswerSegment[] {
  const segments: AnswerSegment[] = [];
  const lines = content.split("\n");
  let markdown: string[] = [];
  let block: OpenBlock | null = null;
  let fence: string | null = null;

  const flushMarkdown = () => {
    const text = markdown.join("\n");
    if (text.trim().length > 0) segments.push({ kind: "markdown", text });
    markdown = [];
  };

  for (const line of lines) {
    const trimmed = line.trim();
    if (block !== null) {
      block.lines.push(line);
      if (trimmed === (block.kind === "ask" ? ASK_CLOSE : RESULT_CLOSE)) {
        flushMarkdown();
        segments.push(closedSegment(block));
        block = null;
      }
      continue;
    }
    const fenceMark = /^(`{3,}|~{3,})/.exec(trimmed)?.[1];
    if (fenceMark) {
      // 여는 펜스는 뒤에 언어 이름이 붙어도 된다. 닫는 펜스는 같은 문자로 같거나 긴 펜스만 있는 줄이다.
      // 열린 블록 안의 "```js" 는 CommonMark 에서 코드 블록의 내용이다.
      if (fence === null) fence = fenceMark;
      else if (
        /^(`{3,}|~{3,})\s*$/.test(trimmed) &&
        fenceMark.startsWith(fence)
      )
        fence = null;
      markdown.push(line);
      continue;
    }
    // 네 칸 이상 들여쓴 줄은 마크다운의 코드 블록이라 예시로 본다.
    const indent = line.length - line.trimStart().length;
    const opens = fence === null && indent <= 3 ? openingKind(trimmed) : null;
    if (opens) {
      block = { kind: opens, lines: [line] };
      continue;
    }
    markdown.push(line);
  }

  // 스트리밍 중 마지막 줄이 여는 줄의 앞부분까지만 왔으면 그 줄을 아직 그리지 않는다.
  const tail = markdown.at(-1)?.trim() ?? "";
  if (
    streaming &&
    block === null &&
    fence === null &&
    tail.length > 0 &&
    partialOpening(tail)
  ) {
    markdown.pop();
  }

  if (block !== null && !streaming) {
    // 끝까지 닫히지 않은 블록은 에이전트가 형식을 어긴 것이다. 버리지 않고 원문을 보인다.
    markdown.push(asCodeBlock(block.lines.join("\n")));
  }
  flushMarkdown();
  return segments;
}

function openingKind(trimmed: string): OpenBlock["kind"] | null {
  if (trimmed === ASK_OPEN) return "ask";
  if (RESULT_OPEN.test(trimmed)) return "result";
  return null;
}

/** 아직 다 오지 않은 여는 줄이다. `<result` 는 속성이 길어 여러 조각에 걸쳐 온다. */
function partialOpening(tail: string): boolean {
  return (
    ASK_OPEN.startsWith(tail) ||
    "<result".startsWith(tail) ||
    tail.startsWith("<result ")
  );
}

/** 닫힌 블록을 읽는다. 모양이 어긋나면 원문을 코드 블록으로 보인다. */
function closedSegment(block: OpenBlock): AnswerSegment {
  const raw = block.lines.join("\n");
  if (block.kind === "ask") {
    const ask = parseAsk(raw);
    if (ask) return { kind: "ask", ask };
  } else {
    const result = parseResult(raw);
    if (result) return { kind: "result", result };
  }
  return { kind: "markdown", text: asCodeBlock(raw) };
}
