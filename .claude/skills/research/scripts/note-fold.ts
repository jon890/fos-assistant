#!/usr/bin/env node
// 조사 메모(Markdown)의 절 하나를 report 보고서의 접는 절(details) HTML 로 바꿔 표준 출력에 낸다. research 스킬의 3단계가 쓴다.
//
// 사용법: node .claude/skills/research/scripts/note-fold.ts <메모.md> --title <접는 절 이름> [--heading <절 제목 줄>]
//   --heading 을 주면 그 줄 다음부터 같은 깊이나 더 얕은 제목 앞까지 옮긴다. 없으면 파일 전체를 옮긴다.
//
// 다루는 문법은 메모에 쓰는 표, 목록, 제목, 굵게, 코드, 링크, 맨 주소다. 그 밖의 줄은 문단이 된다.
// 웹에서 온 글이 섞이므로 HTML 은 모두 이스케이프하고 링크는 http 와 https 만 만든다.
//
// 종료 코드: 0 성공, 1 파일이나 절을 찾지 못함, 2 사용법 오류.
import { existsSync, readFileSync } from "node:fs";

function escape(text: string): string {
  return text
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;");
}

function inline(text: string): string {
  const kept: string[] = [];
  const keep = (html: string) => `\u0000${kept.push(html) - 1}\u0000`;
  // 자리 표시로 쓰는 문자가 메모에 있으면 지운다. 남으면 짝이 맞지 않아 아래 반복이 끝나지 않는다
  const marked = text
    .replaceAll("\u0000", "")
    .replace(/`([^`]+)`/g, (_, code: string) => keep(`<code>${escape(code)}</code>`))
    // 주소에 자리 표시가 들어가면 안쪽 링크가 바깥 링크의 속성 안에 풀린다
    // oxlint-disable-next-line no-control-regex -- 위에서 넣은 자리 표시를 주소에서 뺀다
    .replace(/\[([^\]]+)\]\((https?:\/\/[^)\s\u0000]+)\)/g, (_, label: string, url: string) =>
      keep(`<a href="${escape(url)}">${escape(label)}</a>`),
    )
    // oxlint-disable-next-line no-control-regex -- 위에서 넣은 자리 표시를 주소에서 뺀다
    .replace(/<?(https?:\/\/[^\s<>|,)*\u0000]*[^\s<>|,)*.:;\u0000])>?/g, (_, url: string) =>
      keep(`<a href="${escape(url)}">${escape(url)}</a>`),
    );
  let html = escape(marked).replace(/\*\*([^*]+)\*\*/g, "<b>$1</b>");
  // 링크 글 안에 코드가 있으면 자리 표시가 겹쳐 있어 남지 않을 때까지 되돌린다
  while (html.includes("\u0000"))
    // oxlint-disable-next-line no-control-regex -- 위에서 넣은 자리 표시다
    html = html.replace(/\u0000(\d+)\u0000/g, (_, index: string) => kept[Number(index)]);
  return html;
}

function cells(line: string): string[] {
  return line
    .trim()
    .replace(/^\||\|$/g, "")
    .split(/(?<!\\)\|/)
    .map((cell) => cell.trim().replaceAll("\\|", "|"));
}

function table(lines: string[]): string {
  const [head, ...rest] = lines.map(cells);
  const body = rest.filter((row) => !row.every((cell) => /^:?-+:?$/.test(cell)));
  const row = (tag: string, values: string[]) =>
    `<tr>${values.map((value) => `<${tag}>${inline(value)}</${tag}>`).join("")}</tr>`;
  return `<div class="tw" tabindex="0" role="region" aria-label="상세 표"><table class="wide"><thead>${row("th", head)}</thead><tbody>${body.map((values) => row("td", values)).join("\n")}</tbody></table></div>`;
}

const LIST = /^(\s*)(?:- |(\d+)\. )/;

/** 들여쓴 줄은 앞 항목의 하위 목록으로, 기호가 바뀌면 새 목록으로 만든다. */
function list(lines: string[]): string {
  const depth = (line: string) => LIST.exec(line)?.[1].length ?? 0;
  const tag = (line: string) => (LIST.exec(line)?.[2] ? "ol" : "ul");
  const out: string[] = [];
  let at = 0;
  while (at < lines.length) {
    const kind = tag(lines[at]);
    const number = LIST.exec(lines[at])?.[2];
    const own = depth(lines[at]);
    const items: string[] = [];
    while (at < lines.length && depth(lines[at]) <= own && tag(lines[at]) === kind) {
      const text = inline(lines[at].replace(LIST, ""));
      const from = (at += 1);
      while (at < lines.length && depth(lines[at]) > own) at += 1;
      items.push(`<li>${text}${at > from ? list(lines.slice(from, at)) : ""}</li>`);
    }
    const start = number && number !== "1" ? ` start="${number}"` : "";
    out.push(`<${kind}${start}>${items.join("\n")}</${kind}>`);
  }
  return out.join("\n");
}

export function toHtml(markdown: string): string {
  const lines = markdown.split("\n");
  const out: string[] = [];
  let at = 0;
  const take = (matches: (line: string) => boolean) => {
    const from = at;
    while (at < lines.length && matches(lines[at])) at += 1;
    return lines.slice(from, at);
  };
  while (at < lines.length) {
    const line = lines[at];
    if (line.startsWith("|")) {
      out.push(table(take((next) => next.startsWith("|"))));
    } else if (LIST.test(line)) {
      out.push(list(take((next) => LIST.test(next))));
    } else {
      if (/^#+ /.test(line)) out.push(`<h4>${inline(line.replace(/^#+ /, ""))}</h4>`);
      else if (line.trim()) out.push(`<p>${inline(line)}</p>`);
      at += 1;
    }
  }
  return out.join("\n");
}

export function section(markdown: string, heading: string): string | null {
  const lines = markdown.split("\n");
  const start = lines.findIndex((line) => line.trim() === heading.trim());
  if (start < 0) return null;
  const depth = /^#+/.exec(heading.trim())?.[0].length ?? 1;
  const length = lines
    .slice(start + 1)
    .findIndex((line) => (/^(#+) /.exec(line)?.[1].length ?? Infinity) <= depth);
  return lines.slice(start + 1, length < 0 ? undefined : start + 1 + length).join("\n");
}

function main(args: string[]): number {
  const option = (name: string) => {
    const index = args.indexOf(name);
    return index < 0 ? undefined : args[index + 1];
  };
  const [file] = args;
  const title = option("--title");
  if (!file || file.startsWith("--") || !title) {
    console.error("사용법: note-fold.ts <메모.md> --title <접는 절 이름> [--heading <절 제목 줄>]");
    return 2;
  }
  if (!existsSync(file)) {
    console.error(`메모 파일이 없다: ${file}`);
    return 1;
  }
  const heading = option("--heading");
  const markdown = readFileSync(file, "utf8");
  const body = heading ? section(markdown, heading) : markdown;
  if (body === null) {
    console.error(`절을 찾지 못했다: ${heading}. 파일의 제목 줄을 그대로 준다.`);
    return 1;
  }
  console.log(
    `<details>\n<summary>${escape(title)}</summary>\n<div class="body">\n${toHtml(body)}\n</div>\n</details>`,
  );
  return 0;
}

if (import.meta.main) process.exitCode = main(process.argv.slice(2));
