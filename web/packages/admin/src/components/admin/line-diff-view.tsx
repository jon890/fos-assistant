import { cn } from "cn";
import { countChanges, diffLines } from "@fos/shared/lib/line-diff.ts";

/**
 * 두 글의 줄 단위 비교다. 더한 줄은 `+` 와 초록 바탕, 뺀 줄은 `-` 와 빨강 바탕이다.
 *
 * <p>색만으로 나누지 않도록 줄 앞 기호와 읽기 도구용 「더한 줄」, 「뺀 줄」 을 함께 둔다.
 */
export function LineDiffView({
  before,
  after,
  label,
}: {
  before: string;
  after: string;
  /** 비교 영역의 이름이다. 무엇과 무엇을 비교하는지 쓴다 */
  label: string;
}) {
  const lines = diffLines(before, after);
  const { added, removed } = countChanges(lines);
  return (
    <section aria-label={label} className="space-y-1">
      <p className="text-xs text-muted-foreground">
        {added === 0 && removed === 0
          ? "두 글이 같아요."
          : `더한 줄 ${added}, 뺀 줄 ${removed}`}
      </p>
      <ol className="max-h-96 overflow-auto rounded-md border border-border font-mono text-xs leading-5">
        {lines.map((line, index) => (
          <li
            key={index}
            data-diff={line.kind}
            className={cn(
              "px-2 break-words whitespace-pre-wrap",
              line.kind === "added" && "bg-success-soft text-success",
              line.kind === "removed" && "bg-destructive-soft text-destructive",
            )}
          >
            <span aria-hidden="true" className="mr-2 select-none">
              {line.kind === "added"
                ? "+"
                : line.kind === "removed"
                  ? "-"
                  : " "}
            </span>
            {line.kind === "same" ? null : (
              <span className="sr-only">
                {line.kind === "added" ? "더한 줄: " : "뺀 줄: "}
              </span>
            )}
            {line.text === "" ? " " : line.text}
          </li>
        ))}
      </ol>
    </section>
  );
}
