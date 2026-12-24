"use client";

import { useState } from "react";
import { ChevronDown, LayoutGrid } from "lucide-react";
import { cn } from "cn";
import { Button } from "@/components/ui/button";
import {
  Sheet,
  SheetContent,
  SheetHeader,
  SheetTitle,
  SheetTrigger,
} from "@/components/ui/sheet";

export type MemoryArea = { key: string; label: string; count: number };

// 서버에서 영역을 추가해도 같은 key 는 목록과 카드에서 같은 색을 쓴다.
const AREA_COLORS = [
  { surface: "bg-agent-teal-soft", ink: "text-agent-teal" },
  { surface: "bg-agent-blue-soft", ink: "text-agent-blue" },
  { surface: "bg-agent-violet-soft", ink: "text-agent-violet" },
  { surface: "bg-agent-orange-soft", ink: "text-agent-orange" },
  { surface: "bg-agent-amber-soft", ink: "text-agent-amber" },
  { surface: "bg-agent-rose-soft", ink: "text-agent-rose" },
];

export function memoryAreaColor(key: string) {
  let hash = 0;
  for (const letter of key) {
    hash = Math.imul(31, hash) + (letter.codePointAt(0) ?? 0);
  }
  return AREA_COLORS[(hash >>> 0) % AREA_COLORS.length];
}

type AreaPickerProps = {
  areas: MemoryArea[];
  selected: string;
  onSelect(key: string): void;
};

function AreaOptions({ areas, selected, onSelect }: AreaPickerProps) {
  return (
    <ul className="max-h-[60dvh] space-y-0.5 overflow-auto p-1">
      {areas.map(({ key, label, count }) => (
        <li key={key}>
          <button
            type="button"
            className={cn(
              "focus-visible:control-focus flex min-h-11 w-full items-center gap-2.5 rounded-md px-3 py-2 text-left text-sm hover:bg-accent",
              key === selected &&
                "bg-primary-soft font-semibold text-primary-soft-foreground",
            )}
            aria-pressed={key === selected}
            onClick={() => onSelect(key)}
          >
            {key ? (
              <span
                aria-hidden
                className={cn(
                  "grid size-4 shrink-0 place-items-center",
                  memoryAreaColor(key).ink,
                )}
              >
                <span className="size-2 rounded-full bg-current" />
              </span>
            ) : (
              <LayoutGrid aria-hidden className="size-4 shrink-0" />
            )}
            <span className="min-w-0 flex-1 break-words">{label}</span>
            <span className="shrink-0 tabular-nums">{count}</span>
          </button>
        </li>
      ))}
    </ul>
  );
}

export function MemoryAreaSidebar(props: AreaPickerProps) {
  return (
    <aside aria-label="영역" className="hidden @min-[761px]:block">
      <h2 className="px-4 py-2 text-sm font-medium text-muted-foreground">
        영역
      </h2>
      <AreaOptions {...props} />
    </aside>
  );
}

export function MemoryAreaSheet({
  label,
  ...props
}: AreaPickerProps & { label: string }) {
  const [open, setOpen] = useState(false);
  return (
    <Sheet open={open} onOpenChange={setOpen}>
      <SheetTrigger asChild>
        <Button
          variant="outline"
          aria-label={`영역 선택, ${label}`}
          className="h-11 min-w-0 flex-[1_1_8.5rem] justify-between bg-card text-card-foreground @min-[761px]:hidden"
        >
          <span className="truncate">{label}</span>
          <ChevronDown aria-hidden className="size-4 shrink-0" />
        </Button>
      </SheetTrigger>
      <SheetContent
        side="bottom"
        aria-describedby={undefined}
        onOpenAutoFocus={(event) => {
          const content = event.currentTarget as HTMLElement;
          const selected = content.querySelector<HTMLButtonElement>(
            'button[aria-pressed="true"]',
          );
          if (selected) {
            event.preventDefault();
            selected.focus();
          }
        }}
        className="gap-0 rounded-t-2xl px-3 pb-[max(0.75rem,env(safe-area-inset-bottom))]"
      >
        <SheetHeader>
          <SheetTitle>영역 선택</SheetTitle>
        </SheetHeader>
        <AreaOptions
          {...props}
          onSelect={(key) => {
            props.onSelect(key);
            setOpen(false);
          }}
        />
      </SheetContent>
    </Sheet>
  );
}
