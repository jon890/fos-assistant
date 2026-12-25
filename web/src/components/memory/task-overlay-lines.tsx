"use client";

import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { NativeSelect } from "@/components/ui/native-select";
import {
  OVERLAY_KIND_LABELS,
  OVERLAY_MODE_LABELS,
  type TaskKnowledgeOverlayLine,
} from "@/lib/task-knowledge";

const NEW_LINE: TaskKnowledgeOverlayLine = {
  kind: "USUAL_OPTION",
  mode: "ADD",
  about: "",
  text: "",
};

export function TaskOverlayLines({
  lines,
}: {
  lines: readonly TaskKnowledgeOverlayLine[];
}) {
  if (lines.length === 0)
    return (
      <p className="text-sm text-muted-foreground">내용을 읽지 못했어요.</p>
    );
  return (
    <ul className="space-y-2 text-sm" data-testid="overlay-lines">
      {lines.map((line, index) => (
        <li key={index} className="break-words">
          <p className="text-xs text-muted-foreground">
            {OVERLAY_KIND_LABELS[line.kind]} · {OVERLAY_MODE_LABELS[line.mode]}
          </p>
          <p>
            <span className="font-semibold">{line.about}</span>: {line.text}
          </p>
        </li>
      ))}
    </ul>
  );
}

/** 줄 수와 글자 수의 상한은 서버가 설정값으로 본다. 걸리면 서버가 준 까닭을 그대로 보인다. */
export function TaskOverlayEditor({
  lines,
  busy,
  onChange,
}: {
  lines: readonly TaskKnowledgeOverlayLine[];
  busy: boolean;
  onChange(lines: TaskKnowledgeOverlayLine[]): void;
}) {
  function replace(index: number, change: Partial<TaskKnowledgeOverlayLine>) {
    onChange(
      lines.map((line, at) => (at === index ? { ...line, ...change } : line)),
    );
  }

  return (
    <div className="space-y-3">
      {lines.map((line, index) => (
        <fieldset
          key={index}
          disabled={busy}
          className="space-y-2 rounded-md border border-border p-3"
        >
          <legend className="px-1 text-xs text-muted-foreground">
            {index + 1}번째 줄
          </legend>
          <div className="flex flex-wrap gap-2">
            <NativeSelect
              aria-label="종류"
              value={line.kind}
              onChange={(event) =>
                replace(index, {
                  kind: event.target.value as TaskKnowledgeOverlayLine["kind"],
                })
              }
            >
              {Object.entries(OVERLAY_KIND_LABELS).map(([value, label]) => (
                <option key={value} value={value}>
                  {label}
                </option>
              ))}
            </NativeSelect>
            <NativeSelect
              aria-label="붙는 방식"
              value={line.mode}
              onChange={(event) =>
                replace(index, {
                  mode: event.target.value as TaskKnowledgeOverlayLine["mode"],
                })
              }
            >
              {Object.entries(OVERLAY_MODE_LABELS).map(([value, label]) => (
                <option key={value} value={value}>
                  {label}
                </option>
              ))}
            </NativeSelect>
          </div>
          <Input
            aria-label="무엇에 관한 것"
            placeholder="무엇에 관한 것"
            value={line.about}
            onChange={(event) => replace(index, { about: event.target.value })}
          />
          <Input
            aria-label="고른 것"
            placeholder="고른 것"
            value={line.text}
            onChange={(event) => replace(index, { text: event.target.value })}
          />
          {lines.length > 1 ? (
            <Button
              size="xs"
              variant="outline"
              aria-label={`${index + 1}번째 줄 빼기`}
              onClick={() => onChange(lines.filter((_, at) => at !== index))}
            >
              줄 빼기
            </Button>
          ) : null}
        </fieldset>
      ))}
      <Button
        size="xs"
        variant="outline"
        disabled={busy}
        onClick={() => onChange([...lines, NEW_LINE])}
      >
        줄 더하기
      </Button>
    </div>
  );
}
