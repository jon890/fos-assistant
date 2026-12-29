import {
  HEADER_MAX_CHARS,
  ATTACHMENTS_MAX,
  FILENAME_MAX_CHARS,
  ATTACHMENT_ID,
  BODY_CHUNK_CHARS,
  BODY_CHUNKS_MAX,
  BODY_PART_MAX_BYTES,
  ID,
} from "./constants.ts";
import {
  codePoints,
  GmailError,
  isDailyLimit,
  isDeadline,
  truncateCodePoints,
} from "./errors.ts";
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
/** 본문 조각의 내용을 글로 푼다. 내용이 없거나 상한을 넘거나 깨졌으면 undefined 다. */
function decodeData(part: PartResource, value: unknown, maxBytes = Infinity) {
  if (typeof value !== "string" || !value) return undefined;
  try {
    const bytes = Uint8Array.fromBase64(
      value.replace(/-/g, "+").replace(/_/g, "/"),
      { alphabet: "base64", lastChunkHandling: "loose" },
    );
    if (bytes.byteLength > maxBytes) return undefined;
    const contentType = headers(part)["content-type"] ?? "";
    const charset =
      /charset\s*=\s*[\"']?([^;\s\"']+)/i.exec(contentType)?.[1] ?? "utf-8";
    try {
      return new TextDecoder(charset).decode(bytes);
    } catch {
      return new TextDecoder().decode(bytes);
    }
  } catch {
    return undefined;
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
 * 그때는 상한 안에서 그 조각을 받아 읽는다. 내용이 있는데 읽지 못했으면 undefined 이고, 원래 빈 조각은 빈 글이다.
 * 읽기 상한이나 하루 한도에 닿아 받지 못했으면 본문이 없는 메일로 보이지 않게 오류로 끝낸다.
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
  // 빈 조각은 Gmail 이 받을 번호 없이 크기 0 으로 준다.
  if (typeof attachmentId !== "string" && !size) return "";
  if (
    !source ||
    source.remaining <= 0 ||
    typeof messageId !== "string" ||
    !ID.test(messageId) ||
    typeof attachmentId !== "string" ||
    !ATTACHMENT_ID.test(attachmentId) ||
    (typeof size === "number" && size > BODY_PART_MAX_BYTES)
  )
    return undefined;
  source.remaining -= 1;
  try {
    const fetched = await source.fetch(messageId, attachmentId);
    return decodeData(part, fetched?.data, BODY_PART_MAX_BYTES);
  } catch (error) {
    if (isDeadline(error) || isDailyLimit(error)) throw error;
    return undefined;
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
/** 메일의 본문을 뺀 칸이다. */
function envelope(resource: MessageResource) {
  return {
    id: resource?.id,
    thread_id: resource?.threadId,
    from: header(resource?.payload, "from"),
    to: header(resource?.payload, "to"),
    cc: header(resource?.payload, "cc"),
    subject: header(resource?.payload, "subject"),
    date: header(resource?.payload, "date"),
    labels: labels(resource),
  };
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
    ? ((await partText(found.plain, resource?.id, source)) ?? "")
    : "";
  const body =
    !plain.trim() && found.html
      ? plainHtml((await partText(found.html, resource?.id, source)) ?? "")
      : plain;
  return {
    ...envelope(resource),
    body: truncateCodePoints(body, limit),
    body_truncated: codePoints(body) > limit,
    attachments: found.attachments.map(attachmentSummary),
  };
}
/**
 * 나눠 읽을 본문 전체다. `message` 와 달리 이름 없는 글 조각을 모두 이어 뒤 조각의 글도 빠뜨리지 않는다.
 * 같은 글의 다른 꼴(`multipart/alternative`)은 모두 읽어 읽을 글이 가장 많은 꼴을 쓰고, 같으면 앞의 것을 쓴다.
 * 글 꼴에는 안내만 있고 내용은 HTML 에만 있는 메일이 있기 때문이다. 일정처럼 본문의 꼴이 아닌 글 조각은 뒤에 그대로 잇는다.
 * 읽지 못한 조각이 있으면 undefined 다. 다른 조각으로 바꾸면 쪽마다 다른 글을 잘라 사이가 빠진다.
 */
async function wholeBody(
  part: PartResource | null | undefined,
  messageId: unknown,
  source: BodyPartSource,
): Promise<string | undefined> {
  if (!part || typeof part !== "object" || part.filename) return "";
  const mime =
    typeof part.mimeType === "string" ? part.mimeType.toLowerCase() : "";
  if (mime === "text/plain") return partText(part, messageId, source);
  if (isHtml(mime)) {
    const html = await partText(part, messageId, source);
    return html === undefined ? undefined : plainHtml(html);
  }
  if (!part.parts?.length && /^(text|message)\//.test(mime))
    return partText(part, messageId, source);
  if (!mime.startsWith("multipart/") && !mime.startsWith("message/")) return "";
  const texts: string[] = [];
  let chosen: string | undefined;
  for (const child of part.parts ?? []) {
    const text = await wholeBody(child, messageId, source);
    if (text === undefined) return undefined;
    if (!text.trim()) continue;
    if (mime === "multipart/alternative" && isBodyForm(child)) {
      if (chosen === undefined || readableLength(text) > readableLength(chosen))
        chosen = text;
    } else texts.push(text);
  }
  return (chosen === undefined ? texts : [chosen, ...texts]).join("\n");
}
/** `text/html` 과 태그로 쓴 다른 꼴(`text/x-amp-html`)이다. */
function isHtml(mime: string) {
  return /^text\/(.*-)?html$/.test(mime);
}
/** `multipart/alternative` 안에서 본문의 한 꼴인 조각이다. 일정(`text/calendar`) 같은 글 조각은 본문의 꼴로 보지 않는다. */
function isBodyForm(part: PartResource | null | undefined) {
  const mime =
    typeof part?.mimeType === "string" ? part.mimeType.toLowerCase() : "";
  return mime === "text/plain" || isHtml(mime) || mime.startsWith("multipart/");
}
/**
 * 사람이 읽을 글의 길이다. 링크 주소와 공백, 미리보기 칸을 채우는 보이지 않는 글자는 세지 않는다.
 * HTML 은 글로 바꿀 때 링크 주소를 버리므로, 주소를 세면 긴 링크만 든 안내가 내용 있는 HTML 을 이긴다.
 */
function readableLength(text: string) {
  return codePoints(
    text.replace(
      /https?:\/\/[\x21-\x7e]+|[\s\p{Cf}\p{Default_Ignorable_Code_Point}]+/giu,
      "",
    ),
  );
}
/** 나눠 읽을 메일이다. 본문은 읽기 상한까지만 갖고 그보다 길었는지를 함께 적는다. `points` 가 없으면 본문 조각을 읽지 못한 것이다. */
export interface ReadableMessage {
  envelope: ReturnType<typeof envelope>;
  attachments: ReturnType<typeof attachmentSummary>[];
  points: string[] | undefined;
  longer: boolean;
}
const BODY_READ_LIMIT = BODY_CHUNK_CHARS * BODY_CHUNKS_MAX;

export async function readableMessage(
  resource: MessageResource,
  source: BodyPartSource,
): Promise<ReadableMessage> {
  const whole = await wholeBody(resource?.payload, resource?.id, source);
  const points = whole === undefined ? undefined : Array.from(whole);
  return {
    envelope: envelope(resource),
    attachments: attachmentParts(resource).map(attachmentSummary),
    points: points?.slice(0, BODY_READ_LIMIT),
    longer: (points?.length ?? 0) > BODY_READ_LIMIT,
  };
}
/**
 * 메일 한 통의 본문을 `start` 번째 글자(코드 포인트)부터 한 쪽만 낸다. 쪽을 차례로 이으면 원래 본문과 같다.
 * `body_complete` 는 이 쪽으로 본문이 끝났을 때만 참이다. 끝나지 않았으면 `next_body_start` 로 이어 읽고,
 * 이어 읽을 수 없으면 `body_unread` 가 까닭이다. `limit` 은 쪽 수의 상한에 닿은 것, `missing` 은 본문 조각을 읽지 못한 것이다.
 */
export function messageChunk(readable: ReadableMessage, start: number) {
  const { points, longer } = readable;
  if (points && start > 0 && start >= points.length)
    throw new GmailError("GMAIL_INVALID_INPUT");
  const end = Math.min(start + BODY_CHUNK_CHARS, BODY_READ_LIMIT);
  const next = points !== undefined && points.length > end;
  const more = next || (longer && end >= BODY_READ_LIMIT);
  let unread: "limit" | "missing" | null = null;
  if (!points) unread = "missing";
  else if (more && !next) unread = "limit";
  return {
    ...readable.envelope,
    body: (points ?? []).slice(start, end).join(""),
    body_truncated: more,
    body_complete: points !== undefined && !more,
    next_body_start: next ? end : null,
    body_unread: unread,
    attachments: readable.attachments,
  };
}
/** Gmail 이 메일을 받은 시각(밀리초 epoch)이다. 보낸 쪽이 쓰는 `Date` 머리와 다르다. 읽지 못하면 null 이다. */
export function receivedAt(resource: MessageResource) {
  const value = resource?.internalDate;
  if (typeof value !== "string" || !/^[0-9]{1,15}$/.test(value)) return null;
  return Number(value);
}
export function summary(resource: MessageResource) {
  return {
    id: resource?.id,
    thread_id: resource?.threadId,
    from: header(resource?.payload, "from"),
    to: header(resource?.payload, "to"),
    subject: header(resource?.payload, "subject"),
    date: header(resource?.payload, "date"),
    internal_date: receivedAt(resource),
    snippet: typeof resource?.snippet === "string" ? resource.snippet : "",
    labels: labels(resource),
  };
}
