/** 예약 작업 화면이 쓰는 모양과 시각 변환이다. 서버는 5필드 cron 과 `ONCE` 만 안다. */

import type { components } from "@/lib/contracts/generated/control-plane";
import { SERVICE_TIME_ZONE } from "../../packages/shared/src/lib/service-time.ts";

export type TaskOverview = components["schemas"]["TaskList"];
export type TaskView = components["schemas"]["TaskView"];
type ScheduleView = TaskView["schedule"];
export type TaskRunView = components["schemas"]["TaskRunView"];
export type RunNowResult = components["schemas"]["RunNowResult"];
export type TaskRunStatus = TaskRunView["status"];
export type MissedPolicy = TaskView["missedPolicy"];
export type NotifyPolicy = TaskView["notify"];
export type TaskRequest = components["schemas"]["TaskRequest"];
export type UpdateTaskRequest = components["schemas"]["UpdateTaskRequest"];
export type ScheduleRequest = components["schemas"]["ScheduleRequest"];

/** 화면에서 고르는 시각이다. `weekday` 는 0(일)부터 6(토)까지다 */
export type ScheduleChoice =
  | { kind: "daily"; time: string }
  | { kind: "weekly"; weekday: number; time: string }
  | { kind: "monthly"; day: MonthDay; time: string }
  | { kind: "once"; date: string; time: string }
  | { kind: "cron"; cron: string };

/** 매달의 날이다. `last` 는 그 달의 말일(cron 의 `L`)이다 */
export type MonthDay = number | "last";

const WEEKDAYS = ["일", "월", "화", "수", "목", "금", "토"];

function splitTime(time: string): { hour: number; minute: number } {
  const [hour, minute] = time.split(":");
  return { hour: Number(hour), minute: Number(minute) };
}

/**
 * 화면에서 고른 시각을 서버가 받는 모양으로 바꾼다.
 *
 * @param endDate 되풀이를 끝내는 날이다. 비었으면 끝없이 되풀이하고, 한 번 하는 작업에는 싣지 않는다
 */
export function scheduleRequestOf(
  choice: ScheduleChoice,
  endDate = "",
): ScheduleRequest {
  const until = endDate === "" ? {} : { endDate };
  if (choice.kind === "cron") {
    return { type: "CRON", cron: choice.cron.trim(), ...until };
  }
  if (choice.kind === "once") {
    return { type: "ONCE", fireAt: `${choice.date}T${choice.time}` };
  }
  const { hour, minute } = splitTime(choice.time);
  const day =
    choice.kind !== "monthly"
      ? "*"
      : choice.day === "last"
        ? "L"
        : String(choice.day);
  const weekday = choice.kind === "weekly" ? String(choice.weekday) : "*";
  return {
    type: "CRON",
    cron: `${minute} ${hour} ${day} * ${weekday}`,
    ...until,
  };
}

function pad(value: number): string {
  return String(value).padStart(2, "0");
}

function isWhole(field: string, max: number, min = 0): boolean {
  return /^\d+$/.test(field) && Number(field) >= min && Number(field) <= max;
}

function onceTimeOf(fireAt: string): string {
  const seconds = fireAt.slice(17, 19);
  return /^[0-5]\d$/.test(seconds) && seconds !== "00"
    ? fireAt.slice(11, 19)
    : fireAt.slice(11, 16);
}

/** `HH:mm:ss` 처럼 초까지 가진 시각이면 true 다. 시각 칸은 이때만 초를 보인다. */
export function hasSeconds(time: string): boolean {
  return /^\d{2}:\d{2}:\d{2}$/.test(time);
}

/** 저장된 시각을 화면의 고르기로 되돌린다. 매일, 매주, 매달 모양이 아닌 cron 은 `cron` 이다. */
export function choiceOf(schedule: ScheduleView): ScheduleChoice {
  if (schedule.type === "ONCE" && schedule.fireAt) {
    return {
      kind: "once",
      date: schedule.fireAt.slice(0, 10),
      // 초가 0 이 아니면 초까지 남겨, 화면에서 시각을 바꾸지 않은 저장이 원래 값을 그대로 보낸다
      time: onceTimeOf(schedule.fireAt),
    };
  }
  const cron = schedule.cron ?? "";
  const fields = cron.trim().split(/\s+/);
  if (fields.length === 5) {
    const [minute, hour, day, month, weekday] = fields;
    if (isWhole(minute, 59) && isWhole(hour, 23) && month === "*") {
      const time = `${pad(Number(hour))}:${pad(Number(minute))}`;
      if (day === "*" && weekday === "*") return { kind: "daily", time };
      if (day === "*" && isWhole(weekday, 6)) {
        return { kind: "weekly", weekday: Number(weekday), time };
      }
      if (weekday === "*" && isWhole(day, 31, 1)) {
        return { kind: "monthly", day: Number(day), time };
      }
      // 플러그인이 선언한 말일 리뷰 같은 작업이다(docs/features/proactive/spending-review/design.md 의 「화면」)
      if (weekday === "*" && day === "L") {
        return { kind: "monthly", day: "last", time };
      }
    }
  }
  return { kind: "cron", cron };
}

/** 종료일을 「1월 10일까지」 로 적는다. 오늘에서 반년 넘게 떨어진 날은 해를 헷갈리지 않게 해도 적는다. */
export function describeEndDate(endDate: string, now: Date): string {
  const [year, month, day] = endDate.split("-").map(Number);
  const far = Math.abs(Date.parse(endDate) - now.getTime()) > 183 * 86_400_000;
  return `${far ? `${year}년 ` : ""}${month}월 ${day}일까지`;
}

