"use client";

import { assistantNameOf, primaryCode, type AgentView } from "@/lib/agent";
import { AvatarFigure } from "@/components/agent/avatar-figure";
import { Button } from "@/components/ui/button";
import { EmptyState } from "@/components/ui/empty-state";
import { Notice } from "@/components/ui/notice";
import { cn } from "cn";
import { Skeleton } from "@/components/ui/skeleton";

/*
 * 새 대화 화면은 인사와 추천 질문 두 부품으로 나눈다. 입력창은 대화 화면이 첫 메시지 전후로 늘 아래 한 자리에 둔다
 * (ui-redesign 스펙 DECISION13). 이 화면이 입력창을 받아 제 안에 그리면 첫 메시지 뒤 입력창의
 * 부모가 바뀌어 새로 만들어지고, 그때 정리가 돌아 올려 둔 사진이 지워진다.
 */

type HeaderProps = {
  displayName: string | null;
  agents: AgentView[];
  loading: boolean;
  agentsError: boolean;
  onRetryAgents(): void;
};

/** 기본 비서가 꺼졌거나 없을 때 새 대화 화면에 보이는 안내다(docs/features/chat/assistant-hub/spec.md 의 REQ4) */
export const PRIMARY_UNAVAILABLE_NOTICE =
  "비서를 쓸 수 없어요. 관리자에게 알려 주세요";

/**
 * 화면 가운데에 비서 캐릭터와 인사를 그린다. 목록을 읽지 못했거나 기본 비서가 없으면 캐릭터 없이 인사 아래에 안내를 보인다.
 */
export function StartScreenHeader({
  displayName,
  agents,
  loading,
  agentsError,
  onRetryAgents,
}: HeaderProps) {
  return (
    <div className="mx-auto mt-auto w-full max-w-3xl pb-2">
      {loading || (!agentsError && primaryCode(agents) !== "") ? (
        <StartAssistant
          name={loading ? null : assistantNameOf(agents)}
          ready={!loading}
        />
      ) : null}
      <h1 className="mb-4 text-center text-2xl font-semibold">
        {displayName
          ? `${displayName}님, 무엇을 도와드릴까요?`
          : "무엇을 도와드릴까요?"}
      </h1>
      {loading ? null : agentsError ? (
        // 안내 글 뒤로 바탕 그림이 비치지 않게 카드 면을 깐다(ui-redesign 스펙 REQ1)
        <div role="alert" className="rounded-md bg-card">
          <EmptyState
            title="에이전트 목록을 읽지 못했어요"
            description="잠시 뒤 다시 읽어 주세요."
            action={<Button onClick={onRetryAgents}>다시 읽기</Button>}
          />
        </div>
      ) : primaryCode(agents) === "" ? (
        // 새 대화는 기본 비서와만 시작한다. 비서를 끄는 것은 관리자뿐이라 관리자에게 알리게 한다(스펙 assistant-hub DECISION15).
        <Notice
          variant="info"
          data-testid="primary-unavailable"
          className="text-center"
        >
          {PRIMARY_UNAVAILABLE_NOTICE}
        </Notice>
      ) : null}
    </div>
  );
}

/**
 * 인사 위 가운데의 96px 비서 캐릭터와 지은 이름이다(docs/features/chat/assistant-presence/spec.md 의 REQ5, DECISION2, DECISION13).
 * 기본 모습으로 눈을 깜박인다. 캐릭터는 읽기 프로그램에 숨기고 이름은 보이는 글이다.
 *
 * <p>목록을 읽는 동안(`ready` 가 거짓)은 같은 높이의 빈 자리를 잡아 목록이 늦게 와도 인사와 추천 질문이 밀리지 않는다(rule-61).
 * 이름 줄도 이름이 없을 때 같은 높이로 비워 두어, 이름을 지은 사용자와 짓지 않은 사용자의 인사 자리가 같다.
 * 키보드가 올라온 동안과 세로가 낮은 화면에서는 `globals.css` 가 `data-start-assistant` 를 숨긴다(설계 DECISION8).
 */
function StartAssistant({
  name,
  ready,
}: {
  name: string | null;
  ready: boolean;
}) {
  return (
    <div
      data-testid="start-assistant"
      data-start-assistant=""
      className="mb-4 flex flex-col items-center gap-1"
    >
      <div className="size-24">
        {ready ? (
          <AvatarFigure
            mood="idle"
            motion="blink"
            name={name}
            className="size-full"
          />
        ) : null}
      </div>
      <p
        data-testid={name ? "start-assistant-name" : undefined}
        className="h-6 w-full truncate text-center text-base leading-6 font-medium"
      >
        {name}
      </p>
    </div>
  );
}

type PromptsProps = {
  prompts: readonly string[];
  /** 추천을 읽는 중이다. 칩 자리에 뼈대를 그린다 */
  pending: boolean;
  disabled: boolean;
  onPrompt(text: string): void;
};

/**
 * 인사 아래에 그리는 고른 에이전트의 추천 질문이다. 누르면 입력창을 거치지 않고 바로 보낸다.
 *
 * <p>추천은 에이전트를 고를 때마다 따로 읽어 늦게 도착한다. 이 요소가 위의 인사와 함께 세로 가운데로
 * 모으는 여백을 갖고 있어서, 높이가 칩에 따라 변하면 칩이 나타날 때마다 인사가 위로 밀린다. 그래서 읽는 중이든
 * 비었든 채워졌든 같은 최소 높이를 잡는다. 칩 네 개가 줄바꿈되는 정도가 폭마다 달라 좁은 폭은 세 줄, 넓은 폭은 두 줄을 잡는다.
 */
export function StarterPrompts({
  prompts,
  pending,
  disabled,
  onPrompt,
}: PromptsProps) {
  return (
    <div className="mx-auto mb-auto min-h-32 w-full max-w-3xl pt-3 sm:min-h-24">
      {pending ? (
        // 뼈대는 낭독기에서 숨겨져 있다. 읽는 중이라는 것은 status 안의 글로 알린다.
        <div
          role="status"
          className="flex flex-wrap justify-center gap-x-2 gap-y-3"
        >
          <span className="sr-only">추천 질문을 읽는 중</span>
          <Skeleton className="h-8 w-40 rounded-full" />
          <Skeleton className="h-8 w-32 rounded-full" />
          <Skeleton className="h-8 w-36 rounded-full" />
        </div>
      ) : prompts.length > 0 ? (
        <ul
          aria-label="추천 질문"
          className="flex flex-wrap justify-center gap-x-2 gap-y-3"
        >
          {prompts.map((prompt, index) => (
            <li key={index} className="max-w-full">
              <Button
                variant="outline"
                disabled={disabled}
                onClick={() => onPrompt(prompt)}
                // 긴 주소처럼 끊을 자리가 없는 글도 단추 폭 안에서 줄을 바꾼다. 단추가 inline-flex 라 최소 폭 계산에도 들어가야 해 anywhere 를 쓴다.
                className={cn(
                  "touch-area h-auto max-w-full justify-start whitespace-normal text-left wrap-anywhere",
                  // outline 단추는 바탕이 비어 있어 글 뒤로 바탕 그림이 비친다. 카드 면을 깐다(ui-redesign 스펙 REQ1)
                  "rounded-full bg-card px-3 py-1.5 font-normal",
                )}
              >
                {prompt}
              </Button>
            </li>
          ))}
        </ul>
      ) : null}
    </div>
  );
}
