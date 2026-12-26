"use client";

import { useState } from "react";
import { cn } from "cn";
import { Button } from "@fos/shared/components/ui/button.tsx";
import { Notice } from "@fos/shared/components/ui/notice.tsx";
import {
  modelKey,
  sameHiddenEntry,
  saveHiddenModels,
  type HiddenModelSettings,
  type HiddenModelEntry,
} from "../../lib/model-settings.ts";
import { knownProviderLabel } from "@fos/shared/lib/provider-label.ts";

type Props = {
  settings: HiddenModelSettings;
  onSaved(entries: readonly HiddenModelEntry[]): void;
  /** 제목 「모델 숨김」 을 그릴지다. 부모가 같은 제목을 이미 그렸으면 거짓을 준다 */
  showTitle?: boolean;
};

/** 한 제공사의 모델이 이보다 많으면 숨김 목록을 접어 둔다 */
const MODELS_OPEN_LIMIT = 10;

type ProviderRow = HiddenModelSettings["catalog"]["providers"][number];

/**
 * 숨김을 편집하는 관리자에게 보일 제공사 이름이다. 표에 없는 id 는 「다른 제공사」 로 뭉치지 않고 id 를 그대로
 * 보인다. 뭉치면 무엇을 숨기는지 구분할 수 없다.
 */
function editableProviderName(provider: string): string {
  return knownProviderLabel(provider) ?? provider;
}

/** 모델 제공사 하나의 숨김 고르기다. 전체를 숨기면 모델별 고르기를 접는다. */
function ProviderHiddenFields({
  row,
  draft,
  onToggle,
}: {
  row: ProviderRow;
  draft: readonly HiddenModelEntry[];
  onToggle(entry: HiddenModelEntry, hidden: boolean): void;
}) {
  const wholeProvider = draft.some(
    (entry) => entry.provider === row.provider && entry.model === null,
  );
  // Hermes 가 이름을 주지 않으면 이름 칸에 id 가 그대로 온다.
  const name =
    row.name === row.provider ? editableProviderName(row.provider) : row.name;
  return (
    <fieldset className="grid min-w-0 grid-cols-1 rounded-md border border-border bg-card p-3">
      <legend className="px-1 text-sm font-medium">{name}</legend>
      <label className="flex min-h-11 items-center gap-2 text-sm">
        <input
          type="checkbox"
          className="size-4"
          checked={wholeProvider}
          onChange={(event) =>
            onToggle(
              { provider: row.provider, model: null },
              event.target.checked,
            )
          }
        />
        {name} 전체 숨기기
      </label>
      {wholeProvider ? (
        <p className="text-sm text-muted-foreground">
          모델 {row.models.length}개가 모두 숨겨져요.
        </p>
      ) : (
        // 모델이 수십 개인 제공사가 있어 접어 둔다. 적으면 펼친 채로 보인다.
        <details open={row.models.length <= MODELS_OPEN_LIMIT}>
          <summary className="cursor-pointer py-3 text-sm text-muted-foreground">
            모델 {row.models.length}개
          </summary>
          <div className="grid grid-cols-1">
            {row.models.map((model) => (
              <label
                key={model}
                className="flex min-h-11 items-center gap-2 text-sm"
              >
                <input
                  type="checkbox"
                  className="size-4"
                  checked={draft.some((entry) =>
                    sameHiddenEntry(entry, {
                      provider: row.provider,
                      model,
                    }),
                  )}
                  onChange={(event) =>
                    onToggle(
                      { provider: row.provider, model },
                      event.target.checked,
                    )
                  }
                />
                <span className="min-w-0 break-all">{model} 숨기기</span>
              </label>
            ))}
          </div>
        </details>
      )}
    </fieldset>
  );
}

/**
 * 그룹이 숨길 모델 제공사와 모델을 고른다. 저장을 눌러야 목록 전체가 한 번에 바뀐다.
 *
 * <p>후보는 켜진 모든 에이전트 profile 목록의 합집합이다. 어느 profile 에서 도는 모델이든 숨길 수 있어야 해서다.
 * 후보에 없는 숨김 항목도 따로 보인다. 저장은 목록을 통째로 바꾸므로, 보이지 않는 항목을 그대로 두지 않으면
 * 목록에서 빠진 모델의 숨김이 지워진다.
 */
export function ModelHiddenForm({
  settings,
  onSaved,
  showTitle = true,
}: Props) {
  const saved = settings.hidden.entries;
  const providers = settings.catalog.providers;
  const [draft, setDraft] = useState<readonly HiddenModelEntry[]>(saved);
  const [saving, setSaving] = useState(false);
  const [message, setMessage] = useState<{ ok: boolean; text: string } | null>(
    null,
  );

  const unlisted = draft.filter((entry) => {
    const row = providers.find((item) => item.provider === entry.provider);
    if (row === undefined) return true;
    return entry.model !== null && !row.models.includes(entry.model);
  });
  const changed =
    draft.length !== saved.length ||
    draft.some((entry) => !saved.some((item) => sameHiddenEntry(item, entry)));

  function toggle(entry: HiddenModelEntry, hidden: boolean) {
    setMessage(null);
    setDraft((current) => {
      const rest = current.filter((item) => !sameHiddenEntry(item, entry));
      return hidden ? [...rest, entry] : rest;
    });
  }

  async function save() {
    setSaving(true);
    setMessage(null);
    const result = await saveHiddenModels(draft);
    setSaving(false);
    if (!result.ok) {
      setMessage({ ok: false, text: result.message });
      return;
    }
    onSaved(draft);
    setMessage({ ok: true, text: "숨김 설정을 저장했어요." });
  }

  return (
    <div className={cn("grid gap-3", showTitle && "mt-6")}>
      <div>
        {showTitle ? <h3 className="text-sm font-medium">모델 숨김</h3> : null}
        <p className="mt-1 text-sm text-muted-foreground">
          표시한 모델 제공사와 모델은 그룹의 모든 사용자와 에이전트에서 고를 수
          없어요. 새로 생긴 모델은 숨기기 전까지 보여요.
        </p>
      </div>
      {providers.map((row) => (
        <ProviderHiddenFields
          key={row.provider}
          row={row}
          draft={draft}
          onToggle={toggle}
        />
      ))}
      {unlisted.length > 0 ? (
        <fieldset className="grid min-w-0 grid-cols-1 rounded-md border border-border bg-card p-3">
          <legend className="px-1 text-sm font-medium">후보에 없는 숨김</legend>
          {unlisted.map((entry) => (
            <label
              key={modelKey(entry.provider, entry.model ?? "")}
              className="flex min-h-11 items-center gap-2 text-sm"
            >
              <input
                type="checkbox"
                className="size-4"
                checked
                onChange={() => toggle(entry, false)}
              />
              <span className="min-w-0 break-all">
                {entry.model === null
                  ? `${editableProviderName(entry.provider)} 전체 숨기기`
                  : `${editableProviderName(entry.provider)} ${entry.model} 숨기기`}
              </span>
            </label>
          ))}
        </fieldset>
      ) : null}
      {message ? (
        <Notice
          variant={message.ok ? "success" : "error"}
          role={message.ok ? "status" : "alert"}
        >
          {message.text}
        </Notice>
      ) : null}
      <div>
        <Button
          type="button"
          size="sm"
          variant="outline"
          disabled={!changed}
          loading={saving}
          loadingText="저장하는 중"
          onClick={() => void save()}
        >
          숨김 저장
        </Button>
      </div>
    </div>
  );
}
