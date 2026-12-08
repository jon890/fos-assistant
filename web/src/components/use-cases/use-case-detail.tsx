"use client";

import Link from "next/link";
import { Button, buttonVariants } from "@/components/ui/button";
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetFooter,
  SheetHeader,
  SheetTitle,
} from "@/components/ui/sheet";
import { withParticle } from "@/lib/korean-particle";
import type { UseCaseCard } from "@/lib/use-cases";
import { CardIcon } from "./use-case-look";

/** 고른 카드와 그 카드가 든 묶음이다. 아래 묶음(`connectable`)의 카드는 시작 대신 연결로 간다 */
export type DetailTarget = { card: UseCaseCard; connectable: boolean };

/**
 * 템플릿 카드의 상세 창이다(task-catalog spec REQ2, DECISION2, DECISION22). 아이콘, 제목, 한 줄 설명, 보내는 목표 글,
 * 「이렇게 할게요」 단계와 「시작하기」 를 보인다. 연결이 필요한 카드는 「시작하기」 대신 그 플러그인의 연결 화면으로 가는
 * 「연결하기」 다. 창은 아래에서 올라오고 넓은 화면은 가운데 폭만 쓴다.
 *
 * <p>목록은 창 뒤에 그대로 있어 닫으면 보던 자리다. 창이 닫히는 동안에도 내용을 그리도록 부르는 쪽이 마지막 카드를 쥔다.
 */
export function UseCaseDetail({
  target,
  open,
  onOpenChange,
  onStart,
}: {
  target: DetailTarget | null;
  open: boolean;
  onOpenChange(next: boolean): void;
  onStart(card: UseCaseCard): void;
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
        {target ? (
          <DetailBody
            card={target.card}
            connectable={target.connectable}
            onStart={onStart}
          />
        ) : null}
      </SheetContent>
    </Sheet>
  );
}

function DetailBody({
  card,
  connectable,
  onStart,
}: {
  card: UseCaseCard;
  connectable: boolean;
  onStart(card: UseCaseCard): void;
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
        {card.steps.length > 0 ? (
          <section aria-labelledby="use-case-detail-steps">
            <h3
              id="use-case-detail-steps"
              className="mb-1 text-xs font-medium text-muted-foreground"
            >
              이렇게 할게요
            </h3>
            <ol className="flex flex-col gap-1.5">
              {card.steps.map((step, index) => (
                <li
                  key={`${index}:${step}`}
                  data-testid="use-case-detail-step"
                  className="flex items-start gap-2"
                >
                  <span
                    aria-hidden="true"
                    className="grid size-5 shrink-0 place-items-center rounded-full bg-primary-soft text-xs font-medium"
                  >
                    {index + 1}
                  </span>
                  <span className="min-w-0 break-words">{step}</span>
                </li>
              ))}
            </ol>
          </section>
        ) : null}
        {connectable && card.connectorTitle ? (
          <p className="text-xs text-muted-foreground">
            {withParticle(card.connectorTitle, "을", "를")} 연결하면 맡길 수
            있어요.
          </p>
        ) : null}
      </div>
      <SheetFooter>
        {connectable ? (
          <Link
            href={`/connections/${card.connectorId}`}
            className={buttonVariants({ className: "w-full" })}
          >
            연결하기
          </Link>
        ) : (
          <Button className="w-full" onClick={() => onStart(card)}>
            시작하기
          </Button>
        )}
      </SheetFooter>
    </>
  );
}
