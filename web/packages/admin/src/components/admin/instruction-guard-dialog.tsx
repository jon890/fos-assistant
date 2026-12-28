"use client";

import { useState } from "react";
import { Button } from "@fos/shared/components/ui/button.tsx";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@fos/shared/components/ui/dialog.tsx";
import { Notice } from "@fos/shared/components/ui/notice.tsx";
import { Textarea } from "@fos/shared/components/ui/textarea.tsx";
import type {
  GuardAnswer,
  InstructionGuard,
  InstructionWrite,
} from "../../lib/instructions-api.ts";
import { LineDiffView } from "./line-diff-view.tsx";

export function InstructionGuardDialog({
  guards,
  before,
  after,
  action,
  busy,
  error,
  onCancel,
  onConfirm,
}: {
  guards: readonly InstructionGuard[];
  before: string;
  after: string;
  action: InstructionWrite["action"];
  busy: boolean;
  error?: string;
  onCancel(): void;
  onConfirm(answers: GuardAnswer[]): void;
}) {
  const [choices, setChoices] = useState<Record<string, "replace" | "remove">>(
    {},
  );
  const [replacements, setReplacements] = useState<Record<string, string>>({});
  const ready = guards.every(
    ({ text }) =>
      choices[text] === "remove" ||
      (choices[text] === "replace" && !!replacements[text]?.trim()),
  );

  return (
    <Dialog
      open
      onOpenChange={(open) => {
        if (!open && !busy) onCancel();
      }}
    >
      <DialogContent
        className="max-h-[85dvh] overflow-y-auto sm:max-w-2xl"
        closeLabel="확인 창 닫기"
        showCloseButton={!busy}
      >
        <DialogHeader>
          <DialogTitle>바뀐 보호 문장 확인</DialogTitle>
          <DialogDescription>
            문장마다 지키던 규칙을 읽고, 보낼 본문에서 어떤 문장을 보호할지 골라
            주세요.
          </DialogDescription>
        </DialogHeader>
        <details open>
          <summary className="min-h-11 cursor-pointer py-3 font-medium">
            저장 전과 후의 본문 비교
          </summary>
          <LineDiffView
            label="저장 전과 후의 본문"
            before={before}
            after={after}
          />
        </details>
        {guards.map(({ text, keeps }, index) => (
          <fieldset
            key={text}
            disabled={busy}
            className="min-w-0 space-y-2 rounded-md border border-border p-3"
          >
            <legend className="px-1 font-medium">보호 문장 {index + 1}</legend>
            <p className="break-words whitespace-pre-wrap">
              기존 문장 · {text}
            </p>
            <p className="break-words text-muted-foreground">
              지키던 것 · {keeps}
            </p>
            <label className="flex min-h-11 items-center gap-2">
              <input
                type="radio"
                name={`guard-${index}`}
                checked={choices[text] === "replace"}
                onChange={() =>
                  setChoices((current) => ({ ...current, [text]: "replace" }))
                }
              />
              새 보호 문장 지정
            </label>
            {choices[text] === "replace" ? (
              <label className="block space-y-2">
                <span>
                  {action === "save"
                    ? "저장할 본문에 있는 온전한 문장"
                    : "되돌릴 본문에 있는 온전한 문장"}
                </span>
                <Textarea
                  value={replacements[text] ?? ""}
                  onChange={(event) => {
                    const value = event.target.value;
                    setReplacements((current) => ({
                      ...current,
                      [text]: value,
                    }));
                  }}
                />
              </label>
            ) : null}
            <label className="flex min-h-11 items-center gap-2">
              <input
                type="radio"
                name={`guard-${index}`}
                checked={choices[text] === "remove"}
                onChange={() =>
                  setChoices((current) => ({ ...current, [text]: "remove" }))
                }
              />
              이 문장을 보호하지 않기
            </label>
          </fieldset>
        ))}
        {error && !busy ? (
          <Notice variant="error" role="alert">
            {error}
          </Notice>
        ) : null}
        <DialogFooter>
          <Button variant="outline" disabled={busy} onClick={onCancel}>
            돌아가기
          </Button>
          <Button
            disabled={!ready}
            loading={busy}
            loadingText="처리하는 중…"
            onClick={() =>
              onConfirm(
                guards.map(({ text }) => ({
                  text,
                  newText:
                    choices[text] === "replace"
                      ? replacements[text].trim()
                      : null,
                })),
              )
            }
          >
            {action === "save" ? "저장" : "되돌리기"}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
