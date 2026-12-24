import type { ReactNode } from "react";

/**
 * 연결 화면의 입력 칸과 저장 단추를 접는 틀이다.
 * 단추를 쓸 수 있으면 단추가 대신하는 칸을 「직접 입력」 아래 접는다.
 * 그 밖에는 쓸 수 있게 연결된 뒤에만 「값 바꾸기」 로 접고, 연결 전이나 다시 연결해야 하면 펼친다.
 * 같은 details 에 open 만 바꿔, 상태가 바뀌어도 입력 칸을 다시 만들지 않는다(rule-69).
 */
export function ConnectionEntryFold({
  byButton,
  folded,
  children,
}: {
  /** 단추를 쓸 수 있다. */
  byButton: boolean;
  /** 쓸 수 있게 연결됐다. */
  folded: boolean;
  children: ReactNode;
}) {
  if (byButton)
    return (
      <details className="space-y-3" data-testid="manual-entry">
        <summary className="touch-area cursor-pointer text-sm text-muted-foreground">
          직접 입력
        </summary>
        {children}
      </details>
    );
  return (
    <details
      className="space-y-3"
      data-testid="connection-edit"
      open={!folded || undefined}
    >
      <summary
        className={
          folded
            ? "touch-area cursor-pointer text-sm text-muted-foreground"
            : "hidden"
        }
      >
        값 바꾸기
      </summary>
      {children}
    </details>
  );
}
