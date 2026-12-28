"use client";

import { useEffect, useId, useRef, useState } from "react";
import { Button } from "@fos/shared/components/ui/button.tsx";
import type { PersonalCategory } from "@fos/shared/lib/model-tiers.ts";
import { ADDED_MODELS_MAX, saveAddedModel } from "../../lib/added-models.ts";
import type { SaveLock } from "./personal-category-settings.tsx";

type Props = {
  category: PersonalCategory;
  /** 단계 저장과 겹치지 않게 하는 잠금이다 */
  lock: SaveLock;
  /** 저장한 뒤의 범주다. 고치던 단계와 켜기는 부르는 쪽이 지킨다 */
  onSaved(saved: PersonalCategory): void;
};

type Message = {
  kind: "DONE" | "FAILED" | "NAME";
  text: string;
};

const FAILED = "저장하지 못했어요. 잠시 뒤 다시 시도해 주세요.";
const UNREAD =
  "저장했지만 바뀐 목록을 다시 읽지 못했어요. 화면을 새로고침해 주세요.";

/** 추가를 거절한 까닭마다 입력칸에 붙이는 글이다. 여기 없는 까닭은 이름의 문제가 아니다 */
const ADD_REFUSALS: Partial<Record<string, string>> = {
  REJECTED:
    "이름 형식이 맞지 않아 추가하지 않았어요. 제공사가 쓰는 모델 이름을 그대로 넣어 주세요.",
  MODEL_NO_IMAGE_INPUT:
    "사진을 받지 않는 모델이라 추가하지 않았어요. 사진을 받는 모델을 넣어 주세요.",
  MODEL_NO_TEXT_OUTPUT:
    "글로 답하지 않는 모델이라 추가하지 않았어요. 글로 답하는 모델을 넣어 주세요.",
};

