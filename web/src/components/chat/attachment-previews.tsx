"use client";

import { LoaderCircle, X } from "lucide-react";
import { useState } from "react";
import { TooltipButton } from "@/components/ui/tooltip-button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogTitle,
  DialogTrigger,
} from "@/components/ui/dialog";
import { cn } from "cn";
import { attachmentPlaceholder } from "./variants";
import { DocumentChip } from "./document-chip";
import {
  isDocumentName,
  type AttachmentItem,
} from "./composer-attachment-utils";
import { PASTED_TEXT_FILENAME } from "./composer-text";

/** 입력창 위에 보이는, 아직 보내지 않은 사진 미리보기와 문서 칩이다. 문서는 파일 이름과 형식만 보인다 */
export function AttachmentPreviews({
  items,
  removeDisabled,
  onRemove,
}: {
  items: AttachmentItem[];
  /** 보내는 동안 지우면 막 메시지에 묶인 첨부에 DELETE 가 간다 */
  removeDisabled: boolean;
  onRemove(key: string): void;
}) {
  if (items.length === 0) return null;
  return (
    <div
      data-testid="attachment-previews"
      // 지우기 단추가 칸의 모서리 밖으로 6px 나온다. 스크롤 상자가 단추를 자르지 않게 위와 오른쪽을 비운다.
      className="mb-2 flex items-center gap-2 overflow-x-auto pt-1.5 pr-1.5 pb-1"
    >
      {items.map((item) => (
        <div key={item.key} className="relative shrink-0">
          {item.status === "error" ? (
            <div className={attachmentPlaceholder({ size: "preview" })}>
              <span>{item.errorMessage}</span>
            </div>
          ) : isDocumentName(item.file.name) ? (
            <div className="relative">
              {item.file.name === PASTED_TEXT_FILENAME ? (
                <PastedTextPreview file={item.file} />
              ) : (
                <DocumentChip
                  name={item.file.name}
                  testId="attachment-document"
                  className="h-16"
                />
              )}
              {item.status === "uploading" ? (
                <span
                  data-testid="attachment-uploading"
                  aria-hidden="true"
                  className="pointer-events-none absolute inset-0 flex items-center justify-center bg-background/60"
                >
                  <LoaderCircle className="size-4 animate-spin motion-reduce:animate-none" />
                </span>
              ) : null}
            </div>
          ) : (
            <div className="relative h-16 w-16 overflow-hidden rounded-md border border-border bg-muted">
              {item.previewUrl ? (
                // eslint-disable-next-line @next/next/no-img-element -- 올리기 전 사진의 object URL 이라 next/image 가 받지 못한다
                <img
                  src={item.previewUrl}
                  alt=""
                  className="h-full w-full object-cover"
                />
              ) : null}
              {item.status === "uploading" ? (
                <span
                  data-testid="attachment-uploading"
                  aria-hidden="true"
                  className="absolute inset-0 flex items-center justify-center bg-background/60"
                >
                  <LoaderCircle className="size-4 animate-spin text-foreground motion-reduce:animate-none" />
                </span>
              ) : null}
            </div>
          )}
          <TooltipButton
            label={
              isDocumentName(item.file.name) ? "파일 지우기" : "사진 지우기"
            }
            variant="outline"
            size="icon-xs"
            onClick={() => onRemove(item.key)}
            disabled={removeDisabled}
            className={cn(
              "absolute -right-1.5 -top-1.5 size-5 rounded-full bg-background",
              // 미리보기 줄이 위와 오른쪽을 자르므로 누르는 자리를 칸 안쪽으로 넓힌다. 붙여넣은 글은 칸을 눌러 여므로 넓히지 않는다.
              item.file.name === PASTED_TEXT_FILENAME
                ? "after:hidden"
                : "after:top-0 after:right-0 after:left-auto after:transform-none",
            )}
          >
            <X aria-hidden="true" />
          </TooltipButton>
        </div>
      ))}
    </div>
  );
}

function PastedTextPreview({ file }: { file: File }) {
  const [text, setText] = useState<string | null>(null);
  return (
    <Dialog
      onOpenChange={(open) => {
        if (open && text === null) {
          void file.text().then(setText, () => setText("글을 열지 못했어요."));
        }
      }}
    >
      <DialogTrigger asChild>
        <button
          type="button"
          className="rounded-md focus-visible:control-focus"
        >
          <DocumentChip
            name={file.name}
            testId="attachment-document"
            className="h-16"
          />
        </button>
      </DialogTrigger>
      <DialogContent>
        <DialogTitle>{file.name}</DialogTitle>
        <DialogDescription className="sr-only">
          보내기 전 붙여넣은 글을 확인해요
        </DialogDescription>
        <pre className="max-h-[60dvh] overflow-auto text-sm break-words whitespace-pre-wrap">
          {text ?? "글을 읽고 있어요."}
        </pre>
      </DialogContent>
    </Dialog>
  );
}
