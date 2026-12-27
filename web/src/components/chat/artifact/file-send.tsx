"use client";

import { useEffect, useRef, useState } from "react";
import {
  AlertDialog,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import {
  FILE_SEND_UNKNOWN,
  fileSendErrorMessage,
  type FileSendPreview,
  type FileSendResult,
  type FileSendTarget,
} from "@/lib/file-send";
import {
  fetchFileSendTargets,
  previewFileSend,
  sendFile,
} from "@/lib/file-send-api";
import { formatSize } from "@/lib/workspace-file";

/** 파일을 본인에게 보낼 수 있는 내 연결이다. 읽지 못하면 단추를 그리지 않을 뿐 파일 줄은 그대로 쓴다. */
export function useFileSendTargets(enabled: boolean): FileSendTarget[] {
  const [targets, setTargets] = useState<FileSendTarget[]>([]);
  useEffect(() => {
    if (!enabled) return;
    const abort = new AbortController();
    void (async () => {
      try {
        const response = await fetchFileSendTargets(abort.signal);
        if (response.ok)
          setTargets((await response.json()) as FileSendTarget[]);
      } catch {
        // 화면을 떠났거나 읽지 못했다
      }
    })();
    return () => abort.abort();
  }, [enabled]);
  return targets;
}

async function errorMessage(response: Response): Promise<string> {
  const body = (await response.json().catch(() => null)) as {
    code?: string;
  } | null;
  return fileSendErrorMessage(body?.code ?? "");
}

type Step =
  | { kind: "loading" }
  | { kind: "confirm"; preview: FileSendPreview; sending: boolean }
  | { kind: "done"; title: string; message: string };

const failed = (message: string): Step => ({
  kind: "done",
  title: "보내지 못했어요",
  message,
});

/** 서버가 요청을 거절한 4xx 만 보내지 않은 것이다. 나머지는 보냈을 수 있어 다시 보내라고 하지 않는다. */
async function send(ticket: string): Promise<Step> {
  const unknown: Step = {
    kind: "done",
    title: "보냈는지 알 수 없어요",
    message: FILE_SEND_UNKNOWN,
  };
  try {
    const response = await sendFile(ticket);
    if (response.status >= 400 && response.status < 500)
      return failed(await errorMessage(response));
    if (!response.ok) return unknown;
    const result = (await response.json()) as FileSendResult;
    return result.confirmed
      ? {
          kind: "done",
          title: "보냈어요",
          message: `${result.address} 로 보냈어요.`,
        }
      : unknown;
  } catch {
    return unknown;
  }
}

/**
 * 파일 하나를 연결한 본인에게 보내는 자리다. 그 연결의 상한을 넘는 파일은 눌러도 거절되므로 단추 대신 까닭과 내려받으라는 안내를 보인다.
 * 상한은 서버가 연결마다 준 값이다.
 */
export function FileSend({
  target,
  fileId,
  fileName,
  byteSize,
}: {
  target: FileSendTarget;
  fileId: number;
  fileName: string;
  byteSize: number;
}) {
  if (byteSize > target.maxBytes)
    return (
      <span
        data-testid="file-send-too-large"
        className="basis-full text-xs text-muted-foreground"
      >
        파일이 {formatSize(target.maxBytes)} 를 넘어 「{target.label}」 를 쓸 수
        없어요. 내려받아 주세요.
      </span>
    );
  return <FileSendButton target={target} fileId={fileId} fileName={fileName} />;
}

/** 누르면 보낼 주소와 파일을 보이고, 한 번 더 눌러야 보낸다. */
function FileSendButton({
  target,
  fileId,
  fileName,
}: {
  target: FileSendTarget;
  fileId: number;
  fileName: string;
}) {
  const [step, setStep] = useState<Step | null>(null);
  const button = useRef<HTMLButtonElement>(null);

  async function open() {
    if (step) return;
    setStep({ kind: "loading" });
    try {
      const response = await previewFileSend(target.connectorId, fileId);
      setStep(
        response.ok
          ? {
              kind: "confirm",
              preview: (await response.json()) as FileSendPreview,
              sending: false,
            }
          : failed(await errorMessage(response)),
      );
    } catch {
      setStep(failed(fileSendErrorMessage("")));
    }
  }

  return (
    <>
      <button
        ref={button}
        type="button"
        aria-label={`${target.label}: ${fileName}`}
        // disabled 로 막으면 키보드 위치를 잃어 창을 닫은 뒤 돌아올 자리가 없다
        aria-disabled={step?.kind === "loading"}
        onClick={() => void open()}
        className="touch-area shrink-0 text-xs underline-offset-4 hover:underline aria-disabled:opacity-50"
      >
        {target.label}
      </button>
      {step && step.kind !== "loading" && (
        <FileSendDialog
          step={step}
          onClose={() => setStep(null)}
          onClosed={() => button.current?.focus()}
          onSend={(preview) => {
            setStep({ kind: "confirm", preview, sending: true });
            void send(preview.ticket).then(setStep);
          }}
        />
      )}
    </>
  );
}

function FileSendDialog({
  step,
  onClose,
  onClosed,
  onSend,
}: {
  step: Exclude<Step, { kind: "loading" }>;
  onClose(): void;
  onClosed(): void;
  onSend(preview: FileSendPreview): void;
}) {
  const sending = step.kind === "confirm" && step.sending;
  return (
    <AlertDialog
      open
      onOpenChange={(open) => {
        if (!open && !sending) onClose();
      }}
    >
      <AlertDialogContent
        data-testid="file-send-dialog"
        onCloseAutoFocus={(event) => {
          event.preventDefault();
          onClosed();
        }}
      >
        <AlertDialogHeader>
          <AlertDialogTitle>
            {step.kind === "confirm" ? "이 주소로 보낼까요?" : step.title}
          </AlertDialogTitle>
          <AlertDialogDescription className="break-all">
            {step.kind === "confirm"
              ? `${step.preview.address} 로 ${step.preview.fileName} (${formatSize(step.preview.byteSize)}) 파일을 보내요.`
              : step.message}
          </AlertDialogDescription>
        </AlertDialogHeader>
        <AlertDialogFooter>
          <AlertDialogCancel asChild>
            <Button variant="outline" disabled={sending}>
              {step.kind === "confirm" ? "취소" : "닫기"}
            </Button>
          </AlertDialogCancel>
          {step.kind === "confirm" && (
            <Button
              loading={sending}
              loadingText="보내는 중"
              onClick={() => onSend(step.preview)}
            >
              보내기
            </Button>
          )}
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  );
}
