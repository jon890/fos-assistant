"use client";

import { Ellipsis } from "lucide-react";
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
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import {
  focusWithoutTooltip,
  TooltipButton,
} from "@/components/ui/tooltip-button";
import { taskMenu, type TaskCard, type TaskCardState } from "@/lib/task-card";
import { touchTarget } from "./touch-target";

/**
 * 그만두기를 부른 결과다. 성공이면 그 카드 안에 보일 한 줄(없으면 null)과 그 뒤 카드가 보일 상태, 실패면 확인 창에 보일 글이다. 카드는 그 상태인
 * 동안만 한 줄을 보인다
 */
export type TaskStopOutcome =
  | { ok: true; notice: string | null; state: TaskCardState }
  | { ok: false; message: string };

/**
 * 맡긴 일 카드의 「⋯」 메뉴다(single-chat-ui spec REQ9). 「진행 내역 보기」 는 늘 있고, 「그만두기」 는 진행 중과 확인 필요 카드에만 있으며
 * 확인 창을 거친다. 확인 창의 「그만두기」 는 답을 받을 때까지 창을 닫지 않는다.
 */
export function TaskCardMenu({
  card,
  onHistory,
  onStop,
  onNotice,
}: {
  card: TaskCard;
  onHistory: (card: TaskCard) => void;
  onStop: (card: TaskCard) => Promise<TaskStopOutcome>;
  /** 그만두기 답의 한 줄과 그 뒤 카드의 상태를 카드에 알린다 */
  onNotice: (notice: { text: string; state: TaskCardState } | null) => void;
}) {
  const [confirming, setConfirming] = useState(false);
  const [stopping, setStopping] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const trigger = useRef<HTMLButtonElement>(null);
  const items = taskMenu(card.state, card.taskId === null);
  // 끝난 일 카드는 고를 항목이 없어 메뉴를 그리지 않는다. 확인 창은 그만두기를 고른 뒤에만 열리므로 함께 숨어도 된다.
  const hidden = items.length === 0 && !confirming;

  async function confirm() {
    setStopping(true);
    setError(null);
    const outcome = await onStop(card);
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

  if (hidden) return null;
  return (
    <>
      {/* 모달로 두면 열린 동안 body 의 pointer-events 가 꺼져 바깥을 누른 첫 클릭이 그 자리에 닿지 않는다(대화 메뉴와 같다). */}
      <DropdownMenu modal={false}>
        <DropdownMenuTrigger asChild>
          <TooltipButton
            ref={trigger}
            label="맡긴 일 메뉴"
            className={touchTarget}
          >
            <Ellipsis aria-hidden="true" />
          </TooltipButton>
        </DropdownMenuTrigger>
        <DropdownMenuContent
          align="end"
          aria-label="맡긴 일 메뉴"
          onCloseAutoFocus={(event) => {
            // Radix 의 기본 되돌리기는 Tooltip 을 연다. 확인 창을 열면 그 창이 초점을 갖는다.
            event.preventDefault();
            if (!confirming) focusWithoutTooltip(trigger.current);
          }}
        >
          {items.includes("history") ? (
            <DropdownMenuItem onSelect={() => onHistory(card)}>
              진행 내역 보기
            </DropdownMenuItem>
          ) : null}
          {items.includes("stop") ? (
            <DropdownMenuItem
              onSelect={() => {
                setError(null);
                setConfirming(true);
              }}
            >
              그만두기
            </DropdownMenuItem>
          ) : null}
        </DropdownMenuContent>
      </DropdownMenu>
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
            focusWithoutTooltip(trigger.current);
          }}
        >
          <AlertDialogTitle>이 일을 그만둘까요?</AlertDialogTitle>
          <AlertDialogDescription className="text-foreground">
            멈춘 일은 다시 시작하지 않아요. 기다리는 승인은 거절돼요.
          </AlertDialogDescription>
          {error ? (
            <p role="alert" className="text-sm text-destructive">
              {error}
            </p>
          ) : null}
          {/* 결정이 둘뿐인 대화 화면의 확인 창이라 두 단추를 같은 폭으로 둔다(warm-companion 스펙 DECISION5). 공용 부품은 고치지 않는다 */}
          <AlertDialogFooter className="grid grid-cols-2 gap-2">
            {/* AlertDialogCancel 로 두어야 Radix 가 창을 열 때 「취소」 에 초점을 준다. */}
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
