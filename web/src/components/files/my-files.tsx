"use client";

import { useCallback, useEffect, useState } from "react";
import { useSearchParams } from "next/navigation";
import { ArrowLeft } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import { describeFailure } from "@/components/error-message";
import { MyFilePreview } from "@/components/files/my-file-preview";
import {
  AgentChoice,
  BulkDeleteDialog,
  ConversationFilter,
  DeleteFileDialog,
  FileSearch,
  FilesToolbar,
  ListState,
  SelectionBar,
  type FileKindChoice,
} from "@/components/files/my-files-parts";
import {
  FilesSection,
  PhotosSection,
} from "@/components/files/my-files-sections";
import {
  MyFilesViewer,
  resolveViewer,
  type ViewerTarget,
} from "@/components/files/my-files-viewer";
import {
  fetchSummary,
  useLinkedItem,
  useMyFiles,
} from "@/components/files/use-my-files";
import { useFilesView } from "@/components/files/use-files-view";
import {
  moveUnderLayer,
  returnUnderLayer,
  useBackToClose,
} from "@/components/media/use-back-to-close";
import {
  bulkDeleteVaultItems,
  deleteVaultItem,
  VAULT_ERRORS,
  type VaultAgent,
  type VaultBulkDeleteResult,
  type VaultItem,
  type VaultList,
  type VaultUsage,
} from "@/lib/artifact-vault-api";
import { displayName } from "@/lib/my-files";
import { afterBulkDelete, type Selection } from "@/lib/my-files-selection";

/** 검색 칸의 입력이 이만큼 멎으면 다시 읽는다. */
const SEARCH_DELAY_MS = 300;

const LIMIT_NOTICE = "한 번에 100개까지 지울 수 있어요";

/**
 * 「내 파일」 이다(스펙 workspace REQ9~REQ18, REQ22~REQ26, REQ29, ui-redesign REQ13). 최근 사진 두 줄을 위에, 파일을 그 아래에 둔다.
 *
 * <p>「모두 보기」 는 사진만 날짜별 격자로 연다. 사진을 누르면 큰 사진 보기가, 파일 줄을 누르면 미리보기가 열린다.
 * 용량 줄, 검색 칸, 에이전트 고르기, 대화 필터, 여러 개 고르기는 사진과 파일에 함께 적용하고 종류 고르기는 파일에만 적용한다.
 * 대화의 「내 파일에서 보기」 는 주소의 `item` 으로 파일 하나를 가리키고, 큰 보기나 미리보기를 연 채 연다.
 * 「선택」 으로 여러 개를 골라 한꺼번에 지운다.
 */
