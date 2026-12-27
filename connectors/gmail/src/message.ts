import {
  HEADER_MAX_CHARS,
  ATTACHMENTS_MAX,
  FILENAME_MAX_CHARS,
  ATTACHMENT_ID,
  BODY_PART_MAX_BYTES,
  ID,
} from "./constants.ts";
import { codePoints, isDeadline, truncateCodePoints } from "./errors.ts";
import { plainHtml } from "./html.ts";
import type {
  AttachmentResponse,
  MessageResource,
  PartResource,
} from "./resources.ts";

/** 메일에서 고른 본문 조각과 첨부 목록이다. */
interface CollectedParts {
  plain?: PartResource;
  html?: PartResource;
  attachments: PartResource[];
}

export function headers(
  part: PartResource | null | undefined,
): Record<string, string> {
  const found: Record<string, string> = {};
  for (const header of part?.headers ?? [])
    if (
      typeof header?.name === "string" &&
      typeof header?.value === "string" &&
      found[header.name.toLowerCase()] === undefined
    )
      found[header.name.toLowerCase()] = header.value;
  return found;
}

/** RFC 2047 Q 구문의 ASCII와 `=HH`를 UTF-8 문자열로 바꾸기 전에 원래 바이트로 복원한다. */
function decodeQuotedPrintableWord(value: string) {
  const bytes: number[] = [];
  for (let index = 0; index < value.length; index += 1) {
    const character = value[index]!;
    if (character === "_") {
      bytes.push(0x20);
      continue;
    }
    if (
      character === "=" &&
      /^[0-9a-f]{2}$/i.test(value.slice(index + 1, index + 3))
    ) {
      bytes.push(Number.parseInt(value.slice(index + 1, index + 3), 16));
      index += 2;
      continue;
    }
    const code = character.charCodeAt(0);
    if (code > 0x7f) throw new Error("RFC2047_Q_NON_ASCII");
    bytes.push(code);
  }
  return Uint8Array.from(bytes);
}

export function decodeHeader(value: string) {
  // RFC 2047은 인접한 encoded-word 사이의 접힌 공백을 표시하지 않는다.
  const joined = value.replace(/\?=[ \t\r\n]+(?==\?)/g, "?=");
  return joined.replace(
    /=\?([^?\s]+)\?([bqBQ])\?([^?]*)\?=/g,
    (_word, charset, encoding, text) => {
      try {
        const bytes =
          encoding.toUpperCase() === "B"
            ? Uint8Array.fromBase64(text, {
                alphabet: "base64",
                lastChunkHandling: "loose",
              })
            : decodeQuotedPrintableWord(text);
        return new TextDecoder(charset).decode(bytes);
      } catch {
        try {
          return new TextDecoder().decode(
            Uint8Array.fromBase64(text, {
              alphabet: "base64",
              lastChunkHandling: "loose",
            }),
          );
        } catch {
          return text;
        }
      }
    },
  );
}

/** UTF-8 제목을 RFC 2047 B encoded-word로 만들되 Unicode code point를 중간에서 나누지 않는다. */
export function encodeSubjectHeader(subject: string) {
  if (/^[\x20-\x7e]*$/.test(subject)) return subject;
  const words: string[] = [];
  let bytes: number[] = [];
  for (const point of Array.from(subject)) {
    const encoded = Array.from(new TextEncoder().encode(point));
    if (bytes.length && bytes.length + encoded.length > 45) {
      words.push(
        `=?UTF-8?B?${Uint8Array.from(bytes).toBase64({ alphabet: "base64" })}?=`,
      );
      bytes = [];
    }
    bytes.push(...encoded);
  }
  if (bytes.length)
    words.push(
      `=?UTF-8?B?${Uint8Array.from(bytes).toBase64({ alphabet: "base64" })}?=`,
    );
  return words.join("\r\n ");
}

