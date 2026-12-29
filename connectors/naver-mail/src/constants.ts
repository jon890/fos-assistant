export const MINIMUM_BUN_VERSION = [1, 4, 5] as const;

export const IMAP_HOST = "imap.naver.com";
export const IMAP_PORT = 993;

/** 대시보드가 연결 확인을 10초 기다린다. 그보다 먼저 끝내 까닭을 돌려준다. */
export const FOLDERS_TIMEOUT_MS = 8_000;
export const MAIL_TIMEOUT_MS = 25_000;
/** 도구 호출 하나가 받는 응답 전체의 상한이다. */
export const RESPONSE_MAX_BYTES = 8 * 1024 * 1024;
export const RESPONSE_MAX_DEPTH = 40;

/** 계정이 막히지 않게 접속하는 횟수를 묶는다. 도구 호출 하나가 접속 한 번이다. */
export const CALLS_MAX = 30;
export const CALLS_WINDOW_MS = 10 * 60_000;
/** 네이버가 거절하거나 막은 뒤 다시 접속하지 않는 시간이다. */
export const STOP_MS = 10 * 60_000;

export const FOLDERS_MAX = 100;
export const FOLDER_MAX_CHARS = 200;
export const SEARCH_DEFAULT = 10;
export const SEARCH_MAX = 20;
/** 아무 조건 없이 찾으면 최근 이만큼만 본다. */
export const SEARCH_DEFAULT_DAYS = 30;
export const SEARCH_WORD_MAX_CHARS = 100;

export const HEADER_MAX_CHARS = 500;
export const BODY_CHUNK_CHARS = 20_000;
export const BODY_CHUNKS_MAX = 3;
export const BODY_PART_MAX_BYTES = 512 * 1024;
export const BODY_PARTS_MAX = 10;
export const ATTACHMENTS_MAX = 50;
export const FILENAME_MAX_CHARS = 200;
