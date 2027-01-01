"use client";

import { useEffect, useState } from "react";
import { Button } from "@fos/shared/components/ui/button.tsx";
import { Label } from "@fos/shared/components/ui/label.tsx";
import { Notice } from "@fos/shared/components/ui/notice.tsx";
import { PageFrame } from "@fos/shared/components/ui/page-frame.tsx";
import {
  ListSkeleton,
  LoadFailure,
} from "@fos/shared/components/ui/page-state.tsx";
import { Textarea } from "@fos/shared/components/ui/textarea.tsx";
import {
  fetchInstruction,
  INSTRUCTION_KINDS,
  readInstructionResult,
  writeInstruction,
  type GuardAnswer,
  type InstructionDetail,
  type InstructionGuard,
  type InstructionWrite,
} from "../../lib/instructions-api.ts";
import { InstructionGuardDialog } from "./instruction-guard-dialog.tsx";
import { LineDiffView } from "./line-diff-view.tsx";
import { SharedInstructionEval } from "./shared-instruction-eval.tsx";
import { SharedInstructionHistory } from "./shared-instruction-history.tsx";

const BACK = { href: "/admin/instructions", label: "지시문" };

type Message = { error: boolean; text: string };
type WriteAttempt = { write: InstructionWrite; draft: string };
type Confirmation = {
  attempt: WriteAttempt;
  guards: readonly InstructionGuard[];
  previousAnswers: GuardAnswer[];
  error?: string;
};

export function SharedInstructionEditor({
  instructionKey,
  viewerId,
}: {
  instructionKey: string;
  viewerId: number;
}) {
  const [result, setResult] = useState<Awaited<
    ReturnType<typeof readInstructionResult<InstructionDetail>>
  > | null>(null);
  const [load, setLoad] = useState(0);

  useEffect(() => {
    let active = true;
    void readInstructionResult<InstructionDetail>(
      fetchInstruction(instructionKey),
    ).then((loaded) => {
      if (active) setResult(loaded);
    });
    return () => {
      active = false;
    };
  }, [instructionKey, load]);

  if (result?.ok)
    return <InstructionEditor initial={result.data} viewerId={viewerId} />;
  return (
    <PageFrame title="지시문" back={BACK} titlePending={result === null}>
      {result === null ? (
        <ListSkeleton rows={4} />
      ) : (
        <LoadFailure
          message={result.text}
          onRetry={() => {
            setResult(null);
            setLoad((value) => value + 1);
          }}
        />
      )}
    </PageFrame>
  );
}

