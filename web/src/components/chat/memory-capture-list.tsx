"use client";

import Link from "next/link";
import { useState } from "react";
import { cn } from "cn";
import { LINK_CLASS } from "@/lib/link-class";
import { Button } from "@/components/ui/button";
import { Textarea } from "@/components/ui/textarea";
import {
  CaptureChangesButton,
  CaptureChangesPanel,
  useCaptureChanges,
} from "@/components/chat/memory-capture-changes";
import { CaptureContent } from "@/components/chat/memory-capture-content";
import {
  MEMORY_REVISION_CONFLICT,
  updateMemory,
  type MemoryApiResult,
} from "@/lib/memory-api";
import {
  FORGET_UNDO_CONFLICT,
  undoMemoryCapture,
  type MemoryCapture,
} from "@/lib/memory-capture-api";
import {
  captureHeadline,
  documentCapture,
  forgetCapture,
} from "@/lib/memory-capture-headline";

/**
 * 그리는 줄이다. 거절한 기록과 남은 제안은 그리지 않는다. 받아들이기와 거절이 없어졌고 남은 제안은 하루 정리가 처리한다
 * (기억 저장 기준 스펙 REQ2).
 */
export function shownCaptures(captures: MemoryCapture[]): MemoryCapture[] {
  return captures.filter(
    (capture) =>
      capture.status !== "REJECTED" &&
      capture.status !== "PROPOSED" &&
      capture.kind !== "PROPOSED",
  );
}

type Actions = ReturnType<typeof useCaptureActions>;

/**
 * 기록 한 줄의 고치기 상태와 단추 처리다. 처리를 마치면 `onChanged` 로 목록을 다시 읽는다.
 *
 * <p>고칠 때 보내는 버전 번호는 고치는 칸을 연 때의 값이다. 고치는 사이 목록이 다시 읽혀도 쓰던 글이 새 본문을 덮지 않는다. 그사이 기억이
 * 바뀌었으면 쓰던 글을 남기고, 취소할 때 최신 목록을 읽는다.
 */
function useCaptureActions(
  capture: MemoryCapture,
  onChanged: (removedId?: number) => void,
) {
  /** 고치는 칸을 연 때의 버전 번호다. 고치는 중이 아니면 null 이다. */
  const [revision, setRevision] = useState<number | null>(null);
  const [stale, setStale] = useState(false);
  const [draft, setDraft] = useState(capture.content);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function run<T>(action: () => Promise<MemoryApiResult<T>>) {
    setBusy(true);
    setError(null);
    const result = await action();
    setBusy(false);
    if (!result.ok) setError(result.message);
    return result;
  }

  return {
    editing: revision !== null,
    draft,
    busy,
    error,
    setDraft,
    open() {
      setDraft(capture.content);
      setRevision(capture.revision);
      setStale(false);
    },
    cancel() {
      setRevision(null);
      setDraft(capture.content);
      setError(null);
      if (stale) onChanged();
    },
    async undo() {
      const conflict = forgetCapture(capture)
        ? FORGET_UNDO_CONFLICT
        : undefined;
      const result = await run(() => undoMemoryCapture(capture.id, conflict));
      if (result.ok) onChanged(capture.id);
    },
    async save() {
      if (revision === null) return;
      const result = await run(() =>
        updateMemory(capture.memoryId, {
          content: draft,
          alwaysInject: capture.alwaysInject,
          expectedRevision: revision,
        }),
      );
      if (result.ok) {
        setRevision(null);
        onChanged();
      } else if (result.code === MEMORY_REVISION_CONFLICT) {
        setStale(true);
      }
    },
  };
}

/** 본문을 그 자리에서 고치는 칸이다. 고치는 중이 아니면 그리지 않는다. */
function CaptureEditor({ actions }: { actions: Actions }) {
  if (!actions.editing) return null;
  return (
    <div className="mt-2 flex flex-col gap-2">
      <Textarea
        aria-label="기억 내용"
        value={actions.draft}
        onChange={(event) => actions.setDraft(event.target.value)}
      />
      <div className="flex gap-2">
        <Button
          size="xs"
          data-testid="memory-capture-save"
          disabled={actions.busy || actions.draft.trim() === ""}
          loading={actions.busy}
          loadingText="저장하는 중"
          onClick={() => void actions.save()}
        >
          저장
        </Button>
        <Button
          size="xs"
          variant="outline"
          disabled={actions.busy}
          onClick={actions.cancel}
        >
          취소
        </Button>
      </div>
    </div>
  );
}

