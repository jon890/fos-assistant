import { z } from "zod";
import { type Calendar, findCalendar, readCalendars } from "./calendars.ts";
import {
  CALENDAR_CONCURRENCY,
  CALENDAR_ID,
  CALENDAR_IDS_MAX,
  EVENT_ID,
  EVENTS_DEFAULT,
  EVENTS_MAX,
  EVENTS_RESULT_MAX_LENGTH,
  PAGE_SIZE,
  QUERY_MAX_CHARS,
  TIME_ZONE,
} from "./constants.ts";
import { dateRange } from "./dates.ts";
import {
  describeFailure,
  GoogleCalendarError,
  type GoogleCalendarErrorCode,
} from "./errors.ts";
import {
  eventDetail,
  eventSummary,
  type EventSummary,
  fitEvents,
  measuredLength,
  NOTICE,
  sortKey,
} from "./events.ts";
import type { GoogleCalendarCall } from "./google-client.ts";
import type { EventResource } from "./resources.ts";
import type { RegisterTool } from "./tool-registration.ts";

const LIST_EVENTS = "list_google_calendar_events";

/** 한 캘린더를 읽지 못한 까닭이다. 모델이 사용자에게 알릴 때 쓴다. */
const UNREAD_REASONS: Record<GoogleCalendarErrorCode, string> = {
  GOOGLE_CALENDAR_UNAUTHORIZED: "connection_needed",
  GOOGLE_CALENDAR_FORBIDDEN: "forbidden",
  GOOGLE_CALENDAR_NOT_FOUND: "not_found",
  GOOGLE_CALENDAR_INVALID_INPUT: "rejected",
  GOOGLE_CALENDAR_UNAVAILABLE: "unavailable",
};

interface Search {
  startDate: string;
  endDate: string;
  timeMin: string;
  timeMax: string;
  query: string;
  limit: number;
}

function invalid(): never {
  throw new GoogleCalendarError("GOOGLE_CALENDAR_INVALID_INPUT");
}

/**
 * 캘린더 하나의 일정을 시작 순으로 읽는다. 전체에서 앞의 `limit` 개만 싣기 때문에 캘린더마다 하나 더 읽으면
 * 빠진 것이 있는지 알 수 있어 거기서 멈춘다.
 */
async function readEvents(
  call: GoogleCalendarCall,
  calendar: Calendar,
  search: Search,
) {
  const events: EventSummary[] = [];
  let pageToken = "";
  do {
    const result = await call.get(
      `/calendars/${encodeURIComponent(calendar.id)}/events`,
      {
        timeMin: search.timeMin,
        timeMax: search.timeMax,
        timeZone: TIME_ZONE,
        singleEvents: "true",
        orderBy: "startTime",
        maxResults: String(Math.min(PAGE_SIZE, search.limit + 1)),
        ...(search.query ? { q: search.query } : {}),
        ...(pageToken ? { pageToken } : {}),
      },
    );
    for (const item of Array.isArray(result.items) ? result.items : []) {
      if (!item || typeof item !== "object") continue;
      const event = item as EventResource;
      if (event.status === "cancelled") continue;
      const read = eventSummary(event, calendar);
      // 종일 일정은 캘린더의 시간대로 걸린다. 시간대가 다른 캘린더에서 앞뒤 날의 종일 일정이 섞이지 않게 날짜로 다시 본다.
      if (
        read.all_day &&
        ((read.end ?? "") < search.startDate ||
          (read.start ?? "") > search.endDate)
      )
        continue;
      events.push(read);
    }
    pageToken =
      typeof result.nextPageToken === "string" ? result.nextPageToken : "";
  } while (pageToken && events.length <= search.limit);
  return events;
}

