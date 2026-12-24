import { Button } from "@fos/shared/components/ui/button.tsx";
import { LineDiffView } from "./line-diff-view.tsx";
import type { SharedInstruction } from "../../lib/shared-instructions-api.ts";

/**
 * 기본값이 바뀐 절의 비교와 고르기다(스펙 REQ11). 고칠 때의 기본값과 지금 기본값, 지금 기본값과 고친 글을 줄 단위로 비교하고
 * 「새 기본값으로 바꾸기」(`ADOPT`)와 「고친 글 유지」(`KEEP`) 가운데 하나를 고른다. 어느 쪽이든 표시가 사라진다.
 */
export function SharedInstructionDefaultChange({
  section,
  busy,
  onChoose,
}: {
  section: SharedInstruction;
  busy: boolean;
  onChoose(action: "ADOPT" | "KEEP"): void;
}) {
  if (section.state !== "DEFAULT_CHANGED" || section.baseDefault === null)
    return null;
  return (
    <section
      aria-labelledby="instruction-default-changed"
      className="space-y-3 rounded-md border border-warning p-3"
    >
      <h2 id="instruction-default-changed" className="text-base font-semibold">
        기본값이 바뀌었어요
      </h2>
      <p className="text-sm text-muted-foreground">
        배포로 이 절의 기본값이 고칠 때와 달라졌어요. 고를 때까지 고친 글을 계속
        써요.
      </p>
      <LineDiffView
        label="고칠 때의 기본값과 지금 기본값"
        before={section.baseDefault}
        after={section.defaultBody}
      />
      <LineDiffView
        label="지금 기본값과 고친 글"
        before={section.defaultBody}
        after={section.body}
      />
      <div className="flex flex-wrap gap-x-2 gap-y-3">
        <Button disabled={busy} onClick={() => onChoose("ADOPT")}>
          새 기본값으로 바꾸기
        </Button>
        <Button
          variant="outline"
          disabled={busy}
          onClick={() => onChoose("KEEP")}
        >
          고친 글 유지
        </Button>
      </div>
    </section>
  );
}
