"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import {
  Archive,
  ListTodo,
  MessageSquare,
  Plug,
  type LucideIcon,
} from "lucide-react";
import { cn } from "cn";
import { NavPending } from "./nav-pending";
import type { PlaceKey } from "./place-of";

type Place = { key: PlaceKey; href: string; label: string; icon: LucideIcon };

/**
 * 떠 있는 메뉴의 네 곳이다. 이름과 순서는 docs/features/platform/ui-redesign/spec.md 의 REQ8 이 정한다. 설정은 이름 단추
 * (`settings-button.tsx`)로 연다.
 * 어느 곳이 골라졌는지는 `place-of.ts` 가 정한다.
 */
export const PLACES: readonly Place[] = [
  { key: "chat", href: "/", label: "대화", icon: MessageSquare },
  { key: "todo", href: "/todo", label: "할 일", icon: ListTodo },
  // 보관함은 파일이 먼저 열리고 옆의 탭으로 기억을 연다(`archive-tabs.tsx`).
  { key: "archive", href: "/files", label: "보관함", icon: Archive },
  { key: "connections", href: "/connections", label: "연결", icon: Plug },
];

/**
 * 화면 위에 떠 있는 메뉴다(docs/features/platform/ui-redesign/spec.md 의 REQ7). 휴대폰은 화면 아래에 폭을 채우고, 넓은 화면은
 * 위쪽 가운데에 아이콘과 이름을 한 줄로 둔다. 넓이는 CSS 로만 나눈다. 레이아웃 흐름 밖이라 본문을 밀어내지 않으므로, 가리는 만큼은
 * 본문이 `--menu-top` 과 `--menu-bottom` 으로 비운다(`globals.css`).
 */
export function PlaceNav({
  current,
  dots = [],
}: {
  current: PlaceKey | null;
  /** 점을 붙일 곳이다. 「할 일」 곳은 챙기는 할 일이 있을 때다(todo-screen spec DECISION9) */
  dots?: readonly PlaceKey[];
}) {
  const pathname = usePathname();
  return (
    <nav
      aria-label="주요 화면"
      data-tab-bar=""
      className={cn(
        "glass absolute inset-x-4 bottom-2 z-40 mx-auto grid h-(--menu-height) max-w-md grid-cols-4 rounded-full p-1",
        "md:inset-x-0 md:top-2 md:bottom-auto md:flex md:w-fit md:max-w-none md:p-0.5",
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
            // 점은 그림이라 이름에도 알린다.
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
            data-selected-pill={selected ? "" : undefined}
            className={cn(
              // 초점 테두리도 골라진 알약처럼 둥글다. 누르는 자리는 두 폭 모두 세로 44px 이상이다(warm-companion 스펙 DECISION24).
              "relative flex min-w-0 flex-col items-center justify-center gap-0.5 rounded-full text-xs whitespace-nowrap",
              "md:flex-row md:gap-2 md:px-4 md:text-sm",
              selected
                ? "bg-primary-soft font-semibold text-foreground"
                : "text-muted-foreground hover:text-foreground",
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
            {place.label}
            <NavPending />
          </Link>
        );
      })}
    </nav>
  );
}
