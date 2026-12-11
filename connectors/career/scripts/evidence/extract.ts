/**
 * plugin 로컬 실행기의 `evidence` 하위 명령이다.
 * 사용자가 준 근거 문서(PDF, DOCX, MD, TXT)를 모델이 읽을 Markdown 사본으로 바꾼다.
 * 실행 공간 이미지에 변환 도구가 있는지에 기대지 않으려고 변환 라이브러리를 번들에 넣는다.
 *
 * 사본은 읽기용이라 서식을 보존하지 않는다. 원본은 `career-evidence` 스킬이 따로 둔다.
 * 종료 코드는 0 성공, 1 변환 실패(형식이 다르거나 글이 없음), 2 사용법 오류다.
 */

import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import path from "node:path";
import { XMLParser } from "fast-xml-parser";
import { unzipSync } from "fflate";
import { extractText, getDocumentProxy } from "unpdf";

export const EVIDENCE_USAGE =
  "사용법: evidence extract --input <PDF|DOCX|MD|TXT 파일> --out <Markdown 파일>";

type Format = "pdf" | "docx" | "md" | "txt";

const FORMAT_BY_EXTENSION: Record<string, Format> = {
  pdf: "pdf",
  docx: "docx",
  md: "md",
  markdown: "md",
  txt: "txt",
};

/** 변환할 수 없는 입력이다. `code` 를 stderr 첫 줄 머리에 쓴다. */
export class EvidenceExtractError extends Error {
  constructor(
    readonly code: "EVIDENCE_UNSUPPORTED" | "EVIDENCE_NO_TEXT",
    message: string,
  ) {
    super(message);
  }
}

function startsWith(bytes: Uint8Array, prefix: number[]): boolean {
  return prefix.every((value, index) => bytes[index] === value);
}

/** 확장자로 형식을 정하고 본문 머리로 확인한다. 확장자만 믿으면 다른 파일이 들어온다. */
export function detectFormat(fileName: string, bytes: Uint8Array): Format {
  const extension = path.extname(fileName).slice(1).toLowerCase();
  const format = FORMAT_BY_EXTENSION[extension];
  if (!format)
    throw new EvidenceExtractError(
      "EVIDENCE_UNSUPPORTED",
      `받는 형식이 아니다: .${extension || "(없음)"}. PDF, DOCX, MD, TXT 만 받는다`,
    );
  if (format === "pdf" && !startsWith(bytes, [0x25, 0x50, 0x44, 0x46, 0x2d]))
    throw new EvidenceExtractError(
      "EVIDENCE_UNSUPPORTED",
      "확장자는 PDF 인데 본문이 PDF 가 아니다",
    );
  if (format === "docx" && !startsWith(bytes, [0x50, 0x4b, 0x03, 0x04]))
    throw new EvidenceExtractError(
      "EVIDENCE_UNSUPPORTED",
      "확장자는 DOCX 인데 본문이 ZIP 이 아니다",
    );
  if ((format === "md" || format === "txt") && !isUtf8Text(bytes))
    throw new EvidenceExtractError(
      "EVIDENCE_UNSUPPORTED",
      "글 파일인데 UTF-8 이 아니거나 NUL 이 들어 있다",
    );
  return format;
}

function isUtf8Text(bytes: Uint8Array): boolean {
  if (bytes.includes(0)) return false;
  try {
    new TextDecoder("utf-8", { fatal: true }).decode(bytes);
    return true;
  } catch {
    return false;
  }
}

async function pdfToMarkdown(bytes: Uint8Array): Promise<string> {
  let pages: string[];
  try {
    const document = await getDocumentProxy(bytes);
    pages = (await extractText(document, { mergePages: false })).text;
  } catch (error) {
    throw new EvidenceExtractError(
      "EVIDENCE_UNSUPPORTED",
      `PDF 를 읽지 못했다: ${error instanceof Error ? error.message : String(error)}`,
    );
  }
  if (pages.every((page) => page.trim() === ""))
    throw new EvidenceExtractError(
      "EVIDENCE_NO_TEXT",
      "PDF 에 글이 없다. 스캔한 문서면 글로 된 판을 달라고 한다",
    );
  return pages
    .map((page, index) => `## 쪽 ${index + 1}\n\n${page.trim()}\n`)
    .join("\n");
}

