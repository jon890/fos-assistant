import { Button } from "@/components/ui/button";
import type { TaskKnowledgeReviewAction } from "@/lib/task-knowledge";

export function TaskKnowledgeReviewActions({
  busy,
  submit,
}: {
  busy: boolean;
  submit(action: TaskKnowledgeReviewAction): void;
}) {
  return (
    <div className="mt-3 flex flex-wrap gap-x-2 gap-y-3" aria-label="요령 정리">
      <Button
        size="xs"
        variant="outline"
        disabled={busy}
        onClick={() => submit("KEEP")}
      >
        그대로 두기
      </Button>
      <Button
        size="xs"
        variant="outline"
        disabled={busy}
        onClick={() => submit("ARCHIVE")}
      >
        보관
      </Button>
    </div>
  );
}
