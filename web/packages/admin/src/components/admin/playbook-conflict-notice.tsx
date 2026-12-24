import { Button } from "@fos/shared/components/ui/button.tsx";
import type { PlaybookFile } from "../../lib/playbook-api.ts";

export function PlaybookConflictNotice({
  current,
  onConfirm,
  confirmDisabled = false,
}: {
  current: PlaybookFile;
  onConfirm: () => void;
  confirmDisabled?: boolean;
}) {
  return (
    <section
      aria-label="저장 충돌"
      className="space-y-2 rounded-md border border-border bg-muted p-3"
    >
      <p role="alert" className="text-sm font-medium">
        다른 관리자가 먼저 저장했어요.
      </p>
      <details open>
        <summary className="touch-area cursor-pointer text-sm">
          현재 원문 (버전 {current.revision})
        </summary>
        <pre className="mt-2 max-h-64 overflow-auto whitespace-pre-wrap break-words text-sm">
          {current.content}
        </pre>
      </details>
      <Button
        variant="outline"
        size="sm"
        disabled={confirmDisabled}
        onClick={onConfirm}
      >
        최신 버전 확인
      </Button>
    </section>
  );
}
