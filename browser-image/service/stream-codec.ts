import { createCipheriv, createDecipheriv, hkdfSync } from "node:crypto";
import {
  KEYS,
  STREAM,
  type ScreenInput,
  type ScreenRequest,
} from "./protocol.ts";

function invalid(): never {
  throw new Error("invalid stream message");
}

// 연결의 방향마다 하나씩 만든다. 보내기로 정한 메시지에만 순번을 매긴다.
export class StreamCodec {
  private key: Buffer;
  private next = 0n;
  constructor(
    key: Buffer,
    nonce: string,
    direction: "request" | "response",
    operation: "screen.stream" | "login.watch" = "screen.stream",
  ) {
    this.key = Buffer.from(
      hkdfSync("sha256", key, nonce, operation + "/v1/" + direction, 32),
    );
  }
  private iv() {
    if (this.next >= 0xffffffffffffffffn) invalid();
    const iv = Buffer.alloc(12);
    iv.writeBigUInt64BE(this.next, 4);
    return iv;
  }
  seal(message: unknown) {
    const iv = this.iv(),
      seq = iv.subarray(4);
    const cipher = createCipheriv("aes-256-gcm", this.key, iv);
    cipher.setAAD(seq);
    const data = Buffer.concat([
      seq,
      cipher.update(JSON.stringify(message), "utf8"),
      cipher.final(),
      cipher.getAuthTag(),
    ]);
    this.next++;
    return data;
  }
  open(data: Buffer): unknown {
    const iv = this.iv();
    if (data.length < 24 || data.readBigUInt64BE() !== this.next) invalid();
    const cipher = createDecipheriv("aes-256-gcm", this.key, iv);
    cipher.setAAD(data.subarray(0, 8));
    cipher.setAuthTag(data.subarray(-16));
    const bytes = Buffer.concat([
      cipher.update(data.subarray(8, -16)),
      cipher.final(),
    ]);
    this.next++;
    try {
      return JSON.parse(new TextDecoder("utf8", { fatal: true }).decode(bytes));
    } finally {
      bytes.fill(0);
    }
  }
}
const integer = (n: unknown, min: number, max = Number.MAX_SAFE_INTEGER) =>
  typeof n === "number" && Number.isSafeInteger(n) && n >= min && n <= max;
const ratio = (n: unknown) => typeof n === "number" && n >= 0 && n <= 1;
export function validInput(value: unknown): value is ScreenInput {
  if (!value || Buffer.byteLength(JSON.stringify(value)) > STREAM.inputBytes)
    return false;
  const input = value as ScreenInput;
  switch (input.type) {
    case "mouse":
      return (
        ["down", "move", "up"].includes(input.action) &&
        (input.button == null || input.button === "left") &&
        ratio(input.x) &&
        ratio(input.y)
      );
    case "wheel":
      return (
        ratio(input.x) &&
        ratio(input.y) &&
        integer(input.deltaY, -STREAM.wheel, STREAM.wheel)
      );
    case "scroll":
      return input.action === "top" || input.action === "bottom";
    case "dialog":
      return input.action === "accept" || input.action === "dismiss";
    case "text":
      return (
        typeof input.text === "string" &&
        input.text.length > 0 &&
        input.text.length <= STREAM.textChars
      );
    case "key":
      return typeof input.key === "string" && Object.hasOwn(KEYS, input.key);
    case "navigate":
      return (
        typeof input.url === "string" &&
        input.url.length <= STREAM.urlChars &&
        /^https?:\/\/[^/\s]/i.test(input.url) &&
        !/[\s\\]|%(?![a-f0-9]{2})/i.test(input.url) &&
        !!URL.parse(input.url)?.hostname
      );
    case "resize":
      return (
        integer(input.width, STREAM.minSize, STREAM.maxWidth) &&
        integer(input.height, STREAM.minSize, STREAM.maxHeight)
      );
    case "back":
    case "reload":
      return true;
    default:
      return false;
  }
}

export function request(value: unknown): ScreenRequest {
  const m = value as ScreenRequest;
  switch (m?.type) {
    case "open":
    case "tabs":
      if (
        m.type === "open" &&
        (!integer(m.deadlineMs, 1, 2147483647) ||
          (m.framePull !== undefined && !integer(m.framePull, 1)))
      )
        invalid();
      if (
        Array.isArray(m.pluginTabs) &&
        m.pluginTabs.every(
          (t) =>
            typeof t?.id === "string" &&
            /^[a-z0-9]+$/i.test(t.id) &&
            typeof t.active === "boolean" &&
            typeof t.guarded === "boolean",
        )
      )
        return m;
      break;
    case "nextFrame":
      return m;
    case "input":
      if (integer(m.generation, 1) && integer(m.seq, 0) && validInput(m.input))
        return m;
      break;
    case "claim":
      if (integer(m.generation, 1) && typeof m.claimed === "boolean") return m;
      break;
    case "close":
      if (["timeout", "replaced", "stopped"].includes(m.reason)) return m;
  }
  return invalid();
}
