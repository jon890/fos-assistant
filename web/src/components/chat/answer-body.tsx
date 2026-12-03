"use client";

import { stripMediaPaths } from "@/lib/media-path";
import { useMemo, useSyncExternalStore } from "react";
import { recoverAnswers, type Ask } from "@/lib/ask";
import { splitAnswer, type AnswerSegment } from "@/lib/answer-blocks";
import { AskCard, type AskCardState } from "./ask-card";
import { Markdown, type MarkdownDensity } from "./markdown";
import { ResultCard } from "./result-card";
import type { AnswerReveal, RevealFade, RevealSnapshot } from "./answer-reveal";
import type { TailFade } from "./reveal-fade";

const NOT_REVEALING: RevealSnapshot = { text: "", fades: [] };
const noSubscription = () => () => {};
const notRevealing = () => NOT_REVEALING;

/**
 * 에이전트의 답을 그린다. 본문은 마크다운으로, `<ask>` 는 선택 카드로, `<result>` 는 결과 카드로 그린다.
 * 카드는 마크다운 조각 밖이라 `bubbles` 를 켜도 말풍선 아래 대화 폭에 놓인다.
 *
 * 카드가 여럿이면 마지막 것만 누를 수 있다. 에이전트에게는 한 번만 두라고 알리지만 어겨도 답이 하나로 모인다.
 * 카드 상태(열림, 답함, 닫힘, 읽기 전용)는 `askCardState` 가 정한다.
 */
export function AnswerBody({
  content,
  reveal,
  streaming,
  nextUserMessage,
  superseded = false,
  density,
  bubbles = false,
  onAnswer,
}: {
  /** 저장된 글이거나, 흐르는 답이면 지금까지 받은 글이다 */
  content: string;
  /** 흐르는 답이 받은 글을 풀어 보이는 장치다. 있으면 `content` 가 아니라 이 장치가 정한 글을 그린다 */
  reveal?: AnswerReveal;
  streaming: boolean;
  /** 알림 줄을 건너뛴 다음 메시지가 사용자 글일 때만 준다. 지난 카드의 답을 이 글에서 되찾는다 */
  nextUserMessage?: string;
  /** 이 답 뒤에 다른 비서 답이 있다. 답하지 않은 카드는 닫힌다 */
  superseded?: boolean;
  /** 글자와 간격의 묶음이다. 기본 대화의 옮긴 줄 본문은 `compact` 다 */
  density?: MarkdownDensity;
  /** 글 문단을 흰 말풍선으로 묶는다. 대화의 비서 답만 켜고 옮긴 줄 본문은 켜지 않는다 */
  bubbles?: boolean;
  /** 이 답의 카드에 답할 수 있으면 준다. 없으면 카드는 읽기만 된다 */
  onAnswer?(text: string): void;
}) {
  const revealed = useSyncExternalStore(
    reveal ? reveal.subscribe : noSubscription,
    reveal ? reveal.getSnapshot : notRevealing,
    reveal ? reveal.getSnapshot : notRevealing,
  );
  const text = reveal ? revealed.text : content;
  const segments = useMemo(
    () => splitAnswer(text, streaming),
    [text, streaming],
  );
  const fades = reveal ? tailFades(text, segments, revealed.fades) : undefined;
  const lastAsk = segments.findLastIndex((segment) => segment.kind === "ask");
  return (
    <>
      {segments.map((segment, index) =>
        segment.kind === "markdown" ? (
          <Markdown
            key={index}
            density={density}
            bubbles={bubbles}
            fades={index === segments.length - 1 ? fades : undefined}
            streaming={streaming && index === segments.length - 1}
          >
            {stripMediaPaths(segment.text)}
          </Markdown>
        ) : segment.kind === "result" ? (
          <ResultCard key={index} block={segment.result} />
        ) : (
          <AskSegment
            key={index}
            ask={segment.ask}
            last={index === lastAsk}
            answerable={onAnswer !== undefined}
            superseded={superseded}
            nextUserMessage={nextUserMessage}
            onSubmit={(text) => onAnswer?.(text)}
          />
        ),
      )}
    </>
  );
}

function AskSegment({
  ask,
  last,
  answerable,
  superseded,
  nextUserMessage,
  onSubmit,
}: {
  ask: Ask;
  last: boolean;
  answerable: boolean;
  superseded: boolean;
  nextUserMessage?: string;
  onSubmit(text: string): void;
}) {
  const answered =
    last && nextUserMessage !== undefined
      ? recoverAnswers(ask, nextUserMessage)
      : null;
  return (
    <AskCard
      ask={ask}
      state={askCardState({ last, answerable, superseded, answered })}
      answered={answered}
      onSubmit={onSubmit}
    />
  );
}

/**
 * 카드 상태를 정한다(warm-companion 설계 "선택 카드(PR2)" 의 상태 표).
 * 답을 되찾은 카드는 뒤에 다른 답이 와도 답함이다. 같은 답 안의 앞 카드는 마지막 카드에 밀려 닫힌다.
 */
function askCardState({
  last,
  answerable,
  superseded,
  answered,
}: {
  last: boolean;
  answerable: boolean;
  superseded: boolean;
  answered: string[][] | null;
}): AskCardState {
  if (last && answerable) return "open";
  if (answered) return "answered";
  if (superseded || !last) return "closed";
  return "readonly";
}

/**
 * 새로 보인 구간을 마지막 마크다운 조각의 글 끝에서 센 거리로 바꾼다.
 * 마지막 조각이 글의 끝과 맞지 않으면(끝에 카드가 있거나 `<ask>` 앞부분을 가렸으면) 흐리게 그리지 않는다.
 */
function tailFades(
  text: string,
  segments: AnswerSegment[],
  fades: RevealFade[],
): TailFade[] | undefined {
  const last = segments.at(-1);
  if (
    fades.length === 0 ||
    last?.kind !== "markdown" ||
    !text.endsWith(last.text)
  )
    return undefined;
  return fades.map((fade) => ({
    startFromEnd: text.length - fade.from,
    endFromEnd: text.length - fade.to,
    progress: fade.progress,
  }));
}
