export const MINIMUM_BUN_VERSION = [1, 4, 5] as const;
export const TOKEN_URL = "https://oauth2.googleapis.com/token";
export const API_BASE = "https://gmail.googleapis.com/gmail/v1/users/me";
/** 첨부가 든 메일은 JSON 본문이 아니라 올리기 주소로 보낸다. */
export const UPLOAD_BASE =
  "https://gmail.googleapis.com/upload/gmail/v1/users/me";
/** Gmail 의 상한은 인코딩한 메일 전체 25MB 다. base64 와 줄바꿈으로 늘어나는 만큼 파일은 작게 받는다. */
export const FILE_SEND_MAX_BYTES = 17 * 1024 * 1024;
/** 표준 입력 한 줄의 상한이다. SDK 기본값(10MiB)으로는 상한에 가까운 파일의 base64 를 받지 못한다. 나머지 인자의 몫을 더한다. */
export const STDIN_MAX_BYTES =
  Math.ceil(FILE_SEND_MAX_BYTES / 3) * 4 + 1024 * 1024;
export const FILE_SEND_TIMEOUT_MS = 40_000;
/**
 * 도구 호출 하나의 읽기(토큰 받기 포함)를 모두 합친 상한이다. 쓰기는 요청마다의 상한을 따로 받는다.
 * 값을 이렇게 정한 까닭은 docs/features/connectors/connector-base/design.md 의 "Gmail 의 읽기 상한" 이 갖는다.
 */
