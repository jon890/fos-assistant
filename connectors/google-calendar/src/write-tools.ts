import { z } from "zod";
import { type Calendar, findCalendar, readCalendars } from "./calendars.ts";
import {
  CALENDAR_ID,
  ETAG,
  EVENT_ID,
  LOCATION_MAX_CHARS,
  MEMO_MAX_CHARS,
  PAGE_SIZE,
  TIME_ZONE,
  TITLE_MAX_CHARS,
} from "./constants.ts";
import {
  addDays,
  dayStart,
  distance,
  localTime,
  type Moment,
  moment,
  shift,
} from "./dates.ts";
import { GoogleCalendarError, invalid } from "./errors.ts";
import { type EventDetail, eventDetail, NOTICE } from "./events.ts";
import type { GoogleCalendarCall } from "./google-client.ts";
import type { EventResource } from "./resources.ts";
import type { RegisterTool } from "../../core/connector/define.ts";

const MINUTE_MS = 60_000;

/** 있는 일정을 바꾸는 도구가 함께 받는 칸이다. 조회 결과의 값을 그대로 받아 대상이 맞고 그대로인지 대조한다. */
const targetSchema = {
  calendar_id: z.string().default(""),
  event_id: z.string().default(""),
  etag: z.string().default(""),
  title: z.string().default(""),
  start: z.string().default(""),
};
type TargetInput = z.output<z.ZodObject<typeof targetSchema>>;

interface Target {
  calendar: Calendar;
  calendars: Calendar[];
  id: string;
  etag: string;
  before: EventDetail;
}

interface Change {
  field: string;
  before: unknown;
  after: unknown;
}

const eventsPath = (calendar: Calendar) =>
  `/calendars/${encodeURIComponent(calendar.id)}/events`;

function readEvent(
  call: GoogleCalendarCall,
  calendar: Calendar,
  id: string,
): Promise<EventResource> {
  return call.get(`${eventsPath(calendar)}/${id}`, { timeZone: TIME_ZONE });
}

/** 쓴 뒤의 확인이다. 일정이 없으면 null, 읽지 못했으면 undefined 다. */
async function readBack(
  call: GoogleCalendarCall,
  calendar: Calendar,
  id: string,
) {
  try {
    return await readEvent(call, calendar, id);
  } catch (error) {
    return error instanceof GoogleCalendarError &&
      error.code === "GOOGLE_CALENDAR_NOT_FOUND"
      ? null
      : undefined;
  }
}

/** 줄바꿈과 이어진 공백을 공백 하나로 보고 견준다. 빈 값과 없는 값은 같다. */
const sameText = (left: unknown, right: unknown) => {
  const plain = (value: unknown) =>
    typeof value === "string" ? value.replace(/\s+/g, " ").trim() : "";
  return plain(left) === plain(right);
};

function textArg(value: string, limit: number) {
  const text = value.trim();
  if (Array.from(text).length > limit) invalid();
  return text;
}

function momentArg(value: string): Moment {
  return moment(value.trim()) ?? invalid();
}

/** 모델이 바깥 큰따옴표를 빼고 넘겨도 같은 값으로 읽는다. 그 밖에는 받은 값을 바꾸지 않는다. */
function etagArg(value: string) {
  const text = value.trim();
  const etag = text.startsWith('"') ? text : `"${text}"`;
  return ETAG.test(etag) ? etag : invalid();
}

function writableCalendar(calendars: Calendar[], id: string) {
  if (!CALENDAR_ID.test(id)) invalid();
  const calendar = findCalendar(calendars, id);
  if (!calendar.writable)
    throw new GoogleCalendarError("GOOGLE_CALENDAR_READ_ONLY");
  return calendar;
}

function targetChanged(changed: Change[], event?: EventDetail) {
  return new GoogleCalendarError(
    "GOOGLE_CALENDAR_TARGET_CHANGED",
    undefined,
    // Hermes 는 도구 오류의 앞부분을 로그에 남긴다. 제목이 든 칸을 뒤에 둔다.
    event ? { detail: { notice: NOTICE, event, changed } } : undefined,
  );
}

