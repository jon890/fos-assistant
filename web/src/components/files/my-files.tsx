"use client";

import { useEffect, useState } from "react";
import { useSearchParams } from "next/navigation";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import { describeFailure } from "@/components/error-message";
import { MyFilePreview } from "@/components/files/my-file-preview";
import {
  BulkDeleteDialog,
  ConversationFilter,
  DeleteFileDialog,
  FileFilters,
  ListState,
  SelectionBar,
  UsageLine,
  ViewTabs,
  type FileTabKind,
} from "@/components/files/my-files-parts";
import { MyFilesGroups } from "@/components/files/my-files-groups";
import {
  MyFilesViewer,
  resolveViewer,
  type ViewerTarget,
} from "@/components/files/my-files-viewer";
import {
  useEndSentinel,
  useLinkedItem,
  useMyFiles,
} from "@/components/files/use-my-files";
import { storedView, useFilesView } from "@/components/files/use-files-view";
import { useBackToClose } from "@/components/media/use-back-to-close";
import {
  bulkDeleteVaultItems,
  deleteVaultItem,
  VAULT_ERRORS,
  type VaultBulkDeleteResult,
  type VaultItem,
} from "@/lib/artifact-vault-api";
import { displayName, viewOfKind, type FilesView } from "@/lib/my-files";
import { afterBulkDelete, type Selection } from "@/lib/my-files-selection";

/** 검색 칸의 입력이 이만큼 멎으면 다시 읽는다. */
const SEARCH_DELAY_MS = 300;

const LIMIT_NOTICE = "한 번에 100개까지 지울 수 있어요";

/**
 * 「내 파일」 이다(스펙 workspace REQ9~REQ18, REQ22~REQ26). 위의 「사진」 과 「파일」 탭으로 나뉜다.
 *
 * <p>사진 탭은 날짜 구분 아래 정사각 격자이고 누르면 큰 사진 보기가 열린다. 파일 탭은 줄 목록이고 누르면 미리보기가 열린다.
 * 용량 줄, 검색 칸, 대화 필터는 두 탭이 함께 쓴다. 처음 탭은 이 기기에서 마지막으로 고른 탭이고, 없으면 사진 탭이다.
 * 대화의 「내 파일에서 보기」 는 주소의 `item` 으로 파일 하나를 가리키고, 그 종류의 탭에서 큰 보기나 미리보기를 연 채 연다.
 * 「선택」 으로 여러 개를 골라 한꺼번에 지운다.
 */
