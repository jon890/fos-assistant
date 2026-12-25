"use client";

import Link from "next/link";
import { Bell } from "lucide-react";
import { cn } from "cn";
import { useUnreadNotifications } from "./notifications-provider";
import { unreadBadge } from "@/lib/notification";

/**
 * 알림 화면을 여는 종 단추다. 읽지 않은 알림이 있으면 수를 붙인다.
 *
 * <p>누르는 자리는 44px 이고 보이는 동그라미는 이름 알약과 같은 높이로 그 아래 끝에 맞춘다.
 * 글자 크기를 200% 로 키워도 누르는 자리는 두 배로 늘리지 않는다. 늘리면 이름 오른쪽에 뜬 단추가 360px 화면을 가로로 넘친다.
 * 휴대폰에서 뒤를 흐리는 면의 수를 늘리지 않게 `.glass` 를 쓰지 않는다.
 */
export function NotificationBell({ className }: { className?: string }) {
  const { unreadCount } = useUnreadNotifications();
  const badge = unreadBadge(unreadCount);
  return (
    <Link
      href="/notifications"
      data-testid="notification-bell"
      aria-label={badge ? `알림, 읽지 않음 ${badge}` : "알림"}
      className={cn(
        "flex size-[max(44px,1.625rem)] items-end justify-center rounded-full focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none",
        className,
      )}
    >
      <span className="relative flex size-[1.625rem] items-center justify-center rounded-full bg-card text-foreground shadow-card">
        <Bell aria-hidden="true" className="size-4" />
        {badge ? (
          <span
            aria-hidden="true"
            data-testid="notification-bell-count"
            className="absolute -top-2 left-1/2 flex h-4 min-w-4 items-center justify-center rounded-full bg-signal px-1 text-xs leading-none font-semibold text-background"
          >
            {badge}
          </span>
        ) : null}
      </span>
    </Link>
  );
}
