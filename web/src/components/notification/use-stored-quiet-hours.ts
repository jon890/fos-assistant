"use client";

import { useEffect, useState } from "react";
import {
  fetchPushSettings,
  type PushSettingsData,
  type QuietHours,
} from "@/lib/push";

/** 저장된 조용한 시간이다. 안내에만 쓰므로 읽는 중이거나 읽지 못하면 null 로 둔다. */
export function useStoredQuietHours(): QuietHours | null {
  const [quiet, setQuiet] = useState<QuietHours | null>(null);
  useEffect(() => {
    let left = false;
    fetchPushSettings()
      .then(async (response) => {
        if (!response.ok) return;
        const { quietHours } = (await response.json()) as PushSettingsData;
        if (!left) setQuiet(quietHours);
      })
      .catch(() => {});
    return () => {
      left = true;
    };
  }, []);
  return quiet;
}
