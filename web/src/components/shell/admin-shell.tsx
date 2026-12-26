"use client";

import { useRef, useState } from "react";
import Link from "next/link";
import { usePathname } from "next/navigation";
import {
  ArrowLeft,
  Bot,
  LayoutDashboard,
  Menu,
  Receipt,
  ShieldCheck,
  Users,
  type LucideIcon,
} from "lucide-react";
import { cn } from "cn";
import { Badge } from "@/components/ui/badge";
import { Sheet, SheetContent, SheetTitle } from "@/components/ui/sheet";
import {
  focusWithoutTooltip,
  TooltipButton,
} from "@/components/ui/tooltip-button";
import { useMediaQuery } from "@/components/ui/use-media-query";
import { ScreenTransition } from "./screen-transition";

type AdminTab = {
  href: string;
  label: string;
  /** 이 탭에서 여는 상세 화면의 주소다. 탭의 주소 아래에 있지 않은 것만 적는다 */
  details?: readonly string[];
};
type AdminRow = {
  href: string;
  label: string;
  icon: LucideIcon;
  /** 있으면 화면 위에 이 탭들을 보인다. 줄은 첫 탭의 주소를 연다 */
  tabs?: readonly AdminTab[];
};

/**
 * 관리자 메뉴의 다섯 줄과 그 탭이다. 순서는 `docs/features/platform/ui-redesign/spec.md` 의 REQ9 가 정한다.
 *
 * <p>탭마다 전부터 쓰던 주소를 그대로 둔다. 저장해 둔 주소와 알림 링크가 같은 화면을 연다.
 */
const ROWS: readonly AdminRow[] = [
  { href: "/admin", label: "요약", icon: LayoutDashboard },
  {
    href: "/admin/quality",
    label: "품질",
    icon: ShieldCheck,
    tabs: [
      { href: "/admin/quality", label: "막힌 곳" },
      {
        href: "/admin/quality/runs",
        label: "실행 기록",
        details: ["/admin/quality/conversations", "/admin/quality/executions"],
      },
      { href: "/admin/quality/questions", label: "문항" },
      { href: "/admin/quality/deploy-checks", label: "배포 뒤 확인" },
      { href: "/admin/quality/operations", label: "운영 지표" },
    ],
  },
  { href: "/admin/usage", label: "비용", icon: Receipt },
  {
    href: "/admin/agents",
    label: "비서",
    icon: Bot,
    tabs: [
      { href: "/admin/agents", label: "에이전트" },
      { href: "/admin/models", label: "모델" },
      { href: "/admin/tools", label: "도구" },
      { href: "/admin/task-knowledge", label: "작업 지식" },
      { href: "/admin/instructions", label: "공통 지침" },
    ],
  },
  {
    href: "/admin/people",
    label: "사용자와 자원",
    icon: Users,
    tabs: [
      { href: "/admin/people", label: "사용자" },
      { href: "/admin/browsers", label: "브라우저" },
      { href: "/admin/workspaces", label: "파일 공간" },
      { href: "/admin/connections", label: "외부 서비스 연결" },
      { href: "/admin/secrets", label: "서버 비밀값" },
    ],
  },
];

function under(pathname: string, href: string): boolean {
  return pathname === href || pathname.startsWith(`${href}/`);
}

/**
 * 지금 경로에서 골라진 줄인가. 탭이 있는 줄은 탭 가운데 하나의 화면이면 고른다.
 *
 * <p>「요약」(`/admin`)은 주소가 같을 때만 고른다. 하위 주소까지 고르면 모든 관리자 화면에서 함께 골라진다.
 * 실행 상세는 사용량의 실행 기록에서 열므로 「비용」 을 고른 것으로 친다.
 */
function selected(pathname: string, row: AdminRow): boolean {
  if (row.href === "/admin") return pathname === "/admin";
  if (row.href === "/admin/usage" && under(pathname, "/admin/executions"))
    return true;
  return (row.tabs ?? [row]).some((tab) => under(pathname, tab.href));
}

/**
 * 지금 경로의 탭이다. 주소가 겹치면 더 긴 쪽을 고른다. 품질의 첫 탭(`/admin/quality`)은 다른 탭의 앞부분과 같다.
 */
function currentTab(
  pathname: string,
  tabs: readonly AdminTab[],
): AdminTab | undefined {
  return tabs
    .flatMap((tab) =>
      [tab.href, ...(tab.details ?? [])]
        .filter((href) => under(pathname, href))
        .map((href) => ({ tab, length: href.length })),
    )
    .toSorted((left, right) => right.length - left.length)[0]?.tab;
}

/** 다섯 줄이다. 넓은 화면의 세로 메뉴와 휴대폰 서랍이 같은 것을 그린다. */
function AdminMenu({
  pathname,
  onNavigate,
}: {
  pathname: string;
  onNavigate?: () => void;
}) {
  return (
    <nav aria-label="관리자 메뉴" className="flex flex-col">
      {ROWS.map((row) => {
        const current = selected(pathname, row);
        return (
          <Link
            key={row.href}
            href={row.href}
            onClick={onNavigate}
            aria-current={current ? "page" : undefined}
            className={cn(
              "flex min-h-11 items-center gap-2 rounded-md px-3 py-2 text-sm whitespace-nowrap hover:bg-accent hover:text-foreground",
              current
                ? "bg-accent font-medium text-foreground"
                : "text-muted-foreground",
            )}
          >
            <row.icon aria-hidden="true" className="size-4 shrink-0" />
            {row.label}
          </Link>
        );
      })}
    </nav>
  );
}