export function MyFiles() {
  const params = useSearchParams();
  const [now] = useState(() => new Date());
  const [text, setText] = useState("");
  const [q, setQ] = useState("");
  const [fileKind, setFileKind] = useState<FileTabKind>("FILE");
  const [conversation, setConversation] = useState<{
    id: string;
    title: string;
  } | null>(null);
  const [preview, setPreview] = useState<VaultItem | null>(null);
  // 미리보기를 연 줄의 단추다. Safari 는 눌러도 단추에 포커스를 주지 않아 activeElement 로 알 수 없다.
  const [opener, setOpener] = useState<HTMLElement | null>(null);
  const [viewer, setViewer] = useState<ViewerTarget | null>(null);
  const [linked, setLinked] = useState<VaultItem | null>(null);
  const [deleting, setDeleting] = useState<VaultItem | null>(null);
  const [deleteError, setDeleteError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [selecting, setSelecting] = useState(false);
  const [selected, setSelected] = useState<Selection>([]);
  const [selectNotice, setSelectNotice] = useState<string | null>(null);
  const [bulkConfirm, setBulkConfirm] = useState(false);
  const { view, linkedId, show, choose } = useFilesView(params);
  const list = useMyFiles({
    enabled: view !== null,
    kind: view === "photos" ? "IMAGE" : fileKind,
    q,
    conversation: conversation?.id ?? null,
  });
  const items = list.items ?? [];

  const closeViewer = useBackToClose(viewer !== null, () => {
    setViewer(null);
    setLinked(null);
  });
  const endSelecting = useBackToClose(selecting, () => {
    setSelecting(false);
    setSelected([]);
    setSelectNotice(null);
  });

  function clearSelection() {
    setSelected([]);
    setSelectNotice(null);
  }

  useEffect(() => {
    const next = text.trim();
    if (next === q) return;
    const timer = setTimeout(() => {
      // 목록에 쓰는 낱말이 바뀔 때만 고른 것을 비운다(스펙 workspace DECISION40).
      setSelected([]);
      setSelectNotice(null);
      setQ(next);
    }, SEARCH_DELAY_MS);
    return () => clearTimeout(timer);
  }, [text, q]);

  // 링크로 연 탭은 마지막 탭으로 적지 않는다(스펙 workspace DECISION42).
  useLinkedItem(
    linkedId,
    (item) => {
      const target = viewOfKind(item.kind);
      show(target);
      if (target === "photos") {
        setLinked(item);
        setViewer({ id: item.id });
      } else {
        setOpener(null);
        setPreview(item);
      }
    },
    (message) => {
      setNotice(message);
      show(storedView() ?? "photos");
    },
  );
  const sentinel = useEndSentinel(list.nextCursor, list.loadMore);

  function chooseView(next: FilesView) {
    if (next === view) return;
    clearSelection();
    choose(next);
  }

  /** 큰 보기에서 지운 뒤 다음 사진, 마지막이었으면 앞 사진, 남은 사진이 없으면 닫는다(스펙 workspace DECISION41). */
  function afterViewerDelete(id: number) {
    if (viewer === null) return;
    const { photos, index, single } = resolveViewer(viewer, items, linked);
    if (photos[index]?.id !== id) return;
    const remaining = photos.length - 1;
    if (single || (remaining === 0 && !list.hasMore)) {
      closeViewer();
      return;
    }
    setViewer({ index });
    if (index >= remaining && list.hasMore) void list.loadMore();
  }

  async function confirmDelete() {
    if (deleting === null) return;
    setBusy(true);
    setDeleteError(null);
    try {
      const response = await deleteVaultItem(deleting.id);
      if (!response.ok && response.status !== 404) {
        setDeleteError(await describeFailure(response, VAULT_ERRORS));
        return;
      }
      if (preview?.id === deleting.id) setPreview(null);
      afterViewerDelete(deleting.id);
      await list.removed(deleting.id);
      setDeleting(null);
    } catch {
      setDeleteError("지우지 못했어요. 다시 시도해 주세요.");
    } finally {
      setBusy(false);
    }
  }

  async function confirmBulkDelete() {
    setBusy(true);
    try {
      const response = await bulkDeleteVaultItems([...selected]);
      if (!response.ok) {
        setSelectNotice("지우지 못했어요. 다시 지워 주세요");
        return;
      }
      const result = (await response.json()) as VaultBulkDeleteResult;
      list.removedMany(result.deleted, result);
      const left = afterBulkDelete(selected, result.deleted);
      setSelected(left);
      if (result.failed.length > 0)
        setSelectNotice(
          `${result.failed.length}개는 지우지 못했어요. 다시 지워 주세요`,
        );
      else endSelecting();
    } catch {
      setSelectNotice("지우지 못했어요. 다시 지워 주세요");
    } finally {
      setBusy(false);
      setBulkConfirm(false);
    }
  }

  const photos = view === "photos";
  const filtered =
    q !== "" || conversation !== null || (!photos && fileKind !== "FILE");
  return (
    <div className="flex min-w-0 gap-4" data-testid="my-files">
      <div className="min-w-0 flex-1 space-y-3">
        <ViewTabs
          view={view}
          selecting={selecting}
          canSelect={items.length > 0}
          onView={chooseView}
          onSelecting={(next) => {
            if (next) setSelecting(true);
            else endSelecting();
          }}
        />
        {list.usage ? <UsageLine usage={list.usage} /> : null}
        <FileFilters
          text={text}
          kind={photos ? null : fileKind}
          onText={setText}
          onKind={(next) => {
            if (next !== fileKind) clearSelection();
            setFileKind(next);
          }}
        />
        {conversation ? (
          <ConversationFilter
            id={conversation.id}
            title={conversation.title}
            onClear={() => {
              clearSelection();
              setConversation(null);
            }}
          />
        ) : null}
        {notice ? (
          <Notice variant="error" role="alert">
            {notice}
          </Notice>
        ) : null}
        <ListState
          failure={list.failure}
          items={view === null ? null : list.items}
          filtered={filtered}
          photos={photos}
          onRetry={list.retry}
        />
        <MyFilesGroups
          items={items}
          now={now}
          photos={photos}
          selecting={selecting}
          selected={selected}
          previewId={preview?.id ?? null}
          onSelected={(next, limited) => {
            setSelected(next);
            setSelectNotice(limited ? LIMIT_NOTICE : null);
          }}
          onOpenPhoto={(item) => setViewer({ id: item.id })}
          onOpenRow={(item, button) => {
            setOpener(button);
            setPreview(item);
          }}
          onConversation={(id, title) => {
            clearSelection();
            setConversation({ id, title });
          }}
          onDelete={setDeleting}
        />
        {list.hasMore ? (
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
        ) : null}
        {selecting ? (
          <SelectionBar
            count={selected.length}
            message={selectNotice}
            onDelete={() => setBulkConfirm(true)}
          />
        ) : null}
      </div>
      {preview ? (
        <MyFilePreview
          key={preview.id}
          item={preview}
          opener={opener}
          onClose={() => setPreview(null)}
          onDelete={() => setDeleting(preview)}
        />
      ) : null}
      {viewer ? (
        <MyFilesViewer
          target={viewer}
          items={items}
          linked={linked}
          hasMore={list.hasMore}
          now={now}
          onTarget={setViewer}
          onLoadMore={() => void list.loadMore()}
          onDelete={setDeleting}
          onClose={closeViewer}
        />
      ) : null}
      {deleting ? (
        <DeleteFileDialog
          name={displayName(deleting.path, deleting.title)}
          busy={busy}
          error={deleteError}
          onCancel={() => {
            setDeleting(null);
            setDeleteError(null);
          }}
          onConfirm={() => void confirmDelete()}
        />
      ) : null}
      {bulkConfirm ? (
        <BulkDeleteDialog
          count={selected.length}
          busy={busy}
          onCancel={() => setBulkConfirm(false)}
          onConfirm={() => void confirmBulkDelete()}
        />
      ) : null}
    </div>
  );
}
