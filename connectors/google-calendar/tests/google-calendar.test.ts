import { describe, expect, test } from "bun:test";
import { NOTICE } from "../src/events.ts";
import {
  accessToken,
  BUSY,
  busy,
  eventsPath,
  FAMILY,
  family,
  googleError,
  HOLIDAY,
  json,
  LIST,
  MINE,
  mine,
  PASSAGE,
  timed,
  withCalendar,
} from "./support.ts";

const EVENTS = "list_google_calendar_events";
const week = { start_date: "2027-01-04", end_date: "2027-01-10" };

describe("연결", () => {
  test("붙여 넣은 세 칸으로 토큰을 받아 캘린더 목록을 읽는다", () =>
    withCalendar(async ({ fake, call }) => {
      fake.calendars([mine(), family(), busy()]);
      const { isError, body } = await call("list_google_calendars");
      expect(isError).toBe(false);
      expect(body.truncated).toBe(false);
      expect(body.calendars).toEqual([
        {
          id: MINE,
          name: "내 캘린더",
          primary: true,
          owned: true,
          writable: true,
          busy_only: false,
        },
        {
          id: FAMILY,
          name: "가족",
          primary: false,
          owned: false,
          writable: true,
          busy_only: false,
        },
        {
          id: BUSY,
          name: "동료",
          primary: false,
          owned: false,
          writable: false,
          busy_only: true,
        },
      ]);
      expect(fake.seen(LIST)[0]!.headers.get("authorization")).toBe(
        `Bearer ${accessToken}`,
      );
    }));

  test("토큰 통로 주소가 있으면 호출마다 한 번 받고 Google 토큰 주소를 부르지 않는다", () =>
    withCalendar(
      async ({ fake, call }) => {
        fake.on(PASSAGE, { access_token: accessToken });
        fake.calendars([mine(), family()]);
        await call(EVENTS, week);
        expect(fake.seen(PASSAGE)).toHaveLength(1);
        expect(fake.seen("/token")).toHaveLength(0);
        await call("list_google_calendars");
        expect(fake.seen(PASSAGE)).toHaveLength(2);
      },
      (fake) => ({
        env: { GOOGLE_CALENDAR_OAUTH_TOKEN_URL: `${fake.url}${PASSAGE}` },
      }),
    ));

  test.each([401, 404, 409])(
    "토큰 통로가 %i 로 답하면 확인 도구는 다시 연결할 오류를, 조회 도구는 연결 카드를 낸다",
    (status) =>
      withCalendar(
        async ({ fake, call }) => {
          fake.route(PASSAGE, new Response(null, { status }));
          expect(await call("list_google_calendars")).toEqual({
            isError: true,
            body: { error: { code: "GOOGLE_CALENDAR_UNAUTHORIZED" } },
          });
          const read = await call(EVENTS, week);
          expect(read.isError).toBe(false);
          expect(read.body.status).toBe("HUMAN_ACTION_REQUIRED");
          expect(read.body.handoff).toEqual({
            code: "GOOGLE_CALENDAR_UNAUTHORIZED",
            need: "connection",
          });
        },
        (fake) => ({
          env: { GOOGLE_CALENDAR_OAUTH_TOKEN_URL: `${fake.url}${PASSAGE}` },
        }),
      ),
  );

  test("연결 값이 비면 요청을 보내지 않고 다시 연결할 오류로 끝난다", () =>
    withCalendar(
      async ({ fake, call }) => {
        const { body } = await call("list_google_calendars");
        expect(body.error?.code).toBe("GOOGLE_CALENDAR_UNAUTHORIZED");
        expect(fake.requests).toHaveLength(0);
      },
      () => ({ env: {} }),
    ));
});

