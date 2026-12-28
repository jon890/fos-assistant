import { readSuggestionStart, SUGGESTION_HEAD } from "@/lib/use-cases";
import { UserBubbleText } from "./user-bubble";

/**
 * 내 말풍선의 글이다. 근거가 있는 비서의 제안으로 시작한 글은 머리, 근거 한 줄, 구분선, 굵은 목표 글, 번호 단계로 그리고, 그 밖의 글은 마크다운으로 그린다
 * (task-catalog spec REQ24). 저장한 글에서 다시 나누므로 대기 말풍선과 저장된 행, 다시 읽은 대화의 모양이 같다.
 */
export function UserMessageText({ text }: { text: string }) {
  const start = readSuggestionStart(text);
  if (start === null) return <UserBubbleText>{text}</UserBubbleText>;
  return (
    <div data-testid="suggestion-start" className="text-sm leading-6">
      <p className="text-xs font-medium">{SUGGESTION_HEAD}</p>
      {/* 살구 팩의 주색 면에서는 글자를 흐리게 하면 대비 기준을 넘지 못해, 색 대신 크기와 굵기로 목표 글과 나눈다. */}
      <p data-testid="suggestion-start-evidence" className="truncate text-xs">
        {start.evidence}
      </p>
      <hr className="my-2 border-primary-foreground/40" />
      <p
        data-testid="suggestion-start-goal"
        className="font-semibold break-words whitespace-pre-wrap"
      >
        {start.goal}
      </p>
      {start.steps.length === 0 ? null : (
        <ol className="mt-1">
          {start.steps.map((step, index) => (
            <li
              key={`${index}:${step}`}
              data-testid="suggestion-start-step"
              className="flex gap-1.5"
            >
              <span className="shrink-0">{index + 1})</span>
              <span className="min-w-0 break-words">{step}</span>
            </li>
          ))}
        </ol>
      )}
    </div>
  );
}
