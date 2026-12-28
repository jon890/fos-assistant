"use client";

import { useState } from "react";
import { formatWhen } from "@fos/shared/lib/format.ts";
import { Button } from "@fos/shared/components/ui/button.tsx";
import { LineDiffView } from "./line-diff-view.tsx";
import { savedByLabel } from "../../lib/shared-instructions-api.ts";
import type {
  InstructionDetail,
  InstructionVersion,
} from "../../lib/instructions-api.ts";

export function SharedInstructionHistory({
  detail,
  busy,
  onRestore,
}: {
  detail: InstructionDetail;
  busy: boolean;
  onRestore(version: InstructionVersion): void;
}) {
  const [selected, setSelected] = useState<number | null>(null);
  const chosen = detail.versions.find(
    (version) => version.revision === selected,
  );
  const current = detail.instruction;

  return (
    <section aria-labelledby="instruction-history" className="space-y-3">
      <h2 id="instruction-history" className="font-semibold">
        이력
      </h2>
      <ul className="divide-y divide-border rounded-md border border-border">
        {detail.versions.map((version) => (
          <li key={version.revision}>
            <button
              type="button"
              aria-pressed={version.revision === selected}
              className="flex min-h-11 w-full flex-wrap items-center gap-x-3 gap-y-1 px-3 py-2 text-left text-sm hover:bg-muted aria-pressed:bg-muted"
              onClick={() => setSelected(version.revision)}
            >
              <span className="font-medium">버전 {version.revision}</span>
              {version.revision === current.revision ? (
                <span>지금 버전</span>
              ) : null}
              {version.restoredFrom !== null ? (
                <span>버전 {version.restoredFrom}에서 되돌림</span>
              ) : null}
              <span className="text-muted-foreground">
                {savedByLabel(
                  version.savedByName,
                  version.savedAt,
                  version.reason,
                )}{" "}
                · {formatWhen(version.savedAt)}
              </span>
            </button>
          </li>
        ))}
      </ul>
      {chosen ? (
        <div className="space-y-2">
          <LineDiffView
            label={`지금 글과 버전 ${chosen.revision}의 차이`}
            before={current.body}
            after={chosen.body}
          />
          {chosen.revision !== current.revision ? (
            <Button
              variant="outline"
              disabled={busy}
              onClick={() => onRestore(chosen)}
            >
              이 버전으로 되돌리기
            </Button>
          ) : null}
        </div>
      ) : null}
    </section>
  );
}
