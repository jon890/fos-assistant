"use client";

import { MyFileRow } from "@/components/files/my-file-row";
import { GroupHeading } from "@/components/files/my-files-parts";
import { PhotoGrid } from "@/components/files/my-files-photo-grid";
import type { VaultItem } from "@/lib/artifact-vault-api";
import { groupByDate } from "@/lib/my-files";
import {
  allSelected,
  clearGroup,
  selectGroup,
  toggle,
  type Selection,
} from "@/lib/my-files-selection";

/**
 * 「내 파일」 의 날짜 구분 목록이다(스펙 workspace REQ10, REQ23, REQ25). 사진 탭은 격자, 파일 탭은 줄이다.
 * 고르는 동안 구분 머리마다 「모두 고르기」 나 「모두 풀기」 를 보이고, 사진과 줄을 누르면 열지 않고 고르거나 푼다.
 */
export function MyFilesGroups({
  items,
  now,
  photos,
  selecting,
  selected,
  previewId,
  onSelected,
  onOpenPhoto,
  onOpenRow,
  onConversation,
  onDelete,
}: {
  items: VaultItem[];
  now: Date;
  photos: boolean;
  selecting: boolean;
  selected: Selection;
  previewId: number | null;
  /** 고른 것이 바뀌었다. `limited` 면 100개 상한에 닿아 다 고르지 못했다 */
  onSelected(next: Selection, limited: boolean): void;
  onOpenPhoto(item: VaultItem): void;
  onOpenRow(item: VaultItem, opener: HTMLElement): void;
  onConversation(id: string, title: string): void;
  onDelete(item: VaultItem): void;
}) {
  function pick(id: number) {
    const change = toggle(selected, id);
    onSelected(change.selected, change.limited);
  }
  return groupByDate(items, now).map(({ group, items: groupItems }) => {
    const ids = groupItems.map((item) => item.id);
    return (
      <section
        key={group.key}
        aria-label={group.label}
        data-testid="my-files-group"
      >
        <GroupHeading
          label={group.label}
          selecting={selecting}
          allPicked={allSelected(selected, ids)}
          onSelectAll={() => {
            const change = selectGroup(selected, ids);
            onSelected(change.selected, change.limited);
          }}
          onClearAll={() => onSelected(clearGroup(selected, ids), false)}
        />
        {photos ? (
          <PhotoGrid
            items={groupItems}
            selecting={selecting}
            selected={selected}
            onOpen={onOpenPhoto}
            onToggle={pick}
          />
        ) : (
          <ul className="space-y-2">
            {groupItems.map((item) => (
              <MyFileRow
                key={item.id}
                item={item}
                now={now}
                selected={previewId === item.id}
                selecting={selecting}
                picked={selected.includes(item.id)}
                onToggle={() => pick(item.id)}
                onOpen={(button) => onOpenRow(item, button)}
                onConversation={onConversation}
                onDelete={() => onDelete(item)}
              />
            ))}
          </ul>
        )}
      </section>
    );
  });
}
