"use client";

import { useRouter } from "next/navigation";
import { Trash2 } from "lucide-react";
import { Button } from "@/components/ui/button";
import { PhotoViewer, type ViewerPhoto } from "@/components/media/photo-viewer";
import { downloadUrl } from "@/components/files/my-file-preview";
import { vaultContentUrl, type VaultItem } from "@/lib/artifact-vault-api";
import { conversationPlace, displayName, shortDate } from "@/lib/my-files";
import { formatSize } from "@/lib/workspace-file";

/**
 * 큰 보기가 가리키는 사진이다. `id` 는 그 사진이고, `index` 는 읽은 목록의 그 자리다.
 * `index` 는 다음 쪽을 읽는 동안 쓴다. 그 자리가 아직 없으면 읽은 목록의 마지막 사진을 보이다가, 쪽이 오면 그 자리로 간다.
 */
export type ViewerTarget = { id: number } | { index: number };

/** 큰 보기에 보일 사진들과 지금 자리를 정한다. 링크로 연 사진이 읽은 목록에 없으면 그 한 장만이다(설계 DECISION17). */
export function resolveViewer(
  target: ViewerTarget,
  items: VaultItem[],
  linked: VaultItem | null,
): { photos: VaultItem[]; index: number; single: boolean } {
  if ("index" in target) {
    if (items.length === 0) return { photos: [], index: 0, single: false };
    return {
      photos: items,
      index: Math.min(target.index, items.length - 1),
      single: false,
    };
  }
  const index = items.findIndex((item) => item.id === target.id);
  if (index >= 0) return { photos: items, index, single: false };
  if (linked?.id === target.id)
    return { photos: [linked], index: 0, single: true };
  return { photos: [], index: 0, single: false };
}

/**
 * 「내 파일」 사진 탭의 큰 사진 보기다(스펙 workspace REQ24). 제목 아래에 나온 대화, 날짜, 크기를 보이고 지우기 단추를 둔다.
 * 나온 대화를 열 수 없는 사진은 글자만 보인다. 대화 열기는 큰 보기가 넣은 이력 칸을 `router.replace` 로 덮는다.
 */
export function MyFilesViewer({
  target,
  items,
  linked,
  hasMore,
  now,
  onTarget,
  onLoadMore,
  onDelete,
  onClose,
}: {
  target: ViewerTarget;
  items: VaultItem[];
  linked: VaultItem | null;
  hasMore: boolean;
  now: Date;
  onTarget(target: ViewerTarget): void;
  onLoadMore(): void;
  onDelete(item: VaultItem): void;
  onClose(): void;
}) {
  const router = useRouter();
  const { photos, index, single } = resolveViewer(target, items, linked);
  const current = photos[index];
  if (!current) return null;
  const viewerPhotos: ViewerPhoto[] = photos.map((item) => ({
    key: String(item.id),
    src: vaultContentUrl(item.id),
    title: displayName(item.path, item.title),
    downloadHref: downloadUrl(item),
  }));
  const conversationId = current.conversationId ?? null;
  const conversationTitle = current.conversationTitle ?? null;
  viewerPhotos[index] = {
    ...viewerPhotos[index],
    info: (
      <>
        {conversationId && conversationTitle !== null ? (
          <button
            type="button"
            data-testid="photo-viewer-conversation"
            onClick={() => router.replace(`/chat/${conversationId}`)}
            className="max-w-48 truncate underline underline-offset-4"
            title={`${conversationTitle} 대화 열기`}
          >
            {conversationTitle}
          </button>
        ) : (
          <span data-testid="photo-viewer-conversation">
            {conversationPlace(current)}
          </span>
        )}
        <span>
          {shortDate(current.vaultedAt, now)} · {formatSize(current.byteSize)}
        </span>
      </>
    ),
  };
  return (
    <PhotoViewer
      photos={viewerPhotos}
      index={index}
      onIndexChange={(next) => onTarget({ id: photos[next].id })}
      hasMore={!single && hasMore}
      onReachEnd={() => {
        onTarget({ index: photos.length });
        onLoadMore();
      }}
      actions={
        <Button
          variant="ghost"
          size="icon-sm"
          aria-label="지우기"
          title="지우기"
          onClick={() => onDelete(current)}
        >
          <Trash2 aria-hidden />
        </Button>
      }
      onClose={onClose}
    />
  );
}
