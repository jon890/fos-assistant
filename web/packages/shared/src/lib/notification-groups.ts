import {
  formatServiceCalendarDay,
  serviceLocalDateTime,
} from "./service-time.ts";

const HALF_DAY_MS = 12 * 60 * 60 * 1000;
const DAY_MS = 2 * HALF_DAY_MS;

/** 이 시각(서비스 시간대의 시)부터 다음 날 `NIGHT_END_HOUR` 전까지 생긴 알림을 밤에 온 것으로 본다 */
const NIGHT_START_HOUR = 20;
const NIGHT_END_HOUR = 9;

/** 묶을 때 보는 알림의 칸이다 */
type Grouped = { createdAt: string; createdInQuietHours: boolean };

/** 목록의 한 묶음이다. `name` 을 묶음 위에 적고, `quiet` 이면 조용한 시간에 온 알림이다 */
export type NotificationGroup<T extends Grouped> = {
  name: string;
  quiet: boolean;
  items: T[];
};

type Place = { name: string; quiet: boolean; day: string };

function dayOf(at: number): string {
  return serviceLocalDateTime(new Date(at)).slice(0, 10);
}

/** 오늘과 어제가 아니면 「12월 22일」 로 적는다. */
function dayName(day: string, now: number): string {
  if (day === dayOf(now)) return "오늘";
  if (day === dayOf(now - DAY_MS)) return "어제";
  return formatServiceCalendarDay(day);
}

/** 알림이 들어갈 묶음이다. 밤은 자정을 넘어도 한 묶음이 되게 정오에 바뀌는 날짜를 쓴다. */
function placeOf(view: Grouped, now: number, quietSince: number | null): Place {
  const at = Date.parse(view.createdAt);
  const day = dayOf(at);
  // 아직 끝나지 않은 조용한 시간에 온 것은 지난 밤이 아니므로 날짜로 묶는다.
  const ongoing = quietSince !== null && at >= quietSince;
  if (!view.createdInQuietHours || ongoing)
    return { name: dayName(day, now), quiet: false, day };
  const hour = Number(serviceLocalDateTime(new Date(at)).slice(11, 13));
  if (hour >= NIGHT_END_HOUR && hour < NIGHT_START_HOUR)
    return {
      name:
        day === dayOf(now) ? "조용한 시간" : `${dayName(day, now)} 조용한 시간`,
      quiet: true,
      day,
    };
  const night = dayOf(at - HALF_DAY_MS);
  return {
    name:
      night >= dayOf(now - DAY_MS)
        ? "밤사이"
        : `${formatServiceCalendarDay(night)} 밤사이`,
    quiet: true,
    day: night,
  };
}

/**
 * 최근 것부터 온 순서를 그대로 두고 이어진 줄을 묶는다. 줄에는 시각만 적으므로 지난 묶음의 이름에 날짜를 붙인다.
 *
 * <p>조용한 시간이었는지는 서버가 만들 때 저장한 값(`createdInQuietHours`)만 본다. 지금 설정으로 다시 계산하지 않는다. 낮인지 밤인지는 저장된
 * 생성 시각을 서비스 시간대로 바꿔 정한다.
 *
 * @param quietSince 지금이 조용한 시간이면 그 시간이 시작된 때다. 아니거나 모르면 null 이다
 */
export function groupNotifications<T extends Grouped>(
  items: readonly T[],
  now: Date,
  quietSince: Date | null = null,
): NotificationGroup<T>[] {
  const groups: NotificationGroup<T>[] = [];
  let lastDay = "";
  for (const item of items) {
    const { name, quiet, day } = placeOf(
      item,
      now.getTime(),
      quietSince?.getTime() ?? null,
    );
    const last = groups.at(-1);
    if (last && last.name === name && lastDay === day) last.items.push(item);
    else groups.push({ name, quiet, items: [item] });
    lastDay = day;
  }
  return groups;
}
