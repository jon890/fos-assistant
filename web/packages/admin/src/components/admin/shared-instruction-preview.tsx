"use client";

import { useRef, useState } from "react";
import { Button } from "@fos/shared/components/ui/button.tsx";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
} from "@fos/shared/components/ui/dialog.tsx";
import { Notice } from "@fos/shared/components/ui/notice.tsx";
import { readInstructionResult } from "./shared-instruction-editor.tsx";
import {
  fetchSharedInstructionPreview,
  PREVIEW_SCOPES,
  type InstructionScopeCode,
  type SharedInstructionPreview,
} from "../../lib/shared-instructions-api.ts";

type Shown =
  | { scope: InstructionScopeCode; preview: SharedInstructionPreview }
  | { scope: InstructionScopeCode; error: string }
  | null;

/**
 * 「공통 지침」 목록의 전체 미리보기다. 실행 종류 하나를 고르면 그 실행에 공통 지침이 실제로 들어가는 순서대로 이어 붙인 글과 글자 수를 보인다
 * (스펙 REQ12). 글은 저장한 글로 Control Plane 이 실행 조립과 같은 함수로 만든다.
 */
export function SharedInstructionPreviewButton() {
  const [open, setOpen] = useState(false);
  const [scope, setScope] = useState<InstructionScopeCode | null>(null);
  const [shown, setShown] = useState<Shown>(null);
  const latest = useRef<InstructionScopeCode | null>(null);

  async function choose(next: InstructionScopeCode) {
    latest.current = next;
    setScope(next);
    setShown(null);
    const result = await readInstructionResult<SharedInstructionPreview>(
      fetchSharedInstructionPreview(next),
    );
    // 그 사이 다른 실행 종류를 골랐으면 늦게 온 응답을 버린다.
    if (latest.current !== next) return;
    setShown(
      result.ok
        ? { scope: next, preview: result.data }
        : { scope: next, error: result.text },
    );
  }

  return (
    <>
      <Button size="sm" variant="outline" onClick={() => setOpen(true)}>
        전체 미리보기
      </Button>
      <Dialog open={open} onOpenChange={setOpen}>
        <DialogContent closeLabel="창 닫기" className="sm:max-w-3xl">
          <DialogHeader>
            <DialogTitle>전체 미리보기</DialogTitle>
            <DialogDescription>
              실행 종류를 고르면 그 실행에 들어가는 공통 지침 전체를 저장한 글로
              보여요. 오늘 날짜, 맡길 수 있는 에이전트 목록, 질문 카드 형식
              안내처럼 실행마다 바뀌는 지시와 기억 구역은 넣지 않았어요.
            </DialogDescription>
          </DialogHeader>
          <fieldset className="flex flex-wrap gap-4 text-sm">
            <legend className="sr-only">실행 종류</legend>
            {PREVIEW_SCOPES.map((item) => (
              <label
                key={item.code}
                className="flex min-h-11 items-center gap-2"
              >
                <input
                  type="radio"
                  name="instruction-preview-scope"
                  className="size-4"
                  checked={scope === item.code}
                  onChange={() => void choose(item.code)}
                />
                {item.label}
              </label>
            ))}
          </fieldset>
          {shown === null ? (
            scope === null ? null : (
              <p role="status" className="text-sm text-muted-foreground">
                불러오는 중이에요
              </p>
            )
          ) : "error" in shown ? (
            <Notice variant="error" role="alert">
              {shown.error}
            </Notice>
          ) : (
            <div className="space-y-2">
              <p className="text-sm tabular-nums" data-testid="preview-chars">
                {`${shown.preview.chars.toLocaleString("ko-KR")}자`}
              </p>
              <pre
                data-testid="preview-text"
                className="max-h-[60vh] overflow-auto rounded-md border border-border p-3 text-xs break-words whitespace-pre-wrap"
              >
                {shown.preview.text}
              </pre>
            </div>
          )}
        </DialogContent>
      </Dialog>
    </>
  );
}
