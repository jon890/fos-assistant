/**
 * 에이전트의 답을 마크다운 조각과 블록 조각으로 나눈다.
 *
 * 블록마다의 파서는 각자 파일(`ask.ts`)에 있다. 이 파일은 블록이 어디서 열리고 닫히는지만 본다.
 */
import { ASK_CLOSE as CLOSE, ASK_OPEN as OPEN, parseAsk, type Ask } from "./ask.ts";
import { asCodeBlock } from "./block-text.ts";

export type AnswerSegment =
  { kind: "markdown"; text: string } | { kind: "ask"; ask: Ask };

/**
 * 답을 마크다운 조각과 카드 조각으로 나눈다.
 *
 * 코드 블록 안의 `<ask>` 는 예시로 적은 것이라 카드로 읽지 않는다.
 * 스트리밍 중에 닫히지 않은 `<ask>` 는 그 자리부터 그리지 않는다. 반쯤 온 태그가 글자로 번쩍이지 않게 한다.
 */
export function splitAnswer(
  content: string,
  streaming = false,
): AnswerSegment[] {
  const segments: AnswerSegment[] = [];
  const lines = content.split("\n");
  let markdown: string[] = [];
  let block: string[] | null = null;
  let fence: string | null = null;

  const flushMarkdown = () => {
    const text = markdown.join("\n");
    if (text.trim().length > 0) segments.push({ kind: "markdown", text });
    markdown = [];
  };

  for (const line of lines) {
    const trimmed = line.trim();
    if (block !== null) {
      block.push(line);
      if (trimmed === CLOSE) {
        flushMarkdown();
        const raw = block.join("\n");
        const ask = parseAsk(raw);
        segments.push(
          ask
            ? { kind: "ask", ask }
            : { kind: "markdown", text: asCodeBlock(raw) },
        );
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
    if (fence === null && trimmed === OPEN && indent <= 3) {
      block = [line];
      continue;
    }
    markdown.push(line);
  }

  // 스트리밍 중 마지막 줄이 `<ask>` 의 앞부분까지만 왔으면 그 줄을 아직 그리지 않는다.
  const tail = markdown.at(-1)?.trim() ?? "";
  if (
    streaming &&
    block === null &&
    fence === null &&
    tail.length > 0 &&
    OPEN.startsWith(tail)
  ) {
    markdown.pop();
  }

  if (block !== null && !streaming) {
    // 끝까지 닫히지 않은 블록은 에이전트가 형식을 어긴 것이다. 버리지 않고 원문을 보인다.
    markdown.push(asCodeBlock(block.join("\n")));
  }
  flushMarkdown();
  return segments;
}
