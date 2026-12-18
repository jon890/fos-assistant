"use client";

import { ChevronRight } from "lucide-react";
import { useRouter } from "next/navigation";
import { useCallback, useEffect, useId, useState, type ReactNode } from "react";
import { TemplateDetail } from "@/components/use-cases/use-case-detail";
import { CardIcon } from "@/components/use-cases/use-case-look";
import type { ConnectorSummary } from "@/lib/connection";
import {
  EXAMPLES_SHOWN,
  exampleAction,
  examplesByConnector,
  examplesFor,
  examplesHeading,
  type ConnectorExample,
} from "@/lib/connector-examples";
import { fetchUseCases } from "@/lib/use-case-api";
import { caseKey, safeUseCases, sendInChat, startText } from "@/lib/use-cases";

/**
 * 템플릿 묶음을 읽어 서비스마다 예시를 묶는다. 읽지 못하면 `null` 이고 카드는 예시 없이 보인다. 연결 목록과 따로 실패한다
 * (task-catalog design 「연결 화면의 예시(PR8)」).
 */
async function readExamples(): Promise<Map<string, ConnectorExample[]> | null> {
  try {
    const response = await fetchUseCases();
    return response.ok
      ? examplesByConnector(safeUseCases(await response.json()))
      : null;
  } catch {
    return null;
  }
}

/** 열린 예시다. 창이 닫히는 동안에도 내용을 그리도록 닫은 뒤에도 마지막 예시를 쥔다 */
type OpenExample = { example: ConnectorExample; connector: ConnectorSummary };

/**
 * 연결 화면의 예시 상태다. 템플릿 묶음을 한 번 읽고, 카드마다 예시를 내주고, 예시를 누르면 여는 상세 창(`view`)을 갖는다.
 * 「시작하기」 는 맡길 일 목록과 같은 글(`startText`)을 기본 대화에서 보내고, 「연결하기」 는 카드의 연결하기와 같은 길이다(task-catalog spec REQ29).
 */
export function useConnectorExamples(
  connect: (connector: ConnectorSummary) => void,
): {
  of(connector: ConnectorSummary): ConnectorExample[];
  /** 템플릿 묶음을 다시 읽는다. 끊기 뒤 연결 목록과 함께 부른다 */
  reload(): void;
  open(connector: ConnectorSummary, example: ConnectorExample): void;
  view: ReactNode;
} {
  const router = useRouter();
  const [grouped, setGrouped] = useState<Map<
    string,
    ConnectorExample[]
  > | null>(null);
  const [detail, setDetail] = useState<OpenExample | null>(null);
  const [detailOpen, setDetailOpen] = useState(false);
  const reload = useCallback(() => {
    void readExamples().then(setGrouped);
  }, []);
  useEffect(reload, [reload]);

  return {
    of: (connector) => examplesFor(grouped, connector),
    reload,
    open(connector, example) {
      setDetail({ connector, example });
      setDetailOpen(true);
    },
    view: (
      <TemplateDetail
        card={detail?.example.card ?? null}
        action={
          detail
            ? exampleAction(detail.example, detail.connector.myStatus)
            : "wait"
        }
        open={detailOpen}
        onOpenChange={setDetailOpen}
        onStart={(card) =>
          sendInChat(startText(card.prompt, card.steps), router.push)
        }
        onConnect={() => {
          if (detail) connect(detail.connector);
        }}
      />
    ),
  };
}

/**
 * 서비스 카드 안의 예시 묶음이다(task-catalog spec REQ28, DECISION43, DECISION46, DECISION57). 늘 펼쳐 두고 앞 셋을 보이며, 넷째부터는
 * 「모두 보기」 로 그 카드 안에 편다. 다시 접지 않는다. 예시는 누르는 줄이고 누르면 상세 창이 열린다(DECISION56).
 * 카드 전체를 덮는 링크보다 위에 두어 눌러도 연결 화면으로 가지 않는다.
 */
export function ConnectorExamples({
  examples,
  myStatus,
  onOpen,
}: {
  examples: ConnectorExample[];
  myStatus: string;
  onOpen(example: ConnectorExample): void;
}) {
  const [all, setAll] = useState(false);
  const headingId = useId();
  if (examples.length === 0) return null;
  const shown = all ? examples : examples.slice(0, EXAMPLES_SHOWN);
  const hidden = examples.length - shown.length;
  return (
    <section
      aria-labelledby={headingId}
      data-testid="connector-examples"
      className="relative z-10 min-w-0 space-y-1"
    >
      <h3
        id={headingId}
        className="text-xs font-medium text-muted-foreground"
        data-testid="connector-examples-heading"
      >
        {examplesHeading(myStatus)}
      </h3>
      <ul className="min-w-0">
        {shown.map((example) => (
          <li key={caseKey(example.card)} className="min-w-0">
            <button
              type="button"
              data-testid="connector-example"
              onClick={() => onOpen(example)}
              className="flex w-full min-w-0 cursor-pointer items-center gap-2 rounded-md px-1 py-1.5 text-left text-sm hover:bg-background focus-visible:outline-none focus-visible:ring-3 focus-visible:ring-ring/50"
            >
              <CardIcon card={example.card} small />
              <span className="min-w-0 flex-1 break-words">
                {example.card.title}
              </span>
              <ChevronRight
                aria-hidden
                className="size-4 shrink-0 text-muted-foreground"
              />
            </button>
          </li>
        ))}
      </ul>
      {hidden > 0 ? (
        <button
          type="button"
          data-testid="connector-examples-all"
          onClick={() => setAll(true)}
          className="cursor-pointer rounded-sm px-1 text-sm text-muted-foreground underline underline-offset-4 hover:text-foreground focus-visible:outline-none focus-visible:ring-3 focus-visible:ring-ring/50"
        >
          모두 보기 ({hidden}개 더)
        </button>
      ) : null}
    </section>
  );
}