// fast-xml-parser 의 preserveOrder 출력이다. 요소마다 이름 하나를 키로 갖고 속성은 ":@" 에 있다.
type XmlNode = Record<string, unknown> & { ":@"?: Record<string, string> };

function nameOf(node: XmlNode): string | undefined {
  return Object.keys(node).find((key) => key !== ":@");
}

function childrenOf(node: XmlNode): XmlNode[] {
  const name = nameOf(node);
  const value = name ? node[name] : undefined;
  return Array.isArray(value) ? (value as XmlNode[]) : [];
}

function find(nodes: XmlNode[], name: string): XmlNode | undefined {
  return nodes.find((node) => nameOf(node) === name);
}

function textOf(node: XmlNode): string {
  const name = nameOf(node);
  if (name === "#text") return String(node["#text"]);
  if (name === "w:tab") return "\t";
  if (name === "w:br" || name === "w:cr") return "\n";
  if (name === "w:t") return childrenOf(node).map(textOf).join("");
  // 지운 글과 각주 참조는 읽을 사본에 넣지 않는다.
  // 콘텐츠 컨트롤의 설정(`w:sdtPr`)은 글이 아니다.
  if (
    name === "w:del" ||
    name === "w:delText" ||
    name === "w:instrText" ||
    name === "w:sdtPr"
  )
    return "";
  return childrenOf(node).map(textOf).join("");
}

function paragraphToMarkdown(paragraph: XmlNode): string {
  const properties = childrenOf(find(childrenOf(paragraph), "w:pPr") ?? {});
  const style = find(properties, "w:pStyle")?.[":@"]?.["@_w:val"] ?? "";
  const text = childrenOf(paragraph)
    .filter((child) => nameOf(child) !== "w:pPr")
    .map(textOf)
    .join("")
    .trim();
  if (text === "") return "";
  const heading = /^(?:Heading|heading)\s?([1-6])$/.exec(style);
  if (heading) return `${"#".repeat(Number(heading[1]))} ${text}`;
  if (style === "Title") return `# ${text}`;
  if (find(properties, "w:numPr") || /List/i.test(style)) return `- ${text}`;
  return text;
}

/**
 * 콘텐츠 컨트롤(`w:sdt` 의 `w:sdtContent`)과 사용자 XML(`w:customXml`)로 감싼 요소를 풀어 같은 층의 요소로 낸다.
 * 서식 파일로 만든 이력서는 본문, 표의 줄과 칸을 이렇게 감싸는 일이 많다. 풀지 않으면 그 안의 경력이 사본에서 빠진다.
 */
function unwrap(nodes: XmlNode[]): XmlNode[] {
  return nodes.flatMap((node) => {
    const name = nameOf(node);
    if (name === "w:sdt")
      return unwrap(childrenOf(find(childrenOf(node), "w:sdtContent") ?? {}));
    if (name === "w:customXml") return unwrap(childrenOf(node));
    return [node];
  });
}

/** 표의 줄마다 칸 글의 목록이다. 칸 안의 표(중첩 표)는 그 칸의 글로 펼친다. */
function tableRows(table: XmlNode): string[][] {
  return unwrap(childrenOf(table))
    .filter((child) => nameOf(child) === "w:tr")
    .map((row) =>
      unwrap(childrenOf(row))
        .filter((cell) => nameOf(cell) === "w:tc")
        .map((cell) => cellText(cell)),
    )
    .filter((cells) => cells.length > 0);
}

/**
 * 칸 하나의 글이다. 문단은 공백으로, 칸 안의 표는 칸을 「 / 」, 줄을 「; 」 로 이어 한 줄로 만든다.
 * Markdown 표 칸에는 표를 넣을 수 없어 글만 남긴다. 빼면 그 안의 경력이 사본에서 사라진다.
 */
