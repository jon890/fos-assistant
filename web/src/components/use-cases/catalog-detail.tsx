"use client";

import { useRef, useState, type ReactNode } from "react";
import { Button } from "@/components/ui/button";
import {
  SheetDescription,
  SheetFooter,
  SheetHeader,
  SheetTitle,
} from "@/components/ui/sheet";
import type { SuggestionCard } from "@/lib/task-catalog";
import { StepList } from "./step-list";
import { SuggestionIcon } from "./use-case-look";

/** 비서의 제안 상세 창이 부르는 동작이다. 목록 화면이 갖는다 */
export type CatalogActions = {
  /** 「시작하기」 다. 그날 카드에 없는 제안이면 `gone`, 시작 기록을 적지 못했으면 `failed` 다 */
  start(card: SuggestionCard): Promise<"started" | "gone" | "failed">;
  hide(card: SuggestionCard): void;
  /** 「이런 건 빼 줘」 다. 카드를 그날 목록에서 빼고 기본 대화에 말을 보냈으면 참이다 */
  exclude(card: SuggestionCard): Promise<boolean>;
};

const NOTICES = {
  failed: "시작하지 못했어요. 다시 눌러 주세요",
  exclude: "제안을 빼지 못했어요. 다시 눌러 주세요",
  gone: "지금은 없는 제안이에요. 탭을 다시 열면 새 제안을 볼 수 있어요",
} as const;

function Head({
  icon,
  title,
  evidence,
  description,
}: {
  icon: ReactNode;
  title: string;
  evidence: string | null;
  description: string;
}) {
  return (
    <SheetHeader className="flex-row items-start gap-3 pr-12">
      {icon}
      <div className="min-w-0 flex-1">
        <SheetTitle className="break-words">{title}</SheetTitle>
        {evidence === null ? null : (
          <p
            data-testid="suggestion-evidence"
            className="mt-1 text-xs break-words text-muted-foreground"
          >
            <span className="mr-1.5 font-medium">근거</span>
            {evidence}
          </p>
        )}
        <SheetDescription className="mt-1 break-words">
          {description || `${title} 상세`}
        </SheetDescription>
      </div>
    </SheetHeader>
  );
}

function Notice({ text }: { text: string | null }) {
  return text === null ? null : (
    <p
      role="status"
      data-testid="task-catalog-notice"
      className="px-4 text-sm text-foreground-soft"
    >
      {text}
    </p>
  );
}

/**
 * 비서의 제안 카드의 상세 창이다(task-catalog spec REQ13, REQ23). 근거 한 줄(옛 제안에는 없다), 설명, 「이렇게 할게요」 단계, 「시작하기」, 「숨기기」, 「이런 건 빼 줘」 를 보인다. 시작하면 서버가
 * 돌려준 목표 글과 단계, 근거를 템플릿과 같은 `startText` 로 보낸다.
 */
export function SuggestionDetail({
  card,
  actions,
}: {
  card: SuggestionCard;
  actions: CatalogActions;
}) {
  const pressing = useRef(false);
  const [busy, setBusy] = useState(false);
  const [failed, setFailed] = useState<keyof typeof NOTICES | null>(null);

  async function press(run: () => Promise<keyof typeof NOTICES | null>) {
    if (pressing.current) return;
    pressing.current = true;
    setBusy(true);
    setFailed(null);
    let leaving = false;
    try {
      const notice = await run();
      leaving = notice === null;
      setFailed(notice);
    } finally {
      // 성공하면 기본 대화로 넘어간다. 넘어가기 전에 다시 눌리지 않게 단추를 켜지 않는다.
      if (!leaving) {
        pressing.current = false;
        setBusy(false);
      }
    }
  }

  async function start() {
    const result = await actions.start(card);
    return result === "started" ? null : result;
  }

  async function exclude() {
    return (await actions.exclude(card)) ? null : "exclude";
  }

  return (
    <>
      <Head
        icon={<SuggestionIcon category={card.category} />}
        title={card.title}
        evidence={card.evidence}
        description={card.description}
      />
      <div className="flex flex-col gap-4 px-4">
        <StepList steps={card.steps} />
      </div>
      <Notice text={failed === null ? null : NOTICES[failed]} />
      <SheetFooter className="flex-row flex-wrap gap-2">
        <Button
          variant="outline"
          className="flex-1"
          disabled={busy || failed === "gone"}
          onClick={() => actions.hide(card)}
        >
          숨기기
        </Button>
        <Button
          className="flex-1"
          disabled={busy || failed === "gone"}
          onClick={() => void press(start)}
        >
          시작하기
        </Button>
        <Button
          variant="ghost"
          className="w-full text-foreground-soft"
          disabled={busy || failed === "gone"}
          onClick={() => void press(exclude)}
        >
          이런 건 빼 줘
        </Button>
      </SheetFooter>
    </>
  );
}
