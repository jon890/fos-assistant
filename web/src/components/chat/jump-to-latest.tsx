import { ArrowDown } from "lucide-react";
import { cn } from "cn";

/**
 * 목록 아래 가운데에서 맨 아래로 내려가는 단추다. 새 메시지가 오면 「새 메시지」 글을,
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
    <button
      type="button"
      onClick={onClick}
      aria-label={hasNewMessage ? undefined : "최근 대화로"}
      title={hasNewMessage ? undefined : "최근 대화로"}
      className={cn(
        "absolute bottom-3 left-1/2 -translate-x-1/2",
        "rounded-full border border-border bg-background shadow-float",
        hasNewMessage
          ? "px-3 py-1.5 text-xs"
          : "grid size-9 place-items-center text-muted-foreground hover:text-foreground",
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
