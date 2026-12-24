"use client";

import Link from "next/link";
import { cn } from "cn";
import {
  File,
  FileQuestion,
  Folder,
  Link2,
  type LucideIcon,
} from "lucide-react";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from "@/components/ui/table";
import {
  ImportNotice,
  useEntryImport,
} from "@/components/workspace/use-entry-import";
import { formatFullTime } from "@/lib/format";
import type { WorkspaceEntry } from "@/lib/workspace-api";
import {
  addressable,
  explorerHref,
  fileUrl,
  formatSize,
  joinPath,
  type WorkspaceEntryKind,
} from "@/lib/workspace-file";

const ICONS: Record<WorkspaceEntryKind, LucideIcon> = {
  DIRECTORY: Folder,
  FILE: File,
  LINK: Link2,
  OTHER: FileQuestion,
};

/**
 * 목록의 한 줄이다. 디렉터리는 목록으로, 파일은 미리보기로 가는 링크다.
 *
 * <p>미리보기와 내려받기는 읽을 수 있고 주소로 쓸 수 있는 이름의 파일만 연다. 그 밖의 이름은 Control Plane 이 거절한다.
 * 지우기는 경로를 `path` 인자로 보내므로 종류와 이름에 상관없이 그린다.
 * 「내 파일로 가져오기」 는 Control Plane 이 `importable` 로 답한 줄에만 그린다(스펙 workspace REQ21). 경로는 본문으로 보내므로 주소로 열 수 없는 이름도 가져온다.
 */
function EntryRow({
  path,
  entry,
  selected,
  importing,
  onImport,
  onDelete,
}: {
  path: string;
  entry: WorkspaceEntry;
  selected: boolean;
  /** 가져오는 중인 경로다. 무엇이든 가져오는 중이면 다른 줄의 가져오기도 누를 수 없다. */
  importing: string | null;
  onImport(target: string, name: string): void;
  onDelete: ((target: string, entry: WorkspaceEntry) => void) | null;
}) {
  const Icon = ICONS[entry.kind];
  const target = joinPath(path, entry.name);
  // 디렉터리 경로를 주소로 쓸 수 없으면 그 안의 파일도 주소로 열 수 없다.
  const openable =
    entry.kind === "FILE" &&
    entry.readable &&
    entry.openable &&
    addressable(path);
  const href =
    entry.kind === "DIRECTORY" && entry.readable
      ? explorerHref(target)
      : openable
        ? explorerHref(path, target)
        : null;
  // 고른 줄은 accent 바탕이라 보조 글자가 4.5:1 에 못 미친다. 그 줄의 보조 글자는 foreground-soft 로 쓴다.
  const quiet = selected ? "text-foreground-soft" : "text-muted-foreground";
  return (
    <TableRow
      data-testid="workspace-entry"
      data-state={selected ? "selected" : undefined}
    >
      <TableCell className="space-x-2 whitespace-normal">
        <Icon
          aria-hidden="true"
          className={cn(
            "inline size-4 align-text-bottom",
            selected ? "text-foreground-soft" : "text-muted-foreground",
          )}
        />
        {href === null ? (
          <span className="break-all">{entry.name}</span>
        ) : (
          <Link
            href={href}
            prefetch={false}
            scroll={false}
            className="-my-2 inline-flex min-h-11 min-w-11 items-center break-all hover:underline"
          >
            {entry.name}
          </Link>
        )}
        {entry.kind === "LINK" ? <Badge variant="outline">링크</Badge> : null}
        {entry.readable ? null : <Badge variant="outline">읽을 수 없음</Badge>}
        {entry.kind === "FILE" && entry.readable && !openable ? (
          <Badge variant="warning">주소로 열 수 없는 이름</Badge>
        ) : null}
      </TableCell>
      <TableCell className={cn("text-right tabular-nums", quiet)}>
        {entry.size === null ? "" : formatSize(entry.size)}
      </TableCell>
      <TableCell className={cn("hidden sm:table-cell", quiet)}>
        {formatFullTime(entry.modifiedAt)}
      </TableCell>
      <TableCell className="whitespace-normal">
        <div className="-my-2 flex flex-wrap items-center gap-x-3">
          {openable ? (
            <a
              href={fileUrl(target, true)}
              aria-label={`${entry.name} 내려받기`}
              className="inline-flex min-h-11 items-center underline"
            >
              내려받기
            </a>
          ) : null}
          {entry.importable ? (
            <Button
              variant="link"
              size="xs"
              aria-label={`${entry.name} 내 파일로 가져오기`}
              className="h-11 px-0 text-sm"
              disabled={importing !== null}
              loading={importing === target}
              loadingText="가져오는 중…"
              onClick={() => onImport(target, entry.name)}
            >
              내 파일로 가져오기
            </Button>
          ) : null}
          {onDelete === null ? null : (
            <Button
              variant="link"
              size="xs"
              aria-label={`${entry.name} 지우기`}
              // 고른 줄은 accent 바탕이라 위험 색 글자가 4.5:1 에 못 미친다. 그 줄에서는 본문 글자색에 밑줄로 쓴다.
              className={cn(
                "h-11 px-0 text-sm",
                selected
                  ? "text-foreground hover:text-foreground-soft"
                  : "text-destructive",
              )}
              onClick={() => onDelete(target, entry)}
            >
              지우기
            </Button>
          )}
        </div>
      </TableCell>
    </TableRow>
  );
}

