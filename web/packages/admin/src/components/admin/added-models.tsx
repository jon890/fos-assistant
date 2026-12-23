"use client";

import { useId, useState } from "react";
import { Button } from "@fos/shared/components/ui/button.tsx";
import type { PersonalCategory } from "@fos/shared/lib/model-tiers.ts";
import { ADDED_MODELS_MAX, changeAddedModels } from "../../lib/added-models.ts";

type Props = {
  category: PersonalCategory;
  /** 저장한 뒤의 범주다. 고치던 단계와 켜기는 부르는 쪽이 지킨다 */
  onSaved(saved: PersonalCategory): void;
};

const FAILED = "저장하지 못했어요. 잠시 뒤 다시 시도해 주세요.";

/** 목록에 없는 모델을 이름으로 추가하고 지우는 칸이다. 누르는 즉시 저장한다 */
export function AddedModels({ category, onSaved }: Props) {
  const [name, setName] = useState("");
  const [problem, setProblem] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const helpId = useId();
  const problemId = useId();

  async function change(
    next: (names: readonly string[]) => string[],
    rejected: string,
  ): Promise<boolean> {
    setBusy(true);
    setProblem(null);
    const result = await changeAddedModels(category.id, next);
    setBusy(false);
    if (result.ok) onSaved(result.category);
    else setProblem(result.reason === "REJECTED" ? rejected : FAILED);
    return result.ok;
  }

  async function add() {
    const added = name.trim();
    if (busy || added === "") return;
    if (category.models.some((row) => row.id === added)) {
      setProblem("이미 고를 수 있는 모델이에요.");
      return;
    }
    if (category.addedModels.length >= ADDED_MODELS_MAX) {
      setProblem(`모델 이름은 ${ADDED_MODELS_MAX}개까지 추가할 수 있어요.`);
      return;
    }
    const done = await change(
      (names) => [...names.filter((item) => item !== added), added],
      "이름 형식이 맞지 않아 추가하지 않았어요. 제공사가 쓰는 모델 이름을 그대로 넣어 주세요.",
    );
    if (done) setName("");
  }

  /** 목록에도 있는 이름은 지워도 후보로 남으므로 쓰고 있어도 지울 수 있다 */
  function used(model: string): boolean {
    return (
      category.tiers.some((item) => item.model === model) &&
      !category.models.some(
        (row) => row.id === model && row.source === "LISTED",
      )
    );
  }

  return (
    <section className="grid gap-2" aria-label="직접 추가한 모델">
      <h4 className="text-sm font-medium">직접 추가한 모델</h4>
      <p id={helpId} className="text-xs text-muted-foreground">
        목록에 없는 모델은 이름으로 추가해요. 추가하거나 지우면 바로 저장돼요.
        없는 모델인지는 처음 실행할 때 알 수 있어요.
      </p>
      {category.addedModels.length > 0 ? (
        <ul className="grid gap-1">
          {category.addedModels.map((model) => (
            <li
              key={model}
              className="flex min-w-0 flex-wrap items-center justify-between gap-2 text-sm"
            >
              <span className="min-w-0 break-all">
                {model}
                {used(model) ? (
                  <span className="block text-xs text-muted-foreground">
                    단계에서 쓰고 있어 지울 수 없어요.
                  </span>
                ) : null}
              </span>
              <Button
                type="button"
                variant="outline"
                size="sm"
                aria-label={`${model} 지우기`}
                disabled={busy || used(model)}
                onClick={() =>
                  void change(
                    (names) => names.filter((item) => item !== model),
                    "저장된 단계에서 쓰고 있어 지우지 못했어요. 단계를 바꿔 저장한 뒤 지워 주세요.",
                  )
                }
              >
                지우기
              </Button>
            </li>
          ))}
        </ul>
      ) : null}
      <div className="flex flex-wrap items-end gap-2">
        <label className="grid min-w-0 flex-1 gap-1 text-sm">
          추가할 모델 이름
          <input
            className="w-full min-w-0 rounded-md border border-border bg-background px-3 py-2"
            value={name}
            maxLength={200}
            autoCapitalize="none"
            autoComplete="off"
            spellCheck={false}
            aria-describedby={problem === null ? helpId : problemId}
            aria-invalid={problem !== null}
            onChange={(event) => {
              setName(event.target.value);
              setProblem(null);
            }}
            onKeyDown={(event) => {
              if (event.key !== "Enter" || event.nativeEvent.isComposing)
                return;
              // 바깥 단계표 양식이 함께 저장되지 않게 한다
              event.preventDefault();
              void add();
            }}
          />
        </label>
        <Button
          type="button"
          variant="outline"
          disabled={busy || name.trim() === ""}
          onClick={() => void add()}
        >
          추가
        </Button>
      </div>
      {problem !== null ? (
        <p id={problemId} role="alert" className="text-sm text-destructive">
          {problem}
        </p>
      ) : null}
    </section>
  );
}