/** 도구 설명은 `assistant.json` 이 갖는다. */
export function registerReadTools(register: RegisterTool) {
  register("list_google_calendars", {}, async (_input, call) => ({
    ...(await readCalendars(call)),
    notice: NOTICE,
  }));

  register(
    LIST_EVENTS,
    {
      start_date: z.string().default(""),
      end_date: z.string().default(""),
      query: z.string().default(""),
      calendar_ids: z.array(z.string()).default([]),
      max_results: z.number().int().default(EVENTS_DEFAULT),
    },
    async (input, call) => {
      const query = input.query.trim();
      if (
        input.max_results < 1 ||
        input.max_results > EVENTS_MAX ||
        Array.from(query).length > QUERY_MAX_CHARS ||
        input.calendar_ids.length > CALENDAR_IDS_MAX ||
        input.calendar_ids.some((id) => !CALENDAR_ID.test(id))
      )
        invalid();
      const search: Search = {
        startDate: input.start_date,
        endDate: input.end_date,
        ...dateRange(input.start_date, input.end_date),
        query,
        limit: input.max_results,
      };
      const list = await readCalendars(call);
      const chosen = input.calendar_ids.length
        ? [
            ...new Set(
              input.calendar_ids.map((id) => findCalendar(list.calendars, id)),
            ),
          ]
        : list.calendars;

      const events: EventSummary[] = [];
      const unread: {
        calendar_id: string;
        calendar: string;
        reason: string;
      }[] = [];
      const skip = (calendar: Calendar, reason: string) =>
        unread.push({
          calendar_id: calendar.id,
          calendar: calendar.name,
          reason,
        });
      // 시간만 보이는 캘린더에서는 낱말로 찾을 수 없다. 맞는 일정이 없다고 읽히지 않게 읽지 못한 곳으로 알린다.
      const targets = chosen.filter((calendar) => {
        if (!query || !calendar.busy_only) return true;
        skip(calendar, "busy_only_cannot_search");
        return false;
      });

      const failures: GoogleCalendarError[] = [];
      for (
        let start = 0;
        start < targets.length;
        start += CALENDAR_CONCURRENCY
      ) {
        await Promise.all(
          targets
            .slice(start, start + CALENDAR_CONCURRENCY)
            .map(async (calendar) => {
              try {
                events.push(...(await readEvents(call, calendar, search)));
              } catch (error) {
                if (
                  !(error instanceof GoogleCalendarError) ||
                  error.code === "GOOGLE_CALENDAR_UNAUTHORIZED"
                )
                  throw error;
                failures.push(error);
                skip(calendar, UNREAD_REASONS[error.code]);
              }
            }),
        );
      }
      // 하나도 읽지 못했으면 빈 목록이 아니라 실패다.
      if (failures.length > 0 && failures.length === targets.length)
        throw failures[0]!;
      for (const failure of failures) describeFailure(LIST_EVENTS, failure);

      events.sort((left, right) => {
        const [a, b] = [sortKey(left), sortKey(right)];
        return a === b ? 0 : a < b ? -1 : 1;
      });
      // 결과가 어디서 잘려 보이더라도 빠진 것이 있다는 표시를 먼저 읽게 `truncated` 와 `unread` 를 `events` 앞에 둔다.
      const result = {
        start_date: input.start_date,
        end_date: input.end_date,
        time_zone: TIME_ZONE,
        truncated: false,
        unread,
        events: [] as EventSummary[],
        notice: NOTICE,
      };
      result.events = fitEvents(
        events.slice(0, input.max_results),
        EVENTS_RESULT_MAX_LENGTH - measuredLength(result),
      );
      result.truncated = list.truncated || result.events.length < events.length;
      return result;
    },
  );

  register(
    "get_google_calendar_event",
    {
      calendar_id: z.string().default(""),
      event_id: z.string().default(""),
    },
    async ({ calendar_id, event_id }, call) => {
      if (!CALENDAR_ID.test(calendar_id) || !EVENT_ID.test(event_id)) invalid();
      const { calendars } = await readCalendars(call);
      const calendar = findCalendar(calendars, calendar_id);
      const event = await call.get(
        `/calendars/${encodeURIComponent(calendar.id)}/events/${event_id}`,
        { timeZone: TIME_ZONE },
      );
      return { ...eventDetail(event, calendar), notice: NOTICE };
    },
  );
}
