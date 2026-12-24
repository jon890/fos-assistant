import type { ReactNode } from "react";
import { Search } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import {
  MemoryAreaSheet,
  MemoryAreaSidebar,
  type MemoryArea,
} from "./memory-areas";
import {
  MEMORY_FILTERS,
  MemoryFilterSelect,
  type MemoryFilter,
} from "./memory-filter";
import { MemoryIllustration } from "./memory-illustration";

export function MemoryResults({
  picker,
  areaName,
  query,
  onQueryChange,
  filter,
  onFilterChange,
  activeRows,
  archivedRows,
  openedMerge,
}: {
  picker: {
    areas: MemoryArea[];
    selected: string;
    onSelect(key: string): void;
  };
  areaName: string;
  query: string;
  onQueryChange(query: string): void;
  filter: MemoryFilter;
  onFilterChange(filter: MemoryFilter): void;
  activeRows: ReactNode[];
  archivedRows: ReactNode[];
  openedMerge: boolean;
}) {
  const area = picker.selected;
  const needle = query.trim();
  const current = MEMORY_FILTERS.find((option) => option.key === filter)!;
  return (
    <div className="@container">
      <div className="grid items-start gap-7 @min-[761px]:grid-cols-[11.5rem_minmax(0,1fr)]">
        <MemoryAreaSidebar {...picker} />
        <div className="min-w-0">
          <section aria-labelledby="memory-accepted-heading">
            <div className="mb-5 flex flex-wrap gap-2 @min-[761px]:grid @min-[761px]:grid-cols-[minmax(0,1fr)_10rem]">
              <label className="relative w-full min-w-0">
                <span className="sr-only">제목이나 본문 검색</span>
                <Search
                  aria-hidden
                  className="pointer-events-none absolute left-3 top-1/2 size-4 -translate-y-1/2 text-muted-foreground"
                />
                <Input
                  type="search"
                  value={query}
                  onChange={(event) => onQueryChange(event.target.value)}
                  placeholder="제목이나 본문 검색"
                  className="h-11 bg-card pl-9"
                />
              </label>
              <MemoryAreaSheet {...picker} label={areaName} />
              <MemoryFilterSelect value={filter} onChange={onFilterChange} />
            </div>
            {openedMerge ? (
              <Notice variant="success" role="status" className="mb-3">
                모든 영역에서 합친 문서를 열었어요.
              </Notice>
            ) : null}
            <div className="mb-3 flex flex-wrap items-baseline gap-x-2">
              <h2
                id="memory-accepted-heading"
                className="min-w-0 text-lg font-semibold break-words"
              >
                {needle ? "검색 결과" : area ? areaName : "알고 있는 것"}
              </h2>
              <span
                aria-live="polite"
                className="shrink-0 text-sm text-muted-foreground tabular-nums"
              >
                {activeRows.length}개
              </span>
              <span className="ml-auto shrink-0 text-xs text-muted-foreground">
                최근 수정순
              </span>
            </div>
            {activeRows.length > 0 ? (
              <ul
                className="overflow-hidden rounded-xl border border-border bg-card text-card-foreground shadow-card"
                aria-label="기억 목록"
              >
                {activeRows}
              </ul>
            ) : (
              <div className="flex flex-col items-center rounded-xl border border-border bg-card px-4 py-9 text-center text-card-foreground">
                <MemoryIllustration className="mb-2 w-24" />
                <p className="font-semibold">
                  {needle
                    ? "검색 결과가 없어요."
                    : area
                      ? `${areaName} 영역에 표시할 기억이 없어요.`
                      : current.empty}
                </p>
                {needle || filter !== "ALL" || area ? (
                  <>
                    <p className="mt-1 text-sm text-muted-foreground">
                      {needle
                        ? "다른 단어로 찾거나 검색어를 지워 보세요."
                        : filter !== "ALL"
                          ? `"${current.label}" 조건을 풀면 다른 기억도 볼 수 있어요.`
                          : "다른 영역을 선택해 보세요."}
                    </p>
                    <Button
                      type="button"
                      size="sm"
                      variant="outline"
                      className="mt-4"
                      onClick={() => {
                        if (needle) onQueryChange("");
                        else if (filter !== "ALL") onFilterChange("ALL");
                        else picker.onSelect("");
                      }}
                    >
                      {needle
                        ? "검색어 지우기"
                        : filter !== "ALL"
                          ? "전체로 보기"
                          : "모든 영역 보기"}
                    </Button>
                  </>
                ) : null}
              </div>
            )}
          </section>
          {archivedRows.length > 0 ? (
            <section className="mt-8" aria-labelledby="memory-archived-heading">
              <h2
                id="memory-archived-heading"
                className="mb-1 text-lg font-semibold"
              >
                보관한 것
              </h2>
              <p className="mb-3 text-sm text-muted-foreground">
                답을 만들 때 넣지 않아요. 되살리면 다시 넣어요.
              </p>
              <ul
                className="overflow-hidden rounded-xl border border-border bg-card text-card-foreground"
                aria-label="보관한 목록"
              >
                {archivedRows}
              </ul>
            </section>
          ) : null}
        </div>
      </div>
    </div>
  );
}
