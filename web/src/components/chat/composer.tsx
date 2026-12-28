"use client";

import { useEffect, useRef, useState } from "react";
import { ArrowUp, Square } from "lucide-react";
import { TooltipButton } from "@/components/ui/tooltip-button";
import { cn } from "cn";
import { ReplyPreview } from "./reply-box";
import { SkillCommandMenu } from "./skill-command-menu";
import { skillOptionId } from "./skill-command";
import { SharedQuotaNotice } from "./shared-quota-notice";
import { useModelTiers } from "./use-model-tiers";
import { Props } from "./composer-types";
import { AddMenu } from "./add-menu";
import { AttachmentPreviews } from "./attachment-previews";
import { useAgentReadsDocuments } from "./use-agent-reads-documents";
import { useComposerState } from "./use-composer-state";
import { useComposerModel } from "./use-composer-model";
import { useComposerAttachments } from "./use-composer-attachments";
import { useComposerInput } from "./use-composer-input";
import { useComposerOutgoing } from "./use-composer-outgoing";
import { useOutgoingNavigation } from "./use-outgoing-navigation";
import {
  isDocumentName,
  manyPhotosNotice,
  MAX_ATTACHMENTS,
  MAX_ATTACHMENT_BYTES,
} from "./composer-attachment-utils";
import {
  insertPastedText,
  MAX_MESSAGE_LENGTH,
  MESSAGE_LENGTH_NOTICE,
  PASTE_ATTACHMENT_HINT,
  PASTE_ATTACHMENT_THRESHOLD,
  PASTED_TEXT_FILENAME,
} from "./composer-text";

