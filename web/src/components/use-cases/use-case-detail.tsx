"use client";

import type { ReactNode } from "react";
import { Button } from "@/components/ui/button";
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetFooter,
  SheetHeader,
  SheetTitle,
} from "@/components/ui/sheet";
import type { ExampleAction } from "@/lib/connector-examples";
import { withParticle } from "@/lib/korean-particle";
import type { ResumeCard, SuggestionCard } from "@/lib/task-catalog";
import type { UseCaseCard } from "@/lib/use-cases";
import {
  ResumeDetail,
  SuggestionDetail,
  type CatalogActions,
} from "./catalog-detail";
import { StepList } from "./step-list";
import { CardIcon } from "./use-case-look";

/**
 * 고른 카드다. 템플릿은 그 카드가 든 묶음을 함께 쥐고 아래 묶음(`connectable`)의 카드는 시작 대신 연결로 간다. 「이어서 하기」 와 「비서의 제안」
 * 카드는 맞춤 카드다(task-catalog spec REQ8, REQ13)
 */
export type DetailTarget =
  | { kind: "template"; card: UseCaseCard; connectable: boolean }
  | { kind: "resume"; card: ResumeCard }
  | { kind: "suggestion"; card: SuggestionCard };

/**
 * 맡길 일 카드의 상세 창이다. 맞춤 카드의 내용은 `catalog-detail.tsx` 가 그린다(task-catalog spec REQ8, REQ13).
 * 템플릿 카드는 아래와 같다(task-catalog spec REQ2, DECISION2, DECISION22). 아이콘, 제목, 한 줄 설명, 보내는 목표 글,
 * 「이렇게 할게요」 단계와 「시작하기」 를 보인다. 연결이 필요한 카드는 「시작하기」 대신 대화에서 「○○ 연결해 줘」 를 보내는
 * 「연결하기」 다(chat-service-connection spec DECISION16). 창은 아래에서 올라오고 넓은 화면은 가운데 폭만 쓴다.
 *
 * <p>목록은 창 뒤에 그대로 있어 닫으면 보던 자리다. 창이 닫히는 동안에도 내용을 그리도록 부르는 쪽이 마지막 카드를 쥔다.
 */
export function UseCaseDetail({
  target,
  open,
  onOpenChange,
  onStart,
  onConnect,
  actions,
}: {
  target: DetailTarget | null;
  open: boolean;
  onOpenChange(next: boolean): void;
  onStart(card: UseCaseCard): void;
  /** 아래 묶음 카드의 「연결하기」 다. 대화에서 「○○ 연결해 줘」 를 보낸다 */
  onConnect(card: UseCaseCard): void;
  actions: CatalogActions;
}) {
  return (
    <DetailSheet open={open} onOpenChange={onOpenChange}>
      {target?.kind === "template" ? (
        <DetailBody
          card={target.card}
          action={target.connectable ? "connect" : "start"}
          onStart={onStart}
          onConnect={onConnect}
        />
      ) : target?.kind === "resume" ? (
        // 카드마다 단추 상태를 새로 둔다. 앞 카드의 「이어 하기」 결과 문구가 남지 않게 한다.
        <ResumeDetail
          key={target.card.id}
          card={target.card}
          actions={actions}
        />
      ) : target?.kind === "suggestion" ? (
        <SuggestionDetail
          key={target.card.id}
          card={target.card}
          actions={actions}
        />
      ) : null}
    </DetailSheet>
  );
}

/** 아래에서 올라오는 상세 창의 틀이다. 넓은 화면은 가운데 폭만 쓴다 */
function DetailSheet({
  open,
  onOpenChange,
  children,
}: {
  open: boolean;
  onOpenChange(next: boolean): void;
  children: ReactNode;
}) {
  return (
    <Sheet open={open} onOpenChange={onOpenChange}>
      <SheetContent
        side="bottom"
        closeLabel="상세 창 닫기"
        data-testid="use-case-detail"
        // 창이 탭 바 위를 덮기만 하므로 탭 바를 숨기지 않는다. 숨기면 본문 높이가 바뀌어 닫은 뒤 목록 자리가 밀린다(globals.css).
        data-keep-tab-bar=""
        className="max-h-[85dvh] gap-0 overflow-y-auto rounded-t-xl pb-[env(safe-area-inset-bottom)] md:mx-auto md:max-w-lg"
      >
        {children}
      </SheetContent>
    </Sheet>
  );
}

/**
 * 연결 화면 예시의 상세 창이다(task-catalog spec REQ29, DECISION55). 맡길 일 목록과 같은 창을 쓰고, 단추는 「시작하기」, 「연결하기」,
 * 단추 없는 안내 한 줄 가운데 하나다. 닫히는 동안에도 내용을 그리도록 부르는 쪽이 마지막 예시를 쥔다.
 */
export function TemplateDetail({
  card,
  action,
  open,
  onOpenChange,
  onStart,
  onConnect,
}: {
  card: UseCaseCard | null;
  action: ExampleAction;
  open: boolean;
  onOpenChange(next: boolean): void;
  onStart(card: UseCaseCard): void;
  onConnect(card: UseCaseCard): void;
}) {
  return (
    <DetailSheet open={open} onOpenChange={onOpenChange}>
      {card ? (
        <DetailBody
          card={card}
          action={action}
          onStart={onStart}
          onConnect={onConnect}
        />
      ) : null}
    </DetailSheet>
  );
}

function DetailBody({
  card,
  action,
  onStart,
  onConnect,
}: {
  card: UseCaseCard;
  action: ExampleAction;
  onStart(card: UseCaseCard): void;
  onConnect(card: UseCaseCard): void;
}) {
  return (
    <>
      <SheetHeader className="flex-row items-start gap-3 pr-12">
        <CardIcon card={card} />
        <div className="min-w-0 flex-1">
          <SheetTitle className="break-words">{card.title}</SheetTitle>
          {card.description ? (
            <SheetDescription className="mt-1">
              {card.description}
            </SheetDescription>
          ) : (
            <SheetDescription className="sr-only">
              {card.title} 상세
            </SheetDescription>
          )}
        </div>
      </SheetHeader>
      <div className="flex flex-col gap-4 px-4">
        <section aria-labelledby="use-case-detail-goal">
          <h3
            id="use-case-detail-goal"
            className="mb-1 text-xs font-medium text-muted-foreground"
          >
            비서에게 보내는 말
          </h3>
          <p
            data-testid="use-case-detail-goal"
            className="rounded-md bg-muted px-3 py-2 break-words whitespace-pre-wrap"
          >
            {card.prompt}
          </p>
        </section>
        <StepList steps={card.steps} />
        {action === "connect" && card.connectorTitle ? (
          <p className="text-xs text-muted-foreground">
            {withParticle(card.connectorTitle, "을", "를")} 연결하면 맡길 수
            있어요.
          </p>
        ) : null}
      </div>
      <SheetFooter>
        {action === "connect" ? (
          <Button className="w-full" onClick={() => onConnect(card)}>
            연결하기
          </Button>
        ) : action === "start" ? (
          <Button className="w-full" onClick={() => onStart(card)}>
            시작하기
          </Button>
        ) : (
          <p
            data-testid="use-case-detail-wait"
            className="text-center text-sm text-muted-foreground"
          >
            연결을 마치면 맡길 수 있어요
          </p>
        )}
      </SheetFooter>
    </>
  );
}
