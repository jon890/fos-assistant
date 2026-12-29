import { decodeHTML } from "entities";
import { decodeHeader, htmlToText } from "../../core/runtime/mail-text.ts";
import { HEADER_MAX_CHARS } from "./constants.ts";

export const cut = (value: string, limit: number) =>
  Array.from(value).slice(0, limit).join("");

const bytesOf = (value: string) => Buffer.from(value, "latin1");

/** 문자 집합을 적지 않은 글은 UTF-8 로 풀리면 UTF-8, 아니면 옛 한글 메일이 쓰던 EUC-KR 로 본다. */
function decodeUnlabeled(bytes: Uint8Array) {
  try {
    return new TextDecoder("utf-8", { fatal: true }).decode(bytes);
  } catch {
    return new TextDecoder("euc-kr").decode(bytes);
  }
}

/** TextDecoder 가 모르는 한글 문자 집합의 다른 이름이다. */
const KOREAN_ALIAS = /^(cp949|ms949|x-windows-949)$/i;

export function decodeBytes(bytes: Uint8Array, charset: string | undefined) {
  if (!charset) return decodeUnlabeled(bytes);
  try {
    return new TextDecoder(
      KOREAN_ALIAS.test(charset) ? "euc-kr" : charset,
    ).decode(bytes);
  } catch {
    return decodeUnlabeled(bytes);
  }
}

/** 머리 값 하나를 사람이 읽는 글로 푼다. 받은 값은 바이트를 그대로 옮긴 latin1 이다. */
export const readableHeader = (raw: string) =>
  decodeHeader(
    decodeUnlabeled(bytesOf(raw)).replace(
      /=\?(?:cp949|ms949|x-windows-949)\?/gi,
      "=?euc-kr?",
    ),
  );

/** 메일에서 받은 머리 묶음을 푼다. 이름은 소문자이고 처음 나온 값만 쓴다. */
export function headerFields(raw: string) {
  const fields = new Map<string, string>();
  for (const line of raw.replace(/\r?\n[ \t]+/g, " ").split(/\r?\n/)) {
    const colon = line.indexOf(":");
    if (colon <= 0) continue;
    const name = line.slice(0, colon).trim().toLowerCase();
    if (!fields.has(name))
      fields.set(
        name,
        cut(readableHeader(line.slice(colon + 1).trim()), HEADER_MAX_CHARS),
      );
  }
  return fields;
}

/** 전송 인코딩을 푼다. 중간에서 잘린 조각도 읽을 수 있는 데까지 푼다. */
export function decodeTransfer(raw: string, encoding: string) {
  if (encoding === "base64") return Buffer.from(raw, "base64");
  if (encoding === "quoted-printable")
    return bytesOf(
      raw
        .replace(/=[ \t]*\r?\n/g, "")
        .replace(/=([0-9a-f]{2})/gi, (_all, hex: string) =>
          String.fromCharCode(Number.parseInt(hex, 16)),
        ),
    );
  return bytesOf(raw);
}

export const htmlText = (value: string) => htmlToText(value, decodeHTML);