export function Composer(props: Props) {
  const composing = useRef(false);
  const [tierFailed, setTierFailed] = useState(false);
  const state = useComposerState(props);
  const readsDocuments = useAgentReadsDocuments(
    props.agentCode,
    props.acceptsAttachments,
  );
  const {
    onBlockingChange,
    disabled,
    running,
    skillDescriptions,
    value,
    canQueue,
    acceptsAttachments,
    canStop,
    onStop,
    agentCode,
    modelSelectionMode,
    modelTier,
    modelChoiceUnknown,
    reply,
  } = props;
  const {
    blocking,
    items,
    pickNotice,
    skillListId,
    textareaRef,
    setCaret,
    fileInputRef,
    sendDisabled,
    outgoing,
    itemsRef,
    setPickNotice,
  } = state;
  const composerModel = useComposerModel({ ...state, ...props });
  const { saveModelTier } = composerModel;
  const modelTiers = useModelTiers({
    agentCode,
    conversationId: props.conversationId,
    running,
  });
  const composerAttachments = useComposerAttachments({
    ...state,
    ...props,
    ...composerModel,
    readsDocuments,
  });
  const { handleFiles, addFiles, removeItem } = composerAttachments;
  const { trySend } = useComposerOutgoing({
    ...state,
    ...props,
    ...composerAttachments,
  });
  useOutgoingNavigation(outgoing !== null);
  const composerInput = useComposerInput({
    composing,
    ...state,
    ...props,
    ...composerModel,
    ...composerAttachments,
    trySend,
  });
  const {
    changeValue,
    pickSkill,
    skillQuery,
    skillMatches,
    availableNames,
    skillMenuOpen,
    activeSkillIndex,
    handleKeyDown,
  } = composerInput;
  const canAttachText = acceptsAttachments && readsDocuments !== false;
  const remaining = MAX_MESSAGE_LENGTH - value.length;
  const photoCount = items.filter(
    (item) => item.status !== "error" && !isDocumentName(item.file.name),
  ).length;
  const photosNotice = manyPhotosNotice(photoCount, reply?.target);

  useEffect(() => {
    onBlockingChange?.(blocking);
  }, [blocking, onBlockingChange]);

  return (
    <form
      onSubmit={(event) => {
        event.preventDefault();
        if (!composing.current) void trySend();
      }}
      className="mx-auto w-full max-w-3xl"
    >
      {/* 입력창은 두 줄이다. 위 줄은 글 칸, 아래 줄은 왼쪽에 더하기, 오른쪽에 중지와 보내기다(ui-redesign 스펙 REQ12).
          대화 위에 떠 있어, 붙인 사진과 답장, 안내도 이 면 안에 두어 지나가는 글과 겹쳐 보이지 않게 한다. */}
      <div
        data-testid="composer-shell"
        className={cn(
          "relative flex flex-col gap-1 px-2 pt-1.5 pb-2",
          "glass rounded-2xl border border-input focus-within:border-ring has-[textarea:focus-visible]:control-focus",
        )}
      >
        {availableNames && skillMenuOpen && skillQuery !== null ? (
          <SkillCommandMenu
            id={skillListId}
            names={availableNames}
            descriptions={skillDescriptions}
            query={skillQuery}
            activeIndex={activeSkillIndex}
            onPick={pickSkill}
          />
        ) : null}
        <div className="px-2 empty:hidden">
          <AttachmentPreviews
            items={items}
            removeDisabled={disabled || running}
            onRemove={removeItem}
          />

          {reply ? (
            <div className="mb-2">
              <ReplyPreview
                reply={reply.target}
                conversationId={props.conversationId}
                onClear={reply.onClear}
              />
              {running && reply.target.planEdit === undefined ? (
                // 대기 줄은 글만 받아 집은 것을 붙일 수 없다(스펙 chat-reference DECISION18). 계획 카드의 「고칠게요」 답장은 대기 줄로 간다
                <p
                  data-testid="reply-wait"
                  className="mt-1 text-xs text-muted-foreground"
                >
                  답이 끝나면 보낼 수 있어요
                </p>
              ) : null}
            </div>
          ) : null}

          {pickNotice ? (
            <p
              data-testid="attachment-notice"
              className="mb-2 text-xs text-muted-foreground"
            >
              {pickNotice}
            </p>
          ) : null}

          {photosNotice ? (
            <p
              data-testid="many-photos-notice"
              className="mb-2 text-xs text-muted-foreground"
            >
              {photosNotice}
            </p>
          ) : null}

          <SharedQuotaNotice data={modelTiers.data} />
        </div>
        <textarea
          ref={textareaRef}
          rows={1}
          value={value}
          aria-label="메시지"
          aria-controls={skillMenuOpen ? skillListId : undefined}
          aria-activedescendant={
            skillMenuOpen && skillMatches.length > 0
              ? skillOptionId(skillListId, activeSkillIndex)
              : undefined
          }
          onChange={(event) =>
            changeValue(event.target.value, event.target.selectionStart)
          }
          onSelect={(event) => setCaret(event.currentTarget.selectionStart)}
          onCompositionStart={() => {
            composing.current = true;
          }}
          onCompositionEnd={() => {
            composing.current = false;
          }}
          onKeyDown={handleKeyDown}
          onPaste={(event) => {
            const text = event.clipboardData.getData("text/plain");
            if (text.length <= PASTE_ATTACHMENT_THRESHOLD) return;
            if (!canAttachText || running || outgoing) return;
            const file = new File([text], PASTED_TEXT_FILENAME, {
              type: "text/plain",
            });
            if (
              itemsRef.current.length >= MAX_ATTACHMENTS ||
              file.size > MAX_ATTACHMENT_BYTES
            ) {
              setPickNotice(
                "첨부 한도를 넘어서 붙여넣은 글을 입력창에 넣었어요.",
              );
              return;
            }
            event.preventDefault();
            const target = event.currentTarget;
            const start = target.selectionStart;
            const end = target.selectionEnd;
            void addFiles([file]).then((attached) => {
              if (attached) return;
              // 대화를 만들지 못해 첨부가 빠졌으면 붙여넣은 글을 입력창에 되돌려 다시 보낼 수 있게 한다
              const restored = insertPastedText(target.value, start, end, text);
              changeValue(restored.value, restored.caret);
            });
          }}
          disabled={disabled}
          placeholder="무엇이든 물어보세요"
          className={cn(
            "max-h-[7.5rem] min-h-(--control-height) w-full resize-none overflow-y-auto px-2 py-2",
            "bg-transparent text-base leading-6 outline-none disabled:opacity-50",
          )}
        />
        {value.length >= PASTE_ATTACHMENT_THRESHOLD ? (
          <p
            className={cn(
              "px-2 text-xs",
              remaining < 0 ? "text-destructive" : "text-muted-foreground",
            )}
          >
            {remaining < 0
              ? `${MESSAGE_LENGTH_NOTICE}${canAttachText && !running ? ` ${PASTE_ATTACHMENT_HINT}` : ""}`
              : `${canAttachText ? "" : `${MESSAGE_LENGTH_NOTICE} `}${remaining.toLocaleString("ko-KR")}자 더 쓸 수 있어요`}
          </p>
        ) : null}
        <div
          data-testid="composer-actions"
          className="flex min-w-0 flex-wrap items-center gap-2"
        >
          <AddMenu
            fileInputRef={fileInputRef}
            disabled={disabled}
            acceptsAttachments={acceptsAttachments}
            attachmentsBlocked={running || outgoing !== null}
            onFiles={(event) => void handleFiles(event)}
            documentsBlocked={readsDocuments === false}
            model={{
              data: modelTiers.data,
              onDataChange: modelTiers.setData,
              onOpen: () => void modelTiers.refreshQuota(),
              mode: modelSelectionMode,
              tier: modelTier,
              onChange: saveModelTier,
              onFailedChange: setTierFailed,
              disabled:
                disabled || agentCode.length === 0 || modelChoiceUnknown,
            }}
          />
          <div className="ml-auto flex shrink-0 items-center gap-2">
            {running ? (
              <TooltipButton
                label="중지"
                passEscape
                variant="outline"
                disabled={!canStop}
                onClick={onStop}
                size="icon"
                className="size-9 shrink-0 rounded-full"
              >
                <Square aria-hidden="true" className="size-4 fill-current" />
              </TooltipButton>
            ) : null}
            <TooltipButton
              label="보내기"
              variant="default"
              type="submit"
              disabled={sendDisabled || (running && !canQueue)}
              size="icon"
              className="size-9 shrink-0 rounded-full"
            >
              <ArrowUp aria-hidden="true" className="size-5" />
            </TooltipButton>
          </div>
        </div>
        {tierFailed ? (
          <p
            role="alert"
            data-testid="model-picker-error"
            className="px-2 text-xs text-destructive"
          >
            모델 단계를 바꾸지 못했어요. 잠시 뒤 다시 시도해 주세요.
          </p>
        ) : null}
      </div>
    </form>
  );
}
