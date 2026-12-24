"use client";

import { ChevronDown } from "lucide-react";
import { isAgentMemory } from "@/lib/memory-source";
import type { Memory } from "./memory-list";

export type MemoryFilter = "ALL" | "USER" | "GROUP" | "AGENT";

export const MEMORY_FILTERS: {
  key: MemoryFilter;
  label: string;
  empty: string;
}[] = [
  { key: "ALL", label: "전체", empty: "아직 기억이 없어요." },
  {
    key: "USER",
    label: "나에 대해",
    empty: "아직 나에 대해 아는 기억이 없어요.",
  },
  {
    key: "GROUP",
    label: "그룹",
    empty: "아직 그룹이 함께 아는 기억이 없어요.",
  },
  {
    key: "AGENT",
    label: "에이전트가 남김",
    empty: "아직 에이전트가 남긴 기억이 없어요.",
  },
];

export function matchesFilter(memory: Memory, filter: MemoryFilter): boolean {
  if (filter === "USER" || filter === "GROUP") return memory.scope === filter;
  if (filter === "AGENT") return isAgentMemory(memory);
  return true;
}

/** 받아들인 기억을 범위나 남긴 쪽으로 거른다. */
export function MemoryFilterSelect({
  value,
  onChange,
}: {
  value: MemoryFilter;
  onChange(next: MemoryFilter): void;
}) {
  return (
    <div className="relative min-w-0 flex-[1_1_8.5rem]">
      <select
        aria-label="기억 거르기"
        className="focus-visible:control-focus h-11 w-full appearance-none truncate rounded-md border border-input bg-card pl-3 pr-8 text-base text-card-foreground md:text-sm"
        value={value}
        onChange={(event) => {
          const option = MEMORY_FILTERS.find(
            ({ key }) => key === event.target.value,
          );
          if (option) onChange(option.key);
        }}
      >
        {MEMORY_FILTERS.map(({ key, label }) => (
          <option key={key} value={key}>
            {label}
          </option>
        ))}
      </select>
      <ChevronDown
        aria-hidden
        className="pointer-events-none absolute right-3 top-1/2 size-4 -translate-y-1/2 text-muted-foreground"
      />
    </div>
  );
}
