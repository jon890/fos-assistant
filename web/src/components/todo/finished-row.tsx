"use client";

import Link from "next/link";
import { useId, useState } from "react";
import { ChevronDown } from "lucide-react";
import { cn } from "cn";
import { Button, buttonVariants } from "@/components/ui/button";
import {
  chatHref,
  fileHref,
  fileTitle,
  FOLD_LIMIT,
  innerTexts,
  itemTitle,
  kindText,
  resultLines,
  stateText,
  type FinishedFile,
  type FinishedItem,
} from "@/lib/finished-work";
import { formatWhen } from "@/lib/format";

/**
 * 완료한 일 한 줄이다. 누르면 그 자리에서 펼쳐 결과 한두 줄이나 부탁한 말, 안의 쓰기와 승인 줄이나 승인 묶음의 건, 「대화에서 보기」 를 보이고 다시 누르면
 * 접는다(todo-screen 스펙 REQ4, DECISION7, DECISION10). 제목은 모델이 쓴 글일 수 있어 평문으로만 그린다.
 */
export function FinishedRow({ item }: { item: FinishedItem }) {
  const [open, setOpen] = useState(false);
  const panelId = useId();
  return (
    <div
      data-testid="finished-row"
      data-kind={item.kind}
      data-state={item.state}
      className="rounded-lg border border-border bg-card text-sm"
    >
      <button
        type="button"
        aria-expanded={open}
        aria-controls={panelId}
        onClick={() => setOpen((value) => !value)}
        className="flex min-h-11 w-full items-start gap-2 rounded-lg px-3 py-2 text-left focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none"
      >
        <span className="min-w-0 flex-1">
          <span className="block font-medium break-words whitespace-pre-wrap">
            {itemTitle(item)}
          </span>
          <span className="mt-0.5 block text-xs text-muted-foreground">
            {kindText(item.kind)} ·{" "}
            <span data-testid="finished-state">{stateText(item.state)}</span>
          </span>
        </span>
        <ChevronDown
          aria-hidden="true"
          className={cn(
            "mt-0.5 size-4 shrink-0 text-muted-foreground transition-transform",
            open && "rotate-180",
          )}
        />
      </button>
      {open ? (
        <div
          id={panelId}
          data-testid="finished-detail"
          className="flex flex-col gap-2 border-t border-border px-3 py-2"
        >
          <Detail item={item} />
        </div>
      ) : null}
    </div>
  );
}

function Detail({ item }: { item: FinishedItem }) {
  const lines = resultLines(item, formatWhen);
  const inner = innerTexts(item);
  return (
    <>
      {lines.map((line, index) => (
        <p
          key={index}
          className={cn(
            "break-words whitespace-pre-wrap",
            // 부탁한 말은 두 줄까지만 보인다(todo-screen 스펙 DECISION25).
            item.kind === "AGENT" && "line-clamp-2",
          )}
        >
          {line}
        </p>
      ))}
      {inner.length > 0 ? <InnerLines lines={inner} /> : null}
      {item.files.length > 0 ? (
        <Files
          files={item.files}
          conversationId={item.chat?.conversationId ?? null}
        />
      ) : null}
      {item.chat ? (
        <Link
          href={chatHref(item.chat)}
          prefetch={false}
          className={cn(
            buttonVariants({ variant: "outline", size: "sm" }),
            "self-start",
          )}
        >
          대화에서 보기
        </Link>
      ) : null}
    </>
  );
}

/** 맡긴 일과 비서가 한 일 안의 줄, 승인 묶음의 건이다. 다섯 줄을 넘으면 처음 다섯 줄과 「N건 더 보기」 다 */
function InnerLines({ lines }: { lines: string[] }) {
  const [open, setOpen] = useState(false);
  const shown = open ? lines : lines.slice(0, FOLD_LIMIT);
  const hidden = lines.length - shown.length;
  return (
    <>
      <ul
        data-testid="finished-lines"
        className="flex flex-col gap-1 text-muted-foreground"
      >
        {shown.map((line, index) => (
          <li key={index} className="break-words whitespace-pre-wrap">
            {line}
          </li>
        ))}
      </ul>
      {hidden > 0 ? (
        <Button
          variant="ghost"
          size="sm"
          className="self-start"
          onClick={() => setOpen(true)}
        >
          {hidden}건 더 보기
        </Button>
      ) : null}
    </>
  );
}

/**
 * 맡긴 일의 결과물 파일이다(work-tree 스펙 REQ6, 설계 DECISION13). 넣은 파일은 「내 파일」 화면, 대화 결과물은 새 탭으로 연다. 지운 파일은
 * 링크 없이 「지운 파일」 과 제목만 보인다. 제목은 모델이 쓴 글일 수 있어 평문으로만 그린다.
 */
function Files({
  files,
  conversationId,
}: {
  files: FinishedFile[];
  conversationId: string | null;
}) {
  return (
    <ul data-testid="finished-files" className="flex flex-col gap-1">
      {files.map((file) => {
        const href = fileHref(file, conversationId);
        const title = fileTitle(file);
        return (
          <li
            key={`${file.type}:${file.id}`}
            data-testid="finished-file"
            data-deleted={file.deleted ? "true" : undefined}
            className="break-words"
          >
            {file.deleted ? (
              <span className="text-muted-foreground">지운 파일 · {title}</span>
            ) : href === null ? (
              <span>{title}</span>
            ) : file.type === "FILE" ? (
              <Link
                href={href}
                prefetch={false}
                className="inline-flex min-h-11 min-w-11 items-center underline underline-offset-4"
              >
                {title}
              </Link>
            ) : (
              <a
                href={href}
                target="_blank"
                rel="noreferrer"
                className="inline-flex min-h-11 min-w-11 items-center underline underline-offset-4"
              >
                {title}
              </a>
            )}
          </li>
        );
      })}
    </ul>
  );
}
