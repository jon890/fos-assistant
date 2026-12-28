import { z } from "zod";
import {
  ADDRESS,
  FILE_NAME_MAX_CHARS,
  FILE_SEND_MAX_BYTES,
  FILE_SEND_READ_LIMIT_MS,
  FILE_SEND_TIMEOUT_MS,
  FILE_TYPE,
  INVISIBLE,
} from "./constants.ts";
import { codePoints, GmailError } from "./errors.ts";
import type { Gmail } from "./gmail-client.ts";
import { encodeSubjectHeader } from "./message.ts";
import type { RegisterTool } from "../../core/connector/define.ts";

const base64 = (value: string) =>
  new TextEncoder().encode(value).toBase64({ alphabet: "base64" });
/** MIME 본문의 한 줄 상한에 맞춰 나눈다. */
const lines = (value: string) => value.replace(/.{76}(?=.)/g, "$&\r\n");

const HIDDEN = new RegExp(INVISIBLE.source, "gu");
const graphemes = new Intl.Segmenter("ko", { granularity: "grapheme" });

/**
 * 메일에 쓸 파일 이름이다. 보내 달라고 한 파일이 이름 때문에 가지 않는 일이 없게 거절하지 않고 다듬는다.
 * 제어 글자는 빈칸으로 바꿔 메일 머리글을 더하지 못하게 하고, 보이지 않는 글자는 지운다.
 * 상한을 넘으면 확장자를 남기고 이름의 뒤를 줄인다. 보이는 글자 하나를 반으로 나누지 않는다.
 */
export function fileName(raw: string): string {
  const name = raw
    .toWellFormed()
    .replace(/[\p{Cc}\u2028\u2029]+/gu, " ")
    .replace(HIDDEN, "")
    .replaceAll("\ufffd", "")
    .trim();
  const extension = name.match(/\.[^.\s]{1,20}$/u)?.[0] ?? "";
  const room = FILE_NAME_MAX_CHARS - codePoints(extension);
  let base = "";
  let used = 0;
  for (const { segment } of graphemes.segment(
    name.slice(0, name.length - extension.length),
  )) {
    used += codePoints(segment);
    if (used > room) break;
    base += segment;
  }
  return `${base.trim() || "파일"}${extension}`;
}

/** 받은 파일 하나를 첨부로 넣은 메일이다. 파일 이름은 머리글을 깨지 않게 인코딩해 넣는다. */
export function composeFile(
  to: string,
  name: string,
  type: string,
  content: Uint8Array,
): string {
  const boundary = `fos-${crypto.randomUUID()}`;
  return [
    `To: ${to}`,
    `Subject: ${encodeSubjectHeader(name)}`,
    "MIME-Version: 1.0",
    `Content-Type: multipart/mixed; boundary="${boundary}"`,
    "",
    `--${boundary}`,
    "Content-Type: text/plain; charset=utf-8",
    "Content-Transfer-Encoding: base64",
    "",
    lines(base64("내 파일에서 보낸 파일입니다.")),
    `--${boundary}`,
    `Content-Type: ${type}`,
    "Content-Transfer-Encoding: base64",
    `Content-Disposition: attachment; filename*=UTF-8''${encodeURIComponent(name).replace(/['()*]/g, (point) => `%${point.charCodeAt(0).toString(16).toUpperCase()}`)}`,
    "",
    lines(content.toBase64({ alphabet: "base64" })),
    `--${boundary}--`,
    "",
  ].join("\r\n");
}

function decode(value: string): Uint8Array {
  // 풀기 전에 글자 수로 먼저 막는다
  if (!value || value.length > Math.ceil(FILE_SEND_MAX_BYTES / 3) * 4)
    throw new GmailError("GMAIL_INVALID_INPUT");
  try {
    const content = Uint8Array.fromBase64(value);
    if (content.length && content.length <= FILE_SEND_MAX_BYTES) return content;
  } catch {
    // 아래에서 같은 오류로 끝낸다. 원문은 남기지 않는다
  }
  throw new GmailError("GMAIL_INVALID_INPUT");
}

/**
 * 사용자가 화면에서 누르거나 비서에게 부탁한 파일을 연결한 계정 자신에게 보낸다. 받는 주소는 Gmail 이 알려 준 값만 쓴다.
 * `address` 는 Control Plane 이 보내기 직전에 읽은 주소다. 그사이 연결한 계정이 바뀌었는지 대조할 때만 쓰고 받는 사람으로 쓰지 않는다.
 * 모델에게는 보이지 않는다(`control_plane_only`).
 */
export function registerFileTools(register: RegisterTool<Gmail>) {
  register(
    "send_file_to_self",
    {
      name: z.string().default(""),
      type: z.string().default(""),
      content_base64: z.string().default(""),
      address: z.string().default(""),
    },
    async (input, gmail) => {
      gmail.limitReads(FILE_SEND_READ_LIMIT_MS);
      if (!input.name || !FILE_TYPE.test(input.type) || !input.address)
        throw new GmailError("GMAIL_INVALID_INPUT");
      const content = decode(input.content_base64);
      const accessToken = await gmail.token();
      const profile = await gmail.api(
        "/profile",
        "GET",
        undefined,
        undefined,
        accessToken,
      );
      const to = profile.emailAddress;
      if (typeof to !== "string" || !ADDRESS.test(to))
        throw new GmailError("GMAIL_UNAVAILABLE", undefined, {
          stage: "api",
          reason: "no_own_address",
        });
      // 주소를 읽은 토큰으로 그대로 보내므로 대조한 뒤에 계정이 바뀌지 않는다
      if (to !== input.address) throw new GmailError("GMAIL_ACCOUNT_CHANGED");
      const value = await gmail.sendRaw(
        composeFile(to, fileName(input.name), input.type, content),
        accessToken,
        FILE_SEND_TIMEOUT_MS,
      );
      if (typeof value.id !== "string" || !value.id)
        throw new GmailError("GMAIL_SEND_UNKNOWN");
      return { id: value.id, email: to };
    },
  );
}
