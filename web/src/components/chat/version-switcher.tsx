import { ChevronLeft, ChevronRight } from "lucide-react";
import { TooltipButton } from "@/components/ui/tooltip-button";
import type { VersionSlot } from "@/lib/message-versions";
import { cn } from "cn";

type Props = {
  slot: VersionSlot;
  onChange(index: number): void;
  /** 주색 사람 말풍선 안에 둔다. 글자와 단추를 주색 면 위 글자색으로 칠한다(warm-companion 설계 "대화 화면(PR4)") */
  onPrimary?: boolean;
};

/** 주색 면 위 단추다. 마우스를 올리면 한 단계 진한 주색 바탕이고, 초점 테두리는 주색 위에서 보이는 글자색, 막힌 단추는 흐린 같은 글자색이다 */
const ON_PRIMARY_BUTTON =
  "text-primary-foreground hover:bg-primary-strong hover:text-primary-foreground focus-visible:ring-primary-foreground/70 disabled:not-data-loading:text-primary-foreground/60";

/** 같은 자리에 쌓인 메시지 버전을 앞뒤로 넘긴다. */
export function VersionSwitcher({ slot, onChange, onPrimary = false }: Props) {
  if (slot.count <= 1) return null;
  const buttonClass = onPrimary ? ON_PRIMARY_BUTTON : undefined;

  return (
    <span
      data-testid="version-switcher"
      className={cn(
        "inline-flex items-center gap-1 text-xs",
        onPrimary ? "text-primary-foreground" : "text-muted-foreground",
      )}
    >
      <TooltipButton
        label="이전 답"
        size="icon-xs"
        disabled={slot.index === 0}
        onClick={() => onChange(slot.index - 1)}
        className={buttonClass}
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
        className={buttonClass}
      >
        <ChevronRight aria-hidden="true" />
      </TooltipButton>
    </span>
  );
}
