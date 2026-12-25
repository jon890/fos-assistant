import { z } from "zod";
import {
  ADDRESS,
  CONTROL,
  FILE_NAME_MAX_CHARS,
  FILE_SEND_MAX_BYTES,
  FILE_SEND_TIMEOUT_MS,
  FILE_TYPE,
  INVISIBLE,
} from "./constants.ts";
import { codePoints, GmailError } from "./errors.ts";
import type { Gmail } from "./gmail-client.ts";
import { encodeSubjectHeader } from "./message.ts";
import type { RegisterTool } from "./tool-registration.ts";

const base64 = (value: string) =>
  new TextEncoder().encode(value).toBase64({ alphabet: "base64" });
/** MIME 본문의 한 줄 상한에 맞춰 나눈다. */
const lines = (value: string) => value.replace(/.{76}(?=.)/g, "$&\r\n");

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
 * 사용자가 화면에서 누른 파일을 연결한 계정 자신에게 보낸다. 받는 주소는 Gmail 이 알려 준 값만 쓴다.
 * `address` 는 사용자가 확인한 주소다. 그사이 연결한 계정이 바뀌었는지 대조할 때만 쓰고 받는 사람으로 쓰지 않는다.
 * 모델에게는 보이지 않는다(`control_plane_only`).
 */
export function registerFileTools(register: RegisterTool, gmail: Gmail) {
  register(
    "send_file_to_self",
    {
      name: z.string().default(""),
      type: z.string().default(""),
      content_base64: z.string().default(""),
      address: z.string().default(""),
    },
    { readOnlyHint: false, destructiveHint: false, openWorldHint: true },
    async (input) => {
      const name = input.name.trim();
      if (
        !name ||
        codePoints(name) > FILE_NAME_MAX_CHARS ||
        CONTROL.test(name) ||
        INVISIBLE.test(name) ||
        !name.isWellFormed() ||
        !FILE_TYPE.test(input.type) ||
        !input.address
      )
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
        composeFile(to, name, input.type, content),
        accessToken,
        FILE_SEND_TIMEOUT_MS,
      );
      if (typeof value.id !== "string" || !value.id)
        throw new GmailError("GMAIL_SEND_UNKNOWN");
      return { id: value.id, email: to };
    },
  );
}
