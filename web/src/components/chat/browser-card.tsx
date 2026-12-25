"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { Monitor } from "lucide-react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { BrowserScreen } from "@/components/browser/browser-screen";
import { ScreenBar, type BarButton } from "@/components/browser/screen-bar";
import { BAND_TEXT } from "@/components/browser/screen-hold-band";
import { ScreenStage } from "@/components/browser/screen-stage";
import type { ScreenBarContext } from "@/components/browser/stage-view";
import { leaveLayer } from "@/components/media/use-back-to-close";
import { bandLabel } from "@/lib/screen-hold";
import {
  readBrowserCard,
  readBrowserFrame,
  type BrowserCardTab,
} from "@/lib/browser-card-api";
import { cardLine, type CardState } from "@/lib/status-line";
import { ChatCardFrame } from "./chat-card-frame";

/** 그림을 다시 받는 간격(ms)이다(chat-service-connection spec DECISION25). */
const FRAME_INTERVAL_MS = 2000;

const noop = () => {};

/** 그림을 받기 전 그림 자리의 비율이다. 받은 뒤에는 그림의 비율을 쓴다. */
const DEFAULT_RATIO = 16 / 9;

/**
 * 실행마다 마지막으로 받은 그림의 비율이다. 대기 줄이 답 줄로 바뀌어 카드가 새로 만들어져도 그림 자리가 16:9 로 돌아갔다가
 * 다시 늘어나며 대화를 밀지 않게 한다(rule-61).
 */
const frameRatios = new Map<number, number>();

/** 카드가 자리를 옮겨 다시 만들어져도 열린 원격 화면이 같은 그리기에 다시 보이게 마지막 카드 상태를 둔다(rule-61). */
const cardTabs = new Map<number, BrowserCardTab>();

/**
 * 답 안의 브라우저 카드다. 그 답의 실행이 다루는 지금 화면의 그림과 상태 한 줄을 보인다. 동작은
 * `docs/features/connectors/chat-service-connection/design.md` 의 「PR5 브라우저 카드」 와
 * `docs/features/browser/browser-single-screen/design.md` 의 「답 안의 브라우저 카드」 가 갖는다.
 *
 * <p>그림은 카드가 화면에 보이고 끝나지 않았을 때만 2초마다 받는다. 끝나면 그림을 버린다. 그림 자리는 카드 폭을 꽉 채우고 높이는 받은
 * 그림(브라우저 화면)의 비율로 잡는다. 그림을 받기 전에는 16:9 이고, 한 번 받은 비율은 그림이 없어져도 지킨다.
 * 누르면 지금 화면을 원격 화면으로 창 오른쪽(좁은 화면은 전체 화면)에 열고, 그림 자리는 남긴다. 그 답이 본 화면이 다른 작업으로 바뀌었으면(`changed`)
 * 그림 대신 바뀌었다는 글을 보이고 열지 않는다. 끝난 카드는 감싼 요청 카드(`RequestCard`)가 접는 동안만 그려지고,
 * 그동안 상태 글 없이 빈 그림 자리만 남긴다(chat-service-connection spec DECISION99).
 */
