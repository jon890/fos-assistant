import type { QuietHours } from "@/lib/push";
import {
  serviceLocalDateTime,
  serviceWallTimeToIso,
} from "../../../packages/shared/src/lib/service-time.ts";

/**
 * 조용한 시간의 안내 문장과 입력 확인이다(docs/features/proactive/attention/spec.md 의 REQ11).
 *
 * <p>시각은 모두 서비스 시간대의 `HH:mm` 이라 글자 순서가 시각 순서와 같다.
 */

/** `22:00` 을 "오후 10시" 로, `07:30` 을 "오전 7시 30분" 으로 바꾼다. */
export function formatClock(time: string): string {
  const [hour, minute] = time.split(":").map(Number);
  const text = `${hour < 12 ? "오전" : "오후"} ${hour % 12 || 12}시`;
  return minute === 0 ? text : `${text} ${minute}분`;
}

/** 켤 때 시작과 끝이 같으면 0시간인지 24시간인지 알 수 없어 저장하지 않는다. 끄는 것은 막지 않는다. */
export function hasSameEnds({ enabled, start, end }: QuietHours): boolean {
  return enabled && start !== "" && start === end;
}

/** 시작 시각은 포함하고 끝 시각은 포함하지 않는다. 끝이 시작보다 이르면 다음 날이다. */
function covers({ start, end }: QuietHours, time: string): boolean {
  return start < end
    ? start <= time && time < end
    : start <= time || time < end;
}

/** 지금이 조용한 시간이면 그 시간이 시작된 때다. 아니면 null 이다. */
export function quietSince(quiet: QuietHours, now: Date): Date | null {
  const [day, clock] = serviceLocalDateTime(now).split("T");
  const time = clock.slice(0, 5);
  if (!quiet.enabled || !covers(quiet, time)) return null;
  const today = Date.parse(`${day}T${quiet.start}:00Z`);
  const wall = quiet.start <= time ? today : today - 24 * 60 * 60 * 1000;
  return new Date(serviceWallTimeToIso(wall));
}

/**
 * 고른 값대로 저장하면 알림이 언제 오는지 알리는 문장이다. 시각 칸이 비었으면 null 이다.
 *
 * <p>`briefingTime` 은 켜 둔 아침 브리핑의 시각이다. 조용한 시간에 들면 브리핑 알림이 늦어지는 것을 따로 알린다. 껐거나 읽지
 * 못했으면 null 을 준다.
 */
export function quietHoursSummary(
  quiet: QuietHours,
  briefingTime: string | null,
): string | null {
  if (!quiet.enabled) return "밤에도 알림이 바로 와요.";
  if (!quiet.start || !quiet.end) return null;
  const end = formatClock(quiet.end);
  const nextDay = quiet.end < quiet.start ? "다음 날 " : "";
  const range = `${formatClock(quiet.start)}부터 ${nextDay}${end}까지 조용해요.`;
  if (briefingTime !== null && covers(quiet, briefingTime))
    return `${range} 아침 브리핑은 ${formatClock(briefingTime)}에 대화에 남고, 알림은 ${end}에 와요.`;
  return `${range} 아침 브리핑처럼 아침에 볼 것은 끝나는 시각 뒤에 보내요.`;
}

/**
 * 「아침 브리핑」 설정에서 브리핑 알림이 늦어지는 때를 알리는 문장이다. 저장된 조용한 시간을 받는다.
 *
 * <p>꺼 두었거나 읽지 못했으면(null) 알림이 언제 오는지 틀리게 말하지 않도록 문장을 보이지 않는다.
 */
export function briefingQuietNote(quiet: QuietHours | null): string | null {
  if (!quiet?.enabled) return null;
  return `조용한 시간에 끝난 브리핑은 대화에 바로 남고, 알림은 ${formatClock(quiet.end)}에 와요.`;
}