export function MyFiles() {
  const params = useSearchParams();
  const [now] = useState(() => new Date());
  const [text, setText] = useState("");
  const [q, setQ] = useState("");
  const [fileKind, setFileKind] = useState<FileKindChoice>("FILE");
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
  const [usage, setUsage] = useState<VaultUsage | null>(null);
  const [agents, setAgents] = useState<readonly VaultAgent[]>([]);
  const [agent, setAgent] = useState<string | null>(null);
  const onPage = useCallback((page: VaultList) => {
    setUsage(page);
    setAgents(page.agents);
    // 고른 에이전트의 파일을 모두 지웠으면 전체로 돌아간다.
    setAgent((chosen) =>
      page.agents.some(({ key }) => key === chosen) ? chosen : null,
    );
  }, []);
  const condition = { q, conversation: conversation?.id ?? null, agent };
  const photos = useMyFiles({ kind: "IMAGE", ...condition }, onPage);
  const files = useMyFiles({ kind: fileKind, ...condition }, onPage);
  const { photosOnly, linkedId, toolbar, fileSection } = useFilesView(
    params,
    photos.items !== null && files.items !== null,
  );
  const photoItems = photos.items ?? [];
  const canSelect =
    photoItems.length > 0 || (!photosOnly && (files.items ?? []).length > 0);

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

  // 연 뒤에는 주소에서 번호를 뺀다. 닫고 새로 고쳐도 다시 열리지 않는다.
  useLinkedItem(
    linkedId,
    (item) => {
      window.history.replaceState(null, "", "/files");
      if (item.kind === "IMAGE") {
        setLinked(item);
        setViewer({ id: item.id });
      } else {
        setOpener(null);
        setPreview(item);
      }
    },
    (message) => {
      setNotice(message);
      window.history.replaceState(null, "", "/files");
    },
  );

  /** 사진 전체를 연다. 보이는 것이 바뀌므로 고른 것을 비운다(스펙 workspace DECISION40). 고르기는 이어진다. */
  function showAllPhotos() {
    clearSelection();
    moveUnderLayer("/files?view=photos");
  }

  /** 한 화면으로 돌아간다. 뒤로 가기와 같아서 고르기도 끝난다. */
  function showBoth() {
    clearSelection();
    returnUnderLayer("/files");
  }

  /** 큰 보기에서 지운 뒤 다음 사진, 마지막이었으면 앞 사진, 남은 사진이 없으면 닫는다(스펙 workspace DECISION41). */
  function afterViewerDelete(id: number) {
    if (viewer === null) return;
    const shown = resolveViewer(viewer, photoItems, linked);
    const { index, single } = shown;
    if (shown.photos[index]?.id !== id) return;
    const remaining = shown.photos.length - 1;
    if (single || (remaining === 0 && !photos.hasMore)) {
      closeViewer();
      return;
    }
    setViewer({ index });
    if (index >= remaining && photos.hasMore) void photos.loadMore();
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
      photos.drop([deleting.id]);
      files.drop([deleting.id]);
      const next = await fetchSummary();
      if (next) onPage(next);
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
      photos.drop(result.deleted);
      files.drop(result.deleted);
      setUsage(result);
      if (agents.length > 0) {
        const next = await fetchSummary();
        if (next) onPage(next);
      }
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

  const groups = {
    now,
    selecting,
    selected,
    previewId: preview?.id ?? null,
    onSelected(next: Selection, limited: boolean) {
      setSelected(next);
      setSelectNotice(limited ? LIMIT_NOTICE : null);
    },
    onOpenPhoto: (item: VaultItem) => setViewer({ id: item.id }),
    onOpenRow(item: VaultItem, button: HTMLElement) {
      setOpener(button);
      setPreview(item);
    },
    onConversation(id: string, title: string) {
      clearSelection();
      setConversation({ id, title });
    },
    onDelete: setDeleting,
  };
  const filtered = q !== "" || conversation !== null || agent !== null;
  // 한 화면의 두 목록이 모두 읽는 중이거나 모두 읽지 못했으면 같은 뼈대나 안내를 두 번 보이지 않는다.
  const sameState =
    !photosOnly &&
    ((photos.items === null && files.items === null) ||
      (photos.failure !== null && files.failure !== null));
  return (
    <div className="flex min-w-0 gap-4" data-testid="my-files">
      <div className="min-w-0 flex-1 space-y-3">
        {/* 사진 전체와 한 화면을 오갈 때 이 줄이 가려 있으면 여기로 올라온다. */}
        <div ref={toolbar} className="space-y-3">
          {photosOnly ? (
            <Button variant="ghost" size="sm" onClick={showBoth}>
              <ArrowLeft aria-hidden />
              사진과 파일
            </Button>
          ) : null}
          <FilesToolbar
            usage={usage}
            selecting={selecting}
            canSelect={canSelect}
            onSelecting={(next) => {
              if (next) setSelecting(true);
              else endSelecting();
            }}
          />
        </div>
        <div className="flex flex-col gap-3 sm:flex-row">
          <FileSearch text={text} onText={setText} />
          <AgentChoice
            agents={agents}
            agent={agent}
            onAgent={(next) => {
              clearSelection();
              setAgent(next);
            }}
          />
        </div>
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
        {sameState ? (
          <ListState
            failure={photos.failure}
            items={null}
            filtered={filtered}
            photos={false}
            onRetry={() => {
              photos.retry();
              files.retry();
            }}
          />
        ) : (
          <>
            <PhotosSection
              list={photos}
              all={photosOnly}
              filtered={filtered}
              groups={groups}
              onShowAll={showAllPhotos}
            />
            {photosOnly ? null : (
              <FilesSection
                ref={fileSection}
                list={files}
                kind={fileKind}
                filtered={filtered || fileKind !== "FILE"}
                groups={groups}
                onKind={(next) => {
                  if (next !== fileKind) clearSelection();
                  setFileKind(next);
                }}
              />
            )}
          </>
        )}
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
          items={photoItems}
          linked={linked}
          hasMore={photos.hasMore}
          now={now}
          onTarget={setViewer}
          onLoadMore={() => void photos.loadMore()}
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
