/** 쓰기 도구가 읽은 그대로의 일정만 한 번 바꾸고, 결과를 다시 읽어 답하는지 본다. */
import { describe, expect, test } from "bun:test";
import {
  eventsPath,
  FAMILY,
  family,
  type FakeGoogle,
  googleError,
  json,
  LIST,
  MINE,
  mine,
  type RecordedRequest,
  timed,
  withCalendar,
} from "./support.ts";

const CREATE = "create_google_calendar_event";
const UPDATE = "update_google_calendar_event";
const MOVE = "move_google_calendar_event";
const DELETE = "delete_google_calendar_event";
const RESTORE = "restore_google_calendar_event";
const LINK = "https://www.google.com/calendar/event?eid=abc";

type Item = Record<string, unknown> & { id: string; etag: string };

/** 일정을 갖고 `If-Match` 를 판정하는 대역이다. 바뀔 때마다 버전이 오른다. */
class Store {
  readonly items = new Map<string, Item>();
  private version = 100;

  constructor(private readonly fake: FakeGoogle) {
    fake.calendars([mine(), family()]);
    for (const calendar of [MINE, FAMILY]) {
      const path = eventsPath(calendar);
      fake.route(path, () => json({ items: this.listed(calendar) }));
      fake.route(
        path,
        ({ body }) => json(this.put(calendar, JSON.parse(body))),
        "POST",
      );
    }
  }

  private listed(calendar: string) {
    return [...this.items]
      .filter(
        ([key, item]) =>
          key.startsWith(`${calendar} `) && item.status !== "cancelled",
      )
      .map(([, item]) => item);
  }

  /** 일정을 두고 그 일정의 읽기와 쓰기 길을 연다. */
  put(calendar: string, item: Record<string, unknown> & { id: string }) {
    const saved = this.save(calendar, {
      status: "confirmed",
      htmlLink: LINK,
      ...item,
    });
    const path = `${eventsPath(calendar)}/${item.id}`;
    const get = () => this.items.get(`${calendar} ${item.id}`);
    const guarded =
      (change: (request: RecordedRequest, now: Item) => Response) =>
      (request: RecordedRequest) => {
        const now = get();
        if (!now) return googleError(404, "notFound");
        return request.headers.get("if-match") === now.etag
          ? change(request, now)
          : googleError(412, "conditionNotMet");
      };
    this.fake.route(path, () => {
      const now = get();
      return now ? json(now) : googleError(404, "notFound");
    });
    this.fake.route(
      path,
      guarded(({ body }, now) =>
        json(this.save(calendar, merged(now, JSON.parse(body)))),
      ),
      "PATCH",
    );
    this.fake.route(
      path,
      guarded((_request, now) => {
        this.save(calendar, { ...now, status: "cancelled" });
        return new Response(null, { status: 204 });
      }),
      "DELETE",
    );
    this.fake.route(
      `${path}/move`,
      guarded(({ query }, now) => {
        this.items.delete(`${calendar} ${item.id}`);
        return json(this.put(query.get("destination")!, now));
      }),
      "POST",
    );
    return saved;
  }

  /** 다른 곳에서 일정을 바꾼 것처럼 값과 버전만 바꾼다. */
  save(calendar: string, item: Record<string, unknown> & { id: string }) {
    this.version += 1;
    const saved = { ...item, etag: `"${this.version}"` };
    this.items.set(`${calendar} ${item.id}`, saved);
    return saved;
  }

  get(calendar: string, id: string) {
    return this.items.get(`${calendar} ${id}`);
  }
}

/** Google 의 PATCH 처럼 안쪽 칸까지 합치고 null 인 칸은 지운다. */
function merged<T extends Record<string, unknown>>(
  now: T,
  change: Record<string, unknown>,
): T {
  const next: Record<string, unknown> = { ...now };
  for (const [key, value] of Object.entries(change)) {
    if (value === null) delete next[key];
    else if (typeof value === "object" && !Array.isArray(value))
      next[key] = merged(
        (next[key] ?? {}) as Record<string, unknown>,
        value as Record<string, unknown>,
      );
    else next[key] = value;
  }
  return next as T;
}

const dentist = {
  ...timed(
    "dentist",
    "치과",
    "2027-01-09T15:00:00+09:00",
    "2027-01-09T16:00:00+09:00",
  ),
  location: "3층",
  description: "보험증 챙기기",
};
/** 조회 결과에서 그대로 옮겨 적은 대상이다. */
const target = (etag: string, extra: Record<string, unknown> = {}) => ({
  calendar_id: MINE,
  event_id: "dentist",
  etag,
  title: "치과",
  start: "2027-01-09T15:00:00+09:00",
  ...extra,
});
const newEvent = {
  calendar_id: MINE,
  title: "치과",
  start: "2027-01-09T15:00:00+09:00",
  end: "2027-01-09T16:00:00+09:00",
};

