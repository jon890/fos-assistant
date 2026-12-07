import { useEffect, useState } from "react";
import type { MemoryFilter } from "./memory-filter";

/** 주소가 바뀌면 그 줄을 펼치고 스크롤한다. 거르기는 「전체」 로 돌려 줄이 보이게 한다. 목록에 없는 번호면 참을 돌려준다. */
export function useMemoryFocus(
  id: number | undefined,
  found: boolean,
  actions: {
    setOpenId(id: number): void;
    setFilter(filter: MemoryFilter): void;
  },
): boolean {
  const [seen, setSeen] = useState<number>();
  if (id !== seen) {
    setSeen(id);
    if (id !== undefined && found) {
      actions.setOpenId(id);
      actions.setFilter("ALL");
    }
  }
  useEffect(() => {
    if (id !== undefined && found) {
      document
        .getElementById(`memory-${id}`)
        ?.scrollIntoView({ block: "center" });
    }
  }, [id, found]);
  return id !== undefined && !found;
}