describe("일정 찾기", () => {
  test("모든 캘린더의 일정을 시간순으로 합치고 반복 일정은 날짜마다 보인다", () =>
    withCalendar(async ({ fake, call }) => {
      const weekly = (id: string, day: string) => ({
        ...timed(
          id,
          "요가",
          `2027-01-${day}T19:00:00+09:00`,
          `2027-01-${day}T20:00:00+09:00`,
        ),
        recurringEventId: "yoga",
      });
      fake.calendars([
        mine([weekly("yoga_1", "05"), weekly("yoga_2", "07")]),
        // 다른 시간대로 온 시각도 한국 시간으로 바꾼다.
        family([
          {
            ...timed(
              "trip",
              "저녁",
              "2027-01-06T10:00:00Z",
              "2027-01-06T11:30:00Z",
            ),
            location: "식당",
          },
        ]),
      ]);
      const { body } = await call(EVENTS, week);
      expect(body.events).toEqual([
        {
          id: "yoga_1",
          etag: '"yoga_1-v1"',
          calendar_id: MINE,
          calendar: "내 캘린더",
          title: "요가",
          start: "2027-01-05T19:00:00+09:00",
          end: "2027-01-05T20:00:00+09:00",
          all_day: false,
          recurring: true,
        },
        {
          id: "trip",
          etag: '"trip-v1"',
          calendar_id: FAMILY,
          calendar: "가족",
          title: "저녁",
          start: "2027-01-06T19:00:00+09:00",
          end: "2027-01-06T20:30:00+09:00",
          all_day: false,
          location: "식당",
        },
        expect.objectContaining({ id: "yoga_2", recurring: true }),
      ]);
      expect(body.unread).toEqual([]);
      expect(body.truncated).toBe(false);
      const query = fake.seen(eventsPath(MINE))[0]!.query;
      expect(query.get("singleEvents")).toBe("true");
      expect(query.get("timeMin")).toBe("2027-01-03T23:59:59+09:00");
      expect(query.get("timeMax")).toBe("2027-01-11T00:00:00+09:00");
      expect(query.has("q")).toBe(false);
    }));

  test("캘린더 목록과 일정이 여러 쪽이면 이어 읽는다", () =>
    withCalendar(async ({ fake, call }) => {
      const { events: _mine, ...first } = mine();
      const { events: _family, ...second } = family();
      fake.route(LIST, ({ query }) =>
        query.get("pageToken") === "c2"
          ? json({ items: [second] })
          : json({ items: [first], nextPageToken: "c2" }),
      );
      fake.route(eventsPath(MINE), ({ query }) =>
        query.get("pageToken") === "e2"
          ? json({
              items: [
                timed(
                  "b",
                  "둘째",
                  "2027-01-05T10:00:00+09:00",
                  "2027-01-05T11:00:00+09:00",
                ),
              ],
            })
          : json({
              items: [
                timed(
                  "a",
                  "첫째",
                  "2027-01-04T10:00:00+09:00",
                  "2027-01-04T11:00:00+09:00",
                ),
              ],
              nextPageToken: "e2",
            }),
      );
      fake.on(eventsPath(FAMILY), { items: [] });
      const { body } = await call(EVENTS, week);
      expect(body.events?.map((event) => event.id)).toEqual(["a", "b"]);
      expect(fake.seen(eventsPath(FAMILY))).toHaveLength(1);
    }));

  test("상한을 넘으면 앞의 일정만 싣고 잘렸다고 알린다", () =>
    withCalendar(async ({ fake, call }) => {
      fake.calendars([
        mine([
          timed(
            "late",
            "늦은 일정",
            "2027-01-08T10:00:00+09:00",
            "2027-01-08T11:00:00+09:00",
          ),
        ]),
        family([
          timed(
            "early",
            "이른 일정",
            "2027-01-04T10:00:00+09:00",
            "2027-01-04T11:00:00+09:00",
          ),
        ]),
      ]);
      const { body } = await call(EVENTS, { ...week, max_results: 1 });
      expect(body.events?.map((event) => event.id)).toEqual(["early"]);
      expect(body.truncated).toBe(true);
    }));

  test("결과가 길면 40,000자 안에 드는 앞의 일정만 싣고, 잘림과 읽지 못한 캘린더를 일정보다 먼저 알린다", () =>
    withCalendar(async ({ fake, call }) => {
      // 따옴표는 JSON 으로 감쌀 때마다 길어진다. 글자 수가 아니라 Hermes 가 재는 길이로 자르는지 본다.
      const events = Array.from({ length: 100 }, (_, index) => {
        const minute = String(index % 60).padStart(2, "0");
        const hour = String(10 + Math.floor(index / 60));
        return {
          ...timed(
            `event_${index}`,
            '"'.repeat(300),
            `2027-01-04T${hour}:${minute}:00+09:00`,
            `2027-01-04T${hour}:${minute}:30+09:00`,
          ),
          location: "가".repeat(300),
        };
      });
      fake.calendars([mine(events), family()]);
      fake.route(eventsPath(FAMILY), googleError(403, "forbidden"));
      const { body } = await call(EVENTS, week);
      const measured = JSON.stringify(JSON.stringify(body)).length - 2;
      expect(measured).toBeLessThanOrEqual(40_000);
      expect(measured).toBeGreaterThan(37_000);
      const ids = body.events!.map((event) => event.id);
      expect(ids.length).toBeLessThan(100);
      expect(ids).toEqual(events.slice(0, ids.length).map(({ id }) => id));
      expect(body.truncated).toBe(true);
      expect(body.unread).toHaveLength(1);
      const keys = Object.keys(body);
      expect(keys.indexOf("truncated")).toBeLessThan(keys.indexOf("events"));
      expect(keys.indexOf("unread")).toBeLessThan(keys.indexOf("events"));
    }));

  test("첫날 자정의 0분 일정은 나오고 그 자정에 끝난 앞날의 일정과 다음 날 자정의 일정은 나오지 않는다", () =>
    withCalendar(async ({ fake, call }) => {
      const items = [
        ["before", "2027-01-03T23:00:00+09:00", "2027-01-04T00:00:00+09:00"],
        ["over", "2027-01-03T23:00:00+09:00", "2027-01-04T00:30:00+09:00"],
        ["zero", "2027-01-04T00:00:00+09:00", "2027-01-04T00:00:00+09:00"],
        ["next", "2027-01-05T00:00:00+09:00", "2027-01-05T00:00:00+09:00"],
      ].map(([id, from, to]) => timed(id!, id!, from!, to!));
      fake.calendars([mine()]);
      // Google 처럼 끝이 timeMin 보다 뒤이고 시작이 timeMax 보다 앞인 일정만 준다.
      fake.route(eventsPath(MINE), ({ query }) =>
        json({
          items: items.filter(
            ({ start, end }) =>
              Date.parse(end.dateTime) > Date.parse(query.get("timeMin")!) &&
              Date.parse(start.dateTime) < Date.parse(query.get("timeMax")!),
          ),
        }),
      );
      const { body } = await call(EVENTS, {
        start_date: "2027-01-04",
        end_date: "2027-01-04",
      });
      expect(body.events?.map((event) => event.id)).toEqual(["over", "zero"]);
    }));

  test("종일 일정의 끝은 마지막 날이고 시간대가 달라 걸린 앞뒤 날의 종일 일정은 뺀다", () =>
    withCalendar(async ({ fake, call }) => {
      const allDay = (id: string, start: string, end: string) => ({
        id,
        summary: id,
        start: { date: start },
        end: { date: end },
      });
      fake.calendars([
        {
          id: HOLIDAY,
          summary: "휴일",
          accessRole: "reader",
          events: [
            allDay("before", "2027-01-03", "2027-01-04"),
            allDay("one", "2027-01-04", "2027-01-05"),
            allDay("three", "2027-01-09", "2027-01-12"),
            allDay("after", "2027-01-11", "2027-01-12"),
          ],
        },
      ]);
      const { body } = await call(EVENTS, week);
      expect(
        body.events?.map((event) => [
          event.id,
          event.start,
          event.end,
          event.all_day,
        ]),
      ).toEqual([
        ["one", "2027-01-04", "2027-01-04", true],
        ["three", "2027-01-09", "2027-01-11", true],
      ]);
    }));

  test("시간만 공개된 일정과 남이 비공개로 둔 일정은 제목을 지어내지 않고 바쁨으로 표시한다", () =>
    withCalendar(async ({ fake, call }) => {
      const untitled = (id: string, day: string, extra = {}) => ({
        id,
        start: { dateTime: `2027-01-${day}T10:00:00+09:00` },
        end: { dateTime: `2027-01-${day}T11:00:00+09:00` },
        ...extra,
      });
      fake.calendars([
        mine([untitled("mine", "04", { visibility: "private" })]),
        family([untitled("hidden", "05", { visibility: "private" })]),
        busy([untitled("busy", "06")]),
      ]);
      const { body } = await call(EVENTS, week);
      expect(
        body.events?.map((event) => [event.id, event.title, event.busy_only]),
      ).toEqual([
        // 내 일정에 제목이 없는 것은 바쁨이 아니라 제목 없는 일정이다.
        ["mine", null, undefined],
        ["hidden", null, true],
        ["busy", null, true],
      ]);
    }));

  test("한 캘린더만 실패하면 나머지 일정과 읽지 못한 캘린더를 함께 알린다", () =>
    withCalendar(async ({ fake, call, written }) => {
      fake.calendars([
        mine([
          timed(
            "a",
            "회의",
            "2027-01-04T10:00:00+09:00",
            "2027-01-04T11:00:00+09:00",
          ),
        ]),
        family(),
      ]);
      fake.route(eventsPath(FAMILY), googleError(503, "backendError"));
      const { isError, body } = await call(EVENTS, week);
      expect(isError).toBe(false);
      expect(body.events).toHaveLength(1);
      expect(body.unread).toEqual([
        { calendar_id: FAMILY, calendar: "가족", reason: "unavailable" },
      ]);
      expect(written.join("")).toContain('"status":"503"');
    }));

  test("모든 캘린더를 읽지 못하면 빈 목록이 아니라 오류로 끝난다", () =>
    withCalendar(async ({ fake, call }) => {
      fake.calendars([mine()]);
      fake.route(eventsPath(MINE), googleError(403, "forbidden"));
      const { isError, body } = await call(EVENTS, week);
      expect(isError).toBe(true);
      expect(body).toEqual({ error: { code: "GOOGLE_CALENDAR_FORBIDDEN" } });
    }));

  test("전체 시간 상한이 지나면 남은 캘린더를 읽지 못했다고 알린다", () =>
    withCalendar(
      async ({ fake, call }) => {
        fake.calendars([mine(), family()]);
        fake.route(eventsPath(FAMILY), async () => {
          await Bun.sleep(1_500);
          return json({ items: [] });
        });
        const { body } = await call(EVENTS, week);
        expect(body.unread).toEqual([
          { calendar_id: FAMILY, calendar: "가족", reason: "unavailable" },
        ]);
      },
      () => ({ deadlineMs: 700 }),
    ));

  test("낱말로 찾으면 시간만 보이는 캘린더는 찾을 수 없었다고 알린다", () =>
    withCalendar(async ({ fake, call }) => {
      fake.calendars([mine(), busy()]);
      const { body } = await call(EVENTS, { ...week, query: " 치과 " });
      expect(fake.seen(eventsPath(MINE))[0]!.query.get("q")).toBe("치과");
      expect(fake.seen(eventsPath(BUSY))).toHaveLength(0);
      expect(body.unread).toEqual([
        {
          calendar_id: BUSY,
          calendar: "동료",
          reason: "busy_only_cannot_search",
        },
      ]);
    }));

  test("고른 캘린더만 읽고 목록에 없는 캘린더는 조회하지 않는다", () =>
    withCalendar(async ({ fake, call }) => {
      fake.calendars([mine(), family()]);
      await call(EVENTS, { ...week, calendar_ids: ["primary", MINE] });
      expect(fake.seen(eventsPath(MINE))).toHaveLength(1);
      expect(fake.seen(eventsPath(FAMILY))).toHaveLength(0);
      const { body } = await call(EVENTS, {
        ...week,
        calendar_ids: ["unknown@example.com"],
      });
      expect(body.error?.code).toBe("GOOGLE_CALENDAR_NOT_FOUND");
      expect(fake.seen(eventsPath("unknown@example.com"))).toHaveLength(0);
    }));

  test.each([
    ["날짜가 없다", {}],
    ["없는 날짜다", { start_date: "2027-02-30", end_date: "2027-03-01" }],
    ["끝이 앞선다", { start_date: "2027-01-10", end_date: "2027-01-04" }],
    ["367일이다", { start_date: "2027-01-01", end_date: "2028-01-02" }],
    ["건수가 많다", { ...week, max_results: 251 }],
    ["캘린더 ID 가 경로다", { ...week, calendar_ids: ["a/../b"] }],
  ])("틀린 인자는 요청을 보내지 않고 거절한다: %s", (_name, input) =>
    withCalendar(async ({ fake, call }) => {
      const { body } = await call(EVENTS, input);
      expect(body.error?.code).toBe("GOOGLE_CALENDAR_INVALID_INPUT");
      expect(fake.requests).toHaveLength(0);
    }),
  );

  test("366일 범위는 받는다", () =>
    withCalendar(async ({ fake, call }) => {
      fake.calendars([mine()]);
      const { isError } = await call(EVENTS, {
        start_date: "2027-01-01",
        end_date: "2028-01-01",
      });
      expect(isError).toBe(false);
    }));
});

