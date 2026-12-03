import { ChevronLeft, ChevronRight } from "lucide-react";
import { TooltipButton } from "@/components/ui/tooltip-button";
import type { VersionSlot } from "@/lib/message-versions";
import { cn } from "cn";

type Props = {
  slot: VersionSlot;
  onChange(index: number): void;
  /** 글자색을 바꿀 때 준다. 옅은 주색 말풍선 안에서는 보조 글자가 대비에 못 미친다. */
  className?: string;
};

/** 같은 자리에 쌓인 메시지 판을 앞뒤로 넘긴다. */
export function VersionSwitcher({ slot, onChange, className }: Props) {
  if (slot.count <= 1) return null;

  return (
    <span
      className={cn(
        "inline-flex items-center gap-1 text-xs text-muted-foreground",
        className,
      )}
    >
      <TooltipButton
        label="이전 답"
        size="icon-xs"
        disabled={slot.index === 0}
        onClick={() => onChange(slot.index - 1)}
      >
        <ChevronLeft aria-hidden="true" />
      </TooltipButton>
      <span data-testid="version-label">
        {slot.index + 1}/{slot.count}
      </span>
      <TooltipButton
        label="다음 답"
        size="icon-xs"
        disabled={slot.index === slot.count - 1}
        onClick={() => onChange(slot.index + 1)}
      >
        <ChevronRight aria-hidden="true" />
      </TooltipButton>
    </span>
  );
}
