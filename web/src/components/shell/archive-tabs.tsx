"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { cn } from "cn";
import { under } from "./place-of";

const TABS = [
  { href: "/files", label: "파일" },
  { href: "/memory", label: "기억" },
] as const;

/**
 * 「보관함」 의 탭이다(docs/features/platform/ui-redesign/spec.md 의 REQ8). 탭마다 전부터 쓰던 주소를 여는 링크다.
 *
 * <p>화면 틀이 화면 전환 밖에 그린다. 탭을 옮길 때 탭 줄이 함께 움직이지 않는다.
 */
export function ArchiveTabs() {
  const pathname = usePathname();
  return (
    <div className="mx-auto mb-5 w-full max-w-4xl">
      <nav
        aria-label="보관함"
        className="flex w-fit max-w-full flex-wrap gap-1 rounded-lg bg-muted p-1"
      >
        {TABS.map((tab) => {
          const current = under(pathname, tab.href);
          return (
            <Link
              key={tab.href}
              href={tab.href}
              prefetch={false}
              aria-current={current ? "page" : undefined}
              className={cn(
                "flex min-h-11 min-w-16 items-center justify-center rounded-md px-3 py-2 text-sm whitespace-nowrap hover:bg-accent hover:text-foreground",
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
    </div>
  );
}
