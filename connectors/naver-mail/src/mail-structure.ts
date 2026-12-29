import { readableLength } from "../../core/runtime/mail-text.ts";
import {
  ATTACHMENTS_MAX,
  BODY_PARTS_MAX,
  FILENAME_MAX_CHARS,
} from "./constants.ts";
import type { ImapValue } from "./imap-reader.ts";
import {
  cut,
  decodeBytes,
  decodeTransfer,
  htmlText,
  readableHeader,
} from "./mail-text.ts";

/** IMAP `BODYSTRUCTURE` 의 조각 하나다. `section` 은 그 조각을 받을 번호다. */
export type MailPart = {
  section: string;
  mime: string;
  charset: string | undefined;
  encoding: string;
  size: number;
  filename: string | undefined;
  attachment: boolean;
  children: MailPart[];
};

const lower = (value: ImapValue | undefined) =>
  typeof value === "string" ? value.toLowerCase() : "";

/** `("NAME" "a.pdf")` 꼴의 인자 목록이다. */
function parameters(value: ImapValue | undefined) {
  const found = new Map<string, string>();
  if (!Array.isArray(value)) return found;
  for (let index = 0; index + 1 < value.length; index += 2) {
    const text = value[index + 1];
    if (typeof text === "string") found.set(lower(value[index]), text);
  }
  return found;
}

/** 파일 이름 인자다. 나눠 적거나(`filename*0*`) 문자 집합을 적은 꼴(`filename*`, RFC 2231)도 읽는다. */
function filenameOf(params: Map<string, string>, name: string) {
  const plain = params.get(name);
  if (plain !== undefined) return readableHeader(plain);
  const pieces: string[] = [];
  const single = params.get(`${name}*`);
  if (single !== undefined) pieces.push(single);
  else
    for (let index = 0; ; index += 1) {
      const piece =
        params.get(`${name}*${index}*`) ?? params.get(`${name}*${index}`);
      if (piece === undefined) break;
      pieces.push(piece);
    }
  if (!pieces.length) return undefined;
  const labeled = /^([^']*)'[^']*'(.*)$/s.exec(pieces.join(""));
  const encoded = labeled ? labeled[2]! : pieces.join("");
  return decodeBytes(
    decodeTransfer(encoded.replaceAll("%", "="), "quoted-printable"),
    labeled?.[1] || undefined,
  );
}

/** `Content-Disposition` 과 파일 이름이다. 둘 중 하나라도 있으면 첨부로 본다. */
function dispositionOf(
  disposition: ImapValue | undefined,
  params: Map<string, string>,
) {
  const [kind, dispositionParams] = Array.isArray(disposition)
    ? disposition
    : [];
  const filename =
    filenameOf(parameters(dispositionParams), "filename") ??
    filenameOf(params, "name");
  return {
    filename,
    attachment: lower(kind) === "attachment" || Boolean(filename),
  };
}

export function mailPart(value: ImapValue | undefined, section = ""): MailPart {
  const fields = Array.isArray(value) ? value : [];
  if (Array.isArray(fields[0])) {
    const count = fields.findIndex((field) => !Array.isArray(field));
    const children = count < 0 ? fields : fields.slice(0, count);
    // multipart 의 확장 칸은 종류 뒤의 인자, disposition, 언어, 위치다.
    const described =
      count < 0
        ? { filename: undefined, attachment: false }
        : dispositionOf(fields[count + 2], parameters(fields[count + 1]));
    return {
      section,
      mime: `multipart/${count < 0 ? "mixed" : lower(fields[count])}`,
      charset: undefined,
      encoding: "",
      size: 0,
      filename: described.filename,
      attachment: described.attachment,
      children: children.map((child, index) =>
        mailPart(child, section ? `${section}.${index + 1}` : `${index + 1}`),
      ),
    };
  }
  const mime = `${lower(fields[0])}/${lower(fields[1])}`;
  const params = parameters(fields[2]);
  // 조각의 종류마다 뒤에 붙는 칸 수가 달라 `Content-Disposition` 의 자리가 다르다.
  let position = 8;
  if (mime.startsWith("text/")) position = 9;
  else if (mime === "message/rfc822") position = 11;
  const described = dispositionOf(fields[position], params);
  return {
    section: section || "1",
    mime,
    charset: params.get("charset"),
    encoding: lower(fields[5]),
    size: Number(fields[6]) || 0,
    filename: described.filename,
    attachment: described.attachment || mime === "message/rfc822",
    children: [],
  };
}

const isBody = (part: MailPart) =>
  part.mime === "text/plain" || part.mime === "text/html";

/** 첨부로 표시된 조각과 그 안은 본문이 아니다. */
function bodyLeaves(part: MailPart): MailPart[] {
  if (part.attachment) return [];
  return part.children.length
    ? part.children.flatMap(bodyLeaves)
    : isBody(part)
      ? [part]
      : [];
}

/** 본문으로 읽을 조각을 상한까지만 고른다. `cut` 은 남긴 조각이 있다는 뜻이다. */
export function bodyParts(mail: MailPart) {
  const all = bodyLeaves(mail);
  return {
    parts: all.slice(0, BODY_PARTS_MAX),
    cut: all.length > BODY_PARTS_MAX,
  };
}

/** 첨부로 표시된 multipart 는 안의 파일을 풀지 않고 그 조각 하나로 알린다. */
function attachmentNodes(part: MailPart): MailPart[] {
  if (part.attachment) return [part];
  return part.children.flatMap(attachmentNodes);
}

/** 옮길 때의 바이트다. multipart 는 안의 조각 크기를 더한다. */
function encodedSize(part: MailPart): number {
  return part.children.reduce(
    (sum, child) => sum + encodedSize(child),
    part.size,
  );
}

/** 첨부의 이름과 종류, 크기다. 크기는 옮길 때의 바이트라 실제 파일보다 조금 크다. 내용은 받지 않는다. */
export function attachments(mail: MailPart) {
  return attachmentNodes(mail)
    .slice(0, ATTACHMENTS_MAX)
    .map((part) => ({
      filename: cut(part.filename ?? "", FILENAME_MAX_CHARS),
      mime_type: cut(part.mime, FILENAME_MAX_CHARS),
      encoded_size: encodedSize(part),
    }));
}

/** 받은 조각으로 본문을 만든다. 같은 글의 다른 꼴(`multipart/alternative`)은 읽을 글이 많은 것 하나만 쓴다. */
export function bodyText(
  part: MailPart,
  received: ReadonlyMap<MailPart, string>,
): string {
  if (part.attachment) return "";
  if (!part.children.length) {
    const raw = received.get(part);
    if (raw === undefined) return "";
    const text = decodeBytes(decodeTransfer(raw, part.encoding), part.charset);
    return part.mime === "text/html"
      ? htmlText(text)
      : text.replaceAll("\r\n", "\n");
  }
  const texts = part.children
    .map((child) => bodyText(child, received))
    .filter((text) => text.trim());
  if (part.mime !== "multipart/alternative") return texts.join("\n");
  return texts.reduce(
    (best, text) => (readableLength(text) > readableLength(best) ? text : best),
    "",
  );
}
