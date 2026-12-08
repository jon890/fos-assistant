"use client";

import { useState } from "react";
import { Button } from "@/components/ui/button";
import { BrowserScreen } from "@/components/browser/browser-screen";
import type { ScreenTab } from "@/components/browser/use-screen-stream";
import { ChatCardFrame } from "./chat-card-frame";

const noop = () => {};

/**
 * 답 아래의 「열어 둔 탭」 카드다. 비서가 사람이 보도록 남긴 탭(`browser_tab_keep`)을 누르면 그 탭을 원격 화면으로 연다(좁은 화면은 전체 화면).
 * 탭이 이미 닫혔으면 「탭이 닫혔어요」 를 보인다. 동작은 `docs/features/browser/browser-lock/design.md` 의 「PR2 화면과 API」 가 갖는다.
 */
export function KeptTabCard({
  conversationId,
  tabId,
  site,
}: {
  conversationId: string;
  tabId: string;
  site: string | null;
}) {
  const [open, setOpen] = useState(false);
  const [gone, setGone] = useState(false);
  const [screenKey, setScreenKey] = useState(0);
  const title = site ? `열어 둔 탭: ${site}` : "열어 둔 탭";

  // 처음 받은 탭 목록에 그 탭이 없으면 닫힌 것이다. 화면을 닫고 알린다.
  const onTabs = (tabs: readonly ScreenTab[]) => {
    if (tabs.length > 0 && !tabs.some((tab) => tab.id === tabId)) {
      setGone(true);
      setOpen(false);
    }
  };

  return (
    <ChatCardFrame
      testId="kept-tab-card"
      label="열어 둔 탭"
      className="mt-2"
      title={title}
      status={
        gone ? <span data-testid="kept-tab-gone">탭이 닫혔어요</span> : null
      }
      actions={
        open || gone ? null : (
          <Button size="sm" variant="outline" onClick={() => setOpen(true)}>
            보기
          </Button>
        )
      }
    >
      {open ? (
        <div
          data-testid="kept-tab-screen"
          className="fixed inset-0 z-50 space-y-2 overflow-auto bg-background p-3 lg:static lg:bg-transparent lg:p-0"
        >
          <BrowserScreen
            key={screenKey}
            startUrl={null}
            startTab={tabId}
            conversationId={conversationId}
            onOpen={noop}
            onTabs={onTabs}
            onClose={() => setOpen(false)}
            onReopen={() => setScreenKey((value) => value + 1)}
          />
        </div>
      ) : null}
    </ChatCardFrame>
  );
}
