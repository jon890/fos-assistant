"use client";

import { useCallback, useEffect, useState } from "react";
import { describeFailure } from "@/components/error-message";
import { fetchBriefing, type BriefingSetting } from "@/lib/briefing";
import {
  fetchPushSettings,
  saveQuietHours,
  type PushSettingsData,
  type QuietHours,
} from "@/lib/push";
import { hasSameEnds } from "./quiet-hours";

const READ_FAILED = "조용한 시간을 읽지 못했어요.";
const SAVE_FAILED =
  "조용한 시간을 저장하지 못했어요. 잠시 뒤 다시 시도해 주세요.";

type Read = { quietHours: QuietHours } | { failure: string };

async function readQuietHours(): Promise<Read> {
  try {
    const response = await fetchPushSettings();
    if (!response.ok)
      return { failure: await failureText(response, READ_FAILED) };
    return (await response.json()) as PushSettingsData;
  } catch {
    return { failure: READ_FAILED };
  }
}

/** 켜 둔 아침 브리핑의 시각이다. 안내 문장에만 쓰므로 읽지 못하면 없는 것으로 둔다. */
async function readBriefingTime(): Promise<string | null> {
  try {
    const response = await fetchBriefing();
    if (!response.ok) return null;
    const briefing = (await response.json()) as BriefingSetting;
    return briefing.enabled ? briefing.time : null;
  } catch {
    return null;
  }
}

/** 로그인이 풀렸거나 접근이 꺼진 401 은 다시 시도해도 되지 않으므로 그 까닭을 보인다. */
async function failureText(
  response: Response,
  fallback: string,
): Promise<string> {
  return response.status === 401 ? describeFailure(response) : fallback;
}

function same(a: QuietHours, b: QuietHours): boolean {
  return a.enabled === b.enabled && a.start === b.start && a.end === b.end;
}

/**
 * 「알림」 화면의 조용한 시간이다(docs/features/proactive/attention/spec.md 의 REQ11).
 *
 * <p>고른 값(`draft`)과 서버에 저장된 값(`stored`)을 따로 둔다. 저장에 실패해도 고른 값은 칸에 남는다.
 */
export function useQuietHours() {
  const [stored, setStored] = useState<QuietHours | null>(null);
  const [draft, setDraft] = useState<QuietHours | null>(null);
  const [briefingTime, setBriefingTime] = useState<string | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [saveError, setSaveError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const [justSaved, setJustSaved] = useState(false);

  const apply = useCallback((read: Read) => {
    if ("failure" in read) {
      setLoadError(read.failure);
      return;
    }
    setLoadError(null);
    setStored(read.quietHours);
    setDraft(read.quietHours);
  }, []);

  const reload = useCallback(
    async () => apply(await readQuietHours()),
    [apply],
  );

  useEffect(() => {
    void readQuietHours().then(apply);
    void readBriefingTime().then(setBriefingTime);
  }, [apply]);

  function change(patch: Partial<QuietHours>) {
    setDraft((current) => current && { ...current, ...patch });
  }

  /** 끌 때 비운 시각 칸은 저장된 시각으로 되돌린다. 꺼도 정해 둔 시각은 남아야 한다. */
  function toggle(enabled: boolean) {
    if (!draft || !stored) return;
    change({
      enabled,
      start: draft.start || stored.start,
      end: draft.end || stored.end,
    });
  }

  async function save() {
    if (!draft || saving || hasSameEnds(draft)) return;
    setSaving(true);
    setSaveError(null);
    setJustSaved(false);
    try {
      const response = await saveQuietHours(draft);
      if (!response.ok) {
        setSaveError(await failureText(response, SAVE_FAILED));
        return;
      }
      const next = (await response.json()) as PushSettingsData;
      // 저장하는 사이 바꾼 칸을 덮지 않게 고른 값은 그대로 둔다.
      setStored(next.quietHours);
      setJustSaved(true);
    } catch {
      setSaveError(SAVE_FAILED);
    } finally {
      setSaving(false);
    }
  }

  return {
    draft,
    briefingTime,
    loadError,
    saveError,
    saving,
    /** 방금 저장했고 그 뒤로 바꾼 것이 없다 */
    saved: justSaved && !!draft && !!stored && same(draft, stored),
    change,
    toggle,
    save,
    reload,
  };
}
