import { FileText } from "lucide-react";
import { cn } from "cn";
import { documentLabel } from "./composer-attachment-utils";

/**
 * 문서 하나를 파일 이름과 형식으로 보이는 칩이다. 대화 안에서 문서를 펼치지 않는다(docs/features/connectors/career-evidence/design.md 의
 * 「대화 문서 첨부」). `href` 가 있으면 내려받기 링크다.
 */
export function DocumentChip({
  name,
  href,
  className,
  testId = "document-chip",
}: {
  name: string;
  href?: string;
  className?: string;
  testId?: string;
}) {
  const content = (
    <>
      <FileText aria-hidden="true" className="size-4 shrink-0" />
      <span className="min-w-0 truncate">{name}</span>
      <span className="shrink-0 text-xs text-muted-foreground">
        {documentLabel(name)}
      </span>
    </>
  );
  const classes = cn(
    // 주색 사람 말풍선 안에도 놓이므로 칩 바탕 위 글자색을 스스로 정한다.
    "flex max-w-56 min-w-0 items-center gap-1.5 rounded-md border border-border bg-muted px-2 py-1.5 text-sm text-foreground",
    className,
  );
  return href ? (
    <a data-testid={testId} href={href} download={name} className={classes}>
      {content}
    </a>
  ) : (
    <span data-testid={testId} className={classes}>
      {content}
    </span>
  );
}
