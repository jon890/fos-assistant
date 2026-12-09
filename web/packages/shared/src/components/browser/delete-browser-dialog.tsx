"use client";

import {
  AlertDialog,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "../ui/alert-dialog.tsx";
import { Button } from "../ui/button.tsx";

/** 브라우저 지우기의 확인 창이다. 지우는 동안에는 닫히지 않는다. 저장한 로그인의 「끊기」 도 제목과 단추 글을 바꿔 쓴다. */
export function DeleteBrowserDialog({
  title = "브라우저를 지울까요?",
  description,
  busy,
  confirmLabel = "지우기",
  busyLabel = "지우는 중…",
  onCancel,
  onConfirm,
}: {
  title?: string;
  description: string;
  busy: boolean;
  /** 확인 단추의 글이다. 저장한 로그인의 「끊기」 가 바꿔 쓴다 */
  confirmLabel?: string;
  busyLabel?: string;
  onCancel(): void;
  onConfirm(): void;
}) {
  return (
    <AlertDialog
      open
      onOpenChange={(open) => {
        if (!open && !busy) onCancel();
      }}
    >
      <AlertDialogContent>
        <AlertDialogHeader>
          <AlertDialogTitle>{title}</AlertDialogTitle>
          <AlertDialogDescription>{description}</AlertDialogDescription>
        </AlertDialogHeader>
        <AlertDialogFooter>
          <AlertDialogCancel asChild>
            <Button variant="outline" disabled={busy}>
              취소
            </Button>
          </AlertDialogCancel>
          <Button
            variant="destructive"
            loading={busy}
            loadingText={busyLabel}
            onClick={onConfirm}
          >
            {confirmLabel}
          </Button>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  );
}
