import { ATTACHMENT_TEXT_MAX_CHARS } from "./constants.ts";
import { plainHtml } from "./html.ts";
import type { ExtractRequest, ExtractResult } from "./attachment-process.ts";

/** 읽지 못한 까닭이 정해진 실패다. 그 밖의 예외는 깨진 파일로 본다. */
export class Unreadable extends Error {
  constructor(
    readonly reason: "password_required" | "damaged" | "too_complex",
  ) {
    super(reason);
  }
}

const startsWith = (bytes: Uint8Array, prefix: number[]) =>
  prefix.every((value, index) => bytes[index] === value);

/** 이름과 상관없이 내용이 Windows, Linux, macOS 실행 파일이면 참이다. 같은 글자로 시작하는 글 파일에는 NUL 이 없다. */
function isExecutable(bytes: Uint8Array) {
  if (!bytes.subarray(0, 1024).includes(0)) return false;
  return [
    [0x4d, 0x5a],
    [0x7f, 0x45, 0x4c, 0x46],
    [0xcf, 0xfa, 0xed, 0xfe],
    [0xce, 0xfa, 0xed, 0xfe],
    [0xca, 0xfe, 0xba, 0xbe],
  ].some((magic) => startsWith(bytes, magic));
}

const UTF8_CHARSET = /^utf-?8$/i;
/** 메일 프로그램이 내용을 보지 않고 적기도 하는 표시다. 국내 EUC-KR 파일에도 붙는다. */
const WESTERN_CHARSET = /^(?:(?:us-)?ascii|iso-?8859-1|latin-?1)$/i;

/**
 * 글 파일을 읽는다. UTF-8 로 맞게 읽히면 그 값을 쓰고, 아니면 메일이나 HTML 이 적은 글자 집합을,
 * 그것도 없으면 국내 은행과 엑셀이 흔히 쓰는 EUC-KR(CP949) 로 읽는다.
 * 서유럽 글자 집합이라고 적었으면 EUC-KR 로 맞게 읽히지 않을 때만 적힌 대로 읽는다.
 */
function decodeText(bytes: Uint8Array, charset: string, html: boolean) {
  if (startsWith(bytes, [0xff, 0xfe]))
    return new TextDecoder("utf-16le").decode(bytes);
  if (startsWith(bytes, [0xfe, 0xff]))
    return new TextDecoder("utf-16be").decode(bytes);
  try {
    return new TextDecoder("utf-8", { fatal: true }).decode(bytes);
  } catch {
    // UTF-8 이 아니다.
  }
  const head = new TextDecoder("latin1").decode(bytes.subarray(0, 4096));
  const meta = html
    ? /<meta[^>]{0,200}charset\s*=\s*["']?([\w-]+)/i.exec(head)?.[1]
    : undefined;
  const labels = [charset, meta].filter(
    (label) => label && !UTF8_CHARSET.test(label),
  );
  const western = labels.some((label) => WESTERN_CHARSET.test(label!));
  for (const label of labels) {
    if (WESTERN_CHARSET.test(label!)) continue;
    try {
      return new TextDecoder(label).decode(bytes);
    } catch {
      // 모르는 글자 집합이다.
    }
  }
  try {
    return new TextDecoder("euc-kr", { fatal: western }).decode(bytes);
  } catch {
    // TextDecoder 는 us-ascii 와 iso-8859-1 을 모두 windows-1252 로 읽는다.
    return new TextDecoder("windows-1252").decode(bytes);
  }
}

/**
 * 글꼴이 글자를 알려 주지 않아 제어 문자, 사용자 정의 영역 글자, 대체 문자로 나온 글이 있으면 참이다.
 * `cleanText` 가 제어 문자를 지우면 금액 같은 글이 표시 없이 빠지므로 지우기 전에 본다.
 */
export const hasUnmappedText = (value: string) =>
  /[^\P{Cc}\t\n\r]|\p{Co}|\ufffd/u.test(value);

/** 줄바꿈과 탭이 아닌 제어 문자를 뺀다. JSON 결과를 부풀리기만 하고 뜻이 없다. */
export const cleanText = (value: string) =>
  value
    .replace(/\r\n?/g, "\n")
    .replace(/[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]/g, "");

/** 글을 자를 자리다. 두 칸짜리 글자(이모지 등)의 가운데에서 자르지 않는다. */
export function cutAt(value: string, end: number) {
  if (end >= value.length) return value.length;
  const code = value.charCodeAt(end - 1);
  return code >= 0xd800 && code <= 0xdbff ? end - 1 : end;
}

/** 쪽이 없는 파일의 글을 `startChar` 부터 상한까지 자른다. */
function sliceText(value: string, request: ExtractRequest): ExtractResult {
  if (!value.trim()) return { reason: "no_text" };
  if (request.startPage !== 1 || request.startChar >= value.length)
    return { reason: "out_of_range" };
  const end = cutAt(value, request.startChar + ATTACHMENT_TEXT_MAX_CHARS);
  return {
    text: value.slice(request.startChar, end),
    next: end < value.length ? { startPage: 1, startChar: end } : null,
  };
}

async function read(request: ExtractRequest): Promise<ExtractResult> {
  const { bytes, format, charset } = request;
  if (isExecutable(bytes)) return { reason: "executable" };
  if (format === "pdf") {
    const { extractPdf } = await import("./attachment-pdf.ts");
    return extractPdf(request);
  }
  if (format === "docx" || format === "xlsx") {
    const { officeText } = await import("./attachment-office.ts");
    return sliceText(cleanText(officeText(bytes, format)), request);
  }
  const decoded = decodeText(bytes, charset, format === "html");
  // 글 파일에는 NUL 이 없다. 이름만 글 파일인 이진 파일이다.
  if (decoded.includes("\0")) return { reason: "damaged" };
  const text = cleanText(decoded);
  if (format === "html") return sliceText(plainHtml(text), request);
  // ICS 는 긴 줄을 줄바꿈과 빈칸으로 접는다(RFC 5545 3.1).
  if (format === "calendar")
    return sliceText(text.replace(/\n[ \t]/g, ""), request);
  return sliceText(text, request);
}

export async function extractText(
  request: ExtractRequest,
): Promise<ExtractResult> {
  try {
    return await read(request);
  } catch (error) {
    return { reason: error instanceof Unreadable ? error.reason : "damaged" };
  }
}
