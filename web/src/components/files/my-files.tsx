"use client";

import { useEffect, useState, useSyncExternalStore } from "react";
import { useSearchParams } from "next/navigation";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import { describeFailure } from "@/components/error-message";
import { MyFilePreview } from "@/components/files/my-file-preview";
import { MyFileRow } from "@/components/files/my-file-row";
import {
  BulkDeleteDialog,
  ConversationFilter,
  DeleteFileDialog,
  FileFilters,
  GroupHeading,
  ListState,
  SelectionBar,
  UsageLine,
  ViewTabs,
  type FileTabKind,
} from "@/components/files/my-files-parts";
import { PhotoGrid } from "@/components/files/my-files-photo-grid";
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
import { useBackToClose } from "@/components/media/use-back-to-close";
import {
  bulkDeleteVaultItems,
  deleteVaultItem,
  VAULT_ERRORS,
  type VaultBulkDeleteResult,
  type VaultItem,
} from "@/lib/artifact-vault-api";
import {
  displayName,
  FILES_VIEW_STORAGE_KEY,
  groupByDate,
  parseFilesView,
  viewOfKind,
  type FilesView,
} from "@/lib/my-files";
import {
  afterBulkDelete,
  allSelected,
  clearGroup,
  selectGroup,
  toggle,
  type Selection,
} from "@/lib/my-files-selection";

/** 검색 칸의 입력이 이만큼 멎으면 다시 읽는다. */
const SEARCH_DELAY_MS = 300;

const LIMIT_NOTICE = "한 번에 100개까지 지울 수 있어요";

/** 이 기기에서 마지막으로 고른 탭이다. 저장소를 쓸 수 없으면 없는 것으로 본다. */
function storedView(): FilesView | null {
  try {
    return parseFilesView(window.localStorage.getItem(FILES_VIEW_STORAGE_KEY));
  } catch {
    return null;
  }
}

/** 기기 저장소의 탭은 이 화면이 적을 때만 바뀌므로 바뀜을 듣지 않는다. */
function noSubscription(): () => void {
  return () => {};
}

/**
 * 주소를 그 탭으로 바꾼다. 이력 칸을 늘리지 않는다. Next.js 가 바뀐 주소를 `useSearchParams` 에 맞춘다.
 * 큰 보기를 열며 곧바로 이력 칸을 넣으므로 라우터의 비동기 이동 대신 바로 바꾼다.
 */
function replaceView(view: FilesView) {
  window.history.replaceState(null, "", `/files?view=${view}`);
}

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
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [selecting, setSelecting] = useState(false);
  const [selected, setSelected] = useState<Selection>([]);
  const [selectNotice, setSelectNotice] = useState<string | null>(null);
  const [bulkConfirm, setBulkConfirm] = useState(false);
  const linkedId = Number(params.get("item"));
  const hasLink = Number.isInteger(linkedId) && linkedId > 0;
  const urlView = parseFilesView(params.get("view"));
  // 탭은 화면 상태가 갖고 주소는 따라간다. 고르는 중에 탭을 바꾼 뒤 뒤로 가기로 고르기 전의 이력 칸에 돌아가도 탭이 바뀌지 않는다.
  const [chosen, setView] = useState<FilesView | null>(urlView);
  // 탭이 주소에 없으면 이 기기의 마지막 탭, 없으면 사진 탭이다. 기기 저장소는 브라우저에서만 읽으므로 서버 그림에서는 정하지 않는다.
  const fallbackView = useSyncExternalStore(
    noSubscription,
    () => storedView() ?? "photos",
    () => null,
  );
  const view = chosen ?? (hasLink ? null : fallbackView);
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

  // 주소가 탭과 다르면 탭으로 다시 적는다.
  useEffect(() => {
    if (view !== null && !hasLink && urlView !== view) replaceView(view);
  }, [view, urlView, hasLink]);

  // 링크로 연 탭은 마지막 탭으로 적지 않는다(스펙 workspace DECISION42).
  useLinkedItem(
    hasLink ? linkedId : 0,
    (item) => {
      const target = viewOfKind(item.kind);
      setView(target);
      replaceView(target);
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
      const fallback = storedView() ?? "photos";
      setView(fallback);
      replaceView(fallback);
    },
  );
  const sentinel = useEndSentinel(list.nextCursor, list.loadMore);

  function chooseView(next: FilesView) {
    if (next === view) return;
    try {
      window.localStorage.setItem(FILES_VIEW_STORAGE_KEY, next);
    } catch {
      // 저장소를 쓸 수 없으면 다음에 사진 탭으로 연다.
    }
    clearSelection();
    setView(next);
    replaceView(next);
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
    try {
      const response = await deleteVaultItem(deleting.id);
      if (!response.ok && response.status !== 404) {
        setNotice(await describeFailure(response, VAULT_ERRORS));
        return;
      }
      if (preview?.id === deleting.id) setPreview(null);
      afterViewerDelete(deleting.id);
      await list.removed(deleting.id);
      setDeleting(null);
    } catch {
      setNotice("지우지 못했어요. 다시 시도해 주세요.");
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

  function pick(id: number) {
    const change = toggle(selected, id);
    setSelected(change.selected);
    setSelectNotice(change.limited ? LIMIT_NOTICE : null);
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
        {groupByDate(items, now).map(({ group, items: groupItems }) => {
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
                  setSelected(change.selected);
                  setSelectNotice(change.limited ? LIMIT_NOTICE : null);
                }}
                onClearAll={() => {
                  setSelected(clearGroup(selected, ids));
                  setSelectNotice(null);
                }}
              />
              {photos ? (
                <PhotoGrid
                  items={groupItems}
                  selecting={selecting}
                  selected={selected}
                  onOpen={(item) => setViewer({ id: item.id })}
                  onToggle={pick}
                />
              ) : (
                <ul className="space-y-2">
                  {groupItems.map((item) => (
                    <MyFileRow
                      key={item.id}
                      item={item}
                      now={now}
                      selected={preview?.id === item.id}
                      selecting={selecting}
                      picked={selected.includes(item.id)}
                      onToggle={() => pick(item.id)}
                      onOpen={(button) => {
                        setOpener(button);
                        setPreview(item);
                      }}
                      onConversation={(id, title) => {
                        clearSelection();
                        setConversation({ id, title });
                      }}
                      onDelete={() => setDeleting(item)}
                    />
                  ))}
                </ul>
              )}
            </section>
          );
        })}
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
          onCancel={() => setDeleting(null)}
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
