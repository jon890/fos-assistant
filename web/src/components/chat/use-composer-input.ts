"use client";

import type { KeyboardEvent, RefObject } from "react";
import type { useComposerOutgoing } from "./use-composer-outgoing";
import { useLayoutEffect } from "react";
import {
  filterSkillNames,
  findSkillQuery,
  withSkillCommand,
} from "./skill-command";
import { Props } from "./composer-types";
import type { ComposerState } from "./use-composer-state";

type Context = { composing: RefObject<boolean> } & Pick<
  Props,
  "running" | "canQueue"
> &
  Pick<ReturnType<typeof useComposerOutgoing>, "trySend"> &
  Pick<
    ComposerState,
    | "textareaRef"
    | "pendingCaretRef"
    | "caret"
    | "skillDismissed"
    | "skillIndex"
    | "setSkillDismissed"
    | "setCaret"
    | "setSkillIndex"
  > &
  Pick<Props, "value" | "skillNames" | "onChange">;

export function useComposerInput({
  textareaRef,
  pendingCaretRef,
  caret,
  skillDismissed,
  skillIndex,
  setSkillDismissed,
  setCaret,
  setSkillIndex,
  value,
  skillNames,
  onChange,
  composing,
  running,
  canQueue,
  trySend,
}: Context) {
  useLayoutEffect(() => {
    const textarea = textareaRef.current;
    if (!textarea) return;
    textarea.style.height = "auto";
    textarea.style.height = `${Math.min(textarea.scrollHeight, 120)}px`;
  }, [value]);

  useLayoutEffect(() => {
    const textarea = textareaRef.current;
    const nextCaret = pendingCaretRef.current;
    if (!textarea || nextCaret === null) return;
    pendingCaretRef.current = null;
    textarea.focus();
    textarea.setSelectionRange(nextCaret, nextCaret);
  }, [value]);

  const skillToken =
    skillNames && !skillDismissed ? findSkillQuery(value, caret) : null;
  const skillQuery = skillToken?.query ?? null;
  const availableNames =
    skillToken?.start === 0
      ? skillNames
      : skillNames?.filter((name) => !name.includes(" · "));
  const skillMatches =
    availableNames && skillQuery !== null
      ? filterSkillNames(availableNames, skillQuery)
      : [];
  // 맞는 이름이 없으면 띄우지 않는다. `/usr/bin` 처럼 커맨드가 아닌 글을 칠 때 목록이 가리지 않게 한다.
  // 스킬이 없는 에이전트는 `/` 만 친 동안에만 스킬이 없다고 알린다.
  const skillMenuOpen =
    skillNames !== undefined &&
    skillQuery !== null &&
    (availableNames?.length === 0
      ? skillQuery === ""
      : skillMatches.length > 0);
  const activeSkillIndex = Math.min(
    skillIndex,
    Math.max(0, skillMatches.length - 1),
  );

  function changeValue(nextValue: string, nextCaret: number) {
    if (findSkillQuery(nextValue, nextCaret) === null) setSkillDismissed(false);
    setCaret(nextCaret);
    setSkillIndex(0);
    onChange(nextValue);
  }

  function pickSkill(name: string) {
    if (!skillToken) return;
    if (composing.current) {
      // 목록은 눌러도 입력칸의 초점을 뺏지 않아 한글 조합이 남는다. 조합 중에 값을 바꾸면 조합하던 글자가 다시 들어올 수 있어
      // 초점을 뺐다 돌려 조합을 먼저 끝낸다. 이때 온 조합 끝 사건이 `composing` 을 푼다.
      textareaRef.current?.blur();
      textareaRef.current?.focus();
    }
    const next = withSkillCommand(value, skillToken, name);
    if (value === next.value) {
      textareaRef.current?.setSelectionRange(next.caret, next.caret);
      setCaret(next.caret);
      return;
    }
    pendingCaretRef.current = next.caret;
    changeValue(next.value, next.caret);
  }

  function handleKeyDown(event: KeyboardEvent<HTMLTextAreaElement>) {
    const imeComposing = composing.current || event.nativeEvent.isComposing;
    if (imeComposing) return;
    if (skillMenuOpen && event.key === "Escape") {
      // 목록만 닫고 대화 화면의 중지나 패널 닫기로 넘기지 않는다.
      event.preventDefault();
      event.stopPropagation();
      setSkillDismissed(true);
      return;
    }
    if (skillMenuOpen && skillMatches.length > 0) {
      if (event.key === "ArrowDown" || event.key === "ArrowUp") {
        event.preventDefault();
        const step = event.key === "ArrowDown" ? 1 : -1;
        setSkillIndex(
          (activeSkillIndex + step + skillMatches.length) % skillMatches.length,
        );
        return;
      }
      if ((event.key === "Enter" && !event.shiftKey) || event.key === "Tab") {
        // 고를 이름이 있을 때만 Enter 가 고르기다. 스킬이 없다는 문구만 떠 있으면 평소처럼 보낸다.
        event.preventDefault();
        pickSkill(skillMatches[activeSkillIndex]!);
        return;
      }
    }
    if (
      event.key !== "Enter" ||
      event.shiftKey ||
      // 휴대폰 키보드에는 Shift+Enter 가 없다. 터치 기기에서는 Enter 가 줄을 바꾸고 보내기 단추로만 보낸다.
      prefersNewlineOnEnter() ||
      (running && !canQueue)
    ) {
      return;
    }
    event.preventDefault();
    void trySend();
  }
  return {
    changeValue,
    pickSkill,
    skillQuery,
    skillMatches,
    availableNames,
    skillMenuOpen,
    activeSkillIndex,
    handleKeyDown,
  };
}

/** 주 입력이 거친 포인터(손가락)인 기기인지다. 누를 때마다 읽어 키보드를 붙인 태블릿처럼 입력이 바뀐 경우도 따른다. */
function prefersNewlineOnEnter(): boolean {
  return window.matchMedia("(pointer: coarse)").matches;
}
export type ComposerInput = ReturnType<typeof useComposerInput>;
