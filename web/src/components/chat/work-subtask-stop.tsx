"use client";

import { useRef, useState } from "react";
import {
  AlertDialog,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import type { TaskCard } from "@/lib/task-card";
import type { SubtaskLine, SubtaskLineState } from "@/lib/work-card";
import type { TaskCardActions } from "./task-card";
import { touchTarget } from "./touch-target";

/**
 * 줄의 「그만두기」 단추와 확인 창이다. 확인 창의 「그만두기」 는 답을 받을 때까지 창을 닫지 않고, 실패하면 창에 그 글을 보인다(카드 머리의
 * `TaskCardMenu` 와 같다).
 */
export function SubtaskStop({
  card,
  line,
  actions,
  onNotice,
  focusAfter,
}: {
  card: TaskCard;
  line: SubtaskLine;
  actions: TaskCardActions;
  onNotice: (notice: { text: string; state: SubtaskLineState } | null) => void;
  /** 그만둬 이 단추가 사라진 뒤 포커스를 받을 곳이다 */
  focusAfter: () => HTMLElement | null;
}) {
  const [confirming, setConfirming] = useState(false);
  const [stopping, setStopping] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const trigger = useRef<HTMLButtonElement>(null);

  async function confirm() {
    if (!actions.onStopSubtask) return;
    setStopping(true);
    setError(null);
    const outcome = await actions.onStopSubtask(card, line.subtaskId);
    setStopping(false);
    if (!outcome.ok) {
      setError(outcome.message);
      return;
    }
    setConfirming(false);
    onNotice(
      outcome.notice === null
        ? null
        : { text: outcome.notice, state: outcome.state },
    );
  }

  return (
    <>
      <Button
        ref={trigger}
        type="button"
        variant="link"
        size="xs"
        aria-label={`${line.name} 그만두기`}
        className={touchTarget}
        onClick={() => {
          setError(null);
          setConfirming(true);
        }}
      >
        그만두기
      </Button>
      <AlertDialog
        open={confirming}
        onOpenChange={(open) => {
          if (!open && !stopping) setConfirming(false);
        }}
      >
        <AlertDialogContent
          onEscapeKeyDown={(event) => {
            if (stopping) event.preventDefault();
          }}
          onCloseAutoFocus={(event) => {
            event.preventDefault();
            const target = trigger.current?.isConnected
              ? trigger.current
              : focusAfter();
            target?.focus();
          }}
        >
          <AlertDialogTitle>이 작업을 그만둘까요?</AlertDialogTitle>
          <AlertDialogDescription className="text-foreground">
            이 작업 뒤에 이어지는 작업도 함께 그만둬요. 다른 작업은 계속해요.
          </AlertDialogDescription>
          {error ? (
            <p role="alert" className="text-sm text-destructive">
              {error}
            </p>
          ) : null}
          <AlertDialogFooter className="grid grid-cols-2 gap-2">
            <AlertDialogCancel asChild>
              <Button
                variant="outline"
                className="min-h-11"
                disabled={stopping}
              >
                취소
              </Button>
            </AlertDialogCancel>
            <Button
              variant="destructive"
              className="min-h-11"
              loading={stopping}
              loadingText="그만두는 중"
              onClick={() => void confirm()}
            >
              그만두기
            </Button>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </>
  );
}
