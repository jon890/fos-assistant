"use client";

import { useState } from "react";
import { Button } from "@fos/shared/components/ui/button.tsx";
import { Notice } from "@fos/shared/components/ui/notice.tsx";
import { LineDiffView } from "./line-diff-view.tsx";
import { formatWhen } from "@fos/shared/lib/format.ts";
import {
  savedByLabel,
  type SharedInstruction,
  type SharedInstructionVersion,
} from "../../lib/shared-instructions-api.ts";

type Base = "current" | "default";

function versionNote(version: SharedInstructionVersion): string {
  if (version.restoredFrom !== null)
    return `버전 ${version.restoredFrom} 으로 되돌림`;
  if (version.body === null) return "기본값으로 되돌림";
  return "저장";
}

/**
 * 절 화면의 이력이다. 버전을 고르면 그 글을 지금 글이나 기본값과 줄 단위로 비교하고, 그 버전으로 되돌린다.
 *
 * <p>기본값으로 되돌린 버전은 글이 없다. 그 버전으로 되돌리면 그 절은 기본값을 따른다.
 */
export function SharedInstructionHistory({
  section,
  busy,
  onRestore,
}: {
  section: SharedInstruction;
  busy: boolean;
  onRestore(version: SharedInstructionVersion): void;
}) {
  const [selected, setSelected] = useState<number | null>(null);
  const [base, setBase] = useState<Base>("current");
  const versions = section.versions ?? [];
  const chosen =
    versions.find((version) => version.revision === selected) ?? null;

  return (
    <section aria-labelledby="instruction-history" className="space-y-3">
      <h2 id="instruction-history" className="text-base font-semibold">
        이력
      </h2>
      {versions.length === 0 ? (
        <p className="text-sm text-muted-foreground">
          아직 고친 적이 없어요. 기본값을 따르고 있어요.
        </p>
      ) : (
        <ul className="divide-y divide-border rounded-md border border-border">
          {versions.map((version) => (
            <li key={version.revision}>
              <button
                type="button"
                aria-pressed={version.revision === selected}
                className="flex w-full flex-wrap items-baseline gap-x-3 gap-y-1 px-3 py-2 text-left text-sm hover:bg-muted aria-pressed:bg-muted"
                onClick={() => setSelected(version.revision)}
              >
                <span className="font-medium">{`버전 ${version.revision}`}</span>
                <span>{versionNote(version)}</span>
                <span className="text-muted-foreground">
                  {savedByLabel(
                    version.savedByName,
                    version.savedAt,
                    version.reason,
                  )}
                  {version.savedAt ? `, ${formatWhen(version.savedAt)}` : ""}
                </span>
              </button>
            </li>
          ))}
        </ul>
      )}
      {chosen ? (
        <div className="space-y-2">
          {chosen.body === null ? (
            <Notice variant="info" role="note">
              기본값으로 되돌린 버전이에요. 이 버전으로 되돌리면 이 절은 지금
              기본값을 따라요.
            </Notice>
          ) : null}
          <fieldset className="flex flex-wrap gap-4 text-sm">
            <legend className="sr-only">비교 기준</legend>
            {(
              [
                ["current", "지금 글과 비교"],
                ["default", "기본값과 비교"],
              ] as const
            ).map(([value, label]) => (
              <label key={value} className="flex min-h-11 items-center gap-2">
                <input
                  type="radio"
                  name="instruction-history-base"
                  className="size-4"
                  checked={base === value}
                  onChange={() => setBase(value)}
                />
                {label}
              </label>
            ))}
          </fieldset>
          <LineDiffView
            label={`버전 ${chosen.revision} 비교`}
            before={base === "current" ? section.body : section.defaultBody}
            after={chosen.body ?? section.defaultBody}
          />
          <Button
            variant="outline"
            size="sm"
            disabled={busy}
            onClick={() => onRestore(chosen)}
          >
            이 버전으로 되돌리기
          </Button>
        </div>
      ) : null}
    </section>
  );
}
