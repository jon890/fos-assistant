import type { NotificationView } from "@/lib/notification";
import { serviceLocalDateTime } from "@/lib/service-time";

const HALF_DAY_MS = 12 * 60 * 60 * 1000;

/** 목록의 한 묶음이다. `night` 면 조용한 시간에 온 알림이라 「밤사이」 로 묶는다 */
export type NotificationGroup = {
  night: boolean;
  items: NotificationView[];
};

/** 자정을 넘긴 밤이 한 묶음이 되게 정오에 바뀌는 날짜다 */
function nightOf(view: NotificationView): string {
  return serviceLocalDateTime(
    new Date(Date.parse(view.createdAt) - HALF_DAY_MS),
  ).slice(0, 10);
}

/**
 * 최근 것부터 온 순서를 그대로 두고 이어진 줄을 묶는다.
 *
 * <p>조용한 시간이었는지는 서버가 만들 때 저장한 값(`createdInQuietHours`)만 본다. 지금 설정으로 다시 계산하지 않는다.
 */
export function groupNotifications(
  items: readonly NotificationView[],
): NotificationGroup[] {
  const groups: NotificationGroup[] = [];
  for (const item of items) {
    const last = groups.at(-1);
    const night = item.createdInQuietHours;
    if (
      last &&
      last.night === night &&
      (!night || nightOf(last.items[0]) === nightOf(item))
    )
      last.items.push(item);
    else groups.push({ night, items: [item] });
  }
  return groups;
}
