/** 본문의 `[[key]]` 가 가리키는 주제 문서다. */
export type TopicTarget = { id: number; title: string };

const FENCE = /^( {0,3})(`{3,}|~{3,})(.*)$/;

/**
 * 지식 문서 본문의 `[[key]]` 를 그 주제 문서로 가는 마크다운 링크로 바꾼다.
 * 없는 key 는 링크 없이 "없는 문서" 로 둔다.
 * 코드 울타리와 한 줄 안의 인라인 코드는 원문 그대로 둔다. 그 안의 기호를 링크로 바꾸면 예제가 깨진다.
 */
export function linkTopicKeys(
  source: string,
  topics: ReadonlyMap<string, TopicTarget>,
): string {
  const newline = source.includes("\r\n") ? "\r\n" : "\n";
  let fence: { char: string; length: number } | null = null;
  const lines = source.split(/\r?\n/).map((line) => {
    const marker = fenceMarker(line);
    if (fence) {
      if (
        marker &&
        marker.char === fence.char &&
        marker.length >= fence.length &&
        marker.rest.trim() === ""
      ) {
        fence = null;
      }
      return line;
    }
    if (marker) {
      fence = { char: marker.char, length: marker.length };
      return line;
    }
    return replaceOutsideInlineCode(line, topics);
  });
  return lines.join(newline);
}

function fenceMarker(
  line: string,
): { char: string; length: number; rest: string } | null {
  const match = FENCE.exec(line);
  if (!match) return null;
  return {
    char: match[2][0] ?? "`",
    length: match[2].length,
    rest: match[3] ?? "",
  };
}

function replaceOutsideInlineCode(
  line: string,
  topics: ReadonlyMap<string, TopicTarget>,
): string {
  let result = "";
  let index = 0;
  while (index < line.length) {
    if (line[index] === "`") {
      let ticks = 0;
      while (line[index + ticks] === "`") ticks += 1;
      const marker = "`".repeat(ticks);
      const close = line.indexOf(marker, index + ticks);
      if (close === -1) return result + line.slice(index);
      result += line.slice(index, close + ticks);
      index = close + ticks;
      continue;
    }
    const next = line.indexOf("`", index);
    const end = next === -1 ? line.length : next;
    result += replaceWiki(line.slice(index, end), topics);
    index = end;
  }
  return result;
}

function replaceWiki(
  text: string,
  topics: ReadonlyMap<string, TopicTarget>,
): string {
  return text.replace(
    /\[\[([a-z0-9][a-z0-9-]{0,127})\]\]/g,
    (_match, key: string) => {
      const target = topics.get(key);
      if (!target) return `${key} (없는 문서)`;
      return `[${escapeLabel(target.title)}](/memory?memory=${target.id})`;
    },
  );
}

/** 제목의 대괄호가 링크 문법을 끊지 않게 한다. */
function escapeLabel(title: string): string {
  return title
    .replace(/\r?\n/g, " ")
    .replace(/[\\[\]]/g, (char) => `\\${char}`);
}