export function BrowserCard({
  conversationId,
  executionId,
  state,
  name,
  lastTool,
  screenOpen,
  onScreenChange,
  onGivenBack,
}: {
  conversationId: string;
  executionId: number;
  state: CardState;
  /** 다룬 사이트나 서비스 이름이다. 모르면 null 이고 카드가 받은 사이트 이름을 쓴다 */
  name: string | null;
  /** 그 답의 마지막 브라우저 도구 이름이다 */
  lastTool: string | null;
  /**
   * 카드 자리에 원격 화면을 열었는가. 답이 흐르기 시작해 대기 줄이 답 줄로 바뀌면 카드가 새로 만들어지므로, 열림은 부르는 쪽이 실행 번호로
   * 들고 있다(rule-61)
   */
  screenOpen: boolean;
  onScreenChange(open: boolean): void;
  /** 원격 화면에서 「돌려주기」 를 누른 뒤 부른다 */
  onGivenBack?: () => void;
}) {
  const card = useRef<HTMLElement>(null);
  const [visible, setVisible] = useState(false);
  const [tab, setTab] = useState<BrowserCardTab | null>(
    () => cardTabs.get(executionId) ?? null,
  );
  const [frame, setFrame] = useState<string | null>(null);
  const [screenKey, setScreenKey] = useState(0);
  const [ratio, setRatio] = useState(
    () => frameRatios.get(executionId) ?? DEFAULT_RATIO,
  );
  const done = state === "done";
  const keepTab = useCallback(
    (next: BrowserCardTab) => {
      cardTabs.set(executionId, next);
      setTab(next);
    },
    [executionId],
  );

  useEffect(() => {
    const element = card.current;
    if (!element || typeof IntersectionObserver === "undefined") return;
    const observer = new IntersectionObserver((entries) =>
      setVisible(entries.some((entry) => entry.isIntersecting)),
    );
    observer.observe(element);
    return () => observer.disconnect();
  }, []);

  // 카드 상태는 답의 상태가 바뀔 때 다시 읽는다. 끝난 카드도 사이트 이름을 보이려 한 번 읽는다.
  useEffect(() => {
    let stale = false;
    void readBrowserCard(conversationId, executionId).then((result) => {
      if (!stale && result.ok) keepTab(result.data);
    });
    return () => {
      stale = true;
    };
  }, [conversationId, executionId, state, keepTab]);

  // 끝나지 않은 동안은 그림과 함께 카드 상태도 다시 읽는다. 실행 중에 첫 기록이 늦거나 화면이 다른 작업으로 바뀐 것을 따라간다.
  useEffect(() => {
    if (!visible || done) return;
    let stale = false;
    let shown: string | null = null;
    const show = (next: string | null) => {
      if (shown) URL.revokeObjectURL(shown);
      shown = next;
      setFrame(next);
    };
    const pull = () => {
      void readBrowserCard(conversationId, executionId).then((result) => {
        if (!stale && result.ok) keepTab(result.data);
      });
      void readBrowserFrame(conversationId, executionId).then((blob) => {
        if (!stale) show(blob ? URL.createObjectURL(blob) : null);
      });
    };
    pull();
    const timer = window.setInterval(pull, FRAME_INTERVAL_MS);
    // 끝나거나 화면 밖으로 나가면 그림을 버린다(chat-service-connection spec DECISION25).
    return () => {
      stale = true;
      window.clearInterval(timer);
      show(null);
    };
  }, [visible, done, conversationId, executionId, keepTab]);

  const title = name ?? tab?.site ?? "내 브라우저";
  const close = () => onScreenChange(false);
  const changed = !done && tab?.changed === true;
  const canOpen = !done && tab?.live === true && !changed;

  return (
    <div data-browser-card-execution={executionId}>
      <ChatCardFrame
        ref={card}
        testId="browser-card"
        label="브라우저 카드"
        className="mt-2"
        title={title}
        status={
          <span data-testid="browser-card-state" data-state={state}>
            {done ? null : cardLine(state, lastTool)}
          </span>
        }
      >
        <button
          type="button"
          data-testid="browser-card-frame"
          disabled={!canOpen}
          aria-label={`${title} 화면 크게 보기`}
          onClick={() => onScreenChange(true)}
          // 비율은 받은 그림(브라우저 화면)마다 다른 이어지는 수라 클래스로 만들 수 없다
          style={{ aspectRatio: ratio }}
          className="flex w-full items-center justify-center overflow-hidden rounded-md border border-border bg-muted"
        >
          {changed ? (
            <span
              data-testid="browser-card-changed"
              className="px-3 text-center text-sm text-muted-foreground"
            >
              화면이 다른 작업으로 바뀌었어요
            </span>
          ) : frame && !done ? (
            // eslint-disable-next-line @next/next/no-img-element -- 저장하지 않는 blob 그림이라 이미지 최적화를 거치지 않는다
            <img
              data-testid="browser-card-image"
              src={frame}
              alt=""
              onLoad={(event) => {
                const { naturalWidth, naturalHeight } = event.currentTarget;
                if (naturalWidth <= 0 || naturalHeight <= 0) return;
                const next = naturalWidth / naturalHeight;
                frameRatios.set(executionId, next);
                setRatio(next);
              }}
              className="size-full object-cover object-top"
            />
          ) : (
            <Monitor aria-hidden className="size-6 text-muted-foreground" />
          )}
        </button>
        {screenOpen && canOpen ? (
          <ScreenStage
            testId="browser-card-screen"
            id={String(executionId)}
            label={`${title} 화면`}
            onClose={close}
          >
            <BrowserScreen
              key={screenKey}
              conversationId={conversationId}
              onOpen={noop}
              onReopen={() => setScreenKey((value) => value + 1)}
              onGivenBack={onGivenBack}
              fill
              bar={(ctx) => <ViewBar ctx={ctx} onClose={close} />}
            />
          </ScreenStage>
        ) : null}
      </ChatCardFrame>
    </div>
  );
}

/**
 * 보기 화면의 얇은 줄이다. 한 줄과 오른쪽 단추는 잠금 상태로 정한다(handoff-screen 스펙 REQ8, 설계 「얇은 줄의 내용」). 비서가 쓰는 중이면
 * 「비서가 쓰는 중이에요: <일 이름>」 과 「직접 할게요」, 가져간 뒤면 「직접 하는 중이에요」 와 「돌려주기」 다. 일 이름을 누르면 화면을 접고
 * 그 일의 대화로 간다. 휴대폰의 그림 단추는 사람이 쥔 동안만 붙는다. 지금 화면의 사이트 주소는 넘겨받은 화면과 같이 한 줄 아래 작은 글로 보인다.
 */
function ViewBar({
  ctx,
  onClose,
}: {
  ctx: ScreenBarContext;
  onClose: () => void;
}) {
  const router = useRouter();
  const { band, holds } = ctx;
  const label = band ? bandLabel(band) : null;
  const href = band?.conversationId ? `/chat/${band.conversationId}` : null;
  const name =
    label && href ? (
      <Link
        href={href}
        className="underline underline-offset-2"
        onClick={(event) => {
          event.preventDefault();
          onClose();
          leaveLayer(router, href);
        }}
      >
        {label}
      </Link>
    ) : (
      label
    );
  const text =
    band === null
      ? "내 브라우저 화면이에요"
      : band.kind === "agent"
        ? "비서가 쓰는 중이에요"
        : BAND_TEXT[band.kind];
  const right: BarButton | null =
    band === null || band.kind === "approved"
      ? null
      : band.kind === "taken"
        ? { label: "돌려주기", onClick: holds.onGiveBack, disabled: holds.busy }
        : band.kind === "handed"
          ? {
              label: "다 했어요",
              onClick: holds.onFinish,
              disabled: holds.busy || !band.handoffId,
            }
          : {
              label: "직접 할게요",
              onClick: holds.onTakeOver,
              disabled: holds.busy,
            };
  return (
    <ScreenBar
      ctx={ctx}
      line={
        <>
          {text}
          {label ? ": " : null}
          {name}
        </>
      }
      tools={band?.kind === "taken" || band?.kind === "handed"}
      left={{ label: "닫기", onClick: onClose }}
      right={right}
    />
  );
}