/** 대상 하나를 받는 네 도구의 가장 작은 부름이다. */
const CHANGES: Array<[string, Record<string, unknown>]> = [
  [UPDATE, { new_title: "안과" }],
  [MOVE, { to_calendar_id: FAMILY }],
  [DELETE, {}],
];

describe("조회 결과의 버전", () => {
  test("목록과 상세가 준 ID 와 etag 를 그대로 넘기면 그 etag 를 조건으로 쓴다", () =>
    withCalendar(async ({ fake, call }) => {
      const store = new Store(fake);
      const { etag } = store.put(MINE, dentist);
      const list = await call("list_google_calendar_events", {
        start_date: "2027-01-09",
        end_date: "2027-01-09",
      });
      const event = list.body.events![0]!;
      expect(event.etag).toBe(etag);
      const detail = await call("get_google_calendar_event", {
        calendar_id: MINE,
        event_id: "dentist",
      });
      expect(detail.body.etag).toBe(etag);
      const { body } = await call(DELETE, {
        calendar_id: event.calendar_id,
        event_id: event.id,
        etag: event.etag,
        title: event.title,
        start: event.start,
      });
      expect(body).toMatchObject({ deleted: true, verified: true });
      expect(fake.writes()[0]!.headers.get("if-match")).toBe(etag);
    }));
});

describe("등록", () => {
  test("일정을 하나 만들고 다시 읽은 값과 etag 를 돌려준다", () =>
    withCalendar(async ({ fake, call }) => {
      const store = new Store(fake);
      const { body } = await call(CREATE, {
        ...newEvent,
        location: "3층",
        memo: "보험증",
      });
      expect(body).toMatchObject({
        created: true,
        verified: true,
        event: {
          calendar: "내 캘린더",
          title: "치과",
          start: newEvent.start,
          end: newEvent.end,
          location: "3층",
          memo: "보험증",
        },
      });
      const id = String(body.event!.id);
      expect(id).toMatch(/^[0-9a-v]{5,1024}$/);
      expect(body.event!.etag).toBe(store.get(MINE, id)!.etag);
      const sent = JSON.parse(fake.writes()[0]!.body);
      expect(Object.keys(sent).toSorted()).toEqual([
        "description",
        "end",
        "id",
        "location",
        "start",
        "summary",
      ]);
    }));

  test("종일 일정은 마지막 날까지 받아 구글에는 다음 날로 보낸다", () =>
    withCalendar(async ({ fake, call }) => {
      new Store(fake);
      const { body } = await call(CREATE, {
        calendar_id: FAMILY,
        title: "여행",
        start: "2027-01-30",
        end: "2027-01-31",
      });
      expect(JSON.parse(fake.writes()[0]!.body)).toMatchObject({
        start: { date: "2027-01-30" },
        end: { date: "2027-02-01" },
      });
      expect(body).toMatchObject({
        verified: true,
        event: { start: "2027-01-30", end: "2027-01-31", all_day: true },
      });
    }));

  test("자정을 넘는 일정은 끝을 다음 날로 등록한다", () =>
    withCalendar(async ({ fake, call }) => {
      new Store(fake);
      const { body } = await call(CREATE, {
        ...newEvent,
        start: "2027-01-31T23:00",
        end: "2027-02-01T01:00",
      });
      expect(body).toMatchObject({
        created: true,
        verified: true,
        event: {
          start: "2027-01-31T23:00:00+09:00",
          end: "2027-02-01T01:00:00+09:00",
          all_day: false,
        },
      });
    }));

  test("시차를 적지 않은 시각은 한국 시간으로 본다", () =>
    withCalendar(async ({ fake, call }) => {
      new Store(fake);
      const { body } = await call(CREATE, {
        ...newEvent,
        start: "2027-01-09T15:00",
        end: "2027-01-09T07:30:00Z",
      });
      expect(body.event).toMatchObject({
        start: "2027-01-09T15:00:00+09:00",
        end: "2027-01-09T16:30:00+09:00",
      });
    }));

  test("같은 부탁을 두 번 해도 일정이 늘지 않고 있는 일정을 알린다", () =>
    withCalendar(async ({ fake, call }) => {
      const store = new Store(fake);
      await call(CREATE, newEvent);
      const again = await call(CREATE, { ...newEvent, title: " 치과 " });
      expect(again.isError).toBe(false);
      expect(again.body).toMatchObject({
        created: false,
        event: { title: "치과" },
      });
      expect(store.items.size).toBe(1);
      // 시작이 다르면 다른 일정이다.
      await call(CREATE, {
        ...newEvent,
        start: "2027-01-09T15:30:00+09:00",
      });
      expect(store.items.size).toBe(2);
    }));

  test("답을 받지 못해도 다시 보내지 않고 미리 정한 ID 로 등록됐는지 확인한다", () =>
    withCalendar(async ({ fake, call }) => {
      const store = new Store(fake);
      fake.route(
        eventsPath(MINE),
        ({ body }) => {
          store.put(MINE, JSON.parse(body));
          return googleError(503, "backendError");
        },
        "POST",
      );
      const { body } = await call(CREATE, newEvent);
      expect(body).toMatchObject({ created: true, verified: true });
      expect(fake.writes()).toHaveLength(1);
      expect(store.items.size).toBe(1);
    }));

  test("등록됐는지 확인하지 못하면 모른다고 답하고 다시 보내지 않는다", () =>
    withCalendar(async ({ fake, call }) => {
      new Store(fake);
      fake.route(eventsPath(MINE), googleError(500, "backendError"), "POST");
      const { isError, body } = await call(CREATE, newEvent);
      expect(isError).toBe(true);
      expect(body.error).toEqual({ code: "GOOGLE_CALENDAR_WRITE_UNKNOWN" });
      expect(fake.writes()).toHaveLength(1);
    }));

  test("쓰기의 분명한 거절은 모르는 결과로 바꾸지 않는다", () =>
    withCalendar(async ({ fake, call }) => {
      new Store(fake);
      for (const [status, reason, code] of [
        [403, "requiredAccessLevel", "READ_ONLY"],
        [429, "rateLimitExceeded", "UNAVAILABLE"],
        [400, "invalid", "INVALID_INPUT"],
      ] as const) {
        fake.route(eventsPath(MINE), googleError(status, reason), "POST");
        const { body } = await call(CREATE, newEvent);
        expect(body.error?.code).toBe(`GOOGLE_CALENDAR_${code}`);
      }
      expect(fake.writes()).toHaveLength(3);
    }));

  test.each([
    ["제목이 없다", { title: " " }],
    ["끝이 없다", { end: "" }],
    ["끝이 앞선다", { end: "2027-01-09T14:00:00+09:00" }],
    ["종일과 시각이 섞였다", { end: "2027-01-09" }],
    ["없는 날짜다", { start: "2027-02-30T10:00", end: "2027-03-01T10:00" }],
    ["메모가 길다", { memo: "가".repeat(5_001) }],
  ])("틀린 인자는 요청을 보내지 않고 거절한다: %s", (_name, wrong) =>
    withCalendar(async ({ fake, call }) => {
      const { body } = await call(CREATE, { ...newEvent, ...wrong });
      expect(body.error?.code).toBe("GOOGLE_CALENDAR_INVALID_INPUT");
      expect(fake.requests).toHaveLength(0);
    }),
  );

  test("쓰기 권한이 없는 캘린더에는 보내지 않는다", () =>
    withCalendar(async ({ fake, call }) => {
      fake.on(LIST, {
        items: [{ id: FAMILY, summary: "구독", accessRole: "reader" }],
      });
      const { body } = await call(CREATE, { ...newEvent, calendar_id: FAMILY });
      expect(body.error?.code).toBe("GOOGLE_CALENDAR_READ_ONLY");
      expect(fake.writes()).toHaveLength(0);
    }));
});