function InstructionEditor({
  initial,
  viewerId,
}: {
  initial: InstructionDetail;
  viewerId: number;
}) {
  const [detail, setDetail] = useState(initial);
  const [draft, setDraft] = useState(initial.instruction.body);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<Message | null>(null);
  const [conflict, setConflict] = useState(false);
  const [reloadError, setReloadError] = useState<string | null>(null);
  const [confirmation, setConfirmation] = useState<Confirmation | null>(null);

  const instruction = detail.instruction;
  const hasDraft = draft !== instruction.body;
  const blocked = busy || reloadError !== null || confirmation !== null;

  async function readCurrent() {
    setBusy(true);
    const result = await readInstructionResult<InstructionDetail>(
      fetchInstruction(instruction.key),
    );
    if (result.ok) {
      setDetail(result.data);
      setDraft((current) =>
        current === instruction.body ? result.data.instruction.body : current,
      );
      setReloadError(null);
      setConflict(true);
    } else {
      setReloadError(result.text);
    }
    setBusy(false);
  }

  async function apply(attempt: WriteAttempt, answers?: GuardAnswer[]) {
    setBusy(true);
    setMessage(null);
    const { write } = attempt;
    const result = await readInstructionResult<InstructionDetail>(
      writeInstruction(instruction.key, write, answers),
    );
    if (result.ok) {
      setConfirmation(null);
      setDetail(result.data);
      setDraft((current) =>
        current === attempt.draft ? result.data.instruction.body : current,
      );
      setConflict(false);
      setMessage({
        error: false,
        text:
          write.action === "save"
            ? "저장했어요. 다음 실행부터 이 글이 들어가요."
            : `이전 글로 되돌렸어요. 기준 버전 ${write.version.revision}`,
      });
    } else if (
      result.code === "INSTRUCTION_CONFIRM_REQUIRED" &&
      result.guards?.length
    ) {
      setConfirmation({
        attempt,
        guards: result.guards,
        previousAnswers: answers ?? [],
      });
    } else if (result.code === "SHARED_INSTRUCTION_CONFLICT") {
      setConfirmation(null);
      setMessage({
        error: true,
        text: "다른 관리자가 먼저 저장했어요. 지금 글을 확인한 뒤 다시 시도해 주세요.",
      });
      await readCurrent();
    } else if (confirmation) {
      setConfirmation({ ...confirmation, error: result.text });
    } else {
      setMessage({ error: true, text: result.text });
    }
    setBusy(false);
  }

  return (
    <PageFrame
      title={instruction.title}
      description={`${INSTRUCTION_KINDS[instruction.kind]} · ${instruction.usedBy}`}
      back={BACK}
    >
      <div className="space-y-6">
        {message ? (
          <Notice
            variant={message.error ? "error" : "success"}
            role={message.error ? "alert" : "status"}
          >
            {message.text}
          </Notice>
        ) : null}
        {reloadError ? (
          <LoadFailure
            message={reloadError}
            onRetry={() => void readCurrent()}
          />
        ) : null}
        <InstructionWarnings detail={detail} />
        <section aria-label="본문 고치기" className="space-y-2">
          <Label htmlFor="instruction-body">본문</Label>
          <Textarea
            id="instruction-body"
            className="min-h-64 font-mono text-sm"
            value={draft}
            onChange={(event) => setDraft(event.target.value)}
          />
          <p className="text-sm tabular-nums">
            {draftLength(draft, instruction.chars)}
          </p>
          <p className="text-xs text-muted-foreground">
            늘어난 글은 이 지시문을 쓰는 실행의 모델 입력에 매번 들어가요.
          </p>
          <Button
            disabled={
              blocked ||
              !draft.trim() ||
              draft.trimEnd() === instruction.body.trimEnd()
            }
            loading={busy}
            loadingText="처리하는 중…"
            onClick={() =>
              void apply({
                draft,
                write: {
                  action: "save",
                  body: draft,
                  revision: instruction.revision,
                },
              })
            }
          >
            저장
          </Button>
          {conflict && hasDraft ? (
            <LineDiffView
              label="지금 저장된 글과 쓰던 글의 차이"
              before={instruction.body}
              after={draft}
            />
          ) : null}
        </section>
        <SharedInstructionHistory
          detail={detail}
          busy={blocked}
          hasDraft={hasDraft}
          onRestore={(version) =>
            void apply({
              draft,
              write: {
                action: "restore",
                version,
                revision: instruction.revision,
              },
            })
          }
        />
        <SharedInstructionEval
          qualityBundles={instruction.qualityBundles}
          viewerId={viewerId}
        />
        {confirmation ? (
          <InstructionGuardDialog
            guards={confirmation.guards}
            before={instruction.body}
            after={
              confirmation.attempt.write.action === "save"
                ? confirmation.attempt.write.body
                : confirmation.attempt.write.version.body
            }
            action={confirmation.attempt.write.action}
            busy={busy}
            error={confirmation.error}
            onCancel={() => setConfirmation(null)}
            onConfirm={(answers) => {
              const answered = new Set(answers.map(({ text }) => text));
              const previous = confirmation.previousAnswers.filter(
                ({ text }) => !answered.has(text),
              );
              void apply(confirmation.attempt, [...previous, ...answers]);
            }}
          />
        ) : null}
      </div>
    </PageFrame>
  );
}

function draftLength(draft: string, chars: number): string {
  const delta = draft.length - chars;
  const current = `지금 ${draft.length.toLocaleString("ko-KR")}자`;
  if (delta === 0) return current;
  const sign = delta > 0 ? "+" : "-";
  return `${current} · 고치기 전보다 ${sign}${Math.abs(delta).toLocaleString("ko-KR")}자`;
}

function InstructionWarnings({ detail }: { detail: InstructionDetail }) {
  const { instruction } = detail;
  return (
    <div className="space-y-2">
      {instruction.warning ? (
        <Notice variant="warning" role="note">
          {instruction.warning}
        </Notice>
      ) : null}
      {instruction.guards > 0 ? (
        <Notice variant="warning" role="note">
          {instruction.changedGuards > 0
            ? `바뀐 보호 문장이 ${instruction.changedGuards}개 있어요.`
            : "안전 규칙이 든 지시문이에요."}
        </Notice>
      ) : null}
      {detail.guards.length > 0 ? (
        <details className="space-y-2 text-sm">
          <summary className="min-h-11 cursor-pointer py-3 font-medium">
            보호 문장 보기
          </summary>
          <ul className="space-y-2">
            {detail.guards.map((guard) => (
              <li
                key={guard.text}
                className="rounded-md border border-border p-3"
              >
                <p className="break-words whitespace-pre-wrap">{guard.text}</p>
                <p className="break-words text-muted-foreground">
                  {guard.keeps}
                </p>
                {guard.changed ? (
                  <p className="font-medium text-warning">바뀌거나 빠진 문장</p>
                ) : null}
              </li>
            ))}
          </ul>
        </details>
      ) : null}
    </div>
  );
}
