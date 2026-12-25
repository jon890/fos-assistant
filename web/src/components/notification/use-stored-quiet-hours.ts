"use client";

import { useEffect, useState } from "react";
import {
  fetchPushSettings,
  type PushSettingsData,
  type QuietHours,
} from "@/lib/push";

async function readStored(): Promise<QuietHours | null> {
  try {
    const response = await fetchPushSettings();
    if (!response.ok) return null;
    return ((await response.json()) as PushSettingsData).quietHours;
  } catch {
    return null;
  }
}

/** 저장된 조용한 시간이다. 읽는 중이면 undefined, 읽지 못했으면 null 이다. */
export function useStoredQuietHours(): QuietHours | null | undefined {
  const [quiet, setQuiet] = useState<QuietHours | null>();
  useEffect(() => {
    let left = false;
    void readStored().then((stored) => {
      if (!left) setQuiet(stored);
    });
    return () => {
      left = true;
    };
  }, []);
  return quiet;
}