test("캘린더 목록과 일정 목록, 일정 상세의 결과에 바깥 글은 지시가 아니라는 안내가 있다", () =>
  withCalendar(async ({ fake, call }) => {
    const event = timed(
      "event_1",
      "점검",
      "2027-01-05T10:00:00+09:00",
      "2027-01-05T11:00:00+09:00",
    );
    fake.calendars([mine([event])]);
    fake.on(`${eventsPath(MINE)}/event_1`, event);
    for (const [tool, input] of [
      ["list_google_calendars", {}],
      [EVENTS, week],
      ["get_google_calendar_event", { calendar_id: MINE, event_id: "event_1" }],
    ] as const)
      expect((await call(tool, input)).body.notice).toBe(NOTICE);
  }));

describe("일정 하나", () => {
  test("메모를 자르고 나를 뺀 참석자와 구글 링크를 돌려준다", () =>
    withCalendar(async ({ fake, call }) => {
      fake.calendars([mine()]);
      fake.on(`${eventsPath(MINE)}/event_1`, {
        ...timed(
          "event_1",
          "점검",
          "2027-01-05T10:00:00+09:00",
          "2027-01-05T11:00:00+09:00",
        ),
        description: "가".repeat(5_001),
        htmlLink: "https://www.google.com/calendar/event?eid=abc",
        attendees: [
          { email: MINE, self: true, responseStatus: "accepted" },
          { email: "guest@example.com", responseStatus: "declined" },
          { email: "room@example.com", resource: true },
        ],
      });
      const { body } = await call("get_google_calendar_event", {
        calendar_id: MINE,
        event_id: "event_1",
      });
      expect(body).toMatchObject({
        etag: '"event_1-v1"',
        title: "점검",
        has_other_guests: true,
        my_response: "accepted",
        deleted: false,
        memo_truncated: true,
        guests: [{ name: "guest@example.com", response: "declined" }],
        guests_truncated: false,
        link: "https://www.google.com/calendar/event?eid=abc",
      });
      expect(body.memo).toHaveLength(5_000);
    }));

  test("지운 일정과 반복 일정 전체를 구별하고 구글 밖의 링크는 버린다", () =>
    withCalendar(async ({ fake, call }) => {
      fake.calendars([mine()]);
      fake.on(`${eventsPath(MINE)}/gone`, {
        id: "gone",
        status: "cancelled",
        recurrence: ["RRULE:FREQ=WEEKLY"],
        htmlLink: "https://example.com/calendar",
      });
      const { body } = await call("get_google_calendar_event", {
        calendar_id: "primary",
        event_id: "gone",
      });
      expect(body).toMatchObject({
        deleted: true,
        whole_series: true,
        start: null,
        link: null,
      });
    }));

  test("없는 일정은 다시 찾을 오류로, 경로가 섞인 ID 는 요청 없이 거절한다", () =>
    withCalendar(async ({ fake, call }) => {
      fake.calendars([mine()]);
      const missing = await call("get_google_calendar_event", {
        calendar_id: MINE,
        event_id: "missing",
      });
      expect(missing.body.error?.code).toBe("GOOGLE_CALENDAR_NOT_FOUND");
      const before = fake.requests.length;
      const wrong = await call("get_google_calendar_event", {
        calendar_id: MINE,
        event_id: "../acl",
      });
      expect(wrong.body.error?.code).toBe("GOOGLE_CALENDAR_INVALID_INPUT");
      expect(fake.requests).toHaveLength(before);
    }));
});