/** 목록에 없는 모델을 이름으로 추가하고 지우는 칸이다. 누르는 즉시 저장한다 */
export function AddedModels({ category, lock, onSaved }: Props) {
  const [name, setName] = useState("");
  /** `NAME` 은 입력한 이름의 문제라 입력칸에 붙이고, 나머지는 저장의 결과다 */
  const [message, setMessage] = useState<Message | null>(null);
  const input = useRef<HTMLInputElement>(null);
  /** 저장이 끝나면 초점을 옮길 곳이다. 누른 단추는 저장하는 동안 막히거나 사라져 초점을 잃는다 */
  const focusNext = useRef<HTMLElement | null>(null);
  const helpId = useId();
  const messageId = useId();

  useEffect(() => {
    if (lock.busy || focusNext.current === null) return;
    const target = focusNext.current;
    focusNext.current = null;
    // 기다리는 동안 사용자가 다른 칸으로 옮겼으면 그대로 둔다
    const active = document.activeElement;
    if (active === null || active === document.body || active === target)
      target.focus();
  }, [lock.busy]);

  /** 저장하는 동안 다음 이름을 넣었으면 그 글을 남긴다 */
  function clearName(submitted: string) {
    setName((current) => (current.trim() === submitted ? "" : current));
  }

  async function add() {
    const added = name.trim();
    if (added === "") return;
    if (category.models.some((row) => row.id === added)) {
      setMessage({ kind: "NAME", text: "이미 고를 수 있는 모델이에요." });
      return;
    }
    if (category.addedModels.length >= ADDED_MODELS_MAX) {
      setMessage({
        kind: "NAME",
        text: `모델 이름은 ${ADDED_MODELS_MAX}개까지 추가할 수 있어요.`,
      });
      return;
    }
    await lock.run(async () => {
      setMessage(null);
      focusNext.current = input.current;
      const result = await saveAddedModel(category.id, "ADD", added);
      const refusal = result.ok ? undefined : ADD_REFUSALS[result.reason];
      if (refusal !== undefined) {
        setMessage({ kind: "NAME", text: refusal });
        return;
      }
      if (!result.ok) {
        setMessage({
          kind: "FAILED",
          text: result.reason === "UNREAD" ? UNREAD : FAILED,
        });
        if (result.reason === "UNREAD") clearName(added);
        return;
      }
      onSaved(result.category);
      clearName(added);
      setMessage({ kind: "DONE", text: `${added} 모델을 추가했어요.` });
    });
  }

  async function remove(model: string, button: HTMLButtonElement) {
    await lock.run(async () => {
      setMessage(null);
      focusNext.current = button;
      const result = await saveAddedModel(category.id, "REMOVE", model);
      if (result.ok) {
        focusNext.current = input.current;
        onSaved(result.category);
        setMessage({ kind: "DONE", text: `${model} 모델을 지웠어요.` });
        return;
      }
      setMessage({
        kind: "FAILED",
        text:
          result.reason === "REJECTED"
            ? "저장된 단계에서 쓰고 있어 지우지 못했어요. 단계를 바꿔 저장한 뒤 지워 주세요."
            : result.reason === "UNREAD"
              ? UNREAD
              : FAILED,
      });
    });
  }

  return (
    <section className="grid grid-cols-1 gap-2" aria-label="직접 추가한 모델">
      <h4 className="text-sm font-medium">직접 추가한 모델</h4>
      <p id={helpId} className="text-xs text-muted-foreground">
        목록에 없는 모델은 이름으로 추가해요. 추가하거나 지우면 바로 저장돼요.
        없는 모델인지는 처음 실행할 때 알 수 있어요.
      </p>
      <AddedModelList
        category={category}
        busy={lock.busy}
        onRemove={(model, button) => void remove(model, button)}
      />
      <div className="flex flex-wrap items-end gap-2">
        <label className="grid min-w-0 grid-cols-1 flex-1 gap-1 text-sm">
          추가할 모델 이름
          <input
            ref={input}
            className="w-full min-w-0 rounded-md border border-border bg-background px-3 py-2"
            value={name}
            maxLength={200}
            autoCapitalize="none"
            autoComplete="off"
            spellCheck={false}
            aria-describedby={
              message?.kind === "NAME" ? `${helpId} ${messageId}` : helpId
            }
            aria-invalid={message?.kind === "NAME"}
            onChange={(event) => {
              setName(event.target.value);
              setMessage(null);
            }}
            onKeyDown={(event) => {
              if (event.key !== "Enter" || event.nativeEvent.isComposing)
                return;
              // 바깥 단계표 양식이 함께 저장되지 않게 한다
              event.preventDefault();
              void add();
            }}
          />
        </label>
        <Button
          type="button"
          variant="outline"
          disabled={lock.busy || name.trim() === ""}
          onClick={() => void add()}
        >
          추가
        </Button>
      </div>
      {message !== null && message.kind !== "DONE" ? (
        <p id={messageId} role="alert" className="text-sm text-destructive">
          {message.text}
        </p>
      ) : null}
      <p role="status" className="text-sm text-muted-foreground empty:hidden">
        {message?.kind === "DONE" ? message.text : ""}
      </p>
    </section>
  );
}

/** 추가한 이름과 지우기 단추다. 단계가 쓰는 이름은 단추를 막고 까닭을 보인다 */
function AddedModelList({
  category,
  busy,
  onRemove,
}: {
  category: PersonalCategory;
  busy: boolean;
  onRemove(model: string, button: HTMLButtonElement): void;
}) {
  /** 목록에도 있는 이름은 지워도 후보로 남으므로 쓰고 있어도 지울 수 있다 */
  function used(model: string): boolean {
    return (
      category.tiers.some((item) => item.model === model) &&
      !category.models.some(
        (row) => row.id === model && row.source === "LISTED",
      )
    );
  }

  if (category.addedModels.length === 0) return null;
  return (
    <ul className="grid grid-cols-1 gap-1">
      {category.addedModels.map((model) => (
        <li
          key={model}
          className="flex min-w-0 flex-wrap items-center justify-between gap-2 text-sm"
        >
          <span className="min-w-0 break-all">
            {model}
            {used(model) ? (
              <span className="block text-xs text-muted-foreground">
                단계에서 쓰고 있어 지울 수 없어요.
              </span>
            ) : null}
          </span>
          <Button
            type="button"
            variant="outline"
            size="sm"
            aria-label={`${model} 지우기`}
            disabled={busy || used(model)}
            onClick={(event) => onRemove(model, event.currentTarget)}
          >
            지우기
          </Button>
        </li>
      ))}
    </ul>
  );
}
