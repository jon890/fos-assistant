import { useEffect, useState } from "react";

/** 주소가 바뀌면 그 줄을 펼치고 스크롤한다. 목록의 조건을 풀어 줄이 보이게 한다. 목록에 없는 번호면 참을 돌려준다. */
export function useMemoryFocus(
  id: number | undefined,
  found: boolean,
  actions: {
    open(id: number): void;
  },
): boolean {
  const [seen, setSeen] = useState<number>();
  if (id !== seen) {
    setSeen(id);
    if (id !== undefined && found) {
      actions.open(id);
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
