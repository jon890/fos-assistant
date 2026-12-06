"use client";

import Link from "next/link";
import { useState } from "react";
import { Button } from "@/components/ui/button";
import { Textarea } from "@/components/ui/textarea";
import {
  decideMemory,
  editMemory,
  FORGET_UNDO_CONFLICT,
  undoMemoryCapture,
  type MemoryCapture,
} from "@/lib/memory-capture-api";
import {
  captureHeadline,
  documentCapture,
  forgetCapture,
} from "@/lib/memory-capture-headline";

/** 그리는 줄이다. 거절한 기록은 그리지 않는다. */
export function shownCaptures(captures: MemoryCapture[]): MemoryCapture[] {
  return captures.filter((capture) => capture.status !== "REJECTED");
}

type Mode = "edit" | "edit-accept" | null;

type Actions = ReturnType<typeof useCaptureActions>;

/** 기록 한 줄의 고치기 상태와 단추 처리다. 처리를 마치면 `onChanged` 로 목록을 다시 읽는다. */
function useCaptureActions(
  capture: MemoryCapture,
  onChanged: (removedId?: number) => void,
) {
  const [mode, setMode] = useState<Mode>(null);
  const [draft, setDraft] = useState(capture.content);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function run(action: () => Promise<{ ok: boolean; message?: string }>) {
    setBusy(true);
    setError(null);
    const result = await action();
    setBusy(false);
    if (!result.ok) {
      setError(result.message ?? "처리하지 못했어요.");
      return false;
    }
    return true;
  }

  return {
    mode,
    draft,
    busy,
    error,
    setDraft,
    open(next: Exclude<Mode, null>) {
      setDraft(capture.content);
      setMode(next);
    },
    cancel() {
      setMode(null);
      setDraft(capture.content);
      setError(null);
    },
    async undo() {
      const conflict = forgetCapture(capture)
        ? FORGET_UNDO_CONFLICT
        : undefined;
      if (await run(() => undoMemoryCapture(capture.id, conflict)))
        onChanged(capture.id);
    },
    async reject() {
      if (await run(() => decideMemory(capture.memoryId, "reject")))
        onChanged(capture.id);
    },
    async accept() {
      if (await run(() => decideMemory(capture.memoryId, "accept")))
        onChanged();
    },
    async save() {
      const done = await run(async () => {
        const edited = await editMemory(capture.memoryId, {
          content: draft,
          alwaysInject: capture.alwaysInject,
        });
        if (!edited.ok || mode !== "edit-accept") return edited;
        return decideMemory(capture.memoryId, "accept");
      });
      if (done) {
        setMode(null);
        onChanged();
      }
    },
  };
}

/** 본문을 그 자리에서 고치는 칸이다. 고치는 중이 아니면 그리지 않는다. */
function CaptureEditor({ actions }: { actions: Actions }) {
  if (actions.mode === null) return null;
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
          {actions.mode === "edit-accept" ? "저장하고 받아들이기" : "저장"}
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
  const pending = capture.status === "PROPOSED";
  return (
    <div
      data-testid="memory-capture-replaced"
      className="mt-1 text-xs text-muted-foreground"
    >
      <p>
        {pending
          ? `받아들이면 ${titles.length}개를 합쳐요`
          : `${titles.length}개를 합쳤어요`}
      </p>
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

/** 받아들이기를 기다리는 제안 카드다. */
function ProposalCard({
  capture,
  actions,
}: {
  capture: MemoryCapture;
  actions: Actions;
}) {
  return (
    <div
      data-testid="memory-capture"
      data-kind={capture.kind}
      data-status={capture.status}
      className="rounded-md border border-border bg-muted p-3 text-sm"
    >
      <p className="text-xs text-muted-foreground">
        {captureHeadline(capture)}
      </p>
      {capture.externalRead ? (
        <p
          data-testid="memory-capture-external-read"
          className="mt-1 text-xs text-warning"
        >
          바깥 글을 읽은 대화에서 나온 제안이에요
        </p>
      ) : null}
      <p className="mt-1 font-semibold">{capture.title}</p>
      <p className="mt-1 whitespace-pre-wrap">{capture.content}</p>
      <ReplacedTitles capture={capture} />
      <CaptureEditor actions={actions} />
      <CaptureError actions={actions} />
      {actions.mode === null ? (
        <div className="mt-2 flex flex-wrap gap-2">
          <Button
            size="xs"
            data-testid="memory-capture-accept"
            disabled={actions.busy}
            onClick={() => void actions.accept()}
          >
            받아들이기
          </Button>
          {documentCapture(capture) ? null : (
            <Button
              size="xs"
              variant="outline"
              data-testid="memory-capture-edit-accept"
              disabled={actions.busy}
              onClick={() => actions.open("edit-accept")}
            >
              고쳐서 받아들이기
            </Button>
          )}
          <Button
            size="xs"
            variant="outline"
            data-testid="memory-capture-reject"
            disabled={actions.busy}
            onClick={() => void actions.reject()}
          >
            거절
          </Button>
        </div>
      ) : null}
    </div>
  );
}

/** 저장된 기록의 「기억했어요」 줄과 그 본문이다. 제안을 받아들인 줄은 되돌리기가 없다. */
function RememberedLine({
  capture,
  actions,
}: {
  capture: MemoryCapture;
  actions: Actions;
}) {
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
        {actions.mode === null ? (
          <>
            {capture.taskKnowledge ? (
              <Link
                href={`/memory?knowledge=${capture.memoryId}`}
                prefetch={false}
                className="text-xs text-primary underline"
              >
                작업 지식에서 보기
              </Link>
            ) : null}
            {documentCapture(capture) || capture.taskKnowledge ? null : (
              <Button
                size="xs"
                variant="link"
                data-testid="memory-capture-edit"
                disabled={actions.busy}
                onClick={() => actions.open("edit")}
              >
                고치기
              </Button>
            )}
            {capture.kind === "PROPOSED" ||
            (capture.taskKnowledge && !capture.undoable) ? null : (
              <Button
                size="xs"
                variant="link"
                data-testid="memory-capture-undo"
                disabled={actions.busy}
                onClick={() => void actions.undo()}
              >
                되돌리기
              </Button>
            )}
          </>
        ) : null}
      </div>
      {actions.mode !== null || capture.taskKnowledge ? null : (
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
        {capture.undoable ? (
          <Button
            size="xs"
            variant="link"
            data-testid="memory-capture-undo"
            disabled={actions.busy}
            onClick={() => void actions.undo()}
          >
            되돌리기
          </Button>
        ) : null}
      </div>
      <CaptureError actions={actions} />
    </div>
  );
}

/**
 * 기억 기록 한 줄이다. 모델이 쓴 글이라 제목과 본문을 평문으로만 그린다(ADR-009).
 *
 * <p>지우기 기록은 「지웠어요」 줄을, 항목이 `PROPOSED` 면 제안 카드를, 그 밖이면 「기억했어요」 줄을 보인다.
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
  return capture.status === "PROPOSED" ? (
    <ProposalCard capture={capture} actions={actions} />
  ) : (
    <RememberedLine capture={capture} actions={actions} />
  );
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
