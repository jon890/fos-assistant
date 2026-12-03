import type { ReactNode } from "react";
import { Button } from "@/components/ui/button";

/**
 * 옆 패널 「할 일」 탭에 남는 지난 원고 저장이다. 처음부터 끝나 있던 저장은 「끝난 저장 N건 보기」 뒤에 접혀 있고, 펼치면 이전 저장을 더 읽을 수 있다.
 * 승인 카드는 대화 흐름에 그리고 이 영역에는 넣지 않는다(사용자 2026-12-03). 상태는 `useApprovalList` 가 든다.
 */
export function ContentDraftHistory({
  open,
  hiddenCount,
  hasMore,
  loadingMore,
  onOpen,
  onMore,
  children,
}: {
  open: boolean;
  hiddenCount: number;
  hasMore: boolean;
  loadingMore: boolean;
  onOpen: () => void;
  onMore: () => void;
  /** 펼쳤을 때 보일 끝난 원고 카드다 */
  children: ReactNode;
}) {
  return (
    <div data-testid="content-draft-history" className="flex flex-col gap-3">
      {open ? children : null}
      {!open ? (
        <div>
          <Button
            size="sm"
            variant="ghost"
            data-testid="content-draft-finished"
            onClick={onOpen}
          >
            {hiddenCount > 0
              ? `끝난 저장 ${hiddenCount}건 보기`
              : "이전 저장 보기"}
          </Button>
        </div>
      ) : null}
      {open && hasMore ? (
        <div>
          <Button
            size="sm"
            variant="ghost"
            data-testid="content-draft-more"
            loading={loadingMore}
            onClick={onMore}
          >
            이전 저장 더 보기
          </Button>
        </div>
      ) : null}
    </div>
  );
}
