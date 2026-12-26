/**
 * `evidence extract` 테스트가 쓰는 문서를 만든다. 실제 사람과 회사가 아닌 가상 내용이다.
 * 저장소의 `fixtures/sample-career.pdf`, `sample-career.docx` 도 이 함수로 만들었다(번들 테스트가 경로로 읽는다).
 */
import { strToU8, zipSync } from "fflate";

/** Helvetica 글 줄을 담은 한 쪽 PDF. 줄이 비면 글 없는 PDF 다. */
export function makePdf(lines: string[]): Uint8Array {
  const content =
    lines.length === 0
      ? ""
      : "BT /F1 12 Tf 72 720 Td " +
        lines
          .map((line, index) => `${index ? "0 -16 Td " : ""}(${line}) Tj`)
          .join(" ") +
        " ET";
  const objects = [
    "<< /Type /Catalog /Pages 2 0 R >>",
    "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
    "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>",
    `<< /Length ${content.length} >>\nstream\n${content}\nendstream`,
    "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
  ];
  let out = "%PDF-1.4\n";
  const offsets: number[] = [];
  objects.forEach((object, index) => {
    offsets.push(out.length);
    out += `${index + 1} 0 obj\n${object}\nendobj\n`;
  });
  const xref = out.length;
  out += `xref\n0 ${objects.length + 1}\n0000000000 65535 f \n${offsets.map((offset) => `${String(offset).padStart(10, "0")} 00000 n \n`).join("")}`;
  out += `trailer\n<< /Size ${objects.length + 1} /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF\n`;
  return new TextEncoder().encode(out);
}

const W =
  'xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"';

function escape(text: string): string {
  return text
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;");
}

export function paragraph(
  text: string,
  style?: string,
  listItem = false,
): string {
  const properties =
    style || listItem
      ? `<w:pPr>${style ? `<w:pStyle w:val="${style}"/>` : ""}${listItem ? '<w:numPr><w:ilvl w:val="0"/><w:numId w:val="1"/></w:numPr>' : ""}</w:pPr>`
      : "";
  return `<w:p>${properties}<w:r><w:t xml:space="preserve">${escape(text)}</w:t></w:r></w:p>`;
}

export function table(rows: string[][]): string {
  return `<w:tbl>${rows.map((cells) => `<w:tr>${cells.map((cell) => `<w:tc>${paragraph(cell)}</w:tc>`).join("")}</w:tr>`).join("")}</w:tbl>`;
}

/** 본문 블록(문단, 표의 XML)으로 DOCX 를 만든다. */
export function makeDocx(blocks: string[]): Uint8Array {
  return zipSync({
    "[Content_Types].xml": strToU8(
      '<?xml version="1.0"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"/>',
    ),
    "word/document.xml": strToU8(
      `<?xml version="1.0" encoding="UTF-8"?><w:document ${W}><w:body>${blocks.join("")}</w:body></w:document>`,
    ),
  });
}

/** `.docx` 이름을 붙인 일반 ZIP 이다. */
export function makePlainZip(): Uint8Array {
  return zipSync({ "notes.txt": strToU8("not a word document") });
}

/**
 * ZIP64 표시만 있고 ZIP64 추가 필드가 없는 깨진 DOCX 를 만든다.
 * 중앙 디렉터리의 크기 칸이 0xFFFFFFFF 인데 추가 필드가 비어 있다.
 * fflate 0.8.2 의 `unzipSync` 는 이 파일에서 끝나지 않았다(CVE-2026-45820).
 */
export function makeBrokenZip64(): Uint8Array {
  const name = strToU8("word/document.xml");
  const local = new Uint8Array(30 + name.length);
  const localView = new DataView(local.buffer);
  localView.setUint32(0, 0x04034b50, true);
  localView.setUint16(26, name.length, true);
  local.set(name, 30);

  const central = new Uint8Array(46 + name.length);
  const centralView = new DataView(central.buffer);
  centralView.setUint32(0, 0x02014b50, true);
  centralView.setUint32(20, 0xffffffff, true);
  centralView.setUint32(24, 0xffffffff, true);
  centralView.setUint16(28, name.length, true);
  central.set(name, 46);

  const centralOffset = local.length;
  const zip64EndOffset = centralOffset + central.length;
  const zip64End = new Uint8Array(56);
  const zip64EndView = new DataView(zip64End.buffer);
  zip64EndView.setUint32(0, 0x06064b50, true);
  zip64EndView.setBigUint64(4, 44n, true);
  zip64EndView.setBigUint64(24, 1n, true);
  zip64EndView.setBigUint64(32, 1n, true);
  zip64EndView.setBigUint64(40, BigInt(central.length), true);
  zip64EndView.setBigUint64(48, BigInt(centralOffset), true);

  const locator = new Uint8Array(20);
  const locatorView = new DataView(locator.buffer);
  locatorView.setUint32(0, 0x07064b50, true);
  locatorView.setBigUint64(8, BigInt(zip64EndOffset), true);
  locatorView.setUint32(16, 1, true);

  const end = new Uint8Array(22);
  const endView = new DataView(end.buffer);
  endView.setUint32(0, 0x06054b50, true);
  endView.setUint16(8, 0xffff, true);
  endView.setUint16(10, 0xffff, true);
  endView.setUint32(12, central.length, true);
  endView.setUint32(16, 0xffffffff, true);

  const parts = [local, central, zip64End, locator, end];
  const bytes = new Uint8Array(
    parts.reduce((sum, part) => sum + part.length, 0),
  );
  let offset = 0;
  for (const part of parts) {
    bytes.set(part, offset);
    offset += part.length;
  }
  return bytes;
}

export const SAMPLE_DOCX_BLOCKS = [
  paragraph("경력기술서", "Title"),
  paragraph("가상물류 주식회사", "Heading2"),
  paragraph("주문 처리 API 의 지연을 줄였다."),
  paragraph("캐시 도입", undefined, true),
  table([
    ["기간", "역할"],
    ["2021-2023", "백엔드 개발"],
  ]),
];

export const SAMPLE_PDF_LINES = [
  "Example Logistics Inc.",
  "Backend engineer, order API",
];
