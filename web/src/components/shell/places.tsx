"use client";

import Link from "next/link";
import {
  Lightbulb,
  MessageSquare,
  Plug,
  Settings,
  type LucideIcon,
} from "lucide-react";
import { cn } from "cn";
import { NavPending } from "./nav-pending";
import type { PlaceKey } from "./place-of";

type Place = { key: PlaceKey; href: string; label: string; icon: LucideIcon };

/**
 * 아래 탭 바와 옆 막대가 함께 그리는 네 곳이다. 순서는 spec DECISION4 그대로다. 어느 곳이 골라졌는지는 `place-of.ts` 가 정한다.
 */
export const PLACES: readonly Place[] = [
  { key: "chat", href: "/", label: "대화", icon: MessageSquare },
  { key: "use-cases", href: "/use-cases", label: "사용 사례", icon: Lightbulb },
  { key: "connections", href: "/connections", label: "연결", icon: Plug },
  { key: "settings", href: "/settings", label: "설정", icon: Settings },
];

/**
 * 네 곳의 링크다. 넓은 화면은 왼쪽 옆 막대(`rail`), 휴대폰은 아래 탭 바(`tabs`)이고 넓이는 CSS 로만 나눈다.
 * 숨긴 쪽은 낭독기에도 보이지 않으므로 두 막대의 이름이 같다.
 */
export function PlaceNav({
  variant,
  current,
  hidden = false,
}: {
  variant: "rail" | "tabs";
  current: PlaceKey | null;
  /** 탭 바를 숨긴다. 키보드가 올라왔거나 원격 화면처럼 화면 전체를 쓰는 곳이다(spec DECISION19) */
  hidden?: boolean;
}) {
  const rail = variant === "rail";
  return (
    <nav
      aria-label="주요 화면"
      data-tab-bar={rail ? undefined : ""}
      className={cn(
        rail
          ? "hidden w-20 shrink-0 flex-col gap-1 border-r border-border bg-muted px-2 py-3 md:flex"
          : "grid shrink-0 grid-cols-4 border-t border-border bg-background pb-[env(safe-area-inset-bottom)] md:hidden",
        hidden && "hidden md:hidden",
      )}
    >
      {PLACES.map((place) => {
        const selected = place.key === current;
        return (
          <Link
            key={place.key}
            href={place.href}
            aria-current={selected ? "page" : undefined}
            className={cn(
              "relative flex flex-col items-center justify-center gap-1 rounded-md text-xs",
              rail ? "py-2" : "h-14",
              selected
                ? "font-medium text-foreground"
                : "text-muted-foreground hover:text-foreground",
              rail && selected && "bg-accent",
            )}
          >
            <place.icon aria-hidden="true" className="size-5 shrink-0" />
            {place.label}
            <NavPending />
          </Link>
        );
      })}
    </nav>
  );
}
