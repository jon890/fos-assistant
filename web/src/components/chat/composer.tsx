"use client";

import { useEffect, useRef, useState } from "react";
import { ArrowUp, Square } from "lucide-react";
import { TooltipButton } from "@/components/ui/tooltip-button";
import { cn } from "cn";
import { ReplyPreview } from "./reply-box";
import { SkillCommandMenu } from "./skill-command-menu";
import { skillOptionId } from "./skill-command";
import { ModelTierPicker } from "./model-picker";
import { SharedQuotaNotice } from "./shared-quota-notice";
import { useModelTiers } from "./use-model-tiers";
import { Props } from "./composer-types";
import { AttachMenu } from "./attach-menu";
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
    skillNames,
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
        void trySend();
      }}
      className="mx-auto w-full max-w-3xl pt-3"
    >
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

      {/* 입력창은 두 줄이다. 위 줄은 글 칸, 아래 줄은 왼쪽에 「＋」 와 모델 단계, 오른쪽에 중지와 보내기다
          (docs/features/chat/app-shell/spec.md 의 REQ8). 입력창 밖에 따로 떠 있는 줄을 두지 않는다. */}
      <div
        data-testid="composer-shell"
        className={cn(
          "relative flex flex-col gap-1 px-2 pt-1.5 pb-2",
          "rounded-2xl border border-input bg-card shadow-float has-[textarea:focus-visible]:control-focus focus-within:border-ring",
        )}
      >
        {skillNames && skillMenuOpen && skillQuery !== null ? (
          <SkillCommandMenu
            id={skillListId}
            names={skillNames}
            descriptions={skillDescriptions}
            query={skillQuery}
            activeIndex={activeSkillIndex}
            onPick={pickSkill}
          />
        ) : null}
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
          {acceptsAttachments ? (
            <AttachMenu
              fileInputRef={fileInputRef}
              disabled={disabled || running || outgoing !== null}
              onFiles={(event) => void handleFiles(event)}
              documentsBlocked={readsDocuments === false}
            />
          ) : null}
          {/* 글자를 크게 하면 단계 이름이 잘리는 대신 오른쪽 단추가 다음 줄로 내려간다. */}
          <div className="flex max-w-max min-w-0 shrink grow basis-18">
            <ModelTierPicker
              data={modelTiers.data}
              onDataChange={modelTiers.setData}
              onOpen={() => void modelTiers.refreshQuota()}
              mode={modelSelectionMode}
              tier={modelTier}
              onChange={saveModelTier}
              onFailedChange={setTierFailed}
              disabled={
                disabled || agentCode.length === 0 || modelChoiceUnknown
              }
            />
          </div>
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
      </div>
      {tierFailed ? (
        <p
          role="alert"
          data-testid="model-picker-error"
          className="mt-1 px-2 text-xs text-destructive"
        >
          모델 단계를 바꾸지 못했어요. 잠시 뒤 다시 시도해 주세요.
        </p>
      ) : null}
    </form>
  );
}
