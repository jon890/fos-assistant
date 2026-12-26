// 화면에서 읽은 글을 자르는 곳을 하나로 묶어 둔다. 가리기 전에 자르면 자른 자리에 걸친 비밀번호의 조각이 비서에게 간다.

import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import test from "node:test";

const service = new URL("../service/", import.meta.url);
/** 자르는 함수가 있는 파일이다. */
const CUTTERS = ["filled-values.ts", "screen-parts.ts"];
/** 직접 잘라도 되는 줄이다. 따로 적지 않은 줄은 목록이나 번호, 주소의 부분처럼 화면에서 읽은 글을 자르지 않는다. */
const ALLOWED: Record<string, string[]> = {
  "action-log.ts": ["return new Date(ms).toISOString().slice(0, 10);"],
  // 시작 프로세스가 서비스에 넘기는 상한이다. 받은 서비스가 가린 뒤 자른다
  "dialogs.ts": ["message: String(params.message).slice(0, SENT_CHARS),"],
  "entry.ts": [
    "for (const pair of beforeHash.slice(question + 1).split(/[&;]/)) {",
    "names.add(decode(equals < 0 ? pair : pair.slice(0, equals)).trim());",
    "nested = oauthAuthorize(decode(pair.slice(equals + 1)), depth - 1);",
  ],
  "files.ts": [
    ".slice(0, 32),",
    "const extra = new Set(files.slice(KEEP_FILES).map((file) => file.entry));",
  ],
  "frames.ts": [
    '(parseInt(sha256Hex(id + "\\n" + loader).slice(0, 10), 16) % 999_999) + 1',
    "const rows = page.elements.slice(0, room).map((row) => {",
  ],
  "login-codec.ts": [
    'return Buffer.from(signed.slice(0, signed.lastIndexOf("\\n") + 1) + direction);',
  ],
  "login-fill.ts": [
    '? "r" + sha256Hex(own).slice(0, 12)',
    "agree_changed: [...new Set(names)].slice(0, 10),",
    "...(radios.length ? { changed_radios: radios.slice(0, 10) } : {}),",
  ],
  // 칸을 알아보는 해시와 판정에만 쓴다
  "login-form.ts": [
    ".slice(0, 300);",
    "[...own, label, ...rest].map((each) => each.slice(0, 300)),",
    'const read = (key) => (el.getAttribute(key) || "").slice(0, 40);',
    "each.id === el.id.slice(0, 40) &&",
  ],
  "login-request.ts": ["? r.values.phone.slice(0, 3)"],
  "login-screen.ts": [
    ".slice(0, 30)",
    "const picked = ranked.slice(0, 200);",
    ".slice(200)",
    ".slice(0, 20);",
    "? kept.concat(extra, rest.slice(0, 200 - kept.length - extra.length))",
    ".slice(0, 10)",
  ],
  "page-address.ts": [
    "!sensitive.test(history ? url.hostname.slice(4) : url.hostname) &&",
  ],
  "page-command.ts": [".slice(0, MAX_COVERING),"],
  "page-element.ts": [
    "const above = rows.slice(0, at.y);",
    "context: [...new Set(context)].slice(0, 8),",
  ],
  "page-list.ts": [
    ".slice(0, Math.min(MAX_FOUND, replaceable.length));",
    "for (const { row } of foundRows.flat().slice(sought.length))",
    "...[...codeFields, ...floatFields, ...floats].slice(",
    "].slice(0, Math.min(MAX_SPARE, room)),",
    "(a, b) => Number(a.row.ref.slice(1)) - Number(b.row.ref.slice(1)),",
    "const removed = new Set(removable.slice(-retained.length));",
    ".slice(0, MAX_ELEMENTS)",
    "...listed.slice(MAX_ELEMENTS),",
  ],
  // 개인 정보를 가리며 다시 잇는다
  "page-text.ts": [
    'masked += value.slice(previous, match.index) + "[가림]";',
    "return masked + value.slice(previous);",
  ],
  "screen-service.ts": ["ancestors.slice(0, 5).some((tab) => login.has(tab))"],
  "server.ts": ['const name = path.startsWith("/v1/") ? path.slice(4) : "";'],
  // 사람이 넣은 글을 기억하는 데만 쓴다
  "stream-input.ts": ["globalThis.${BINDING}?.(el.value.slice(0, 40));"],
  "targets.ts": [
    'const frameOf = (ref: string) => ref.slice(0, ref.indexOf("e"));',
  ],
  // 이미 가린 글을 나눈다
  "text-pages.ts": [
    "this.copies = [...this.copies, copy].slice(-MAX_COPIES);",
    "page.text = copy.text.slice(from, end);",
  ],
  // 사람이 넣은 글을 기억하는 데만 쓴다
  "typed-codes.ts": [
    "? (this.last + char).slice(-LONGEST)",
    "if (/\\d/.test(this.last.slice(-size)))",
    "codes.push(this.last.slice(-size));",
    "this.last = this.last.slice(0, -1);",
  ],
};

/** 시험용 가게(synthetic-*)를 뺀 서비스의 소스다. */
const sources = readdirSync(service)
  .filter((file) => file.endsWith(".ts") && !file.startsWith("synthetic-"))
  .filter((file) => !CUTTERS.includes(file))
  .map((file) => ({
    file,
    source: readFileSync(new URL(file, service), "utf8"),
  }));

test("화면에서 읽은 글을 자르는 함수 밖에서 글을 직접 자르면 실패한다", () => {
  for (const { file, source } of sources)
    assert.deepEqual(
      source
        .split("\n")
        .filter((line) => /\.(?:slice|substring|substr)\(/.test(line))
        .map((line) => line.trim()),
      ALLOWED[file] ?? [],
      `${file}: 화면의 글이면 서비스에서는 filledValues.shorten, 화면 안에서는 parts.shorten 으로 자른다. 글이 아닌 것을 확인했으면 ALLOWED 에 적는다`,
    );
});

test("가리지 않고 자르는 clip 은 가리는 파일만 가져다 쓴다", () => {
  for (const { file, source } of sources)
    assert.doesNotMatch(
      source,
      /import \{[^}]*\bclip\b[^}]*\} from "\.\/targets\.ts"/,
      file,
    );
});
