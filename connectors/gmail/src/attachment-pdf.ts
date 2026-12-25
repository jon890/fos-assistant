import { getDocumentProxy } from "unpdf";
import {
  ATTACHMENT_PAGES_MAX,
  ATTACHMENT_PAGES_SCAN_MAX,
  ATTACHMENT_TEXT_MAX_CHARS,
} from "./constants.ts";
import {
  cleanText,
  cutAt,
  hasUnmappedText,
  readableBullets,
  Unreadable,
} from "./attachment-extract.ts";
import type { ExtractRequest, ExtractResult } from "./attachment-process.ts";
// Adobe 의 한글 CMap 이다. pdfjs-dist 6.5.438 의 cmaps/ 에서 한글 것만 base64 로 옮겼고 라이선스는 korean-cmaps.LICENSE 다.
// 글꼴을 넣지 않은 국내 PDF 는 이 표가 있어야 글자로 읽힌다.
import KOREAN_CMAPS from "./korean-cmaps.json";

type PdfDocument = Awaited<ReturnType<typeof getDocumentProxy>>;

async function open(bytes: Uint8Array) {
  let missing = false;
  /** PDF.js 가 찾는 자료를 묶음 안에서만 준다. 파일이나 네트워크를 읽지 않는다. */
  class BundledData {
    async fetch({ filename }: { filename: string }) {
      const cmaps: Record<string, string> = KOREAN_CMAPS;
      if (Object.hasOwn(cmaps, filename))
        return Uint8Array.fromBase64(cmaps[filename]!);
      if (filename.endsWith(".bcmap")) missing = true;
      throw new Error("PDF_DATA_NOT_BUNDLED");
    }
  }
  try {
    const document = await getDocumentProxy(bytes, {
      BinaryDataFactory: BundledData,
      cMapUrl: "bundled/",
      cMapPacked: true,
      useWorkerFetch: false,
      useSystemFonts: false,
      verbosity: 0,
    });
    return { document, missingFont: () => missing };
  } catch (error) {
    throw new Unreadable(
      error instanceof Error && error.name === "PasswordException"
        ? "password_required"
        : "damaged",
    );
  }
}

async function pageText(document: PdfDocument, number: number) {
  const page = await document.getPage(number);
  const { items } = await page.getTextContent();
  page.cleanup();
  const raw = readableBullets(
    items
      .map((item) =>
        "str" in item ? item.str + (item.hasEOL ? "\n" : "") : "",
      )
      .join(""),
  );
  return { text: cleanText(raw).trim(), unmapped: hasUnmappedText(raw) };
}

/** `startPage` 의 `startChar` 부터 글자 수나 쪽 수 상한까지 읽는다. 쪽마다 앞에 쪽 번호를 붙인다. */
export async function extractPdf(
  request: ExtractRequest,
): Promise<ExtractResult> {
  const { document, missingFont } = await open(request.bytes);
  const total = document.numPages;
  if (request.startPage > total) return { reason: "out_of_range" };

  const sections: string[] = [];
  const blank: number[] = [];
  let room = ATTACHMENT_TEXT_MAX_CHARS;
  let startChar = request.startChar;
  let next: { startPage: number; startChar: number } | null = null;
  let incomplete = false;
  let number = request.startPage;
  for (; number <= total; number += 1) {
    if (
      room <= 0 ||
      sections.length >= ATTACHMENT_PAGES_MAX ||
      number - request.startPage >= ATTACHMENT_PAGES_SCAN_MAX
    ) {
      next = { startPage: number, startChar: 0 };
      break;
    }
    const { text, unmapped } = await pageText(document, number);
    incomplete ||= unmapped;
    if (startChar > 0 && startChar >= text.length)
      return { reason: "out_of_range" };
    if (!text) {
      blank.push(number);
      continue;
    }
    const end = cutAt(text, startChar + room);
    sections.push(`[${number}쪽]\n${text.slice(startChar, end)}`);
    room -= end - startChar;
    if (end < text.length) {
      next = { startPage: number, startChar: end };
      number += 1;
      break;
    }
    startChar = 0;
  }
  if (!sections.length && request.startPage === 1 && !next)
    return { reason: "no_text" };
  return {
    text: sections.join("\n\n"),
    next,
    pages: { total, first: request.startPage, last: number - 1, blank },
    incomplete: incomplete || missingFont(),
  };
}
