/** 접힌 줄을 그 자리에 펴는 단추다. 예시와 도구 묶음이 함께 쓴다. 다시 접지 않는다. */
export function ShowAllButton({
  hidden,
  testId,
  label,
  onClick,
}: {
  /** 아직 보이지 않는 줄 수다. 0 이면 그리지 않는다 */
  hidden: number;
  testId: string;
  /** 같은 화면에 이 단추가 여럿일 때 무엇을 펴는지 화면 낭독기에 알린다 */
  label?: string;
  onClick(): void;
}) {
  if (hidden <= 0) return null;
  return (
    <button
      type="button"
      data-testid={testId}
      onClick={onClick}
      className="touch-area cursor-pointer rounded-sm px-1 text-sm text-muted-foreground underline underline-offset-4 hover:text-foreground focus-visible:outline-none focus-visible:ring-3 focus-visible:ring-ring/50"
    >
      {label ? <span className="sr-only">{label} </span> : null}
      모두 보기 ({hidden}개 더)
    </button>
  );
}
