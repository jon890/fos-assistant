import type { ReactNode } from "react";

/** 이름과 값의 짧은 목록이다. 좁은 폭에서는 두 칸, 넓은 폭에서는 네 칸으로 흐른다. */
export function FactList({
  facts,
}: {
  facts: readonly { label: string; value: ReactNode; note?: string | null }[];
}) {
  return (
    <dl className="grid grid-cols-2 gap-x-4 gap-y-2 sm:grid-cols-4">
      {facts.map(({ label, value, note }) => (
        <div key={label} className="min-w-0">
          <dt className="text-xs text-muted-foreground">{label}</dt>
          <dd className="wrap-anywhere tabular-nums">
            {value}
            {note ? (
              <span className="block text-xs text-muted-foreground">
                {note}
              </span>
            ) : null}
          </dd>
        </div>
      ))}
    </dl>
  );
}
