// 메일을 읽는 플러그인이 함께 쓰는 글 변환이다. 빌드가 플러그인마다의 묶음 파일에 넣는다.
// 이 자리에는 node_modules 가 없으므로 npm 패키지를 import 하지 않는다.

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

/** 숨긴 요소 안에 겹친 요소를 이만큼만 기억한다. 사람이 쓴 메일은 닿지 않는 깊이다. */
const HIDDEN_DEPTH_MAX = 1_000;

/**
 * HTML 을 태그와 주석, 글로 나눈다. 닫히지 않은 `<` 는 버리고 그 뒤를 글로 본다.
 * 메일은 누구나 보내므로 `<` 만 이어 쓴 글에서도 길이에 비례하는 시간에 끝나야 한다. 정규식은 `<` 마다 끝까지 다시 읽는다.
 */
function* htmlTokens(value: string) {
  // tagEnds[i] 는 따옴표 밖인 i 에서 읽기 시작했을 때 태그가 끝나는 다음 자리다. 끝나지 않으면 0 이다.
  const tagEnds = new Int32Array(value.length + 1);
  const nextQuote = { '"': -1, "'": -1 };
  for (let index = value.length - 1; index >= 0; index -= 1) {
    const character = value[index]!;
    if (character === ">") tagEnds[index] = index + 1;
    else if (character === '"' || character === "'") {
      const closing = nextQuote[character];
      tagEnds[index] = closing < 0 ? 0 : tagEnds[closing + 1]!;
      nextQuote[character] = index;
    } else tagEnds[index] = tagEnds[index + 1]!;
  }

  const lastCommentEnd = value.lastIndexOf("-->");
  let position = 0;
  while (position < value.length) {
    let end: number;
    if (value[position] !== "<") {
      const next = value.indexOf("<", position);
      end = next < 0 ? value.length : next;
    } else if (
      value.startsWith("<!--", position) &&
      lastCommentEnd >= position + 4
    )
      end = value.indexOf("-->", position + 4) + 3;
    else end = tagEnds[position + 1]!;
    if (!end) {
      position += 1;
      continue;
    }
    yield value.slice(position, end);
    position = end;
  }
}

/**
 * HTML 메일에서 사람이 볼 글만 꺼낸다. 스크립트와 숨긴 요소는 버린다.
 * 이 자리는 npm 패키지를 import 하지 못하므로 문자 참조를 푸는 함수는 플러그인이 넘긴다.
 */
export function htmlToText(
  value: string,
  decodeEntities: (value: string) => string,
) {
  const hidden: string[] = [];
  /** 숨긴 적 있는 요소의 이름이다. 짝 없는 닫는 태그마다 목록 전체를 찾지 않게 한다. */
  const hiddenNames = new Set<string>();
  const pieces: string[] = [];
  let rawTextElement: "script" | "style" | undefined;
  const voidElements = new Set([
    "area",
    "base",
    "br",
    "col",
    "embed",
    "hr",
    "img",
    "input",
    "link",
    "meta",
    "param",
    "source",
    "track",
    "wbr",
  ]);
  for (const token of htmlTokens(value)) {
    if (!token.startsWith("<")) {
      if (!rawTextElement && !hidden.length) pieces.push(token);
      continue;
    }
    const closing = /^<\//.test(token);
    const name = /^<\/?\s*([a-z0-9]+)/i.exec(token)?.[1]?.toLowerCase();
    if (!name) continue;

    // script/style 안의 `<...>`는 태그가 아닌 원문이다. 실제 닫는 태그만 처리한다.
    if (rawTextElement && (!closing || name !== rawTextElement)) continue;
    if (closing) {
      const index = hiddenNames.has(name) ? hidden.lastIndexOf(name) : -1;
      if (index >= 0) hidden.splice(index, 1);
      if (name === rawTextElement) rawTextElement = undefined;
      else if (/^(br|p|div|tr|li|h[1-6]|blockquote)$/.test(name))
        pieces.push("\n");
      continue;
    }
    if (name === "body" && hidden.length === 1 && hidden[0] === "head")
      hidden.length = 0;
    const attributes = token.slice(token.indexOf(name) + name.length);
    const attributeNames = attributes.replace(/"[^"]*"|'[^']*'/g, '""');
    const hiddenAttribute = /(?:^|\s)hidden(?:\s|=|>|\/)/i.test(attributeNames);
    const canContainText = !voidElements.has(name) && !/\/\s*>$/.test(token);
    if (canContainText && (name === "script" || name === "style")) {
      rawTextElement = name;
    }
    if (hidden.length && canContainText) {
      if (hidden.length >= HIDDEN_DEPTH_MAX) continue;
      hiddenNames.add(name);
      hidden.push(name);
    } else if (
      canContainText &&
      (/^(script|style|title|head|template|noscript)$/.test(name) ||
        hiddenAttribute)
    ) {
      hiddenNames.add(name);
      hidden.push(name);
    } else if (/^(br|p|div|tr|li|h[1-6]|blockquote)$/.test(name))
      pieces.push("\n");
  }
  return decodeEntities(pieces.join(""))
    .split(/\r?\n/)
    .map((line) => line.replace(/\s+/g, " ").trim())
    .filter(Boolean)
    .join("\n");
}

/**
 * 사람이 읽을 글의 길이다. 링크 주소와 공백, 미리보기 칸을 채우는 보이지 않는 글자는 세지 않는다.
 * HTML 은 글로 바꿀 때 링크 주소를 버리므로, 주소를 세면 긴 링크만 든 안내가 내용 있는 HTML 을 이긴다.
 */
export function readableLength(text: string) {
  return Array.from(
    text.replace(
      /https?:\/\/[\x21-\x7e]+|[\s\p{Cf}\p{Default_Ignorable_Code_Point}]+/giu,
      "",
    ),
  ).length;
}