function notEditable(reason: string, event: EventDetail) {
  return new GoogleCalendarError(
    "GOOGLE_CALENDAR_EVENT_NOT_EDITABLE",
    undefined,
    { detail: { reason, link: event.link } },
  );
}

/** 쓰기 직전에 읽은 값과 지금 값에서 달라진 칸이다. */
function changesBetween(before: EventDetail, after: EventDetail): Change[] {
  return (
    ["title", "start", "end", "all_day", "location", "memo", "deleted"] as const
  )
    .filter((field) => before[field] !== after[field])
    .map((field) => ({
      field,
      before: before[field] ?? null,
      after: after[field] ?? null,
    }));
}

/**
 * 대상 일정을 읽어 바꿔도 되는지 본다. 하나라도 어긋나면 쓰기 요청을 보내지 않는다.
 * 받은 `etag` 는 읽은 뒤에 바뀐 일정을, 제목과 시작은 모델이 ID 를 잘못 고른 것을 알아낸다.
 * 반복 일정에서 지운 하루는 Google 이 내용을 빼고 줄 수 있다. 이때는 `etag` 만 대조하고, 참석자는 반복 전체에서 본다.
 */
async function readTarget(
  call: GoogleCalendarCall,
  input: TargetInput,
  deleted = false,
): Promise<Target> {
  const id = input.event_id;
  if (!EVENT_ID.test(id)) invalid();
  const etag = etagArg(input.etag);
  // 내용 없이 온 지운 일정에는 시작이 없어 빈 값으로 되돌아올 수 있다.
  const start =
    deleted && !input.start.trim() ? null : momentArg(input.start).value;
  const { calendars } = await readCalendars(call);
  const calendar = writableCalendar(calendars, input.calendar_id);
  const event = await readEvent(call, calendar, id);
  const before = eventDetail(event, calendar);

  if (before.whole_series)
    throw new GoogleCalendarError(
      "GOOGLE_CALENDAR_SERIES_NOT_ALLOWED",
      undefined,
      { detail: { link: before.link } },
    );
  // 생일이나 Gmail 이 만든 일정처럼 보통 일정이 아닌 것이다.
  if (before.type) throw notEditable("event_type", before);
  if (before.has_other_guests) throw notEditable("other_guests", before);
  if (before.busy_only) throw notEditable("private_event", before);
  const bare = deleted && before.deleted && before.start === null;
  if (bare) {
    const seriesId = event.recurringEventId;
    if (typeof seriesId !== "string" || !EVENT_ID.test(seriesId))
      throw new GoogleCalendarError("GOOGLE_CALENDAR_RESTORE_UNAVAILABLE");
    const series = eventDetail(
      await readEvent(call, calendar, seriesId),
      calendar,
    );
    if (series.deleted)
      throw new GoogleCalendarError("GOOGLE_CALENDAR_RESTORE_UNAVAILABLE");
    if (series.has_other_guests) throw notEditable("other_guests", series);
    if (series.busy_only) throw notEditable("private_event", series);
  }

  const changed: Change[] = [];
  if (before.deleted !== deleted)
    changed.push({ field: "deleted", before: deleted, after: before.deleted });
  if (!bare && !sameText(input.title, before.title))
    changed.push({ field: "title", before: input.title, after: before.title });
  if (!bare && start !== before.start)
    changed.push({ field: "start", before: start, after: before.start });
  if (changed.length || event.etag !== etag)
    throw targetChanged(changed, before);
  return { calendar, calendars, id, etag, before };
}

type Write = Parameters<GoogleCalendarCall["write"]>[0];

/**
 * 쓰기를 한 번 보내고 다시 읽어 확인한다. 답을 받지 못했으면 다시 보내지 않고, 읽은 값이 바라던 대로일 때만 됐다고 본다.
 * 읽은 뒤 바뀌어 Google 이 거절하면(412) 다시 읽어 달라진 칸을 알린다.
 */
