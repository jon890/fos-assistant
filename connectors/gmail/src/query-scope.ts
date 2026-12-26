/** 위치나 읽음 상태만 말하는 조건이다. 이것만으로는 어떤 종류의 메일인지 고르지 못한다. */
const PLACE_ONLY =
  /^(?:in:.*|is:(?:read|unread|anywhere)|category:primary|label:(?:inbox|all|read|unread|sent|important))$/i;
/** 이미 휴지통이나 스팸에 있는 메일까지 대상에 넣는 조건이다. */
const TRASH_OR_SPAM = /^(?:in|is|label):(?:anywhere|all|trash|bin|spam|junk)$/i;
const TOKENS = /[(){}|]|-(?=[({])|[^\s(){}"|]*"[^"]*"|[^\s(){}"|]+/g;

/** 괄호를 여는 토큰까지 읽은 자리와, 지금까지 휴지통이나 스팸을 가리켰는지다. */
interface Cursor {
  tokens: string[];
  index: number;
  reachesTrash: boolean;
  balanced: boolean;
}

/**
 * 조건을 이은 한 묶음이 대상을 좁히는지 본다. 이은 조건은 하나만 좁혀도 되고, OR 와 중괄호는 모두 좁혀야 한다.
 * Gmail 이 `a b OR c` 를 어떻게 묶는지는 문서에 없으므로, OR 이 이웃한 조건만 잇는 풀이와 양쪽 전체를 잇는 풀이에서 모두 좁혀야 한다.
 */
function narrows(
  cursor: Cursor,
  closer: string,
  operator: string,
  negated: boolean,
): boolean {
  const tight: boolean[] = [];
  const loose: boolean[] = [false];
  let joined = false;
  let closed = closer === "";
  while (cursor.index < cursor.tokens.length) {
    const token = cursor.tokens[cursor.index++]!;
    if (token === ")" || token === "}") {
      closed = token === closer;
      if (!closed) cursor.balanced = false;
      break;
    }
    if (/^or$/i.test(token) || token === "|") {
      joined = true;
      loose.push(false);
      continue;
    }
    if (/^and$/i.test(token)) continue;
    const value = condition(cursor, token, operator, negated);
    if (joined || (closer === "}" && tight.length))
      tight[tight.length - 1] = (tight.at(-1) ?? false) && value;
    else tight.push(value);
    loose[loose.length - 1] = loose.at(-1)! || value;
    joined = false;
  }
  if (!closed) cursor.balanced = false;
  return tight.some(Boolean) && loose.every(Boolean);
}

/** 조건 하나나 괄호 묶음 하나가 대상을 좁히는지 본다. `-` 를 붙인 제외 조건은 좁히는 것으로 치지 않는다. */
function condition(
  cursor: Cursor,
  token: string,
  operator: string,
  negated: boolean,
): boolean {
  const excluded = token.startsWith("-");
  const text = excluded ? token.slice(1) : token;
  const opens = (value: string | undefined) => value === "(" || value === "{";
  let value: boolean;
  if (opens(text))
    value = narrows(
      cursor,
      text === "(" ? ")" : "}",
      operator,
      negated || excluded,
    );
  else if (
    (text === "" || text.endsWith(":")) &&
    opens(cursor.tokens[cursor.index])
  ) {
    const opener = cursor.tokens[cursor.index++];
    value = narrows(
      cursor,
      opener === "(" ? ")" : "}",
      operator + text,
      negated || excluded,
    );
  } else {
    const leaf = (operator + text).replaceAll('"', "");
    if (!negated && !excluded && TRASH_OR_SPAM.test(leaf))
      cursor.reachesTrash = true;
    value =
      !PLACE_ONLY.test(leaf) &&
      /[\p{L}\p{N}]/u.test(leaf.slice(leaf.indexOf(":") + 1));
  }
  return value && !excluded;
}

/**
 * 검색식이 어떤 종류의 메일을 고르는지 글자로만 본다. 비었거나, 위치와 읽음 상태와 제외 조건뿐이거나,
 * 휴지통이나 스팸을 포함하거나, 괄호나 따옴표가 맞지 않으면 거짓이다.
 * `larger:1` 처럼 조건 모양이지만 모두 맞는 식은 여기서 알 수 없고, 부르는 쪽이 메일함과 대조한다.
 */
export function selectsKind(query: string) {
  if ((query.split('"').length - 1) % 2) return false;
  const cursor: Cursor = {
    tokens: query.match(TOKENS) ?? [],
    index: 0,
    reachesTrash: false,
    balanced: true,
  };
  const narrowed = narrows(cursor, "", "", false);
  return narrowed && cursor.balanced && !cursor.reachesTrash;
}
