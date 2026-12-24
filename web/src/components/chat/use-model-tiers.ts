"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { getModelTiers, type ModelTiers } from "@/lib/model-tiers";

/** 채워지는 시각이 지났는데 서버가 아직 앞의 값을 주거나 읽기에 실패했을 때 다시 읽는 간격이다 */
const RESET_RETRY_MS = 60_000;

type Context = {
  agentCode: string;
  conversationId: string | null;
  /** 답을 만드는 중이다. 끝나면 쓴 양이 달라졌으므로 다시 읽는다 */
  running: boolean;
};

/**
 * 입력창이 고를 단계와 범주, 오늘 공용 사용량을 읽는다. 읽기 전이거나 단계를 읽지 못했으면 `data` 가 null 이다.
 *
 * <p>사용량은 `refreshQuota` 를 부를 때, 답이 끝났을 때, 채워지는 시각이 지났을 때 다시 읽는다. 그때는 사용량만 바꾼다. 단계와
 * 범주까지 바꾸면 읽는 사이에 저장한 선택을 옛 값으로 덮는다.
 */
export function useModelTiers({ agentCode, conversationId, running }: Context) {
  const [data, setData] = useState<ModelTiers | null>(null);
  const refreshes = useRef(0);

  // 대화가 바뀌면 그 대화의 범주 목록을 다시 읽는다. 읽는 동안 앞 목록을 그대로 두어 단추가 사라졌다 나타나지 않게 한다.
  useEffect(() => {
    let active = true;
    if (!agentCode) return;
    void getModelTiers(agentCode, conversationId).then((result) => {
      if (active) setData(result.ok ? result.data : null);
    });
    return () => {
      active = false;
    };
  }, [agentCode, conversationId]);

  const refreshQuota = useCallback(async () => {
    if (!agentCode) return;
    refreshes.current += 1;
    const refresh = refreshes.current;
    const result = await getModelTiers(agentCode, conversationId);
    if (refresh !== refreshes.current) return;
    setData((current) => {
      if (current === null) return current;
      const latest = result.ok ? result.data.sharedQuota : current.sharedQuota;
      // 값이 같아도 새 객체로 두어 채워지는 시각의 타이머를 다시 건다.
      return {
        ...current,
        sharedQuota: latest === null ? null : { ...latest },
      };
    });
  }, [agentCode, conversationId]);

  const wasRunning = useRef(running);
  useEffect(() => {
    if (wasRunning.current && !running) void refreshQuota();
    wasRunning.current = running;
  }, [running, refreshQuota]);

  const quota = data?.sharedQuota ?? null;
  useEffect(() => {
    if (quota === null) return;
    const wait = Math.max(Date.parse(quota.resetsAt) - Date.now(), 0);
    const timer = setTimeout(
      () => void refreshQuota(),
      wait === 0 ? RESET_RETRY_MS : wait,
    );
    return () => clearTimeout(timer);
  }, [quota, refreshQuota]);

  return { data, setData, refreshQuota };
}
