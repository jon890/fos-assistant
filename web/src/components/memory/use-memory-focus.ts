import { useEffect, useState } from "react";
import type { MemoryFilter } from "./memory-filter";
import type { MemoryTab } from "./memory-tabs";

/** 주소가 바뀌면 해당 탭의 줄을 펼치고 스크롤한다. */
export function useMemoryFocus(
  id: number | undefined,
  target: MemoryTab | undefined,
  actions: {
    setOpenId(id: number): void;
    setOpenDocumentId(id: number): void;
    setTab(tab: MemoryTab): void;
    setFilter(filter: MemoryFilter): void;
  },
): boolean {
  const [seen, setSeen] = useState<number>();
  if (id !== seen) {
    setSeen(id);
    if (id !== undefined && target === "document") {
      actions.setOpenDocumentId(id);
      actions.setTab("document");
    } else if (id !== undefined && target === "memory") {
      actions.setOpenId(id);
      actions.setTab("memory");
      actions.setFilter("ALL");
    }
  }
  useEffect(() => {
    if (id !== undefined && target) {
      document
        .getElementById(`memory-${id}`)
        ?.scrollIntoView({ block: "center" });
    }
  }, [id, target]);
  return id !== undefined && target === undefined;
}