/** 목록과 상세의 시각 줄 뒤에 붙이는 종료일이다. 끝이 없으면 빈 글이다 */
export function endDateSuffix(schedule: ScheduleView): string {
  return schedule.endDate
    ? ` · ${describeEndDate(schedule.endDate, new Date())}`
    : "";
}

/** 그 실행이 종료일까지의 마지막 실행인가. 놓쳐서 건너뛴 회차와 끝난 뒤 누른 「지금 실행」 은 아니다 */
export function isLastRun(task: TaskView, run: TaskRunView): boolean {
  return (
    task.ended &&
    run.status !== "SKIPPED" &&
    task.lastFiredAt !== null &&
    Date.parse(run.scheduledFor) === Date.parse(task.lastFiredAt)
  );
}

/** 작업의 상태 배지다. 켜져 있고 끝나지 않았으면 null 이다 */
export function stateLabel(task: TaskView): string | null {
  if (task.ended) return "끝남";
  return task.state === "ACTIVE" ? null : "멈춤";
}

/** 시각을 사람 말로 적는다. */
export function describeSchedule(schedule: ScheduleView): string {
  const choice = choiceOf(schedule);
  switch (choice.kind) {
    case "daily":
      return `매일 ${choice.time}`;
    case "weekly":
      return `매주 ${WEEKDAYS[choice.weekday]}요일 ${choice.time}`;
    case "monthly":
      return choice.day === "last"
        ? `매달 말일 ${choice.time}`
        : `매달 ${choice.day}일 ${choice.time}`;
    case "once":
      return `한 번, ${choice.date} ${choice.time}`;
    case "cron":
      return `직접 입력: ${choice.cron}`;
  }
}

/** 시 칸을 사람 말로 적는다. 하루 종일이면 빈 글이고, 읽지 못하면 null 이다 */
function hourRange(hour: string): string | null {
  if (hour === "*") return "";
  const range = /^(\d{1,2})-(\d{1,2})$/.exec(hour);
  return range ? `${Number(range[1])}시~${Number(range[2])}시 ` : null;
}

/** 지켜보기의 확인 간격이다. 고른 간격 꼴이 아닌 cron 은 다른 작업처럼 적는다. */
export function describeWatchSchedule(schedule: ScheduleView): string {
  const [minute, hour, ...days] = (schedule.cron ?? "").trim().split(/\s+/);
  if (days.join(" ") !== "* * *") return describeSchedule(schedule);
  const everyHours = /^\*\/(\d{1,2})$/.exec(hour);
  if (isWhole(minute, 59) && everyHours) return `${everyHours[1]}시간마다`;
  const range = hourRange(hour);
  if (range === null) return describeSchedule(schedule);
  if (isWhole(minute, 59)) return `${range}1시간마다`;
  if (minute === "0,30") return `${range}30분마다`;
  const everyMinutes = /^\*\/(\d{1,2})$/.exec(minute);
  return everyMinutes
    ? `${range}${everyMinutes[1]}분마다`
    : describeSchedule(schedule);
}

/** 만든 날을 첫날로 세어 며칠째인지다. 날은 서비스 시간대로 가른다 */
export function watchedDays(createdAt: string, now: Date): number {
  const day = (at: Date) =>
    Date.parse(at.toLocaleDateString("sv-SE", { timeZone: SERVICE_TIME_ZONE }));
  return Math.round((day(now) - day(new Date(createdAt))) / 86_400_000) + 1;
}

export const WEEKDAY_LABELS = WEEKDAYS.map((name) => `${name}요일`);

const REASON_TEXTS: Record<string, string> = {
  MISSED: "서버가 꺼져 있던 동안의 실행이라 건너뛰었어요",
  PAUSED: "작업을 멈춰 건너뛰었어요",
  BUSY: "다른 대화가 오래 돌고 있어 시작하지 못했어요",
  DAILY_LIMIT: "하루 실행 횟수를 다 썼어요",
  NOTICE_LIMIT: "오늘은 충분히 알려 드려서 쉬었어요",
  SHARED_QUOTA_EXHAUSTED: "오늘 공용 사용량을 다 써서 건너뛰었어요",
  AGENT_UNAVAILABLE: "에이전트를 쓸 수 없어요. 작업의 에이전트를 확인해 주세요",
  FAILED: "실행 중에 문제가 생겼어요",
  INTERRUPTED: "서버가 다시 시작돼 실행이 끊겼어요",
  SITE_BLOCKED: "사이트가 접근을 막아 지켜보기를 멈췄어요",
  BLOCKED: "안전하게 읽기만 하는 준비가 되지 않아 실행하지 못했어요",
  NO_CONNECTIONS:
    "브리핑에서 볼 서비스가 없어요. 서비스를 연결하거나 켜 주세요",
  NOTHING_TO_REPORT: "알릴 것이 없어 조용히 끝냈어요",
};

/** 실행이 건너뛰어졌거나 실패한 까닭과 조용히 끝낸 까닭을 화면 문구로 바꾼다. 보이지 않을 까닭은 null 이다. */
export function runReasonText(reason: string | null): string | null {
  if (reason === null) return null;
  return REASON_TEXTS[reason] ?? null;
}

/** 「지금 실행」 을 누른 결과를 화면 문구로 바꾼다. */
export function runNowText({ outcome, reason }: RunNowResult): string {
  switch (outcome) {
    case "STARTED":
      return "실행을 시작했어요. 알릴 것이 있으면 대화에 남겨요.";
    case "WAITING":
      return "다른 대화가 끝나면 바로 시작해요.";
    case "ALREADY_RUNNING":
      return "이미 진행 중이에요. 끝난 뒤 다시 실행할 수 있어요.";
    case "SKIPPED":
      return runReasonText(reason) ?? "지금은 실행할 수 없어요.";
  }
}
