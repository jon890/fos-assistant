"use client";

import type { ReactNode } from "react";
import { ChevronDown } from "lucide-react";
import { cn } from "cn";

/**
 * 보드 줄의 머리다. 누르면 그 자리에서 펼친다. 펼쳐서 더 볼 것이 없으면(`more` 가 거짓) 누를 수 없는 글로만 그린다(ui-redesign 스펙 REQ10).
 */
export function RowHead({
  more,
  open,
  panelId,
  onToggle,
  children,
}: {
  more: boolean;
  open: boolean;
  panelId: string;
  onToggle: () => void;
  children: ReactNode;
}) {
  if (!more) return <div className="px-3 py-2">{children}</div>;
  return (
    <button
      type="button"
      aria-expanded={open}
      aria-controls={panelId}
      onClick={onToggle}
      className="flex min-h-11 w-full items-start gap-2 rounded-lg px-3 py-2 text-left focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none"
    >
      <span className="min-w-0 flex-1">{children}</span>
      <ChevronDown
        aria-hidden="true"
        className={cn(
          "mt-0.5 size-4 shrink-0 text-muted-foreground transition-transform",
          open && "rotate-180",
        )}
      />
    </button>
  );
}