async function writeAndConfirm(
  call: GoogleCalendarCall,
  target: Target,
  write: Write,
  done: (event: EventResource | null) => boolean,
  calendar = target.calendar,
) {
  let written: EventResource | undefined;
  let unknown: GoogleCalendarError | undefined;
  try {
    written = await call.write(write);
  } catch (error) {
    if (!(error instanceof GoogleCalendarError)) throw error;
    if (error.code === "GOOGLE_CALENDAR_TARGET_CHANGED") {
      const now = await readBack(call, target.calendar, target.id);
      const after = now ? eventDetail(now, target.calendar) : undefined;
      throw targetChanged(
        after ? changesBetween(target.before, after) : [],
        after,
      );
    }
    if (error.code === "GOOGLE_CALENDAR_EVENT_NOT_EDITABLE")
      throw notEditable("not_organizer", target.before);
    if (error.code !== "GOOGLE_CALENDAR_WRITE_UNKNOWN") throw error;
    unknown = error;
  }
  const now = await readBack(call, calendar, target.id);
  const verified = now !== undefined && done(now);
  if (unknown && !verified) throw unknown;
  return { verified, now, event: now ?? written ?? {} };
}

/** 종일 일정의 끝은 마지막 날까지 포함해 받고, Google 에는 그다음 날로 보낸다. */
function googleTime({ allDay, value }: Moment, end = false) {
  return allDay
    ? { date: end ? addDays(value, 1) : value }
    : { dateTime: value };
}

/** 고칠 때는 종일과 시간 있는 일정이 서로 바뀔 수 있어 쓰지 않는 칸을 비운다. */
function patchedTime(time: Moment, end = false) {
  return {
    ...googleTime(time, end),
    ...(time.allDay ? { dateTime: null, timeZone: null } : { date: null }),
  };
}

function ordered(start: Moment, end: Moment) {
  if (start.allDay !== end.allDay || distance(start, end) < 0) invalid();
}

/** 새 시작과 끝이다. 시작만 받으면 길이를 그대로 두고 끝을 함께 옮긴다. */
function newTimes(before: EventDetail, startText: string, endText: string) {
  const current = (value: string | null): Moment =>
    value === null ? invalid() : { allDay: before.all_day, value };
  const start = startText.trim() ? momentArg(startText) : undefined;
  let end = endText.trim() ? momentArg(endText) : undefined;
  if (start && !end) {
    if (start.allDay !== before.all_day) invalid();
    end = shift(start, distance(current(before.start), current(before.end)));
  }
  if (end) ordered(start ?? current(before.start), end);
  return { start, end };
}

/** 같은 캘린더의 그 시각에 제목과 시작이 같은 일정이다. */
async function findSame(
  call: GoogleCalendarCall,
  calendar: Calendar,
  title: string,
  start: Moment,
) {
  // 종일 일정은 캘린더의 시간대로 걸리므로 앞뒤 하루를 함께 읽고 날짜로 견준다.
  const [timeMin, timeMax] = start.allDay
    ? [dayStart(addDays(start.value, -1)), dayStart(addDays(start.value, 2))]
    : [-MINUTE_MS, MINUTE_MS].map((by) =>
        localTime(Date.parse(start.value) + by),
      );
  let pageToken = "";
  do {
    const result = await call.get(eventsPath(calendar), {
      timeMin: timeMin!,
      timeMax: timeMax!,
      timeZone: TIME_ZONE,
      singleEvents: "true",
      maxResults: String(PAGE_SIZE),
      ...(pageToken ? { pageToken } : {}),
    });
    for (const item of Array.isArray(result.items) ? result.items : []) {
      if (!item || typeof item !== "object") continue;
      const event = eventDetail(item as EventResource, calendar);
      if (
        !event.deleted &&
        event.start === start.value &&
        sameText(event.title, title)
      )
        return event;
    }
    pageToken =
      typeof result.nextPageToken === "string" ? result.nextPageToken : "";
  } while (pageToken);
  return undefined;
}

