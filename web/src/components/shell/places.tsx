"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import {
  Lightbulb,
  ListTodo,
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
 * 아래 탭 바와 옆 막대가 함께 그리는 다섯 곳이다. 순서는 single-chat-ui spec DECISION4 에 todo-screen spec DECISION3 의 「할 일」 을 둘째로 넣은 것이다.
 * 어느 곳이 골라졌는지는 `place-of.ts` 가 정한다.
 */
export const PLACES: readonly Place[] = [
  { key: "chat", href: "/", label: "대화", icon: MessageSquare },
  { key: "todo", href: "/todo", label: "할 일", icon: ListTodo },
  { key: "use-cases", href: "/use-cases", label: "사용 사례", icon: Lightbulb },
  { key: "connections", href: "/connections", label: "연결", icon: Plug },
  { key: "settings", href: "/settings", label: "설정", icon: Settings },
];

/**
 * 다섯 곳의 링크다. 넓은 화면은 왼쪽 옆 막대(`rail`), 휴대폰은 아래 탭 바(`tabs`)이고 넓이는 CSS 로만 나눈다.
 * 숨긴 쪽은 낭독기에도 보이지 않으므로 두 막대의 이름이 같다.
 */
export function PlaceNav({
  variant,
  current,
  hidden = false,
  dots = [],
}: {
  variant: "rail" | "tabs";
  current: PlaceKey | null;
  /** 탭 바를 숨긴다. 키보드가 올라왔거나 원격 화면처럼 화면 전체를 쓰는 곳이다(spec DECISION19) */
  hidden?: boolean;
  /** 점을 붙일 곳이다. 「할 일」 곳은 챙기는 할 일이 있을 때다(todo-screen spec DECISION9) */
  dots?: readonly PlaceKey[];
}) {
  const rail = variant === "rail";
  const pathname = usePathname();
  return (
    <nav
      aria-label="주요 화면"
      data-tab-bar={rail ? undefined : ""}
      className={cn(
        rail
          ? "hidden w-20 shrink-0 flex-col gap-1 border-r border-border bg-muted px-2 py-3 md:flex"
          : "grid shrink-0 grid-cols-5 border-t border-border bg-card pb-[env(safe-area-inset-bottom)] md:hidden",
        hidden && "hidden md:hidden",
      )}
    >
      {PLACES.map((place) => {
        const selected = place.key === current;
        const dot = dots.includes(place.key);
        return (
          <Link
            key={place.key}
            href={place.href}
            aria-current={selected ? "page" : undefined}
            // 점은 그림이라 이름에도 알린다. 지금 위 막대 「할 일」 단추와 같은 말이다.
            aria-label={dot ? `${place.label}, 볼 것이 있어요` : undefined}
            data-dot={dot ? "true" : undefined}
            onClick={(event) => {
              // 기본 대화를 보는 중에 「대화」 를 다시 누르면 옮기지 않고 맨 아래로 내린다(spec DECISION20).
              // `/` 로 옮기면 서버가 같은 대화 주소로 다시 넘겨 화면을 새로 읽는다.
              if (
                place.key !== "chat" ||
                !selected ||
                !pathname.startsWith("/chat/")
              )
                return;
              event.preventDefault();
              const scroller = document.querySelector<HTMLElement>(
                '[data-testid="message-scroll"]',
              );
              scroller?.scrollTo({ top: scroller.scrollHeight });
            }}
            data-selected-pill={rail && selected ? "" : undefined}
            className={cn(
              // 초점 테두리도 골라진 알약처럼 둥글다.
              "relative flex flex-col items-center justify-center rounded-full text-xs",
              // 탭은 누르는 자리 44px 를 지키며 위아래 여백만 줄인다(warm-companion 스펙 DECISION24).
              rail ? "gap-1 py-2.5" : "min-h-11 gap-0.5 py-1",
              selected
                ? "font-semibold text-foreground"
                : "text-muted-foreground hover:text-foreground",
              rail && selected && "bg-primary-soft",
            )}
          >
            {/* 골라진 탭만 아이콘 뒤에 옅은 주색 알약을 둔다. 옆 막대는 줄 전체가 알약이다. */}
            <span
              data-selected-pill={!rail && selected ? "" : undefined}
              className={cn(
                "flex shrink-0 items-center justify-center rounded-full",
                !rail && "h-7 w-11",
                !rail && selected && "bg-primary-soft",
              )}
            >
              <span className="relative">
                <place.icon aria-hidden="true" className="size-5 shrink-0" />
                {dot ? (
                  <span
                    aria-hidden="true"
                    data-testid="place-dot"
                    className="absolute -top-0.5 -right-1 size-2 rounded-full bg-primary"
                  />
                ) : null}
              </span>
            </span>
            {place.label}
            <NavPending />
          </Link>
        );
      })}
    </nav>
  );
}
