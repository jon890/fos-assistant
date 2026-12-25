"use client";

import { FileText, Reply } from "lucide-react";
import { PhotoViewer } from "@/components/media/photo-viewer";
import {
  closePhoto,
  openPhoto,
  useOpenPhoto,
} from "@/components/media/open-photo";
import { useReplyMenu } from "./reply-menu";
import { describeError } from "@/components/error-message";
import { artifactNames } from "@/lib/artifact-name";
import { attachmentPlaceholder } from "./variants";
import { isPhotoType } from "./composer-attachment-utils";
import { DocumentChip } from "./document-chip";
import { ArtifactVaultStatus } from "./artifact/artifact-vault-status";
import type { MessageArtifact, MessageAttachment, Turn } from "./message-types";

export function AttachmentGallery({
  conversationId,
  attachments,
  onReply,
  copyText,
}: {
  conversationId: string | null;
  attachments: MessageAttachment[];
  /** 길게 누르기 메뉴의 「복사」 가 복사할 메시지 글이다 */
  copyText: string;
  /** 사진 한 장을 집는다(스펙 chat-reference REQ1). 넓은 화면은 사진 위 단추, 휴대폰은 길게 누르기다 */
  onReply?(attachmentId: number): void;
}) {
  // 열린 사진은 말풍선 밖에 둔다. 답이 끝나 말풍선이 새로 만들어져도 보기가 닫히지 않는다. 첨부 번호는 그대로다.
  const scope = `attachment:${conversationId}`;
  const openKey = useOpenPhoto(scope);
  // 큰 보기에서는 이 메시지의 볼 수 있는 사진끼리 넘긴다(스펙 workspace REQ27, DECISION38).
  const photos = attachments.filter(
    (attachment) => attachment.visible && isPhotoType(attachment.contentType),
  );
  const openIndex = photos.findIndex(
    (attachment) => String(attachment.id) === openKey,
  );
  if (attachments.length === 0 || conversationId === null) return null;
  const url = (id: number) =>
    `/api/chat/conversations/${conversationId}/attachments/${id}`;
  return (
    <div className="mt-2 flex flex-wrap gap-2">
      {openIndex >= 0 ? (
        // 사용자가 보낸 사진은 제목 자리에 원래 파일 이름을 보이고 내려받기만 둔다(스펙 workspace DECISION46).
        <PhotoViewer
          testId="message-attachment-viewer"
          photos={photos.map((attachment) => ({
            key: String(attachment.id),
            src: url(attachment.id),
            title: attachment.originalName,
            downloadHref: url(attachment.id),
            downloadName: attachment.originalName,
          }))}
          index={openIndex}
          onIndexChange={(next) => openPhoto(scope, String(photos[next].id))}
          onClose={closePhoto}
        />
      ) : null}
      {attachments.map((attachment) =>
        attachment.visible && !isPhotoType(attachment.contentType) ? (
          // 문서는 펼치지 않고 내려받기 칩으로만 보인다
          <DocumentChip
            key={attachment.id}
            testId="message-document"
            name={attachment.originalName}
            href={`/api/chat/conversations/${conversationId}/attachments/${attachment.id}`}
          />
        ) : attachment.visible ? (
          <Photo
            key={attachment.id}
            conversationId={conversationId}
            attachment={attachment}
            onOpen={() => openPhoto(scope, String(attachment.id))}
            onReply={onReply ? () => onReply(attachment.id) : undefined}
            copyText={copyText}
          />
        ) : (
          <div
            key={attachment.id}
            data-testid="message-attachment-gone"
            className={attachmentPlaceholder({ size: "message" })}
          >
            {isPhotoType(attachment.contentType)
              ? describeError("ATTACHMENT_GONE", "사진을 표시할 수 없어요.")
              : `${attachment.originalName}: 보관 기간이 지나 내려받을 수 없어요.`}
          </div>
        ),
      )}
    </div>
  );
}

function Photo({
  conversationId,
  attachment,
  onOpen,
  onReply,
  copyText,
}: {
  conversationId: string;
  attachment: MessageAttachment;
  /** 큰 사진 보기를 연다. 새 탭으로 나가지 않는다(스펙 workspace DECISION37) */
  onOpen(): void;
  onReply?(): void;
  copyText: string;
}) {
  const url = `/api/chat/conversations/${conversationId}/attachments/${attachment.id}`;
  const menu = useReplyMenu({ onReply, copyText });
  return (
    <span
      {...menu.bind}
      className={`group/photo relative ${menu.bind.className}`}
    >
      <button
        type="button"
        onClick={onOpen}
        aria-label={`${attachment.originalName} 크게 보기`}
        className="block rounded-md"
      >
        {/* eslint-disable-next-line @next/next/no-img-element -- 올린 사진은 로그인 쿠키로 받는 내부 주소라 next/image 최적화를 거치지 않는다 */}
        <img
          data-testid="message-attachment"
          src={url}
          alt={attachment.originalName}
          loading="lazy"
          className="h-24 w-24 rounded-md border border-border object-cover"
        />
      </button>
      {onReply ? (
        <button
          type="button"
          aria-label="이 사진으로 답장"
          onClick={onReply}
          className="absolute right-1 top-1 rounded-sm bg-background/90 p-1 text-muted-foreground opacity-0 group-hover/photo:opacity-100 group-focus-within/photo:opacity-100 [@media(hover:none)]:sr-only"
        >
          <Reply aria-hidden="true" className="size-3.5" />
        </button>
      ) : null}
      {menu.menu}
    </span>
  );
}

export function ArtifactList({
  artifacts,
  conversationId,
  messageId,
  onOpen,
}: {
  artifacts: MessageArtifact[];
  conversationId: string | null;
  /** 저장한 답의 번호다. 아직 저장하지 않은 답이면 자동 보관 상태를 그리지 않는다 */
  messageId: Turn["id"];
  onOpen?(path: string, name: string): void;
}) {
  if (artifacts.length === 0) return null;
  const names = artifactNames(artifacts.map((artifact) => artifact.path));
  return (
    <ul className="mt-2 flex flex-col gap-1">
      {artifacts.map((artifact) => {
        const name = names.get(artifact.path) ?? artifact.path;
        const content = (
          <>
            <FileText aria-hidden="true" className="size-4 shrink-0" />
            <span className="min-w-0 truncate">{name}</span>
          </>
        );
        return (
          <li
            key={artifact.path}
            data-testid="message-artifact"
            className="flex min-w-0 items-center gap-2 text-sm"
          >
            {artifact.deleted || !onOpen ? (
              <span
                aria-disabled="true"
                className="flex min-w-0 items-center gap-2 text-muted-foreground opacity-60"
              >
                {content}
              </span>
            ) : (
              <button
                type="button"
                onClick={() => onOpen(artifact.path, name)}
                className="touch-area flex min-w-0 items-center gap-2 rounded-sm underline-offset-4 hover:underline"
              >
                {content}
              </button>
            )}
            {artifact.deleted ? (
              <span className="shrink-0 text-xs text-muted-foreground">
                보관 기간이 지나 볼 수 없어요.
              </span>
            ) : null}
            {conversationId !== null && typeof messageId === "number" ? (
              <ArtifactVaultStatus
                conversationId={conversationId}
                messageId={messageId}
                path={artifact.path}
                state={artifact.autoVault ?? null}
                error={artifact.autoVaultError ?? null}
              />
            ) : null}
          </li>
        );
      })}
    </ul>
  );
}