/**
 * 합친 옛 기억의 제목이다. 합친 글에서 사실이 빠졌는지 대조하게 보인다(스펙 DECISION24). 합치기가 아니면 그리지 않는다.
 * 모델이 쓴 제목이라 평문으로만 그린다(ADR-009).
 */
function ReplacedTitles({ capture }: { capture: MemoryCapture }) {
  const titles = capture.replacedTitles ?? [];
  if (titles.length === 0) return null;
  return (
    <div
      data-testid="memory-capture-replaced"
      className="mt-1 text-xs text-muted-foreground"
    >
      <p>{`${titles.length}개를 합쳤어요`}</p>
      <ul className="list-disc pl-4">
        {titles.map((title, index) => (
          <li key={`${index}-${title}`} className="break-words">
            {title}
          </li>
        ))}
      </ul>
    </div>
  );
}

function CaptureError({ actions }: { actions: Actions }) {
  return actions.error ? (
    <p role="alert" className="mt-1 text-xs text-destructive">
      {actions.error}
    </p>
  ) : null;
}

function UndoButton({ actions }: { actions: Actions }) {
  return (
    <Button
      size="xs"
      variant="link"
      data-testid="memory-capture-undo"
      disabled={actions.busy}
      onClick={() => void actions.undo()}
    >
      되돌리기
    </Button>
  );
}

type CaptureLink = { href: string; label: string };

function OpenLink({ link }: { link: CaptureLink }) {
  return (
    <Link
      href={link.href}
      prefetch={false}
      data-testid="memory-capture-open"
      className={cn(LINK_CLASS, "text-xs")}
    >
      {link.label}
    </Link>
  );
}

/**
 * 줄에서 그 항목을 여는 링크다. 작업 요령은 작업 지식 목록에서, 개인 지식 문서의 저장과 고침은 기억 화면에서 연다. 짧은 기억과 보관 줄은
 * 지금대로 본문을 그 자리에 보이므로 링크가 없다.
 */
function captureLink(capture: MemoryCapture): CaptureLink | null {
  if (capture.taskKnowledge)
    return {
      href: `/memory?knowledge=${capture.memoryId}`,
      label: "작업 지식에서 보기",
    };
  if (documentCapture(capture) && capture.kind !== "ARCHIVED")
    return {
      href: `/memory?memory=${capture.memoryId}`,
      label: "기억에서 보기",
    };
  return null;
}

/**
 * 고친 기억의 줄이다. 둘째 줄은 비서가 쓴 바뀐 점 한 줄이고 없으면 그리지 않는다. 모델이 쓴 글이라 평문으로만 그린다(ADR-009). 본문은 다시 보이지 않고 바뀐 곳만 누를 때 펼친다. 고치기는 기억 화면에서 한다. 작업 요령의 고친 줄은 이 줄로 그리지 않는다.
 */
function UpdatedLine({
  capture,
  actions,
}: {
  capture: MemoryCapture;
  actions: Actions;
}) {
  const link = captureLink(capture);
  const changes = useCaptureChanges(capture);
  return (
    <div
      data-testid="memory-capture"
      data-kind={capture.kind}
      data-status={capture.status}
      className="text-sm text-muted-foreground"
    >
      <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
        <span className="min-w-0 break-words text-foreground">
          <span className="font-semibold">{captureHeadline(capture)}</span>
          {`: ${capture.title}`}
        </span>
        <CaptureChangesButton state={changes} />
        {link ? <OpenLink link={link} /> : null}
        {capture.undoable === false ? null : <UndoButton actions={actions} />}
      </div>
      {capture.changeNote ? (
        <p
          data-testid="memory-capture-note"
          className="mt-1 break-words text-foreground"
        >
          {capture.changeNote}
        </p>
      ) : null}
      <CaptureChangesPanel state={changes} />
      <ReplacedTitles capture={capture} />
      <CaptureError actions={actions} />
    </div>
  );
}

/**
 * 저장된 기록의 「기억했어요」 줄이다. 짧은 기억만 본문을 보이고, 작업 요령과 개인 지식 문서는 한 줄과 여는 링크만 둔다(사용자 결정
 * 2026-12-11). 제안을 받아들인 줄은 되돌리기가 없다.
 */
