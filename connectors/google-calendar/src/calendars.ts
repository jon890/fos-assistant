import {
  CALENDAR_ID,
  CALENDAR_PAGES_MAX,
  NAME_MAX_CHARS,
  PAGE_SIZE,
} from "./constants.ts";
import { GoogleCalendarError } from "./errors.ts";
import { cut } from "./events.ts";
import type { GoogleCalendarCall } from "./google-client.ts";
import type { CalendarResource } from "./resources.ts";

/** 일정을 쓸 수 있는 권한이다. 마지막 것은 쓰기는 되지만 비공개 일정의 내용이 가려진다. */
const WRITE_ROLES: unknown[] = [
  "owner",
  "writer",
  "writerWithoutPrivateAccess",
];

export interface Calendar {
  id: string;
  name: string;
  primary: boolean;
  /** 내가 소유자인가. 거짓이면 공유받았거나 구독한 캘린더다. */
  owned: boolean;
  writable: boolean;
  /** 시간만 공개돼 제목을 볼 수 없는가. */
  busy_only: boolean;
}

function calendar(value: CalendarResource | null): Calendar | null {
  const id = value?.id;
  if (typeof id !== "string" || !CALENDAR_ID.test(id)) return null;
  const role = value?.accessRole;
  return {
    id,
    name:
      cut(value?.summaryOverride, NAME_MAX_CHARS) ??
      cut(value?.summary, NAME_MAX_CHARS) ??
      id,
    primary: value?.primary === true,
    owned: role === "owner",
    writable: WRITE_ROLES.includes(role),
    busy_only: role === "freeBusyReader",
  };
}

/** 사용자의 캘린더 목록에 있는 캘린더 모두다. 상한을 넘으면 `truncated` 다. */
export async function readCalendars(call: GoogleCalendarCall) {
  const calendars: Calendar[] = [];
  let pageToken = "";
  for (let page = 0; page < CALENDAR_PAGES_MAX; page += 1) {
    const result = await call.get("/users/me/calendarList", {
      maxResults: String(PAGE_SIZE),
      ...(pageToken ? { pageToken } : {}),
    });
    for (const item of Array.isArray(result.items) ? result.items : []) {
      const read = calendar(item as CalendarResource | null);
      if (read) calendars.push(read);
    }
    if (typeof result.nextPageToken !== "string" || !result.nextPageToken)
      return { calendars, truncated: false };
    pageToken = result.nextPageToken;
  }
  return { calendars, truncated: true };
}

/** 목록에서 고른 캘린더를 찾는다. `primary` 는 기본 캘린더다. 목록에 없는 ID 는 조회하지 않고 없다고 한다. */
export function findCalendar(calendars: Calendar[], id: string) {
  const found = calendars.find(
    (item) => item.id === id || (id === "primary" && item.primary),
  );
  if (!found) throw new GoogleCalendarError("GOOGLE_CALENDAR_NOT_FOUND");
  return found;
}
