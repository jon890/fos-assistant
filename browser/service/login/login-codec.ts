import { createCipheriv, createDecipheriv, randomBytes } from "node:crypto";
import {
  requestString,
  sealKey,
  type RequestParts,
} from "../server/protocol.ts";
import { ScreenFailure } from "../server/sites.ts";

export function invalid(): never {
  throw new ScreenFailure("invalid_login_request");
}
export function requireLogin(ok: unknown): asserts ok {
  if (!ok) invalid();
}

type Direction = "request" | "response";
function aad(parts: RequestParts, direction: Direction) {
  const signed = requestString(parts);
  return Buffer.from(signed.slice(0, signed.lastIndexOf("\n") + 1) + direction);
}

export function sealLogin(
  key: Buffer,
  parts: RequestParts,
  direction: Direction,
  value: unknown,
  iv = randomBytes(12),
) {
  const cipher = createCipheriv("aes-256-gcm", sealKey(key), iv);
  cipher.setAAD(aad(parts, direction));
  const bytes = Buffer.from(JSON.stringify(value));
  try {
    const ciphertext = Buffer.concat([cipher.update(bytes), cipher.final()]);
    return {
      iv: iv.toString("base64"),
      ciphertext: ciphertext.toString("base64"),
      tag: cipher.getAuthTag().toString("base64"),
    };
  } finally {
    bytes.fill(0);
  }
}

function decode(value: unknown, length?: number) {
  requireLogin(typeof value === "string" && value.length > 0);
  const bytes = Buffer.from(value, "base64");
  requireLogin(
    bytes.toString("base64") === value &&
      (length === undefined || bytes.length === length),
  );
  return bytes;
}

// JSON.parse가 같은 이름을 마지막 값으로 덮기 전에 키 수를 센다. 문자열 안의 따옴표와 콜론은 건너뛴다.
function parse(bytes: Buffer) {
  const text = new TextDecoder("utf-8", { fatal: true }).decode(bytes);
  let keys = 0;
  for (const token of text.matchAll(/"(?:[^"\\]|\\.)*"|:/gs))
    if (token[0] === ":") keys++;
  const result = JSON.parse(text, (_, v) => {
    if (v && typeof v === "object" && !Array.isArray(v))
      keys -= Object.keys(v).length;
    return v;
  });
  requireLogin(keys === 0);
  return result;
}

export function openLogin(
  key: Buffer,
  parts: RequestParts,
  direction: Direction,
  body: Buffer,
) {
  try {
    const envelope = parse(body);
    requireLogin(Object.keys(envelope).length === 3);
    const cipher = createDecipheriv(
      "aes-256-gcm",
      sealKey(key),
      decode(envelope.iv, 12),
    );
    cipher.setAAD(aad(parts, direction));
    cipher.setAuthTag(decode(envelope.tag, 16));
    const bytes = cipher.update(decode(envelope.ciphertext));
    try {
      cipher.final();
      return parse(bytes);
    } finally {
      bytes.fill(0);
    }
  } catch {
    invalid();
  }
}