describe("읽기 전용 캘린더", () => {
  const readOnly = (fake: FakeGoogle, id: string) =>
    fake.on(LIST, {
      items: [mine(), family()].map((calendar) =>
        calendar.id === id ? { ...calendar, accessRole: "reader" } : calendar,
      ),
    });

  test.each(CHANGES)(
    "%s: 읽기 전용 캘린더의 일정은 바꾸지 않는다",
    (tool, extra) =>
      withCalendar(async ({ fake, call }) => {
        const { etag } = new Store(fake).put(MINE, dentist);
        readOnly(fake, MINE);
        const { body } = await call(tool, target(etag, extra));
        expect(body.error?.code).toBe("GOOGLE_CALENDAR_READ_ONLY");
        expect(fake.writes()).toHaveLength(0);
      }),
  );

  test("읽기 전용 캘린더로는 옮기지 않고 원래 자리에 둔다", () =>
    withCalendar(async ({ fake, call }) => {
      const store = new Store(fake);
      const saved = store.put(MINE, dentist);
      readOnly(fake, FAMILY);
      const { body } = await call(
        MOVE,
        target(saved.etag, { to_calendar_id: FAMILY }),
      );
      expect(body.error?.code).toBe("GOOGLE_CALENDAR_READ_ONLY");
      expect(fake.writes()).toHaveLength(0);
      expect(store.get(MINE, "dentist")).toEqual(saved);
    }));
});