export const READ_LIMIT_MS = 40_000;
export const FILE_SEND_READ_LIMIT_MS = 15_000;
export const TRASH_BY_QUERY_READ_LIMIT_MS = 150_000;
export const FILE_NAME_MAX_CHARS = 200;
export const FILE_TYPE =
  /^[a-z0-9][a-z0-9!#$&^_.+-]{0,63}\/[a-z0-9][a-z0-9!#$&^_.+-]{0,99}$/;
export const RESPONSE_MAX_BYTES = 10 * 1024 * 1024;
export const BODY_MAX_CHARS = 20_000;
/**
 * `get_message` 가 `body_start` 를 받았을 때 한 번에 내는 글자 수와, 메일 한 통에서 읽는 쪽 수다.
 * 값의 까닭은 docs/features/proactive/mail-watch/design.md 의 "긴 메일 나눠 읽기" 가 갖는다.
 */
export const BODY_CHUNK_CHARS = 1_000;
export const BODY_CHUNKS_MAX = 20;
/** 나눠 읽는 본문을 메모리에 두는 시간과 메일 수다. */
export const BODY_KEEP_MS = 10 * 60_000;
export const BODY_KEEP_MAX = 10;
/**
 * `quota_units` 로 알리는 건수다. 찾기 한 쪽과 메일 한 통을 각각 이만큼으로 센다. 안에서 나눠 보낸 요청 수가 아니다.
 * 까닭은 docs/features/proactive/mail-watch/design.md 의 "감지와 판단이 쓰는 도구" 가 갖는다.
 */
export const LIST_QUOTA_UNITS = 10;
export const READ_QUOTA_UNITS = 1;
/** `list_new_messages` 가 한 쪽에 읽는 메일 수다. */
export const NEW_MESSAGES_PAGE = 25;
export const THREAD_BODY_MAX_CHARS = 5_000;
export const THREAD_MAX_MESSAGES = 20;
export const SEARCH_CONCURRENCY = 5;
export const HEADER_MAX_CHARS = 1_000;
export const ATTACHMENTS_MAX = 50;
export const FILENAME_MAX_CHARS = 255;
/** 파일 이름 없는 본문 조각을 따로 받는 상한이다. 도구 호출 하나에서 받는 횟수와 조각 하나의 바이트 수를 막는다. */
export const BODY_PART_FETCH_MAX = 5;
export const BODY_PART_MAX_BYTES = 2 * 1024 * 1024;
/**
 * `read_attachment` 의 상한이다. 받는 크기는 base64 로 늘어난 응답이 RESPONSE_MAX_BYTES 안에 들게 정했다.
 * 첨부는 밖에서 온 파일이라 따로 띄운 프로세스에서 풀고, 시간이나 메모리를 넘기면 그 프로세스를 끝낸다.
 */
export const ATTACHMENT_MAX_BYTES = 7 * 1024 * 1024;
export const ATTACHMENT_TEXT_MAX_CHARS = 20_000;
/** 한 번에 글을 돌려주는 쪽 수와, 글자 없는 쪽까지 넘겨 보는 쪽 수다. */
export const ATTACHMENT_PAGES_MAX = 20;
export const ATTACHMENT_PAGES_SCAN_MAX = 200;
export const ATTACHMENT_EXTRACT_TIMEOUT_MS = 20_000;
export const ATTACHMENT_EXTRACT_MAX_RSS_BYTES = 512 * 1024 * 1024;
/** DOCX 와 XLSX 에서 풀 XML 의 크기 합이다. */
export const OFFICE_XML_MAX_BYTES = 40 * 1024 * 1024;
export const ATTACHMENT_ID = /^[A-Za-z0-9_-]{1,4096}$/;
export const ID = /^[A-Za-z0-9_-]{1,64}$/;
export const ADDRESS =
  /^[A-Za-z0-9.!#$%&'*+/=?^_{|}~-]+@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+$/;
export const CONTROL = /[\x00-\x1f\x7f\x85\u2028\u2029]/;
export const INVISIBLE = /[\p{Cf}\u3164\u115f\u1160\uffa0\u2800]/u;
export const ENCODED_WORD = /=\?[^?\s]*\?[bBqQ]\?/;
export const INVISIBLE_MARKS = new Set([
  "\u034f",
  "\u17b4",
  "\u17b5",
  "\u180b",
  "\u180c",
  "\u180d",
  "\u180f",
  ...Array.from({ length: 16 }, (_, index) =>
    String.fromCodePoint(0xfe00 + index),
  ),
  ...Array.from({ length: 240 }, (_, index) =>
    String.fromCodePoint(0xe0100 + index),
  ),
]);
export const BLOCKED = new Set(["TRASH", "SPAM"]);
export const SYSTEM_LABELS = new Set([
  "INBOX",
  "SENT",
  "DRAFT",
  "CHAT",
  "SPAM",
  "TRASH",
  "UNREAD",
  "STARRED",
  "IMPORTANT",
  "CATEGORY_PERSONAL",
  "CATEGORY_SOCIAL",
  "CATEGORY_PROMOTIONS",
  "CATEGORY_UPDATES",
  "CATEGORY_FORUMS",
]);
// Gmail users.labels Color API가 허용한 팔레트다. text/backgroundColor 모두 이 집합을 쓴다.
export const COLORS = new Set(
  "#000000 #434343 #666666 #999999 #cccccc #efefef #f3f3f3 #ffffff #fb4c2f #ffad47 #fad165 #16a766 #43d692 #4a86e8 #a479e2 #f691b3 #f6c5be #ffe6c7 #fef1d1 #b9e4d0 #c6f3de #c9daf8 #e4d7f5 #fcdee8 #efa093 #ffd6a2 #fce8b3 #89d3b2 #a0eac9 #a4c2f4 #d0bcf1 #fbc8d9 #e66550 #ffbc6b #fcda83 #44b984 #68dfa9 #6d9eeb #b694e8 #f7a7c0 #cc3a21 #eaa041 #f2c960 #149e60 #3dc789 #3c78d8 #8e63ce #e07798 #ac2b16 #cf8933 #d5ae49 #0b804b #2a9c68 #285bac #653e9b #b65775 #822111 #a46a21 #aa8831 #076239 #1a764d #1c4587 #41236d #83334c #464646 #e7e7e7 #0d3472 #b6cff5 #0d3b44 #98d7e4 #3d188e #e3d7ff #711a36 #fbd3e0 #8a1c0a #f2b2a8 #7a2e0b #ffc8af #7a4706 #ffdeb5 #594c05 #fbe983 #684e07 #fdedc1 #0b4f30 #b3efd3 #04502e #a2dcc1 #c2c2c2 #4986e7 #2da2bb #b99aff #994a64 #f691b2 #ff7537 #ffad46 #662e37 #ebdbde #cca6ac #094228 #42d692 #16a765".split(
    " ",
  ),
);
