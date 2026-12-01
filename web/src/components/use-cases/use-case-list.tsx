"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useCallback, useEffect, useState } from "react";
import { describeFailure } from "@/components/error-message";
import { Button, buttonVariants } from "@/components/ui/button";
import { EmptyState } from "@/components/ui/empty-state";
import { PageFrame } from "@/components/ui/page-frame";
import { ListSkeleton, LoadFailure } from "@/components/ui/page-state";
import { PAGE_HEADS } from "@/lib/page-head";
import { fetchUseCases } from "@/lib/use-case-api";
import {
  USE_CASE_PROMPT_KEY,
  safeUseCases,
  caseKey,
  type UseCaseCard,
  type UseCases,
} from "@/lib/use-cases";

async function readUseCases(): Promise<UseCases | string> {
  try {
    const response = await fetchUseCases();
    if (!response.ok) return await describeFailure(response);
    return safeUseCases(await response.json());
  } catch {
    return "사용 사례를 읽지 못했어요. 잠시 뒤 다시 시도해 주세요.";
  }
}

function CardBody({ card }: { card: UseCaseCard }) {
  return (
    <div className="min-w-0 flex-1">
      <p className="font-medium break-words">{card.title}</p>
      {card.description ? (
        <p className="mt-1 text-sm text-muted-foreground">{card.description}</p>
      ) : null}
      {card.connectorTitle ? (
        <p className="mt-1 text-xs text-muted-foreground">
          {card.connectorTitle}
        </p>
      ) : null}
    </div>
  );
}

/**
 * 사용 사례 탭이다(single-chat-ui spec REQ5). 위 묶음의 「시작하기」 는 그 글을 기본 대화에서 보내고, 아래 묶음은 그 플러그인의
 * 연결 화면으로 간다. 글은 주소에 넣지 않고 탭 사이 저장소로 넘긴다(design DECISION20).
 */
export function UseCaseList() {
  const router = useRouter();
  const [cases, setCases] = useState<UseCases | null>(null);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(() => {
    void readUseCases().then((result) => {
      if (typeof result === "string") setError(result);
      else {
        setCases(result);
        setError(null);
      }
    });
  }, []);
  useEffect(load, [load]);

  function start(card: UseCaseCard) {
    try {
      sessionStorage.setItem(USE_CASE_PROMPT_KEY, card.prompt);
    } catch {
      // 저장소를 막은 브라우저는 글을 넘기지 못한다. 대화로만 옮긴다.
    }
    router.push("/");
  }

  const empty =
    cases !== null &&
    cases.available.length === 0 &&
    cases.connectable.length === 0;

  return (
    <PageFrame {...PAGE_HEADS.useCases}>
      {error ? (
        <LoadFailure
          message={error}
          onRetry={() => {
            setError(null);
            setCases(null);
            load();
          }}
        />
      ) : cases === null ? (
        <ListSkeleton />
      ) : empty ? (
        <EmptyState
          title="아직 보여 드릴 사용 사례가 없어요"
          description="대화에서 비서에게 하고 싶은 일을 그대로 말해 보세요."
        />
      ) : (
        <div className="flex flex-col gap-6">
          {cases.available.length > 0 ? (
            <section aria-labelledby="use-cases-available">
              <h2
                id="use-cases-available"
                className="mb-2 text-sm font-medium text-muted-foreground"
              >
                지금 맡길 수 있어요
              </h2>
              <ul className="grid gap-2 sm:grid-cols-2">
                {cases.available.map((card) => (
                  <li
                    key={caseKey(card)}
                    data-testid="use-case-available"
                    className="flex items-start gap-3 rounded-md border border-border p-3"
                  >
                    <CardBody card={card} />
                    <Button
                      size="sm"
                      className="shrink-0"
                      onClick={() => start(card)}
                    >
                      시작하기
                    </Button>
                  </li>
                ))}
              </ul>
            </section>
          ) : null}
          {cases.connectable.length > 0 ? (
            <section aria-labelledby="use-cases-connectable">
              <h2
                id="use-cases-connectable"
                className="mb-2 text-sm font-medium text-muted-foreground"
              >
                연결하면 맡길 수 있어요
              </h2>
              <ul className="grid gap-2 sm:grid-cols-2">
                {cases.connectable.map((card) => (
                  <li
                    key={caseKey(card)}
                    data-testid="use-case-connectable"
                    className="flex items-start gap-3 rounded-md border border-border p-3"
                  >
                    <CardBody card={card} />
                    <Link
                      href={`/connections/${card.connectorId}`}
                      className={buttonVariants({
                        variant: "outline",
                        size: "sm",
                        className: "shrink-0",
                      })}
                    >
                      연결하기
                    </Link>
                  </li>
                ))}
              </ul>
            </section>
          ) : null}
        </div>
      )}
    </PageFrame>
  );
}
