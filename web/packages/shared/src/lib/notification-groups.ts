import { serviceLocalDateTime } from "./service-time.ts";

const HALF_DAY_MS = 12 * 60 * 60 * 1000;

/** 이 시각(서비스 시간대의 시)부터 다음 날 `NIGHT_END_HOUR` 전까지 생긴 알림을 밤에 온 것으로 본다 */
const NIGHT_START_HOUR = 20;
const NIGHT_END_HOUR = 9;

type GroupName = "밤사이" | "조용한 시간" | null;

/** 묶을 때 보는 알림의 칸이다 */
type Grouped = { createdAt: string; createdInQuietHours: boolean };

/** 목록의 한 묶음이다. `name` 이 있으면 조용한 시간에 온 알림이고, 묶음 위에 그 이름을 적는다 */
export type NotificationGroup<T extends Grouped> = {
  name: GroupName;
  items: T[];
};

/** 조용한 시간에 온 알림의 묶음 이름과 날짜다. 밤은 자정을 넘어도 한 묶음이 되게 정오에 바뀌는 날짜를 쓴다. */
function placeOf(view: Grouped): {
  name: GroupName;
  day: string;
} {
  if (!view.createdInQuietHours) return { name: null, day: "" };
  const at = Date.parse(view.createdAt);
  const local = serviceLocalDateTime(new Date(at));
  const hour = Number(local.slice(11, 13));
  if (hour >= NIGHT_END_HOUR && hour < NIGHT_START_HOUR)
    return { name: "조용한 시간", day: local.slice(0, 10) };
  return {
    name: "밤사이",
    day: serviceLocalDateTime(new Date(at - HALF_DAY_MS)).slice(0, 10),
  };
}

/**
 * 최근 것부터 온 순서를 그대로 두고 이어진 줄을 묶는다.
 *
 * <p>조용한 시간이었는지는 서버가 만들 때 저장한 값(`createdInQuietHours`)만 본다. 지금 설정으로 다시 계산하지 않는다. 낮인지 밤인지는 저장된
 * 생성 시각을 서비스 시간대로 바꿔 정한다.
 */
export function groupNotifications<T extends Grouped>(
  items: readonly T[],
): NotificationGroup<T>[] {
  const groups: NotificationGroup<T>[] = [];
  let lastDay = "";
  for (const item of items) {
    const { name, day } = placeOf(item);
    const last = groups.at(-1);
    if (last && last.name === name && lastDay === day) last.items.push(item);
    else groups.push({ name, items: [item] });
    lastDay = day;
  }
  return groups;
}
