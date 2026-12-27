// 문서 원문이 글자를 이름(&amp;)으로 바꿔 적은 것을 푸는 표다. find-value.ts 가 쓴다.

/** HTML 원문에서 이름으로 바꿔 적는 글자다. 여기 없는 이름은 가리지 못한다. U+00A0 부터 U+00FF 까지의 이름은 LATIN 이 차례대로 갖는다. */
const NAMED: Record<string, string> = {
  "&": "amp",
  "<": "lt",
  ">": "gt",
  '"': "quot",
  "'": "apos",
  "!": "excl",
  "#": "num",
  $: "dollar",
  "%": "percnt",
  "(": "lpar",
  ")": "rpar",
  "*": "ast|midast",
  "+": "plus",
  ",": "comma",
  ".": "period",
  "/": "sol",
  ":": "colon",
  ";": "semi",
  "=": "equals",
  "?": "quest",
  "@": "commat",
  "[": "lsqb|lbrack",
  "\\": "bsol",
  "]": "rsqb|rbrack",
  "^": "hat",
  _: "lowbar|underbar",
  "`": "grave|diacriticalgrave",
  "{": "lcub|lbrace",
  "|": "verbar|vert|verticalline",
  "}": "rcub|rbrace",
  "~": "tilde",
  "€": "euro",
  "\t": "tab",
  "\n": "newline",
  "\u00a0": "nbsp|nonbreakingspace",
  "\u2002": "ensp",
  "\u2003": "emsp",
  "\u2004": "emsp13",
  "\u2005": "emsp14",
  "\u2007": "numsp",
  "\u2008": "puncsp",
  "\u2009": "thinsp|thinspace",
  "\u200a": "hairsp|verythinspace",
  "\u200b":
    "zerowidthspace|negativethinspace|negativeverythinspace|negativemediumspace|negativethickspace",
  "\u200c": "zwnj",
  "\u200d": "zwj",
  "\u205f": "mediumspace",
  "\u2060": "nobreak",
};
const LATIN =
  `nbsp iexcl cent pound curren yen brvbar sect uml copy ordf laquo not shy reg macr deg plusmn sup2 sup3 acute micro para middot cedil sup1
  ordm raquo frac14 frac12 frac34 iquest agrave aacute acirc atilde auml aring aelig ccedil egrave eacute ecirc euml igrave iacute icirc iuml
  eth ntilde ograve oacute ocirc otilde ouml times oslash ugrave uacute ucirc uuml yacute thorn szlig agrave aacute acirc atilde auml aring
  aelig ccedil egrave eacute ecirc euml igrave iacute icirc iuml eth ntilde ograve oacute ocirc otilde ouml divide oslash ugrave uacute ucirc
  uuml yacute thorn yuml`.split(/\s+/);
LATIN.forEach(
  (name, index) => (NAMED[String.fromCodePoint(0xa0 + index)] ??= name),
);

/** 이름마다 그 글자다. 이름은 소문자로 적는다. */
export const NAMES = new Map(
  Object.entries(NAMED).flatMap(([letter, names]) =>
    names.split("|").map((name) => [name, letter] as const),
  ),
);
