import { Check, CircleAlert } from "lucide-react";
import type { ReactNode } from "react";
import { cn } from "cn";
import { Badge } from "@/components/ui/badge";

/** 상태 값을 알약의 색으로 바꾼다. `WAITING` 은 맡긴 줄이 쓰는 확인 필요다. */
const PILLS: Record<
  string,
  { variant: "success" | "warning"; Icon: typeof Check }
> = {
  SUCCEEDED: { variant: "success", Icon: Check },
  NEEDS_ACTION: { variant: "warning", Icon: CircleAlert },
  WAITING: { variant: "warning", Icon: CircleAlert },
};

/**
 * 맡긴 일의 상태 글이다. 끝남과 확인 필요만 옅은 바탕의 알약이고 그 밖의 상태는 글자다.
 * 일부만 끝난 카드는 할 일이 남아 있어 끝남으로 칠하지 않는다.
 */
export function StateLabel({
  state,
  partial = false,
  className,
  testId,
  children,
}: {
  state: string;
  partial?: boolean;
  className?: string;
  testId?: string;
  children: ReactNode;
}) {
  const pill = partial ? undefined : PILLS[state];
  if (!pill)
    return (
      <span data-testid={testId} className={className}>
        {children}
      </span>
    );
  return (
    <Badge
      variant={pill.variant}
      data-testid={testId}
      className={cn("font-medium", className)}
    >
      <pill.Icon aria-hidden="true" />
      {children}
    </Badge>
  );
}
