"use client";

import { stripMediaPaths } from "@/lib/media-path";
import { useMemo, useSyncExternalStore, type ReactNode } from "react";
import { formatAnswers, type Ask } from "@/lib/ask";
import { answeredFrom, askCardState } from "@/lib/ask-state";
import { splitAnswer, type AnswerSegment } from "@/lib/answer-blocks";
import { answerLinks } from "./answer-links";
import { AskCard } from "./ask-card";
import {
  Markdown,
  type MarkdownDensity,
} from "@fos/shared/components/chat/markdown.tsx";
import { ResultCard } from "./result-card";
import type { PhotoMessage } from "./result-item-photo";
import type { AnswerReveal, RevealFade, RevealSnapshot } from "./answer-reveal";
import type { TailFade } from "@fos/shared/components/chat/reveal-fade.ts";
import { useAskExpired } from "./use-ask-expired";

const NOT_REVEALING: RevealSnapshot = { text: "", fades: [] };
const noSubscription = () => () => {};
const notRevealing = () => NOT_REVEALING;

/**
 * 에이전트의 답을 그린다. 본문은 마크다운으로, `<ask>` 는 선택 카드로, `<result>` 는 결과 카드로 그린다.
 * 카드는 마크다운 조각 밖이라 `bubbles` 를 켜도 말풍선 아래 대화 폭에 놓인다.
 *
 * 카드가 여럿이면 각각 누를 수 있다(open-ask-cards 스펙 DECISION10).
 * 카드 상태(열림, 답함, 닫힘, 읽기 전용)는 `askCardState` 가 정한다.
 */
export function AnswerBody({
  content,
  reveal,
  streaming,
  waitingFallback,
  replies,
  openUntil,
  density,
  bubbles = false,
  onAnswer,
  resumeMessageId,
  photoMessage,
}: {
  /** 저장된 글이거나, 흐르는 답이면 지금까지 받은 글이다 */
  content: string;
  /** 흐르는 답이 받은 글을 풀어 보이는 장치다. 있으면 `content` 가 아니라 이 장치가 정한 글을 그린다 */
  reveal?: AnswerReveal;
  streaming: boolean;
  /** 첫 글 조각이 왔어도 아직 그릴 문장이나 카드가 없을 때만 두는 기존 기다림 표시다 */
  waitingFallback?: ReactNode;
  /** 카드의 답함을 찾을 내 글이다(`askReplies`). 이 글에서 카드의 답을 되찾는다 */
  replies?: readonly string[];
  /** 카드가 닫히는 서버 시각이다. 답할 수 있는 카드에만 준다(open-ask-cards 스펙 REQ1) */
  openUntil?: number | null;
  /** 글자와 간격의 묶음이다. 기본 대화의 옮긴 줄 본문은 `compact` 다 */
  density?: MarkdownDensity;
  /** 글 문단을 흰 말풍선으로 묶는다. 대화의 비서 답만 켜고 옮긴 줄 본문은 켜지 않는다 */
  bubbles?: boolean;
  /** 이 답의 카드에 답할 수 있으면 준다. 없으면 카드는 읽기만 된다 */
  onAnswer?(text: string): void;
  /** 저장된 답의 번호다. 결과 카드의 멈춘 일 줄이 [이어 하기] 를 부를 때 쓴다. 흐르는 답이면 주지 않는다 */
  resumeMessageId?: number;
  /** 결과 카드의 상품 사진을 받을 저장된 답이다. 흐르는 답이면 주지 않는다 */
  photoMessage?: PhotoMessage;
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
  const expired = useAskExpired(onAnswer ? openUntil : null);
  const askIndexes = segments.map(
    (segment, index) =>
      segments.slice(0, index).filter((it) => it.kind === "ask").length,
  );
  if (streaming && segments.length === 0) return waitingFallback ?? null;
  return (
    <>
      {segments.map((segment, index) =>
        segment.kind === "markdown" ? (
          <Markdown
            key={index}
            density={density}
            components={answerLinks}
            bubbles={bubbles}
            fades={index === segments.length - 1 ? fades : undefined}
            streaming={streaming && index === segments.length - 1}
          >
            {stripMediaPaths(segment.text)}
          </Markdown>
        ) : segment.kind === "result" ? (
          <ResultCard
            key={index}
            block={segment.result}
            resumeMessageId={resumeMessageId}
            photoMessage={photoMessage}
          />
        ) : (
          <AskSegment
            key={index}
            ask={segment.ask}
            askIndex={askIndexes[index]}
            answerable={onAnswer !== undefined}
            expired={expired}
            replies={replies}
            onSubmit={(text) => onAnswer?.(text)}
          />
        ),
      )}
    </>
  );
}

function AskSegment({
  ask,
  askIndex,
  answerable,
  expired,
  replies,
  onSubmit,
}: {
  ask: Ask;
  askIndex: number;
  answerable: boolean;
  expired: boolean;
  replies?: readonly string[];
  onSubmit(text: string): void;
}) {
  const answered = replies ? answeredFrom(ask, replies) : null;
  return (
    <AskCard
      ask={ask}
      askIndex={askIndex}
      state={askCardState({ answerable, expired, answered })}
      answered={answered}
      onSubmit={(answers) => onSubmit(formatAnswers(ask, answers))}
    />
  );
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
