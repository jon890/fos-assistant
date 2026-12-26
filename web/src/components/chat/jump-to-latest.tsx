import { ArrowDown } from "lucide-react";
import { cn } from "cn";

/**
 * 입력창 바로 위 가운데에서 맨 아래로 내려가는 단추다. 새 메시지가 오면 「새 메시지」 글을,
 * 없어도 위로 올려 읽는 중이면 같은 자리에 아래 화살표(「최근 대화로」)를 보인다.
 */
export function JumpToLatest({
  hasNewMessage,
  awayFromLatest,
  onClick,
}: {
  hasNewMessage: boolean;
  awayFromLatest: boolean;
  onClick(): void;
}) {
  if (!hasNewMessage && !awayFromLatest) return null;
  return (
    // 승인 카드 같은 대화의 단추 위에 떠 있어, 넓힌 자리가 보이지 않게 덮지 않도록 보이는 크기를 44px 로 둔다.
    <button
      type="button"
      onClick={onClick}
      aria-label={hasNewMessage ? undefined : "최근 대화로"}
      title={hasNewMessage ? undefined : "최근 대화로"}
      className={cn(
        // 대화 안에서 한 겹 올린 단추 줄(z-1)보다 위에 둔다. 입력창의 스킬 목록은 같은 층이고 뒤에 그려져 이 단추를 덮는다.
        "absolute bottom-[calc(0.75rem+var(--composer-inset,10rem))] left-1/2 z-10 -translate-x-1/2",
        "rounded-full border border-border bg-background shadow-float",
        hasNewMessage
          ? "min-h-11 px-3 py-1.5 text-xs"
          : "grid size-11 place-items-center text-muted-foreground hover:text-foreground",
      )}
    >
      {hasNewMessage ? (
        "새 메시지"
      ) : (
        <ArrowDown className="size-4" aria-hidden />
      )}
    </button>
  );
}