describe("대상 대조", () => {
  test.each(CHANGES)(
    "%s: 읽은 뒤 끝 시각만 바뀌어도 쓰지 않고 지금 일정을 알린다",
    (tool, extra) =>
      withCalendar(async ({ fake, call }) => {
        const store = new Store(fake);
        const { etag } = store.put(MINE, dentist);
        const now = store.save(MINE, {
          ...dentist,
          end: { dateTime: "2027-01-09T17:00:00+09:00" },
        });
        const { isError, body } = await call(tool, target(etag, extra));
        expect(isError).toBe(true);
        expect(body.error).toMatchObject({
          code: "GOOGLE_CALENDAR_TARGET_CHANGED",
          changed: [],
          event: { etag: now.etag, end: "2027-01-09T17:00:00+09:00" },
        });
        expect(fake.writes()).toHaveLength(0);
      }),
  );

  test.each(CHANGES)(
    "%s: etag 가 맞아도 제목이나 시작이 다르면 다른 일정을 고른 것이라 쓰지 않는다",
    (tool, extra) =>
      withCalendar(async ({ fake, call }) => {
        const { etag } = new Store(fake).put(MINE, dentist);
        const { body } = await call(
          tool,
          target(etag, { ...extra, title: "회의", start: "2027-01-09" }),
        );
        expect(body.error).toMatchObject({
          code: "GOOGLE_CALENDAR_TARGET_CHANGED",
          changed: [
            { field: "title", before: "회의", after: "치과" },
            {
              field: "start",
              before: "2027-01-09",
              after: "2027-01-09T15:00:00+09:00",
            },
          ],
        });
        expect(fake.writes()).toHaveLength(0);
      }),
  );

  test.each(CHANGES)(
    "%s: 쓰는 사이에 바뀌어 412 를 받으면 다시 읽어 달라진 점을 알리고 덮어쓰지 않는다",
    (tool, extra) =>
      withCalendar(async ({ fake, call }) => {
        const store = new Store(fake);
        const { etag } = store.put(MINE, dentist);
        const path = `${eventsPath(MINE)}/dentist`;
        let reads = 0;
        // 서버가 대조하려고 읽은 바로 뒤에 다른 곳에서 장소를 바꾼다.
        fake.route(path, () => {
          const read = json(store.get(MINE, "dentist"));
          reads += 1;
          if (reads === 1) store.save(MINE, { ...dentist, location: "5층" });
          return read;
        });
        const { isError, body } = await call(tool, target(etag, extra));
        expect(isError).toBe(true);
        expect(body.error).toMatchObject({
          code: "GOOGLE_CALENDAR_TARGET_CHANGED",
          changed: [{ field: "location", before: "3층", after: "5층" }],
          event: { location: "5층", etag: store.get(MINE, "dentist")!.etag },
        });
        // 조건은 서버가 다시 읽은 값이 아니라 받은 etag 이고, 새 버전으로 다시 보내지 않는다.
        expect(
          fake.writes().map((write) => write.headers.get("if-match")),
        ).toEqual([etag]);
        expect(store.get(MINE, "dentist")).toMatchObject({
          summary: "치과",
          status: "confirmed",
          location: "5층",
        });
      }),
  );

  test("바깥 큰따옴표를 빼고 넘긴 etag 도 같은 버전으로 읽는다", () =>
    withCalendar(async ({ fake, call }) => {
      const { etag } = new Store(fake).put(MINE, dentist);
      const { body } = await call(DELETE, target(etag.replaceAll('"', "")));
      expect(body.deleted).toBe(true);
      expect(fake.writes()[0]!.headers.get("if-match")).toBe(etag);
    }));

  test.each(["", '"a\nb"', "*", 'W/"1"'])(
    "버전이 아닌 etag %j 로는 쓰지 않는다",
    (etag) =>
      withCalendar(async ({ fake, call }) => {
        new Store(fake).put(MINE, dentist);
        const { isError } = await call(DELETE, target(etag));
        expect(isError).toBe(true);
        expect(fake.writes()).toHaveLength(0);
      }),
  );
});

