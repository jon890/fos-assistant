"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { useEffect, useId, useState } from "react";
import { ArrowLeft, MessageSquare } from "lucide-react";
import { cn } from "cn";
import { fetchAiSubscriptions } from "@/lib/ai-subscription";
import { NavPending, NavPendingBody } from "./nav-pending";
import { ScreenTransition } from "./screen-transition";
import { SettingsAccount } from "./settings-account";
import {
  SETTINGS_GROUPS,
  SETTINGS_PATH,
  selectedSettingsHref,
  type SettingsGroup,
} from "./settings-area";

/**
 * 「AI 구독」 줄을 그릴지 정한다. 목록이 비지 않았을 때만 참이다. 화면을 옮길 때마다 다시 읽어 저장과 지우기를 따라간다.
 * 읽지 못하면 줄을 숨긴다.
 */
function useAiSubscriptionOffered(): boolean {
  const pathname = usePathname();
  const [offered, setOffered] = useState(false);
  useEffect(() => {
    let cancelled = false;
    void fetchAiSubscriptions()
      .then((response) => (response.ok ? response.json() : []))
      .then((rows: unknown[]) => {
        if (!cancelled) setOffered(Array.isArray(rows) && rows.length > 0);
      })
      .catch(() => {
        if (!cancelled) setOffered(false);
      });
    return () => {
      cancelled = true;
    };
  }, [pathname]);
  return offered;
}

function SettingsGroupLinks({
  group,
  selected,
  aiSubscription,
}: {
  group: SettingsGroup;
  selected: string | null;
  aiSubscription: boolean;
}) {
  const labelId = useId();
  return (
    <div role="group" aria-labelledby={labelId} className="flex flex-col">
      <p id={labelId} className="px-3 pt-2 pb-1 text-xs text-muted-foreground">
        {group.label}
      </p>
      {group.links
        .filter((link) => link.when !== "aiSubscription" || aiSubscription)
        .map((link) => {
          const current = link.href === selected;
          return (
            <Link
              key={link.href}
              href={link.href}
              aria-current={current ? "page" : undefined}
              data-selected={current ? "true" : undefined}
              className={cn(
                "flex min-h-11 items-center gap-2 rounded-md px-3 py-2 text-sm text-muted-foreground hover:bg-accent hover:text-foreground",
                current && "bg-accent font-medium text-foreground",
              )}
            >
              <link.icon aria-hidden="true" className="size-4 shrink-0" />
              {link.label}
              <NavPending />
            </Link>
          );
        })}
    </div>
  );
}

/**
 * 「설정」 화면들의 틀이다(docs/features/chat/app-shell/design.md 의 「설정 틀의 배치」).
 *
 * <p>화면 틀이 떠 있는 메뉴 아래에 이 틀을 둔다. 넓은 화면은 머리의 가운데 위에 메뉴가 떠서 머리 높이가 메뉴 자리와 같고, 휴대폰은
 * 목록과 본문이 아래 메뉴만큼 비운다. 머리에 「대화로」(늘 `/`)를 둔다. 오른쪽 위에는 이름 단추가 떠 있어 휴대폰은 그만큼 비우고,
 * 넓은 화면은 「대화로」 를 제목 옆에 둔다.
 * `/settings` 는 두 폭 모두 묶음 목록만 보인다(ui-redesign spec REQ8). 다른 주소는 넓은 화면이면 왼쪽에 묶음 목록, 오른쪽에 본문이고,
 * 휴대폰은 본문만 보이고 머리의 뒤로 가기가 목록으로 돌아간다.
 * 목록만 보일 때는 화면 틀의 바탕이 보이고 묶음마다 카드 면에 둔다(ui-redesign spec REQ1). 옆 기둥에서는 기둥의 면을 그대로 쓴다.
 * 넓이는 CSS 로만 나눠 첫 그림과 hydration 사이에 배치가 바뀌지 않게 한다.
 */
export function SettingsShell({
  children,
  ready,
}: {
  children: React.ReactNode;
  ready: boolean;
}) {
  const pathname = usePathname();
  const onList = pathname === SETTINGS_PATH;
  const Title = onList ? "h1" : "span";
  const selected = selectedSettingsHref(pathname);
  const aiSubscription = useAiSubscriptionOffered();

  return (
    <div className="flex h-full min-h-0 min-w-0 flex-1 flex-col">
      <header className="flex min-h-14 shrink-0 flex-wrap items-center gap-x-2 border-b border-border pr-[64px] pl-4 md:min-h-(--menu-top)">
        {onList ? null : (
          <Link
            href={SETTINGS_PATH}
            aria-label="설정 목록으로"
            className="touch-area flex size-9 shrink-0 items-center justify-center rounded-md hover:bg-accent md:hidden"
          >
            <ArrowLeft aria-hidden="true" className="size-5" />
          </Link>
        )}
        {/* 목록 화면은 본문의 h1 이 없어 이 제목이 화면의 제목이다. */}
        <Title className="min-w-0 flex-auto text-base font-semibold md:flex-none">
          설정
        </Title>
        <Link
          href="/"
          className="touch-area flex shrink-0 items-center gap-1 rounded-md px-2 py-1.5 text-sm hover:bg-accent"
        >
          <MessageSquare aria-hidden="true" className="size-4 shrink-0" />
          대화로
        </Link>
      </header>
      {/* 덮개 칸을 메뉴와 본문을 담은 줄 전체로 둔다. 휴대폰의 목록 화면은 본문이 숨어 있어 본문만 감싸면 대기 표시가 보이지 않는다.
          넓은 화면에서 본문이 있으면 메뉴 폭(md:w-64)만큼 비켜 본문만 덮는다. */}
      <NavPendingBody
        className={onList ? undefined : "md:flex-row"}
        overlayClassName={onList ? undefined : "md:left-64"}
      >
        <nav
          aria-label="설정 메뉴"
          className={cn(
            "flex shrink-0 flex-col gap-2 overflow-y-auto px-3 pt-4 pb-[calc(1rem+var(--menu-bottom))]",
            onList
              ? "mx-auto min-h-0 w-full max-w-md flex-1 *:rounded-lg *:border *:border-border *:bg-card *:p-1"
              : "max-md:hidden md:w-64 md:border-r md:border-border md:bg-muted",
          )}
        >
          {SETTINGS_GROUPS.map((group) => (
            <SettingsGroupLinks
              key={group.label}
              group={group}
              selected={selected}
              aiSubscription={aiSubscription}
            />
          ))}
          <SettingsAccount />
        </nav>
        <main
          aria-busy={!ready}
          className={cn(
            "mx-auto min-h-0 w-full min-w-0 flex-1 scroll-pb-(--menu-bottom) overflow-y-auto px-4 pt-5 pb-[calc(1.25rem+var(--menu-bottom))]",
            onList && "hidden",
          )}
        >
          <ScreenTransition>{children}</ScreenTransition>
        </main>
      </NavPendingBody>
    </div>
  );
}