/**
 * 고른 줄의 탭이다. 탭이 없는 줄에서는 그리지 않는다.
 *
 * <p>좁은 폭에서는 옆으로 밀지 않고 줄을 바꾼다. 밀어야 보이는 탭은 있는지 알기 어렵다.
 */
function AdminTabs({ pathname }: { pathname: string }) {
  const row = ROWS.find((candidate) => selected(pathname, candidate));
  if (!row?.tabs) return null;
  const chosen = currentTab(pathname, row.tabs);
  return (
    <nav
      aria-label={`${row.label} 탭`}
      className="mb-5 flex w-fit max-w-full flex-wrap gap-1 rounded-lg bg-muted p-1"
    >
      {row.tabs.map((tab) => {
        const current = tab === chosen;
        return (
          <Link
            key={tab.href}
            href={tab.href}
            aria-current={current ? "page" : undefined}
            className={cn(
              "flex min-h-11 min-w-11 items-center justify-center rounded-md px-3 py-2 text-sm whitespace-nowrap hover:bg-accent hover:text-foreground",
              current
                ? "bg-accent font-medium text-foreground"
                : "text-muted-foreground",
            )}
          >
            {tab.label}
          </Link>
        );
      })}
    </nav>
  );
}

/**
 * 관리자 영역(`/admin` 아래)의 틀이다. 사이드바 대신 머리와 관리자 메뉴를 그린다.
 *
 * <p>넓은 화면은 메뉴가 왼쪽에 세로로 선다. 좁은 화면은 머리 맨 왼쪽의 단추로 같은 메뉴를 서랍으로 연다.
 * 고른 줄에 탭이 있으면 두 폭 모두 화면 위에 보인다.
 */
export function AdminShell({
  children,
  ready,
}: {
  children: React.ReactNode;
  ready: boolean;
}) {
  const pathname = usePathname();
  const wide = useMediaQuery("(min-width: 768px)");
  const [drawerOpen, setDrawerOpen] = useState(false);
  const openerRef = useRef<HTMLButtonElement>(null);
  // 서랍이 열린 채 넓은 폭이 되면 닫힌 것으로 그린다. 다시 좁혀도 저절로 열리지 않게 넓어진 순간에 닫아 둔다.
  const [seenWide, setSeenWide] = useState(wide);
  if (seenWide !== wide) {
    setSeenWide(wide);
    if (wide) setDrawerOpen(false);
  }
  const drawerShown = drawerOpen && wide !== true;

  return (
    <div className="flex h-full min-h-0 min-w-0 flex-1 flex-col">
      <header className="flex min-h-14 shrink-0 flex-wrap items-center justify-between gap-x-3 border-b border-border px-4">
        <div className="flex min-w-0 items-center gap-2">
          <TooltipButton
            ref={openerRef}
            label="관리자 메뉴 열기"
            size="icon"
            className="md:hidden"
            onClick={() => setDrawerOpen(true)}
          >
            <Menu aria-hidden="true" className="size-5" />
          </TooltipButton>
          <Badge>관리자</Badge>
        </div>
        <Link
          href="/"
          className="touch-area flex min-w-0 items-center gap-1 rounded-md px-2 py-1.5 text-sm hover:bg-accent"
        >
          <ArrowLeft aria-hidden="true" className="size-4 shrink-0" />
          <span className="min-w-0">사용 화면으로 돌아가기</span>
        </Link>
      </header>
      <Sheet open={drawerShown} onOpenChange={setDrawerOpen}>
        <SheetContent
          side="left"
          closeLabel="관리자 메뉴 닫기"
          onCloseAutoFocus={(event) => {
            // 여는 단추가 `SheetTrigger` 가 아니라 Radix 는 초점을 되돌릴 곳을 모른다. 풀이는 열지 않는다.
            event.preventDefault();
            focusWithoutTooltip(openerRef.current);
          }}
          className="gap-0 px-3 py-4 data-[side=left]:w-72 data-[side=left]:sm:max-w-72"
        >
          <SheetTitle className="sr-only">관리자 메뉴</SheetTitle>
          <AdminMenu
            pathname={pathname}
            onNavigate={() => setDrawerOpen(false)}
          />
        </SheetContent>
      </Sheet>
      <div className="flex min-h-0 min-w-0 flex-1">
        {/* 좁은 폭에서는 CSS 가 숨긴다. 서랍이 열린 동안은 같은 메뉴가 두 벌 생기지 않게 그리지 않는다. */}
        {drawerShown ? null : (
          <div className="hidden w-56 shrink-0 overflow-y-auto border-r border-border bg-muted px-3 py-4 md:block">
            <AdminMenu pathname={pathname} />
          </div>
        )}
        <main
          aria-busy={!ready}
          className="mx-auto min-h-0 w-full min-w-0 flex-1 overflow-y-auto px-4 py-5"
        >
          {/* 탭은 화면 전환 밖에 둔다. 탭을 옮길 때 탭 줄이 함께 움직이지 않는다. */}
          <AdminTabs pathname={pathname} />
          <ScreenTransition>{children}</ScreenTransition>
        </main>
      </div>
    </div>
  );
}