function RememberedLine({
  capture,
  actions,
}: {
  capture: MemoryCapture;
  actions: Actions;
}) {
  const link = captureLink(capture);
  return (
    <div
      data-testid="memory-capture"
      data-kind={capture.kind}
      data-status={capture.status}
      className="text-sm text-muted-foreground"
    >
      <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
        <span className="min-w-0 break-words">
          {captureHeadline(capture)}
          {capture.taskKnowledge ? null : `: ${capture.title}`}
        </span>
        {!actions.editing ? (
          <>
            {link ? <OpenLink link={link} /> : null}
            {documentCapture(capture) || capture.taskKnowledge ? null : (
              <Button
                size="xs"
                variant="link"
                data-testid="memory-capture-edit"
                disabled={actions.busy}
                onClick={actions.open}
              >
                고치기
              </Button>
            )}
            {(
              capture.taskKnowledge
                ? !capture.undoable
                : capture.undoable === false
            ) ? null : (
              <UndoButton actions={actions} />
            )}
          </>
        ) : null}
      </div>
      {actions.editing || link ? null : capture.kind === "CREATED" ? (
        <CaptureContent content={capture.content} />
      ) : (
        <p
          data-testid="memory-capture-content"
          className="mt-1 whitespace-pre-wrap break-words text-foreground"
        >
          {capture.content}
        </p>
      )}
      <ReplacedTitles capture={capture} />
      <CaptureEditor actions={actions} />
      <CaptureError actions={actions} />
    </div>
  );
}

/**
 * 대화에서 기억을 지운 「지웠어요」 줄이다. 지운 글이 다시 보이지 않게 본문은 없고, 제목은 API 가 줄 때만 보인다. 고치기는 없고, 되돌릴 수
 * 있는 동안만 되돌리기를 보인다.
 */
function ForgottenLine({
  capture,
  actions,
}: {
  capture: MemoryCapture;
  actions: Actions;
}) {
  const headline = captureHeadline(capture);
  return (
    <div
      data-testid="memory-capture"
      data-kind={capture.kind}
      data-status={capture.status}
      className="text-sm text-muted-foreground"
    >
      <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
        <span className="min-w-0 break-words">
          {capture.title ? `${headline}: ${capture.title}` : headline}
        </span>
        {capture.undoable ? <UndoButton actions={actions} /> : null}
      </div>
      <CaptureError actions={actions} />
    </div>
  );
}

/**
 * 기억 기록 한 줄이다. 모델이 쓴 글이라 제목과 본문을 평문으로만 그린다(ADR-009).
 *
 * <p>지우기 기록은 「지웠어요」 줄을, 고친 기억은 바뀐 곳을 여는 줄을, 그 밖이면 「기억했어요」 줄을 보인다.
 */
function MemoryCaptureRow({
  capture,
  onChanged,
}: {
  capture: MemoryCapture;
  onChanged(removedId?: number): void;
}) {
  const actions = useCaptureActions(capture, onChanged);
  if (forgetCapture(capture)) {
    return <ForgottenLine capture={capture} actions={actions} />;
  }
  if (capture.kind === "UPDATED" && !capture.taskKnowledge) {
    // 버전이 바뀌면 펼친 비교와 이전 요청의 늦은 응답을 함께 버린다.
    return (
      <UpdatedLine key={capture.revision} capture={capture} actions={actions} />
    );
  }
  return <RememberedLine capture={capture} actions={actions} />;
}

/** 한 답 아래에 그 답의 기억 기록을 모아 보인다. 보일 줄이 없으면 아무것도 그리지 않는다. */
export function MemoryCaptureList({
  captures,
  onChanged,
}: {
  captures: MemoryCapture[];
  onChanged(removedId?: number): void;
}) {
  const shown = shownCaptures(captures);
  if (shown.length === 0) return null;
  return (
    <li
      data-testid="memory-captures"
      aria-label="기억 기록"
      className="-mt-4 flex flex-col gap-2 pl-10"
    >
      {shown.map((capture) => (
        <MemoryCaptureRow
          key={capture.id}
          capture={capture}
          onChanged={onChanged}
        />
      ))}
    </li>
  );
}
