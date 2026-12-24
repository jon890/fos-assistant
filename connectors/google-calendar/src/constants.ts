export const MINIMUM_BUN_VERSION = [1, 4, 5] as const;
export const PROXY_ENVIRONMENT_KEYS = [
  "HTTP_PROXY",
  "HTTPS_PROXY",
  "ALL_PROXY",
  "http_proxy",
  "https_proxy",
  "all_proxy",
] as const;
export const TOKEN_URL = "https://oauth2.googleapis.com/token";
export const API_BASE = "https://www.googleapis.com/calendar/v3";
export const RESPONSE_MAX_BYTES = 10 * 1024 * 1024;

/** 요청 하나의 상한이다. */
export const REQUEST_TIMEOUT_MS = 15_000;
/** 도구 호출 하나의 상한이다. 캘린더가 많아 다 읽지 못하면 남은 캘린더를 읽지 못했다고 알린다. */
export const TOOL_DEADLINE_MS = 40_000;

/** 말하지 않은 시간대는 서비스 시간대로 본다. 이 지역에는 일광 절약 시간이 없어 시차가 늘 같다. */
export const TIME_ZONE = "Asia/Seoul";
export const TIME_ZONE_OFFSET = "+09:00";

/** Google 이 한 쪽에 주는 최대 수다. */
export const PAGE_SIZE = 250;
export const CALENDAR_PAGES_MAX = 4;
export const CALENDAR_CONCURRENCY = 5;
export const CALENDAR_IDS_MAX = 50;
export const EVENTS_DEFAULT = 100;
export const EVENTS_MAX = 250;
export const RANGE_MAX_DAYS = 366;

export const QUERY_MAX_CHARS = 200;
export const TITLE_MAX_CHARS = 300;
export const LOCATION_MAX_CHARS = 300;
export const MEMO_MAX_CHARS = 5_000;
export const NAME_MAX_CHARS = 200;
export const GUESTS_MAX = 30;
/**
 * 일정 목록 결과 전체의 상한이다. Hermes 가 재는 길이(JSON 으로 두 번 감싼 길이)로 센다.
 * MCP 결과가 50,000자를 넘으면 Hermes 가 앞부분만 모델에 보이므로, 그 아래에 Hermes 가 감싸는 칸의 여유를 남긴다.
 */
export const EVENTS_RESULT_MAX_LENGTH = 40_000;

/** 경로에 넣는 값이다. 캘린더 ID 는 이메일 모양이고 `#` 이 들 수 있어 넣을 때 인코딩한다. */
export const CALENDAR_ID = /^[^\s/\\?%\x00-\x1f\x7f]{1,254}$/;
export const EVENT_ID = /^[A-Za-z0-9_-]{1,1024}$/;
/** 조건 헤더에 넣는 일정의 버전 값이다. Google 은 큰따옴표까지 든 값으로 준다. */
export const ETAG = /^"[\x21\x23-\x7e]{1,200}"$/;

/**
 * 서버가 부를 수 있는 메서드와 경로다. 목록 밖이면 요청을 보내지 않고 실패한다.
 * 캘린더 지우기와 비우기, 공유 설정(`acl`)은 넣지 않는다.
 */
export const ALLOWED_CALLS = [
  /^GET \/users\/me\/calendarList$/,
  /^GET \/calendars\/[^/]+\/events$/,
  /^GET \/calendars\/[^/]+\/events\/[A-Za-z0-9_-]{1,1024}$/,
  /^POST \/calendars\/[^/]+\/events$/,
  /^PATCH \/calendars\/[^/]+\/events\/[A-Za-z0-9_-]{1,1024}$/,
  /^DELETE \/calendars\/[^/]+\/events\/[A-Za-z0-9_-]{1,1024}$/,
  /^POST \/calendars\/[^/]+\/events\/[A-Za-z0-9_-]{1,1024}\/move$/,
] as const;