describe("바꾸지 않는 일정", () => {
  test("비공개 내용이 가려진 공유 캘린더: 보이는 일정은 고치고, 내용이 가려진 일정은 쓰지 않는다", () =>
    withCalendar(async ({ fake, call }) => {
      const store = new Store(fake);
      fake.on(LIST, {
        items: [
          {
            id: FAMILY,
            summary: "가족",
            accessRole: "writerWithoutPrivateAccess",
          },
        ],
      });
      const open = store.put(FAMILY, dentist);
      const { body } = await call(
        UPDATE,
        target(open.etag, { calendar_id: FAMILY, new_title: "안과" }),
      );
      expect(body).toMatchObject({ updated: true, verified: true });

      const closed = store.put(FAMILY, {
        ...dentist,
        summary: undefined,
        location: undefined,
        description: undefined,
        visibility: "private",
      });
      const refused = await call(
        DELETE,
        target(closed.etag, { calendar_id: FAMILY, title: "" }),
      );
      expect(refused.body.error).toEqual({
        code: "GOOGLE_CALENDAR_EVENT_NOT_EDITABLE",
        reason: "private_event",
        link: LINK,
      });
      expect(fake.writes()).toHaveLength(1);
    }));

  test.each([
    [
      "다른 참석자가 있다",
      {
        attendees: [
          { email: MINE, self: true },
          { email: "guest@example.com" },
        ],
      },
      "other_guests",
    ],
    [
      "참석자 목록이 가려진 초대다",
      {
        attendees: [{ email: MINE, self: true }],
        organizer: { email: "host@example.com" },
      },
      "other_guests",
    ],
    ["생일이다", { eventType: "birthday" }, "event_type"],
  ])("%s: 어느 도구도 바꾸지 않고 링크를 준다", (_name, extra, reason) =>
    withCalendar(async ({ fake, call }) => {
      const store = new Store(fake);
      const { etag } = store.put(MINE, { ...dentist, ...extra });
      for (const [tool, input] of CHANGES) {
        const { body } = await call(tool, target(etag, input));
        expect(body.error).toEqual({
          code: "GOOGLE_CALENDAR_EVENT_NOT_EDITABLE",
          reason,
          link: LINK,
        });
      }
      const gone = store.save(MINE, {
        ...dentist,
        ...extra,
        htmlLink: LINK,
        status: "cancelled",
      });
      const { body } = await call(RESTORE, target(gone.etag));
      expect(body.error?.code).toBe("GOOGLE_CALENDAR_EVENT_NOT_EDITABLE");
      expect(fake.writes()).toHaveLength(0);
    }),
  );

  test("주최자가 아니라고 구글이 거절하면 다시 보내지 않고 까닭과 링크를 준다", () =>
    withCalendar(async ({ fake, call }) => {
      const { etag } = new Store(fake).put(MINE, dentist);
      const path = `${eventsPath(MINE)}/dentist`;
      const refusal = googleError(403, "forbiddenForNonOrganizer");
      for (const [route, method] of [
        [path, "PATCH"],
        [`${path}/move`, "POST"],
        [path, "DELETE"],
      ] as const)
        fake.route(route, refusal, method);
      for (const [tool, input] of CHANGES) {
        const { body } = await call(tool, target(etag, input));
        expect(body.error).toEqual({
          code: "GOOGLE_CALENDAR_EVENT_NOT_EDITABLE",
          reason: "not_organizer",
          link: LINK,
        });
      }
      expect(fake.writes()).toHaveLength(CHANGES.length);
    }));

  test("반복 일정 전체를 가리키는 ID 는 거절한다", () =>
    withCalendar(async ({ fake, call }) => {
      const { etag } = new Store(fake).put(MINE, {
        ...dentist,
        recurrence: ["RRULE:FREQ=WEEKLY"],
      });
      for (const [tool, input] of CHANGES) {
        const { body } = await call(tool, target(etag, input));
        expect(body.error).toEqual({
          code: "GOOGLE_CALENDAR_SERIES_NOT_ALLOWED",
          link: LINK,
        });
      }
      expect(fake.writes()).toHaveLength(0);
    }));
});