/** 도구 설명은 `assistant.json` 이 갖는다. 모두 승인 카드 없이 실행하고 작업 기록에 남는다. */
export function registerWriteTools(register: RegisterTool<GoogleCalendarCall>) {
  register(
    "create_google_calendar_event",
    {
      calendar_id: z.string().default(""),
      title: z.string().default(""),
      start: z.string().default(""),
      end: z.string().default(""),
      location: z.string().default(""),
      memo: z.string().default(""),
    },
    async (input, call) => {
      const title = textArg(input.title, TITLE_MAX_CHARS) || invalid();
      const location = textArg(input.location, LOCATION_MAX_CHARS);
      const memo = textArg(input.memo, MEMO_MAX_CHARS);
      const start = momentArg(input.start);
      const end = momentArg(input.end);
      ordered(start, end);
      const { calendars } = await readCalendars(call);
      const calendar = writableCalendar(calendars, input.calendar_id);
      const existing = await findSame(call, calendar, title, start);
      // 같은 일정이 있는 것은 오류가 아니라 정상 결과다. 오류로 주면 모델이 다른 길로 다시 시도한다.
      if (existing) return { created: false, event: existing, notice: NOTICE };

      // ID 를 미리 정해 두면 답을 받지 못했을 때 그 ID 로 등록됐는지 알 수 있다. Google 은 0-9 와 a-v 만 받는다.
      const id = crypto.randomUUID().replaceAll("-", "");
      let written: EventResource | undefined;
      let unknown: GoogleCalendarError | undefined;
      try {
        written = await call.write({
          method: "POST",
          path: eventsPath(calendar),
          body: {
            id,
            summary: title,
            start: googleTime(start),
            end: googleTime(end, true),
            ...(location ? { location } : {}),
            ...(memo ? { description: memo } : {}),
          },
        });
      } catch (error) {
        if (
          !(error instanceof GoogleCalendarError) ||
          error.code !== "GOOGLE_CALENDAR_WRITE_UNKNOWN"
        )
          throw error;
        unknown = error;
      }
      const now = await readBack(call, calendar, id);
      if (unknown && !now) throw unknown;
      const event = eventDetail(now ?? written ?? {}, calendar);
      return {
        created: true,
        verified:
          !!now &&
          !event.deleted &&
          sameText(event.title, title) &&
          event.start === start.value &&
          event.end === end.value,
        event,
        notice: NOTICE,
      };
    },
  );

  register(
    "update_google_calendar_event",
    {
      ...targetSchema,
      new_title: z.string().default(""),
      new_start: z.string().default(""),
      new_end: z.string().default(""),
      new_location: z.string().default(""),
      new_memo: z.string().default(""),
      // 빈 글은 말하지 않은 칸으로 본다. 모델이 쓰지 않는 칸을 빈 글로 채워도 장소와 메모가 지워지지 않는다.
      clear_fields: z.array(z.string()).default([]),
    },
    async (input, call) => {
      const title = textArg(input.new_title, TITLE_MAX_CHARS);
      const location = textArg(input.new_location, LOCATION_MAX_CHARS);
      const memo = textArg(input.new_memo, MEMO_MAX_CHARS);
      const clear = new Set(input.clear_fields);
      if (
        [...clear].some((field) => field !== "location" && field !== "memo") ||
        (clear.has("location") && location) ||
        (clear.has("memo") && memo) ||
        (!clear.size &&
          ![title, location, memo, input.new_start, input.new_end].some(
            (value) => value.trim(),
          ))
      )
        invalid();
      const target = await readTarget(call, input);
      // 읽은 메모가 잘렸으면 덧붙인 글로 바꿀 때 뒷부분이 사라진다.
      if (memo && target.before.memo_truncated)
        throw notEditable("long_memo", target.before);
      const { start, end } = newTimes(
        target.before,
        input.new_start,
        input.new_end,
      );
      const { event, verified } = await writeAndConfirm(
        call,
        target,
        {
          method: "PATCH",
          path: `${eventsPath(target.calendar)}/${target.id}`,
          etag: target.etag,
          body: {
            ...(title ? { summary: title } : {}),
            ...(start ? { start: patchedTime(start) } : {}),
            ...(end ? { end: patchedTime(end, true) } : {}),
            ...(location || clear.has("location") ? { location } : {}),
            ...(memo || clear.has("memo") ? { description: memo } : {}),
          },
        },
        (now) => {
          if (!now) return false;
          const after = eventDetail(now, target.calendar);
          return (
            !after.deleted &&
            (!title || sameText(after.title, title)) &&
            (!start || after.start === start.value) &&
            (!end || after.end === end.value) &&
            (!(location || clear.has("location")) ||
              sameText(after.location, location)) &&
            (!(memo || clear.has("memo")) || sameText(after.memo, memo))
          );
        },
      );
      return {
        updated: true,
        verified,
        before: target.before,
        event: eventDetail(event, target.calendar),
        notice: NOTICE,
      };
    },
  );

  register(
    "move_google_calendar_event",
    { ...targetSchema, to_calendar_id: z.string().default("") },
    async (input, call) => {
      if (!CALENDAR_ID.test(input.to_calendar_id)) invalid();
      const target = await readTarget(call, input);
      const to = writableCalendar(target.calendars, input.to_calendar_id);
      if (to.id === target.calendar.id) invalid();
      // Google 은 반복 일정의 하루만 다른 캘린더로 옮기지 못한다.
      if (target.before.recurring)
        throw new GoogleCalendarError(
          "GOOGLE_CALENDAR_SERIES_NOT_ALLOWED",
          undefined,
          { detail: { link: target.before.link } },
        );
      const { event, verified } = await writeAndConfirm(
        call,
        target,
        {
          method: "MOVE",
          path: `${eventsPath(target.calendar)}/${target.id}/move`,
          destination: to.id,
          etag: target.etag,
        },
        (now) => !!now && now.status !== "cancelled",
        to,
      );
      return {
        moved: true,
        verified,
        from_calendar: target.calendar.name,
        event: eventDetail(event, to),
        notice: NOTICE,
      };
    },
  );

  register(
    "delete_google_calendar_event",
    targetSchema,
    async (input, call) => {
      const target = await readTarget(call, input);
      const { now, verified } = await writeAndConfirm(
        call,
        target,
        {
          method: "DELETE",
          path: `${eventsPath(target.calendar)}/${target.id}`,
          etag: target.etag,
        },
        (event) => !event || event.status === "cancelled",
      );
      return {
        deleted: true,
        verified,
        // 지우기 전에 읽은 값에 지운 뒤의 버전을 붙인다. 그대로 되살리기에 넘길 수 있다.
        event: {
          ...target.before,
          deleted: true,
          etag: typeof now?.etag === "string" ? now.etag : null,
        },
        notice: NOTICE,
      };
    },
  );

  register(
    "restore_google_calendar_event",
    targetSchema,
    async (input, call) => {
      const target = await readTarget(call, input, true);
      const { event, verified } = await writeAndConfirm(
        call,
        target,
        {
          method: "PATCH",
          path: `${eventsPath(target.calendar)}/${target.id}`,
          etag: target.etag,
          body: { status: "confirmed" },
        },
        (now) => !!now && now.status !== "cancelled",
      );
      const after = eventDetail(event, target.calendar);
      // 내용 없이 온 지운 하루는 쓰기 전에 대조하지 못했다. 따로 옮겨 둔 하루가 원래 시각으로 돌아왔는지 여기서 본다.
      const start = input.start.trim() ? momentArg(input.start).value : null;
      const changed: Change[] = [];
      if (verified && start !== null) {
        if (!sameText(input.title, after.title))
          changed.push({
            field: "title",
            before: input.title,
            after: after.title,
          });
        if (start !== after.start)
          changed.push({ field: "start", before: start, after: after.start });
      }
      return {
        restored: true,
        verified: verified && !changed.length,
        event: after,
        ...(changed.length ? { changed } : {}),
        notice: NOTICE,
      };
    },
  );
}
