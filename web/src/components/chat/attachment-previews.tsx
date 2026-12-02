"use client";

import { LoaderCircle, X } from "lucide-react";
import { TooltipButton } from "@/components/ui/tooltip-button";
import { attachmentPlaceholder } from "./variants";
import { DocumentChip } from "./document-chip";
import {
  isDocumentName,
  type AttachmentItem,
} from "./composer-attachment-utils";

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
      className="mb-2 flex items-center gap-2 overflow-x-auto pb-1"
    >
      {items.map((item) => (
        <div key={item.key} className="relative shrink-0">
          {item.status === "error" ? (
            <div className={attachmentPlaceholder({ size: "preview" })}>
              <span>{item.errorMessage}</span>
            </div>
          ) : isDocumentName(item.file.name) ? (
            <div className="relative">
              <DocumentChip
                name={item.file.name}
                testId="attachment-document"
                className="h-16"
              />
              {item.status === "uploading" ? (
                <span
                  data-testid="attachment-uploading"
                  aria-hidden="true"
                  className="absolute inset-0 flex items-center justify-center bg-background/60"
                >
                  <LoaderCircle className="size-4 animate-spin motion-reduce:animate-none" />
                </span>
              ) : null}
            </div>
          ) : (
            <div className="relative h-16 w-16 overflow-hidden rounded-md border border-border bg-muted">
              {item.previewUrl ? (
                // eslint 설정이 없는 저장소라 next/image 대신 object URL 을 바로 그린다.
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
              isDocumentName(item.file.name) ? "문서 지우기" : "사진 지우기"
            }
            variant="outline"
            size="icon-xs"
            onClick={() => onRemove(item.key)}
            disabled={removeDisabled}
            className="absolute -right-1.5 -top-1.5 size-5 rounded-full bg-background"
          >
            <X aria-hidden="true" />
          </TooltipButton>
        </div>
      ))}
    </div>
  );
}