describe("고치기", () => {
  test("잘려서 온 긴 메모는 새 글로 덮지 않고, 다른 칸은 고친다", () =>
    withCalendar(async ({ fake, call }) => {
      const store = new Store(fake);
      const { etag } = store.put(MINE, {
        ...dentist,
        description: "가".repeat(5_001),
      });
      const refused = await call(UPDATE, target(etag, { new_memo: "덧붙임" }));
      expect(refused.body.error).toMatchObject({
        code: "GOOGLE_CALENDAR_EVENT_NOT_EDITABLE",
        reason: "long_memo",
      });
      expect(fake.writes()).toHaveLength(0);
      const { body } = await call(UPDATE, target(etag, { new_title: "안과" }));
      expect(body).toMatchObject({ updated: true, verified: true });
    }));

  test("시작만 받으면 길이를 지키고 말하지 않은 칸은 보내지 않는다", () =>
    withCalendar(async ({ fake, call }) => {
      const store = new Store(fake);
      const { etag } = store.put(MINE, dentist);
      const { body } = await call(
        UPDATE,
        target(etag, { new_start: "2027-01-09T16:00" }),
      );
      expect(body).toMatchObject({
        updated: true,
        verified: true,
        before: { start: "2027-01-09T15:00:00+09:00" },
        event: {
          start: "2027-01-09T16:00:00+09:00",
          end: "2027-01-09T17:00:00+09:00",
          location: "3층",
          memo: "보험증 챙기기",
          etag: store.get(MINE, "dentist")!.etag,
        },
      });
      expect(Object.keys(JSON.parse(fake.writes()[0]!.body))).toEqual([
        "start",
        "end",
      ]);
    }));

  test("시작을 늦춰 자정을 넘으면 길이를 지키고 끝을 다음 날로 옮긴다", () =>
    withCalendar(async ({ fake, call }) => {
      const { etag } = new Store(fake).put(MINE, dentist);
      const { body } = await call(
        UPDATE,
        target(etag, { new_start: "2027-01-31T23:30" }),
      );
      expect(body).toMatchObject({
        verified: true,
        event: {
          start: "2027-01-31T23:30:00+09:00",
          end: "2027-02-01T00:30:00+09:00",
        },
      });
    }));

  test("빈 칸은 그대로 두고 비울 칸으로 적은 것만 지운다", () =>
    withCalendar(async ({ fake, call }) => {
      const { etag } = new Store(fake).put(MINE, dentist);
      const { body } = await call(
        UPDATE,
        target(etag, {
          new_title: "안과",
          new_start: "",
          new_memo: "",
          clear_fields: ["location"],
        }),
      );
      expect(JSON.parse(fake.writes()[0]!.body)).toEqual({
        summary: "안과",
        location: "",
      });
      expect(body).toMatchObject({
        verified: true,
        event: { title: "안과", memo: "보험증 챙기기" },
      });
      expect(body.event).not.toHaveProperty("location");
    }));

  test("시간 있는 일정을 종일로 바꾸면 시각 칸을 비운다", () =>
    withCalendar(async ({ fake, call }) => {
      const { etag } = new Store(fake).put(MINE, dentist);
      const { body } = await call(
        UPDATE,
        target(etag, { new_start: "2027-01-10", new_end: "2027-01-11" }),
      );
      expect(body).toMatchObject({
        verified: true,
        event: { all_day: true, start: "2027-01-10", end: "2027-01-11" },
      });
    }));

  test("반복 일정의 그날 것만 고치고 다음 주 것은 그대로 둔다", () =>
    withCalendar(async ({ fake, call }) => {
      const store = new Store(fake);
      const weekly = { ...dentist, recurringEventId: "weekly" };
      const { etag } = store.put(MINE, weekly);
      const next = store.put(MINE, { ...weekly, id: "next" });
      const { body } = await call(
        UPDATE,
        target(etag, { new_end: "2027-01-09T18:00:00+09:00" }),
      );
      expect(body.event).toMatchObject({
        recurring: true,
        end: "2027-01-09T18:00:00+09:00",
      });
      expect(Object.keys(JSON.parse(fake.writes()[0]!.body))).toEqual(["end"]);
      expect(store.get(MINE, "next")).toEqual(next);
    }));

  test("답이 끊겨도 다시 읽은 값이 바라던 대로면 됐다고, 아니면 모른다고 답한다", () =>
    withCalendar(async ({ fake, call }) => {
      const store = new Store(fake);
      const { etag } = store.put(MINE, dentist);
      const path = `${eventsPath(MINE)}/dentist`;
      const change = target(etag, { new_title: "안과" });
      fake.route(path, googleError(502, "backendError"), "PATCH");
      expect((await call(UPDATE, change)).body.error?.code).toBe(
        "GOOGLE_CALENDAR_WRITE_UNKNOWN",
      );
      fake.route(
        path,
        () => {
          store.save(MINE, { ...dentist, summary: "안과" });
          return googleError(502, "backendError");
        },
        "PATCH",
      );
      expect((await call(UPDATE, change)).body).toMatchObject({
        updated: true,
        verified: true,
      });
      expect(fake.writes()).toHaveLength(2);
    }));

  test.each([
    ["바꿀 것이 없다", {}],
    ["모르는 칸을 비운다", { clear_fields: ["title"] }],
    ["쓰면서 비운다", { new_memo: "글", clear_fields: ["memo"] }],
    ["종일로 바꾸는데 끝이 없다", { new_start: "2027-01-10" }],
    ["끝이 시작보다 앞선다", { new_end: "2027-01-09T14:00:00+09:00" }],
  ])("틀린 변경은 쓰지 않는다: %s", (_name, change) =>
    withCalendar(async ({ fake, call }) => {
      const { etag } = new Store(fake).put(MINE, dentist);
      const { body } = await call(UPDATE, target(etag, change));
      expect(body.error?.code).toBe("GOOGLE_CALENDAR_INVALID_INPUT");
      expect(fake.writes()).toHaveLength(0);
    }),
  );
});

