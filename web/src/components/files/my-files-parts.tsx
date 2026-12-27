"use client";

import Link from "next/link";
import { X } from "lucide-react";
import {
  AlertDialog,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import { EmptyState } from "@/components/ui/empty-state";
import { ListSkeleton, LoadFailure } from "@/components/ui/page-state";
import { Input } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import type { VaultItem, VaultKind, VaultList } from "@/lib/artifact-vault-api";
import { withParticle } from "@/lib/korean-particle";
import { KIND_LABELS, roundSize, type FilesView } from "@/lib/my-files";

/** 파일 탭 안의 종류다. */
export type FileTabKind = Extract<VaultKind, "FILE" | "DOCUMENT" | "TABLE">;

const VIEW_TABS: { value: FilesView; label: string }[] = [
  { value: "photos", label: "사진" },
  { value: "files", label: "파일" },
];
import { formatSize } from "@/lib/workspace-file";

/** 파일 탭의 종류 고르기다. 「그림」 은 사진 탭이 대신한다(스펙 workspace DECISION34). */
const KIND_CHOICES: { value: FileTabKind; label: string }[] = [
  { value: "FILE", label: "전체" },
  { value: "DOCUMENT", label: KIND_LABELS.DOCUMENT },
  { value: "TABLE", label: KIND_LABELS.TABLE },
];

/** 쓴 용량과 전체 용량 한 줄이다. 가득 차면 새 파일이 들어오지 않는다는 안내를 붙인다(스펙 workspace REQ17). */
export function UsageLine({
  usage,
}: {
  usage: Omit<VaultList, "items" | "nextCursor">;
}) {
  return (
    <div className="space-y-2">
      <p data-testid="my-files-usage" className="text-sm text-muted-foreground">
        {formatSize(usage.usedBytes)} /{" "}
        {roundSize(formatSize(usage.quotaBytes))} 사용
      </p>
      {usage.full ? (
        <Notice variant="error" role="alert" data-testid="my-files-full">
          내 파일 용량이 가득 찼어요. 새 파일이 들어오지 않으니 안 쓰는 파일을
          지워 비워 주세요.
        </Notice>
      ) : null}
    </div>
  );
}

/**
 * 「사진」 과 「파일」 탭과 오른쪽의 「선택」 단추다(스펙 workspace REQ22, REQ25). 고르는 동안 「선택」 은 「취소」 로 바뀐다.
 * 탭을 정하기 전에도 같은 자리를 차지해 목록이 밀리지 않게 한다. 글자를 키워 한 줄에 들지 않을 때만 단추가 다음 줄로 내려간다.
 */
export function ViewTabs({
  view,
  selecting,
  canSelect,
  onView,
  onSelecting,
}: {
  view: FilesView | null;
  selecting: boolean;
  canSelect: boolean;
  onView(value: FilesView): void;
  onSelecting(value: boolean): void;
}) {
  return (
    <div className="flex flex-wrap items-center justify-end gap-x-2 gap-y-3 border-b border-border">
      <div
        role="tablist"
        aria-label="내 파일 보기"
        className="flex flex-auto gap-1"
      >
        {VIEW_TABS.map((tab) => (
          <button
            key={tab.value}
            type="button"
            role="tab"
            aria-selected={view === tab.value}
            onClick={() => onView(tab.value)}
            className={`-mb-px min-h-11 border-b-2 px-3 py-2 text-sm font-medium ${view === tab.value ? "border-primary text-foreground" : "border-transparent text-muted-foreground"}`}
          >
            {tab.label}
          </button>
        ))}
      </div>
      <Button
        variant="ghost"
        size="sm"
        disabled={!selecting && !canSelect}
        onClick={() => onSelecting(!selecting)}
      >
        {selecting ? "취소" : "선택"}
      </Button>
    </div>
  );
}

/** 목록 위의 검색 칸과 파일 탭의 종류 고르기다. 휴대폰 폭에서도 목록 위에 둔다(스펙 workspace REQ11, REQ12, REQ18, REQ22). */
export function FileFilters({
  text,
  kind,
  onText,
  onKind,
}: {
  text: string;
  /** 파일 탭의 종류다. 사진 탭이면 null 이고 종류 고르기를 그리지 않는다 */
  kind: FileTabKind | null;
  onText(value: string): void;
  onKind(value: FileTabKind): void;
}) {
  return (
    <div className="flex flex-wrap items-center gap-x-2 gap-y-3">
      <Input
        type="search"
        value={text}
        onChange={(event) => onText(event.target.value)}
        placeholder="제목, 설명, 파일 이름, 대화 제목으로 찾기"
        aria-label="내 파일 찾기"
        maxLength={100}
        className="min-w-[min(100%,12rem)] flex-1 sm:max-w-sm"
      />
      {kind !== null ? (
        <div
          role="group"
          aria-label="종류"
          className="flex max-w-full shrink-0 flex-wrap gap-x-1 gap-y-3"
        >
          {KIND_CHOICES.map((choice) => (
            <Button
              key={choice.label}
              variant={kind === choice.value ? "default" : "outline"}
              size="sm"
              aria-pressed={kind === choice.value}
              onClick={() => onKind(choice.value)}
            >
              {choice.label}
            </Button>
          ))}
        </div>
      ) : null}
    </div>
  );
}

/** 대화 필터 표시다. 「대화 열기」 로 그 대화로 가고 ✕ 로 필터를 푼다(스펙 workspace REQ13). */
export function ConversationFilter({
  id,
  title,
  onClear,
}: {
  id: string;
  title: string;
  onClear(): void;
}) {
  return (
    <div
      data-testid="my-files-conversation-filter"
      className="flex min-w-0 flex-wrap items-center gap-x-2 gap-y-3 rounded-md border border-border bg-muted px-3 py-2 text-sm"
    >
      <span className="min-w-0 flex-1 truncate">
        「{title}」 에서 나온 파일
      </span>
      <Link
        href={`/chat/${id}`}
        prefetch={false}
        className="touch-area shrink-0 underline underline-offset-4"
      >
        대화 열기
      </Link>
      <Button
        variant="ghost"
        size="icon-sm"
        aria-label="모든 대화의 파일 보기"
        onClick={onClear}
      >
        <X aria-hidden />
      </Button>
    </div>
  );
}

/** 파일 하나를 지우는 확인 창이다. 지우는 동안에는 닫히지 않고, 지우지 못한 까닭은 창 안에 보인다(스펙 workspace REQ15). */
export function DeleteFileDialog({
  name,
  busy,
  error,
  onCancel,
  onConfirm,
}: {
  name: string;
  busy: boolean;
  error: string | null;
  onCancel(): void;
  onConfirm(): void;
}) {
  return (
    <AlertDialog
      open
      onOpenChange={(open) => {
        if (!open && !busy) onCancel();
      }}
    >
      <AlertDialogContent>
        <AlertDialogHeader>
          <AlertDialogTitle className="break-all">
            {withParticle(name, "을", "를")} 지울까요?
          </AlertDialogTitle>
          <AlertDialogDescription>
            내 파일에서 지우면 다시 열 수 없어요. 대화와 에이전트 작업 폴더의
            원본은 그대로예요.
          </AlertDialogDescription>
        </AlertDialogHeader>
        {error ? (
          <Notice variant="error" role="alert">
            {error}
          </Notice>
        ) : null}
        <AlertDialogFooter>
          <AlertDialogCancel disabled={busy}>취소</AlertDialogCancel>
          <Button
            variant="destructive"
            loading={busy}
            loadingText="지우는 중…"
            onClick={onConfirm}
          >
            지우기
          </Button>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  );
}

/**
 * 목록 자리의 안내다. 불러오지 못했으면 오류와 「다시 읽기」, 필터 없이 비었으면 파일이 모이는 곳이라는 안내, 필터가 있는데 비었으면
 * 찾은 파일이 없다는 안내다(스펙 workspace REQ18).
 */
export function ListState({
  failure,
  items,
  filtered,
  photos,
  onRetry,
}: {
  failure: string | null;
  items: VaultItem[] | null;
  filtered: boolean;
  /** 사진 탭이다. 필터 없이 비면 「아직 사진이 없어요」 다(스펙 workspace DECISION43) */
  photos: boolean;
  onRetry(): void;
}) {
  if (failure)
    return (
      <LoadFailure
        message={failure}
        onRetry={onRetry}
        data-testid="my-files-failure"
      />
    );
  if (items === null) return <ListSkeleton />;
  if (items.length > 0) return null;
  return filtered ? (
    <EmptyState
      title="찾은 파일이 없어요"
      description={
        photos
          ? "다른 낱말로 찾거나 대화 필터를 풀어 보세요."
          : "다른 낱말로 찾거나 종류를 「전체」 로 바꿔 보세요."
      }
    />
  ) : photos ? (
    <EmptyState
      title="아직 사진이 없어요"
      description="대화에서 에이전트가 만든 그림이 여기 모여요."
    />
  ) : (
    <EmptyState
      title="아직 내 파일이 없어요"
      description="대화에서 에이전트가 만든 파일이 여기 모여요. 에이전트에게 파일 공간에 넣어 달라고 해도 들어와요."
    />
  );
}

/** 날짜 구분의 머리다. 고르는 동안 「모두 고르기」 와, 다 골랐으면 「모두 풀기」 를 보인다(스펙 workspace REQ25). */
export function GroupHeading({
  label,
  selecting,
  allPicked,
  onSelectAll,
  onClearAll,
}: {
  label: string;
  selecting: boolean;
  allPicked: boolean;
  onSelectAll(): void;
  onClearAll(): void;
}) {
  return (
    <div className="mb-2 flex min-h-8 items-center justify-between gap-2">
      <h2 className="text-sm font-medium text-muted-foreground">{label}</h2>
      {selecting ? (
        <Button
          variant="ghost"
          size="sm"
          onClick={allPicked ? onClearAll : onSelectAll}
        >
          {allPicked ? "모두 풀기" : "모두 고르기"}
        </Button>
      ) : null}
    </div>
  );
}

/**
 * 고르는 동안 아래에 붙는 막대다. 고른 수와 「N개 지우기」 다(스펙 workspace REQ25, REQ26).
 * 글자를 키워 고른 수가 한 줄로 옆에 들지 않을 때만 단추가 다음 줄로 내려간다. 긴 안내는 단추를 내리지 않고 줄을 바꾼다.
 */
export function SelectionBar({
  count,
  message,
  onDelete,
}: {
  count: number;
  /** 상한 안내나 지우지 못한 안내다. 막대 안에 보여 목록이 밀리지 않는다 */
  message: string | null;
  onDelete(): void;
}) {
  return (
    <div
      data-testid="my-files-selection-bar"
      className="sticky bottom-0 z-10 flex flex-wrap items-center justify-end gap-2 border-t border-border bg-background py-2 pb-[max(0.5rem,env(safe-area-inset-bottom))]"
    >
      <div className="min-w-min flex-1">
        <p className="text-sm whitespace-nowrap">{count}개 골랐어요</p>
        <p
          role="status"
          data-testid="my-files-selection-notice"
          className="text-xs text-destructive"
        >
          {message}
        </p>
      </div>
      <Button
        variant="destructive"
        size="sm"
        disabled={count === 0}
        onClick={onDelete}
      >
        {count}개 지우기
      </Button>
    </div>
  );
}

/** 여러 개를 지우는 확인 창이다. 지우는 동안에는 닫히지 않는다(스펙 workspace REQ26). */
export function BulkDeleteDialog({
  count,
  busy,
  onCancel,
  onConfirm,
}: {
  count: number;
  busy: boolean;
  onCancel(): void;
  onConfirm(): void;
}) {
  return (
    <AlertDialog
      open
      onOpenChange={(open) => {
        if (!open && !busy) onCancel();
      }}
    >
      <AlertDialogContent>
        <AlertDialogHeader>
          <AlertDialogTitle>{count}개를 지울까요?</AlertDialogTitle>
          <AlertDialogDescription>
            내 파일에서 지우면 다시 열 수 없어요. 대화와 에이전트 작업 폴더의
            원본은 그대로예요.
          </AlertDialogDescription>
        </AlertDialogHeader>
        <AlertDialogFooter>
          <AlertDialogCancel disabled={busy}>취소</AlertDialogCancel>
          <Button
            variant="destructive"
            loading={busy}
            loadingText="지우는 중…"
            onClick={onConfirm}
          >
            지우기
          </Button>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  );
}
