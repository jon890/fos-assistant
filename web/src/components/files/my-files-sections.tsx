"use client";

import type { ComponentProps, Ref } from "react";
import { Button } from "@/components/ui/button";
import { MyFilesGroups } from "@/components/files/my-files-groups";
import {
  KindChoices,
  ListState,
  type FileKindChoice,
} from "@/components/files/my-files-parts";
import {
  PhotoGrid,
  RECENT_PHOTOS,
} from "@/components/files/my-files-photo-grid";
import {
  useEndSentinel,
  type MyFilesList,
} from "@/components/files/use-my-files";
import { toggle } from "@/lib/my-files-selection";

/** 사진과 파일 묶음이 함께 쓰는 고르기와 열기다. */
type GroupActions = Omit<
  ComponentProps<typeof MyFilesGroups>,
  "items" | "photos"
>;

/** 목록 끝이다. 화면에 들어오면 다음 쪽을 읽고, 읽지 못하면 알린다. */
function LoadMore({ list }: { list: MyFilesList }) {
  const sentinel = useEndSentinel(list.nextCursor, list.loadMore);
  return (
    <div ref={sentinel} className="flex flex-col items-center gap-2 py-2">
      {list.moreFailed ? (
        <p className="text-sm text-destructive">
          다음 파일을 불러오지 못했어요.
        </p>
      ) : null}
      <Button
        variant="outline"
        size="sm"
        loading={list.moreBusy}
        loadingText="불러오는 중…"
        onClick={() => void list.loadMore()}
      >
        더 보기
      </Button>
    </div>
  );
}

/**
 * 사진 묶음이다(스펙 ui-redesign REQ13). 한 화면에서는 최근 두 줄만 보이고 「모두 보기」 로 날짜별 격자(`all`)를 연다.
 * 두 줄만 보일 때는 그 두 줄을 채우지 못할 때만 다음 쪽을 읽는다. 큰 보기는 이 묶음이 읽은 사진 모두를 넘긴다.
 */
export function PhotosSection({
  list,
  all,
  filtered,
  groups,
  onShowAll,
}: {
  list: MyFilesList;
  all: boolean;
  filtered: boolean;
  groups: GroupActions;
  onShowAll(): void;
}) {
  const items = list.items ?? [];
  return (
    <section aria-label="사진" className="space-y-3">
      <div className="flex min-h-11 items-center justify-between gap-2">
        <h2 className="text-lg font-semibold">사진</h2>
        {!all && items.length > 0 ? (
          <Button variant="ghost" size="sm" onClick={onShowAll}>
            모두 보기
          </Button>
        ) : null}
      </div>
      <ListState
        failure={list.failure}
        items={list.items}
        filtered={filtered}
        photos
        onRetry={list.retry}
      />
      {all ? (
        <MyFilesGroups {...groups} items={items} photos />
      ) : items.length > 0 ? (
        <PhotoGrid
          recent
          items={items}
          selecting={groups.selecting}
          selected={groups.selected}
          onOpen={groups.onOpenPhoto}
          onToggle={(id) => {
            const change = toggle(groups.selected, id);
            groups.onSelected(change.selected, change.limited);
          }}
        />
      ) : null}
      {list.hasMore && (all || items.length < RECENT_PHOTOS) ? (
        <LoadMore list={list} />
      ) : null}
    </section>
  );
}

/** 파일 묶음이다. 종류 고르기는 여기에만 있다(스펙 ui-redesign REQ13). */
export function FilesSection({
  ref,
  list,
  kind,
  filtered,
  groups,
  onKind,
}: {
  ref: Ref<HTMLElement>;
  list: MyFilesList;
  kind: FileKindChoice;
  filtered: boolean;
  groups: GroupActions;
  onKind(value: FileKindChoice): void;
}) {
  return (
    <section ref={ref} aria-label="파일" className="space-y-3">
      <div className="flex min-h-11 flex-wrap items-center justify-between gap-x-2 gap-y-3">
        <h2 className="text-lg font-semibold">파일</h2>
        <KindChoices kind={kind} onKind={onKind} />
      </div>
      <ListState
        failure={list.failure}
        items={list.items}
        filtered={filtered}
        photos={false}
        onRetry={list.retry}
      />
      <MyFilesGroups {...groups} items={list.items ?? []} photos={false} />
      {list.hasMore ? <LoadMore list={list} /> : null}
    </section>
  );
}
