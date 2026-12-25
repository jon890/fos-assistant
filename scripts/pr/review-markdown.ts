// 모델이 쓴 글을 GitHub 댓글의 글, 표, 흐름도로 바꾼다. 글이 표나 접는 칸, 숨은 기록을 깨지 못하게 자리마다 이스케이프한다.

/** 여러 줄로 쓰는 글. 코드 밖의 HTML 은 글자로 보이게 한다. 백틱 안은 GitHub 가 사람을 부르지 않아 그대로 둔다. */
export function plain(text: string): string {
  const safe = text
    .trim()
    .split(/(```[\s\S]*?```|`[^`\n]*`)/)
    .map((part, index) =>
      index % 2 === 1
        ? // GitHub 가 우리와 다르게 짝지은 백틱 안에서도 접는 태그로 읽히지 않게 한다. 보이는 글자는 같다.
          part.replace(/<(?=\/?(?:details|summary)\b)/gi, "<\u200b")
        : unmention(part).replace(/<(?=[a-z/!?])/gi, "&lt;"),
    )
    .join("")
    .replaceAll("<!--", "&lt;!--");
  return closed(safe);
}

/** 닫지 않은 코드 블록을 닫는다. 그대로 두면 댓글의 나머지가 모두 코드가 된다. */
export function closed(text: string): string {
  let open = "";
  let indent = "";
  for (const line of text.split("\n")) {
    if (open) {
      // 같은 문자로 같거나 더 길게 쓴 줄만 닫는다.
      const end = /^ {0,3}(`{3,}|~{3,})[ \t]*$/.exec(line)?.[1] ?? "";
      if (end.startsWith(open)) open = "";
    } else {
      open = opening(line);
      indent = /^ */.exec(line)![0];
    }
  }
  // 목록 안의 블록은 여는 줄만큼 들여 써야 닫힌다. 줄 머리에 쓰면 목록이 끝나고 새 블록이 열린다.
  return open ? `${text}\n${indent}${open}` : text;
}

/** 이름표 뒤에 글을 붙인다. 코드 블록은 줄 머리에서만 열리므로 그때는 줄을 바꾼다. */
export function labeled(label: string, text: string): string {
  return `${label}${opening(text.split("\n")[0]) ? "\n\n" : " "}${text}`;
}

/** 코드 블록을 여는 표시. 백틱 블록은 뒤의 설명에 백틱이 없어야 한다. 있으면 줄 안의 코드다. */
function opening(line: string): string {
  return /^ {0,3}(`{3,}(?=[^`]*$)|~{3,})/.exec(line)?.[1] ?? "";
}

/** 한 줄로 쓰는 글. 표의 칸과 `<summary>`, 링크 글, 목록에 함께 쓴다. 서식 가운데 백틱 코드만 살린다. */
export function inline(text: string): string {
  return (
    oneLine(text)
      // 길이가 같은 백틱끼리 짝지은 것만 코드다. 세 칸마다 글, 백틱, 코드가 온다.
      .split(/(?<!`)(`+)(?!`)(.+?)(?<!`)\1(?!`)/)
      .map((part, index) => {
        if (index % 3 === 1) return "";
        return index % 3 === 2
          ? `<code>${entities(part)}</code>`
          : entities(unmention(part));
      })
      .join("")
  );
}

export function table(head: string[], rows: string[][]): string {
  return [head, head.map(() => "---"), ...rows]
    .map((cells) => `| ${cells.join(" | ")} |`)
    .join("\n");
}

/** 접는 칸. 제목은 HTML 로 읽히므로 inline 을 거친 글만 준다. */
export function folded(title: string, content: string): string {
  return `<details>\n<summary>${title}</summary>\n\n${content}\n\n</details>`;
}

export function steps(list: string[]): string {
  return list
    .map((step, index) => `${index + 1}. ${inline(unnumbered(step))}`)
    .join("\n");
}

/** 단계를 차례로 이은 흐름도. 모델은 단계의 글만 주고 mermaid 문법은 여기서만 만든다. */
export function flowchart(list: string[]): string {
  const nodes = list.map((step, index) => {
    const kind =
      index === 0 ? "first" : index === list.length - 1 ? "wrong" : "middle";
    return `  s${index + 1}["${label(step)}"]:::${kind}`;
  });
  return [
    "```mermaid",
    "---",
    "config:",
    "  look: handDrawn",
    "---",
    "flowchart TD",
    ...nodes,
    `  ${list.map((_, index) => `s${index + 1}`).join(" --> ")}`,
    "  classDef first fill:#dbeafe,stroke:#2563eb,color:#1e3a8a",
    "  classDef middle fill:#f3f4f6,stroke:#6b7280,color:#111827",
    "  classDef wrong fill:#fee2e2,stroke:#dc2626,color:#7f1d1d",
    "```",
  ].join("\n");
}

function oneLine(text: string): string {
  return text.replace(/\s+/g, " ").trim();
}

/** 번호는 우리가 붙인다. 목록 표시로 시작하는 칸은 mermaid 가 그리지 못하기도 한다. */
function unnumbered(text: string): string {
  return oneLine(text).replace(/^(?:(?:\d+[.)]|[-*+])\s+)+/, "");
}

function unmention(text: string): string {
  return text.replace(/@(?=[A-Za-z0-9])/g, "@\u200b");
}

/** 숫자 엔티티는 글자로만 보이고 Markdown 이나 HTML 의 문법이 되지 못한다. */
function entities(text: string): string {
  return text.replace(
    /[&<>"'|[\]*_~`\\$]/g,
    (char) =>
      ({ "&": "&amp;", "<": "&lt;", ">": "&gt;" })[char] ??
      `&#${char.charCodeAt(0)};`,
  );
}

/** mermaid 의 따옴표 글. 글자와 숫자, 흔한 문장 부호가 아니면 모두 mermaid 의 `#번호;` 로 바꾼다. */
function label(text: string): string {
  return unnumbered(text)
    .replaceAll("`", "")
    .replace(
      /[^\p{L}\p{M}\p{N} .,:/()-]/gu,
      (char) => `#${char.codePointAt(0)};`,
    );
}