function cellText(cell: XmlNode): string {
  return unwrap(childrenOf(cell))
    .map((child) => {
      const name = nameOf(child);
      if (name === "w:p") return paragraphToMarkdown(child);
      if (name === "w:tbl")
        return tableRows(child)
          .map((cells) => cells.filter(Boolean).join(" / "))
          .filter(Boolean)
          .join("; ");
      return "";
    })
    .filter(Boolean)
    .join(" ")
    .replaceAll("|", "\\|")
    .replaceAll("\n", " ");
}

function tableToMarkdown(table: XmlNode): string {
  const rows = tableRows(table);
  if (rows.length === 0) return "";
  const width = Math.max(...rows.map((cells) => cells.length));
  const line = (cells: string[]) =>
    `| ${Array.from({ length: width }, (_, index) => cells[index] ?? "").join(" | ")} |`;
  return [
    line(rows[0]!),
    line(Array(width).fill("---")),
    ...rows.slice(1).map(line),
  ].join("\n");
}

function docxToMarkdown(bytes: Uint8Array): string {
  let files: Record<string, Uint8Array>;
  try {
    files = unzipSync(bytes, {
      filter: (file) => file.name === "word/document.xml",
    });
  } catch {
    throw new EvidenceExtractError(
      "EVIDENCE_UNSUPPORTED",
      "DOCX 의 ZIP 을 풀지 못했다",
    );
  }
  const xml = files["word/document.xml"];
  if (!xml)
    throw new EvidenceExtractError(
      "EVIDENCE_UNSUPPORTED",
      "DOCX 가 아니다. word/document.xml 이 없다",
    );
  // 글 조각을 숫자로 바꾸지 않는다. 바꾸면 `2021.10` 이 `2021.1`, `007` 이 `7` 이 되어 근거 사본의 기간과 번호가 달라진다.
  const parser = new XMLParser({
    preserveOrder: true,
    ignoreAttributes: false,
    trimValues: false,
    processEntities: true,
    parseTagValue: false,
  });
  const root = parser.parse(new TextDecoder().decode(xml)) as XmlNode[];
  const body = childrenOf(
    find(childrenOf(find(root, "w:document") ?? {}), "w:body") ?? {},
  );
  const blocks = unwrap(body)
    .map((node) =>
      nameOf(node) === "w:p"
        ? paragraphToMarkdown(node)
        : nameOf(node) === "w:tbl"
          ? tableToMarkdown(node)
          : "",
    )
    .filter((block) => block !== "");
  if (blocks.length === 0)
    throw new EvidenceExtractError("EVIDENCE_NO_TEXT", "DOCX 에 글이 없다");
  return `${blocks.join("\n\n")}\n`;
}

/** 입력 파일 하나를 Markdown 으로 바꾼 글을 돌려준다. */
export async function extractEvidence(
  inputPath: string,
): Promise<{ format: Format; markdown: string }> {
  const bytes = new Uint8Array(readFileSync(inputPath));
  const format = detectFormat(inputPath, bytes);
  if (format === "pdf") return { format, markdown: await pdfToMarkdown(bytes) };
  if (format === "docx") return { format, markdown: docxToMarkdown(bytes) };
  return { format, markdown: new TextDecoder().decode(bytes) };
}

function option(args: string[], name: string): string | undefined {
  const index = args.indexOf(name);
  return index >= 0 ? args[index + 1] : undefined;
}

export async function runEvidenceCommand(args: string[]): Promise<number> {
  const [command, ...rest] = args;
  const input = option(rest, "--input");
  const out = option(rest, "--out");
  if (
    command !== "extract" ||
    !input ||
    !out ||
    input.startsWith("--") ||
    out.startsWith("--")
  ) {
    console.error(EVIDENCE_USAGE);
    return 2;
  }
  try {
    const { format, markdown } = await extractEvidence(input);
    mkdirSync(path.dirname(path.resolve(out)), { recursive: true });
    writeFileSync(out, markdown, "utf8");
    console.log(
      JSON.stringify(
        {
          schemaVersion: 1,
          action: "extract",
          ok: true,
          input,
          out,
          format,
          chars: markdown.length,
        },
        null,
        2,
      ),
    );
    return 0;
  } catch (error) {
    if (error instanceof EvidenceExtractError)
      console.error(`${error.code}: ${error.message}`);
    else console.error(error instanceof Error ? error.message : String(error));
    return 1;
  }
}
