import assert from "node:assert/strict";
import test from "node:test";
import {
  briefingQuietNote,
  formatClock,
  hasSameEnds,
  quietHoursSummary,
  quietSince,
} from "../../src/components/notification/quiet-hours.ts";

// 조용한 시간의 안내 문장과 입력 확인을 본다(docs/features/proactive/attention/spec.md 의 REQ11).

const on = (start: string, end: string) => ({ enabled: true, start, end });
const MORNING_LINE = "아침 브리핑처럼 아침에 볼 것은 끝나는 시각 뒤에 보내요.";

test("시각은 오전과 오후로 읽고 분이 있을 때만 분을 붙인다", () => {
  const cases: [string, string][] = [
    ["00:00", "오전 12시"],
    ["07:00", "오전 7시"],
    ["07:30", "오전 7시 30분"],
    ["12:05", "오후 12시 5분"],
    ["22:00", "오후 10시"],
  ];
  for (const [time, expected] of cases)
    assert.equal(formatClock(time), expected);
});

test("자정을 넘는 시간에만 끝 시각 앞에 다음 날을 붙인다", () => {
  assert.equal(
    quietHoursSummary(on("22:00", "07:00"), null),
    `오후 10시부터 다음 날 오전 7시까지 조용해요. ${MORNING_LINE}`,
  );
  assert.equal(
    quietHoursSummary(on("13:00", "15:00"), null),
    `오후 1시부터 오후 3시까지 조용해요. ${MORNING_LINE}`,
  );
});

test("브리핑 시각이 조용한 시간에 들면 브리핑 알림이 오는 시각을 알린다", () => {
  assert.equal(
    quietHoursSummary(on("23:00", "09:00"), "07:00"),
    "오후 11시부터 다음 날 오전 9시까지 조용해요. 아침 브리핑은 오전 7시에 대화에 남고, 알림은 오전 9시에 와요.",
  );
});

test("끝 시각에 도는 브리핑은 늦지 않고 시작 시각에 도는 브리핑은 늦는다", () => {
  assert.match(
    quietHoursSummary(on("22:00", "07:00"), "07:00") ?? "",
    /끝나는 시각 뒤에 보내요\.$/,
  );
  assert.match(
    quietHoursSummary(on("06:00", "08:00"), "06:00") ?? "",
    /알림은 오전 8시에 와요\.$/,
  );
});

test("꺼 두면 바로 온다고 알리고 켠 채 시각 칸이 비면 문장을 보이지 않는다", () => {
  assert.equal(
    quietHoursSummary({ ...on("22:00", "07:00"), enabled: false }, "07:00"),
    "밤에도 알림이 바로 와요.",
  );
  assert.equal(quietHoursSummary(on("", "07:00"), "07:00"), null);
});

test("시작과 끝이 같으면 켤 때만 막고 끌 때와 두 칸이 빌 때는 막지 않는다", () => {
  assert.equal(hasSameEnds(on("22:00", "22:00")), true);
  assert.equal(hasSameEnds({ ...on("22:00", "22:00"), enabled: false }), false);
  assert.equal(hasSameEnds(on("22:00", "07:00")), false);
  assert.equal(hasSameEnds(on("", "")), false);
});

test("브리핑 안내는 저장된 끝 시각을 보이고 껐거나 읽지 못했으면 나오지 않는다", () => {
  assert.equal(
    briefingQuietNote(on("23:00", "08:30")),
    "조용한 시간에 끝난 브리핑은 대화에 바로 남고, 알림은 오전 8시 30분에 와요.",
  );
  assert.equal(
    briefingQuietNote({ ...on("23:00", "08:30"), enabled: false }),
    null,
  );
  assert.equal(briefingQuietNote(null), null);
});

test("조용한 시간이 시작된 때는 자정을 넘긴 뒤에는 전날이고, 끝 시각부터는 없다", () => {
  const cases: [string, string | null][] = [
    ["2026-12-24T21:59", null],
    ["2026-12-24T22:00", "2026-12-24T22:00"],
    ["2026-12-25T06:59", "2026-12-24T22:00"],
    ["2026-12-25T07:00", null],
  ];
  for (const [now, since] of cases)
    assert.equal(
      quietSince(
        on("22:00", "07:00"),
        new Date(`${now}:00+09:00`),
      )?.toISOString() ?? null,
      since && new Date(`${since}:00+09:00`).toISOString(),
      now,
    );
  assert.equal(
    quietSince(
      { ...on("22:00", "07:00"), enabled: false },
      new Date("2026-12-24T23:00:00+09:00"),
    ),
    null,
  );
});