/** 검색 결과와 메일 읽기가 보이는 머리 값이다. 휴지통 도구도 같은 값으로 받은 제목을 대조한다. */
export function header(part: PartResource | null | undefined, name: string) {
  return truncateCodePoints(
    decodeHeader(headers(part)[name] ?? ""),
    HEADER_MAX_CHARS,
  );
}
function decodeData(part: PartResource, value: unknown, maxBytes = Infinity) {
  if (typeof value !== "string" || !value) return "";
  try {
    const bytes = Uint8Array.fromBase64(
      value.replace(/-/g, "+").replace(/_/g, "/"),
      { alphabet: "base64", lastChunkHandling: "loose" },
    );
    if (bytes.byteLength > maxBytes) return "";
    const contentType = headers(part)["content-type"] ?? "";
    const charset =
      /charset\s*=\s*[\"']?([^;\s\"']+)/i.exec(contentType)?.[1] ?? "utf-8";
    try {
      return new TextDecoder(charset).decode(bytes);
    } catch {
      return new TextDecoder().decode(bytes);
    }
  } catch {
    return "";
  }
}

/**
 * 본문 조각을 따로 받는 함수와 도구 호출 하나에서 남은 횟수다.
 * `fetch` 는 Gmail `users.messages.attachments.get` 의 응답(`{data, size}`)을 돌려준다.
 */
export interface BodyPartSource {
  fetch(messageId: string, attachmentId: string): Promise<AttachmentResponse>;
  remaining: number;
}

/**
 * 본문 조각의 글이다. 큰 메일은 Gmail 이 내용(`body.data`) 대신 따로 받을 번호(`body.attachmentId`)만 주므로,
 * 그때는 상한 안에서 그 조각을 받아 읽는다. 받지 못하면 빈 글이다.
 * 읽기 상한에 닿아 받지 못했으면 본문이 없는 메일로 보이지 않게 오류로 끝낸다.
 */
async function partText(
  part: PartResource,
  messageId: unknown,
  source: BodyPartSource | undefined,
) {
  const inline = part?.body?.data;
  if (typeof inline === "string" && inline) return decodeData(part, inline);
  const attachmentId = part?.body?.attachmentId;
  const size = part?.body?.size;
  if (
    !source ||
    source.remaining <= 0 ||
    typeof messageId !== "string" ||
    !ID.test(messageId) ||
    typeof attachmentId !== "string" ||
    !ATTACHMENT_ID.test(attachmentId) ||
    (typeof size === "number" && size > BODY_PART_MAX_BYTES)
  )
    return "";
  source.remaining -= 1;
  try {
    const fetched = await source.fetch(messageId, attachmentId);
    return decodeData(part, fetched?.data, BODY_PART_MAX_BYTES);
  } catch (error) {
    if (isDeadline(error)) throw error;
    return "";
  }
}
function collect(part: PartResource | null | undefined, found: CollectedParts) {
  if (!part || typeof part !== "object") return;
  const mime =
    typeof part.mimeType === "string" ? part.mimeType.toLowerCase() : "";
  if (typeof part.filename === "string" && part.filename) {
    if (found.attachments.length < ATTACHMENTS_MAX)
      found.attachments.push(part);
    return;
  }
  if (mime.startsWith("multipart/"))
    for (const child of part.parts ?? []) collect(child, found);
  else if (mime === "text/plain" && !found.plain) found.plain = part;
  else if (mime === "text/html" && !found.html) found.html = part;
}
/** 결과에 보이는 첨부 한 줄이다. `index` 는 1부터 세고 `read_attachment` 가 같은 번호로 그 첨부를 찾는다. */
export function attachmentSummary(part: PartResource, index: number) {
  return {
    index: index + 1,
    filename: truncateCodePoints(String(part.filename), FILENAME_MAX_CHARS),
    mime_type: truncateCodePoints(
      typeof part.mimeType === "string" ? part.mimeType.toLowerCase() : "",
      HEADER_MAX_CHARS,
    ),
    size: typeof part.body?.size === "number" ? part.body.size : 0,
  };
}
/** 메일의 첨부 조각이다. 차례는 `get_message` 의 `attachments` 와 같다. */
export function attachmentParts(resource: MessageResource) {
  const found: CollectedParts = { attachments: [] };
  collect(resource?.payload, found);
  return found.attachments;
}
export function labels(resource: MessageResource) {
  return Array.isArray(resource?.labelIds)
    ? resource.labelIds.filter(
        (value: unknown): value is string => typeof value === "string",
      )
    : [];
}
/**
 * 메일 한 통을 도구 결과로 바꾼다. 본문은 글 조각(`text/plain`)을 먼저 쓰고,
 * 그 조각이 없거나 공백뿐이면 HTML 조각(`text/html`)을 글로 바꿔 쓴다.
 */
export async function message(
  resource: MessageResource,
  limit: number,
  source?: BodyPartSource,
) {
  const found: CollectedParts = {
    attachments: [],
  };
  collect(resource?.payload, found);
  const plain = found.plain
    ? await partText(found.plain, resource?.id, source)
    : "";
  const body =
    !plain.trim() && found.html
      ? plainHtml(await partText(found.html, resource?.id, source))
      : plain;
  return {
    id: resource?.id,
    thread_id: resource?.threadId,
    from: header(resource?.payload, "from"),
    to: header(resource?.payload, "to"),
    cc: header(resource?.payload, "cc"),
    subject: header(resource?.payload, "subject"),
    date: header(resource?.payload, "date"),
    labels: labels(resource),
    body: truncateCodePoints(body, limit),
    body_truncated: codePoints(body) > limit,
    attachments: found.attachments.map(attachmentSummary),
  };
}
export function summary(resource: MessageResource) {
  return {
    id: resource?.id,
    thread_id: resource?.threadId,
    from: header(resource?.payload, "from"),
    to: header(resource?.payload, "to"),
    subject: header(resource?.payload, "subject"),
    date: header(resource?.payload, "date"),
    snippet: typeof resource?.snippet === "string" ? resource.snippet : "",
    labels: labels(resource),
  };
}
