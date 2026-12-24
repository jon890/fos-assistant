/** 계획으로 시작한 일의 「조건:」 줄이다(plan-preview spec REQ7). 비서와 사용자가 쓴 글이라 평문으로만 그린다 */
export function WorkConditions({ conditions }: { conditions: string | null }) {
  if (!conditions) return null;
  return (
    <p
      data-testid="work-conditions"
      className="mt-1 min-w-0 break-words text-muted-foreground"
    >
      조건: {conditions}
    </p>
  );
}