describe("옮기기", () => {
  test("새 캘린더에만 일정이 남고 새 캘린더의 값을 돌려준다", () =>
    withCalendar(async ({ fake, call }) => {
      const store = new Store(fake);
      const { etag } = store.put(MINE, dentist);
      const { body } = await call(
        MOVE,
        target(etag, { to_calendar_id: FAMILY }),
      );
      expect(body).toMatchObject({
        moved: true,
        verified: true,
        from_calendar: "내 캘린더",
        event: { calendar_id: FAMILY, calendar: "가족", title: "치과" },
      });
      expect([...store.items.keys()]).toEqual([`${FAMILY} dentist`]);
      expect(fake.writes()[0]!.query.get("destination")).toBe(FAMILY);
    }));

  test("답이 끊기면 새 캘린더에서 읽힐 때만 옮겼다고 답하고, 아니면 모른다고 답한다", () =>
    withCalendar(async ({ fake, call }) => {
      const store = new Store(fake);
      const { etag } = store.put(MINE, dentist);
      const path = `${eventsPath(MINE)}/dentist/move`;
      const change = target(etag, { to_calendar_id: FAMILY });
      fake.route(path, googleError(502, "backendError"), "POST");
      const unknown = await call(MOVE, change);
      expect(unknown.isError).toBe(true);
      expect(unknown.body.error).toEqual({
        code: "GOOGLE_CALENDAR_WRITE_UNKNOWN",
      });
      expect([...store.items.keys()]).toEqual([`${MINE} dentist`]);

      fake.route(
        path,
        () => {
          store.items.delete(`${MINE} dentist`);
          store.put(FAMILY, dentist);
          return googleError(502, "backendError");
        },
        "POST",
      );
      expect((await call(MOVE, change)).body).toMatchObject({
        moved: true,
        verified: true,
        event: { calendar_id: FAMILY, title: "치과" },
      });
      expect(fake.writes()).toHaveLength(2);
    }));

  test("반복 일정의 그날 것과 같은 캘린더로는 옮기지 않는다", () =>
    withCalendar(async ({ fake, call }) => {
      const store = new Store(fake);
      const { etag } = store.put(MINE, {
        ...dentist,
        recurringEventId: "weekly",
      });
      expect(
        (await call(MOVE, target(etag, { to_calendar_id: FAMILY }))).body.error
          ?.code,
      ).toBe("GOOGLE_CALENDAR_SERIES_NOT_ALLOWED");
      expect(
        (await call(MOVE, target(etag, { to_calendar_id: "primary" }))).body
          .error?.code,
      ).toBe("GOOGLE_CALENDAR_INVALID_INPUT");
      expect(fake.writes()).toHaveLength(0);
    }));
});

