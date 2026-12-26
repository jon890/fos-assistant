"use client";

import { useCallback, useEffect, useRef } from "react";
import type { Props } from "./composer-types";
import type { ComposerState } from "./use-composer-state";
import type { ComposerAttachments } from "./use-composer-attachments";
import {
  isDocumentName,
  type OutgoingMessage,
} from "./composer-attachment-utils";
import { GONE_ATTACHMENT_NOTICE } from "./gone-attachments";

type Context = ComposerState &
  Pick<
    Props,
    | "value"
    | "onChange"
    | "onSend"
    | "onOutgoingChange"
    | "running"
    | "canQueue"
    | "reply"
  > &
  ComposerAttachments;

export function useComposerOutgoing({
  itemsRef,
  setItems,
  outgoing,
  outgoingRef,
  setOutgoing,
  setPickNotice,
  mountedRef,
  sendingItemsRef,
  sendDisabled,
  value,
  onChange,
  onSend,
  onOutgoingChange,
  running,
  savingModel,
  canQueue,
  reply,
  updateItem,
  uploadOne,
  deleteAttachment,
}: Context) {
  const submitting = useRef(false);

  const publish = useCallback(
    (message: OutgoingMessage | null) => {
      outgoingRef.current = message;
      setOutgoing(message);
    },
    [outgoingRef, setOutgoing],
  );

  function retry(key: string) {
    const item = outgoingRef.current?.items.find(
      (candidate) => candidate.key === key,
    );
    if (!item || item.status !== "error" || item.conversationId === null)
      return;
    updateItem(key, { status: "uploading", errorMessage: null });
    void uploadOne(item.file, item.conversationId, key);
  }

  function omit(key: string) {
    const message = outgoingRef.current;
    const item = message?.items.find((candidate) => candidate.key === key);
    if (!message || !item || item.status !== "error") return;
    if (item.previewUrl) URL.revokeObjectURL(item.previewUrl);
    if (item.attachmentId !== null && item.conversationId !== null)
      void deleteAttachment(item.conversationId, item.attachmentId);
    const items = message.items.filter((candidate) => candidate.key !== key);
    publish(message.text || items.length > 0 ? { ...message, items } : null);
  }

  const sendOutgoing = useCallback(async () => {
    const message = outgoingRef.current;
    if (
      !message ||
      submitting.current ||
      running ||
      savingModel ||
      message.items.some((item) => item.status !== "done")
    )
      return;
    submitting.current = true;
    sendingItemsRef.current = message.items;
    // 같은 렌더에서 임시 업로드 줄을 보내기 훅의 내 메시지로 바꾼다. 답이 끝날 때까지 입력창에 남기지 않는다.
    publish(null);
    let succeeded = false;
    /** 하루 정리로 지워 보내기에서 뺀 첨부다. 실패해 되돌릴 때도 다시 넣지 않는다(attachment 스펙 REQ7) */
    let gone: number[] = [];
    /** 하루 한도를 다 써 글이 입력창으로 돌아갔다. 첨부도 말풍선 대신 입력창에 되돌린다 */
    let returned = false;
    try {
      const attachments = message.items.map((item) => ({
        id: item.attachmentId!,
        originalName: item.file.name,
        // 화면이 사진과 문서 칩을 나눈다. 저장한 형식은 서버가 정하므로 문서는 확장자로 짐작한 값이면 된다
        contentType: isDocumentName(item.file.name)
          ? "application/octet-stream"
          : item.file.type,
        byteSize: item.file.size,
        visible: true,
        expiresAt: "",
      }));
      succeeded = await onSend(
        attachments.map((item) => item.id),
        message.text,
        attachments,
        message.reply,
        {
          onAttachmentsGone: (ids) => {
            gone = ids;
            if (mountedRef.current) setPickNotice(GONE_ATTACHMENT_NOTICE);
          },
          onReturned: () => {
            returned = true;
          },
        },
      );
    } finally {
      submitting.current = false;
      sendingItemsRef.current = [];
      const kept = message.items.filter(
        (item) => !gone.includes(item.attachmentId!),
      );
      for (const item of message.items)
        if (
          item.previewUrl &&
          (succeeded || !mountedRef.current || !kept.includes(item))
        )
          URL.revokeObjectURL(item.previewUrl);
      if (returned && mountedRef.current) {
        itemsRef.current = [...kept, ...itemsRef.current];
        setItems(itemsRef.current);
      } else if (
        !succeeded &&
        mountedRef.current &&
        (message.text !== "" || kept.length > 0)
      )
        publish({
          ...message,
          items: kept,
          errorMessage: "메시지를 보내지 못했어요. 다시 시도해 주세요.",
        });
    }
  }, [
    outgoingRef,
    running,
    savingModel,
    sendingItemsRef,
    onSend,
    mountedRef,
    publish,
    setPickNotice,
    itemsRef,
    setItems,
  ]);

  function trySend() {
    if (sendDisabled || outgoingRef.current || (running && !canQueue)) return;
    // 집은 것은 누른 순간 이 메시지에 묶고 칩을 비운다. 사진이 올라가는 동안 새로 집은 것은 다음 메시지로 간다.
    const picked = reply?.target;
    reply?.onClear();
    if (itemsRef.current.length === 0) {
      void onSend([], undefined, undefined, picked);
      return;
    }
    publish({
      text: value.trim(),
      items: itemsRef.current,
      errorMessage: null,
      reply: picked,
      retry,
      omit,
      retrySend: () => {
        if (outgoingRef.current)
          publish({ ...outgoingRef.current, errorMessage: null });
      },
    });
    itemsRef.current = [];
    setItems([]);
    setPickNotice(null);
    onChange("");
  }

  useEffect(() => {
    onOutgoingChange(outgoing);
    if (outgoing && !outgoing.errorMessage) void sendOutgoing();
  }, [outgoing, onOutgoingChange, sendOutgoing]);

  return { trySend };
}
