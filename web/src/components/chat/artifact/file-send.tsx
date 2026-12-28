"use client";

import { useEffect, useRef, useState } from "react";
import {
  FILE_SEND_UNKNOWN,
  fileSendErrorMessage,
  type FileSendResult,
  type FileSendTarget,
} from "@/lib/file-send";
import { fetchFileSendTargets, sendFile } from "@/lib/file-send-api";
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

/** 서버가 요청을 거절한 4xx 만 보내지 않은 것이다. 나머지는 보냈을 수 있어 다시 보내라고 하지 않는다. */
async function send(connectorId: string, fileId: number): Promise<string> {
  try {
    const response = await sendFile(connectorId, fileId);
    if (response.status >= 400 && response.status < 500)
      return await errorMessage(response);
    if (!response.ok) return FILE_SEND_UNKNOWN;
    const result = (await response.json()) as FileSendResult;
    return result.confirmed
      ? `${result.address} 로 보냈어요.`
      : FILE_SEND_UNKNOWN;
  } catch {
    return FILE_SEND_UNKNOWN;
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

/** 누르면 확인 창 없이 바로 보내고 결과를 줄 아래에 보인다. 보내는 동안 다시 눌러도 한 번만 보낸다. */
function FileSendButton({
  target,
  fileId,
  fileName,
}: {
  target: FileSendTarget;
  fileId: number;
  fileName: string;
}) {
  const [sending, setSending] = useState(false);
  const [message, setMessage] = useState("");
  // 화면이 다시 그려지기 전에 이어 누른 것도 막는다
  const busy = useRef(false);

  async function press() {
    if (busy.current) return;
    busy.current = true;
    setSending(true);
    setMessage("");
    setMessage(await send(target.connectorId, fileId));
    setSending(false);
    busy.current = false;
  }

  return (
    <>
      <button
        type="button"
        aria-label={`${target.label}: ${fileName}`}
        // disabled 로 막으면 키보드 위치를 잃는다
        aria-disabled={sending}
        onClick={() => void press()}
        className="touch-area shrink-0 text-xs underline-offset-4 hover:underline aria-disabled:opacity-50"
      >
        {sending ? "보내는 중" : target.label}
      </button>
      <span
        role="status"
        data-testid="file-send-result"
        className="basis-full text-xs break-all text-muted-foreground empty:hidden"
      >
        {message}
      </span>
    </>
  );
}