describe("지우기와 되살리기", () => {
  test("반복 일정의 그날 것 하나를 지우고, 돌려준 값을 그대로 넘겨 되살린다", () =>
    withCalendar(async ({ fake, call }) => {
      const store = new Store(fake);
      const weekly = { ...dentist, recurringEventId: "weekly" };
      const { etag } = store.put(MINE, weekly);
      const next = store.put(MINE, { ...weekly, id: "next" });
      const { body } = await call(DELETE, target(etag));
      expect(body).toMatchObject({
        deleted: true,
        verified: true,
        event: {
          title: "치과",
          location: "3층",
          memo: "보험증 챙기기",
          deleted: true,
        },
      });
      expect(store.get(MINE, "dentist")!.status).toBe("cancelled");
      expect(store.get(MINE, "next")).toEqual(next);

      const gone = body.event!;
      const restored = await call(RESTORE, target(String(gone.etag)));
      expect(restored.body).toMatchObject({
        restored: true,
        verified: true,
        event: { title: "치과", deleted: false },
      });
      expect(JSON.parse(fake.writes()[1]!.body)).toEqual({
        status: "confirmed",
      });
    }));

  describe("반복 일정에서 지운 하루가 내용 없이 올 때", () => {
    const bare = {
      id: "dentist",
      status: "cancelled",
      recurringEventId: "weekly",
      originalStartTime: { dateTime: "2027-01-09T15:00:00+09:00" },
    };
    const weekly = {
      ...dentist,
      id: "weekly",
      recurrence: ["RRULE:FREQ=WEEKLY"],
    };

    /** 지운 하루를 되살리면 구글이 반복 일정의 내용을 다시 채워 준다. */
    const deletedDay = (fake: FakeGoogle) => {
      const store = new Store(fake);
      store.put(MINE, weekly);
      const { etag } = store.put(MINE, bare);
      fake.route(
        `${eventsPath(MINE)}/dentist`,
        () => json(store.save(MINE, { ...dentist, status: "confirmed" })),
        "PATCH",
      );
      return etag;
    };

    test.each([
      ["지운 결과의 제목과 시작", {}],
      ["빈 제목과 시작", { title: "", start: "" }],
    ])("%s을 넘겨도 버전이 같으면 되살린다", (_name, given) =>
      withCalendar(async ({ fake, call }) => {
        const etag = deletedDay(fake);
        const { body } = await call(RESTORE, target(etag, given));
        expect(body).toMatchObject({ restored: true, verified: true });
        expect(body).not.toHaveProperty("changed");
        expect(JSON.parse(fake.writes()[0]!.body)).toEqual({
          status: "confirmed",
        });
      }),
    );

    test("따로 옮겨 둔 하루가 원래 시각으로 되살아나면 확인됐다고 하지 않고 달라진 칸을 알린다", () =>
      withCalendar(async ({ fake, call }) => {
        const etag = deletedDay(fake);
        const { body } = await call(
          RESTORE,
          target(etag, { title: "안과", start: "2027-01-09T16:00:00+09:00" }),
        );
        expect(body).toMatchObject({
          restored: true,
          verified: false,
          changed: [
            { field: "title", before: "안과", after: "치과" },
            {
              field: "start",
              before: "2027-01-09T16:00:00+09:00",
              after: "2027-01-09T15:00:00+09:00",
            },
          ],
          event: { start: "2027-01-09T15:00:00+09:00", deleted: false },
        });
        expect(fake.writes()).toHaveLength(1);
      }));

    test("버전이 다르거나 반복 일정에 다른 참석자가 있으면 되살리지 않는다", () =>
      withCalendar(async ({ fake, call }) => {
        const store = new Store(fake);
        store.put(MINE, weekly);
        const { etag } = store.put(MINE, bare);
        const stale = await call(RESTORE, target('"1"'));
        expect(stale.body.error?.code).toBe("GOOGLE_CALENDAR_TARGET_CHANGED");
        store.put(MINE, {
          ...weekly,
          attendees: [{ email: "guest@example.com" }],
        });
        const invited = await call(RESTORE, target(etag));
        expect(invited.body.error).toMatchObject({
          code: "GOOGLE_CALENDAR_EVENT_NOT_EDITABLE",
          reason: "other_guests",
        });
        expect(fake.writes()).toHaveLength(0);
      }));

    test("반복 일정 전체가 지워졌으면 되살리지 못한다고 알린다", () =>
      withCalendar(async ({ fake, call }) => {
        const store = new Store(fake);
        store.put(MINE, { ...weekly, status: "cancelled" });
        const { etag } = store.put(MINE, bare);
        const { body } = await call(RESTORE, target(etag));
        expect(body.error?.code).toBe("GOOGLE_CALENDAR_RESTORE_UNAVAILABLE");
        expect(fake.writes()).toHaveLength(0);
      }));
  });

  test("되살리는 사이에 바뀌어 412 를 받으면 다시 보내지 않고 달라진 점을 알린다", () =>
    withCalendar(async ({ fake, call }) => {
      const store = new Store(fake);
      const { etag } = store.put(MINE, { ...dentist, status: "cancelled" });
      let reads = 0;
      fake.route(`${eventsPath(MINE)}/dentist`, () => {
        const read = json(store.get(MINE, "dentist"));
        reads += 1;
        if (reads === 1)
          store.save(MINE, {
            ...dentist,
            status: "cancelled",
            location: "5층",
          });
        return read;
      });
      const { body } = await call(RESTORE, target(etag));
      expect(body.error).toMatchObject({
        code: "GOOGLE_CALENDAR_TARGET_CHANGED",
        changed: [{ field: "location", before: "3층", after: "5층" }],
      });
      expect(
        fake.writes().map((write) => write.headers.get("if-match")),
      ).toEqual([etag]);
      expect(store.get(MINE, "dentist")!.status).toBe("cancelled");
    }));

  test("이미 지운 일정은 다시 지우지 않고, 살아 있는 일정은 되살리지 않는다", () =>
    withCalendar(async ({ fake, call }) => {
      const store = new Store(fake);
      const alive = store.put(MINE, dentist);
      const early = await call(RESTORE, target(alive.etag));
      expect(early.body.error).toMatchObject({
        code: "GOOGLE_CALENDAR_TARGET_CHANGED",
        changed: [{ field: "deleted", before: true, after: false }],
      });
      const gone = store.save(MINE, { ...dentist, status: "cancelled" });
      const again = await call(DELETE, target(gone.etag));
      expect(again.body.error).toMatchObject({
        changed: [{ field: "deleted", before: false, after: true }],
      });
      expect(fake.writes()).toHaveLength(0);
    }));

  test("내용이 남아 있지 않은 지운 일정은 되살리지 못한다고 알린다", () =>
    withCalendar(async ({ fake, call }) => {
      const { etag } = new Store(fake).put(MINE, {
        id: "dentist",
        status: "cancelled",
      });
      const { body } = await call(RESTORE, target(etag));
      expect(body.error).toEqual({
        code: "GOOGLE_CALENDAR_RESTORE_UNAVAILABLE",
      });
      expect(fake.writes()).toHaveLength(0);
    }));

  test("지우고 나서 읽지 못하면 지웠지만 확인하지 못했다고 답한다", () =>
    withCalendar(async ({ fake, call }) => {
      const store = new Store(fake);
      const { etag } = store.put(MINE, dentist);
      const path = `${eventsPath(MINE)}/dentist`;
      fake.route(path, () =>
        store.get(MINE, "dentist")!.status === "cancelled"
          ? googleError(503, "backendError")
          : json(store.get(MINE, "dentist")),
      );
      const { body } = await call(DELETE, target(etag));
      expect(body).toMatchObject({
        deleted: true,
        verified: false,
        event: { title: "치과", etag: null },
      });
    }));
});