/**
 * 디렉터리 하나의 목록이다. 줄 순서는 Control Plane 이 정한 그대로다(디렉터리 먼저, 이름 순서).
 *
 * <p>링크는 모두 `prefetch={false}` 다. 줄 수가 정해지지 않은 목록이라 미리 읽으면 요청이 줄마다 나간다.
 *
 * <p>가져오기의 결과 안내는 목록 위에 보이고, 다른 디렉터리로 가면 사라진다.
 *
 * <p>`onDelete` 가 null 이면 「지우기」 를 그리지 않는다. 넘기는 경로는 이 목록의 `path` 와 줄 이름을 이은 것 하나다.
 */
export function WorkspaceEntryList({
  path,
  entries,
  nextCursor,
  hasPrevious,
  busy,
  onNext,
  onPrevious,
  onReload,
  selected,
  onDelete,
}: {
  path: string;
  entries: readonly WorkspaceEntry[];
  nextCursor: string | null;
  hasPrevious: boolean;
  busy: boolean;
  onNext(): void;
  onPrevious(): void;
  onReload(): void;
  selected: string | null;
  onDelete: ((target: string, entry: WorkspaceEntry) => void) | null;
}) {
  const importing = useEntryImport(path);
  return (
    <div className="space-y-2">
      <ImportNotice outcome={importing.outcome} />
      <Table data-testid="workspace-entries">
        <TableHeader>
          <TableRow>
            <TableHead>이름</TableHead>
            <TableHead className="text-right">크기</TableHead>
            <TableHead className="hidden sm:table-cell">바뀐 시각</TableHead>
            <TableHead>
              <span className="sr-only">동작</span>
            </TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {entries.map((entry) => (
            <EntryRow
              key={entry.name}
              path={path}
              entry={entry}
              selected={selected === joinPath(path, entry.name)}
              importing={importing.busy}
              onImport={importing.run}
              onDelete={onDelete}
            />
          ))}
        </TableBody>
      </Table>
      {entries.length === 0 ? (
        <p className="text-sm text-muted-foreground">
          아직 에이전트가 만든 파일이 없어요
        </p>
      ) : null}
      <div className="flex flex-wrap gap-x-2 gap-y-3" aria-label="목록 페이지">
        <Button
          variant="outline"
          size="sm"
          disabled={busy || !hasPrevious}
          onClick={onPrevious}
        >
          이전 목록
        </Button>
        <Button
          variant="outline"
          size="sm"
          disabled={busy || nextCursor === null}
          onClick={onNext}
        >
          다음 목록
        </Button>
        <Button variant="outline" size="sm" disabled={busy} onClick={onReload}>
          다시 읽기
        </Button>
      </div>
      <p className="text-sm text-muted-foreground">
        파일이 바뀌면 다시 읽어 주세요
      </p>
    </div>
  );
}
