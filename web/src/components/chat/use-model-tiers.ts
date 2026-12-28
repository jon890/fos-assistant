"use client";

import {
  useCallback,
  useEffect,
  useEffectEvent,
  useRef,
  useState,
  type SetStateAction,
} from "react";
import { getModelTiers, type ModelTiers } from "@/lib/model-tiers";
import { serverNow } from "@/lib/server-clock";

/** 채워지는 시각이 지났는데 서버가 아직 앞의 값을 주거나 읽기에 실패했을 때 다시 읽는 간격이다 */
const RESET_RETRY_MS = 60_000;

/**
 * 답이 끝난 뒤 금액이 확정됐을 때 다시 읽기까지 기다리는 시간이다.
 *
 * <p>서버(`WaitingCostCloser`)는 끝난 지 1분(`WAIT`)이 지난 실행을 10초마다 도는 작업에서 확정하므로 늦으면 70초다. 확정하는 동안과
 * 화면이 끝을 안 때의 차이로 5초를 더한다. 서버의 두 값을 바꾸면 함께 바꾼다.
 */
const COST_SETTLED_MS = 75_000;

/** 화면이 다시 보였을 때 앞의 읽기가 이보다 가까우면 읽지 않는다. 앱을 잇달아 오가도 요청이 몰리지 않는다 */
const VISIBLE_GAP_MS = 10_000;

/** 읽지 못한 뒤 화면이 다시 보였을 때 기다리는 시간이다. 처음 실패는 바로 다시 읽고, 이어서 실패하면 2초부터 두 배씩 `VISIBLE_GAP_MS` 까지 늘린다 */
function failureGap(failures: number): number {
  return failures <= 1
    ? 0
    : Math.min(1_000 * 2 ** (failures - 1), VISIBLE_GAP_MS);
}

type Context = {
  agentCode: string;
  conversationId: string | null;
  /** 답을 만드는 중이다. 끝나면 쓴 양이 달라졌으므로 다시 읽는다 */
  running: boolean;
};

/**
 * 입력창이 고를 단계와 범주, 오늘 공용 사용량을 읽는다. 읽기 전이거나 단계를 읽지 못했으면 `data` 가 null 이다.
 *
 * <p>사용량은 `refreshQuota` 를 부를 때, 답이 끝난 직후와 금액이 확정될 때, 채워지는 시각이 지났을 때, 화면이 다시 보일 때 다시 읽는다. 그때는 사용량만 바꾼다. 단계와
 * 고른 범주까지 바꾸면 읽는 사이에 저장한 선택을 옛 값으로 덮는다. 이어 갈 범주가 목록에 없을 때만 범주 목록을 함께 바꾼다. 단계를 아직 읽지 못했으면 덮을 선택이 없으므로 모두 채운다.
 */
export function useModelTiers({ agentCode, conversationId, running }: Context) {
  const [data, setData] = useState<ModelTiers | null>(null);
  const refreshes = useRef(0);
  /** 마지막 읽기의 기기 시각과, 화면이 다시 보였을 때 그 뒤로 읽지 않는 시간 */
  const lastRead = useRef({ at: 0, gapMs: 0 });
  /** 사용량을 잇달아 읽지 못한 횟수 */
  const failures = useRef(0);

  const read = useCallback(async () => {
    // 읽는 동안에는 겹쳐 읽지 않게 성공한 것과 같은 간격을 둔다.
    const current = { at: Date.now(), gapMs: VISIBLE_GAP_MS };
    lastRead.current = current;
    const result = await getModelTiers(agentCode, conversationId);
    // 서버가 사용량만 읽지 못하면 200 에 null 을 준다.
    if (result.ok && result.data.sharedQuota !== null) failures.current = 0;
    else {
      failures.current += 1;
      current.at = Date.now();
      current.gapMs = failureGap(failures.current);
    }
    return result;
  }, [agentCode, conversationId]);

  // 대화가 바뀌면 그 대화의 범주 목록을 다시 읽는다. 읽는 동안 앞 목록을 그대로 두어 단추가 사라졌다 나타나지 않게 한다.
  useEffect(() => {
    let active = true;
    if (!agentCode) return;
    // 앞 대화에서 시작한 다시 읽기가 늦게 와 이 대화의 목록이 되지 않게 버린다.
    refreshes.current += 1;
    void read().then((result) => {
      if (active) setData(result.ok ? result.data : null);
    });
    return () => {
      active = false;
    };
  }, [agentCode, read]);

  const refreshQuota = useCallback(async () => {
    if (!agentCode) return;
    refreshes.current += 1;
    const refresh = refreshes.current;
    const result = await read();
    if (refresh !== refreshes.current) return;
    setData((current) => {
      if (current === null) return result.ok ? result.data : null;
      const latest = result.ok ? result.data.sharedQuota : current.sharedQuota;
      const next = latest?.whenExhausted?.category ?? null;
      // 다른 탭에서 구독을 연결하고 돌아오면 이어 갈 범주가 읽어 둔 목록에 없다. 그때만 목록도 바꿔 안내가 이름을 찾게 한다.
      const categories =
        result.ok &&
        next !== null &&
        !current.categories.some((item) => item.id === next)
          ? result.data.categories
          : current.categories;
      // 값이 같아도 새 객체로 두어 채워지는 시각의 타이머를 다시 건다.
      return {
        ...current,
        categories,
        sharedQuota: latest === null ? null : { ...latest },
      };
    });
  }, [agentCode, read]);

  const refreshAfterAnswer = useEffectEvent(() => void refreshQuota());
  const wasRunning = useRef(running);
  useEffect(() => {
    const finished = wasRunning.current && !running;
    wasRunning.current = running;
    if (!finished) return;
    refreshAfterAnswer();
    // 직후의 값에는 늦게 온 모델 호출의 금액이 빠져 있을 수 있다. 새 답이 시작되거나 대화를 떠나면 정리 함수가 취소한다.
    const timer = setTimeout(() => refreshAfterAnswer(), COST_SETTLED_MS);
    return () => clearTimeout(timer);
  }, [running]);

  const quota = data?.sharedQuota ?? null;
  useEffect(() => {
    if (quota === null) return;
    const wait = Math.max(Date.parse(quota.resetsAt) - serverNow(), 0);
    const timer = setTimeout(
      () => void refreshQuota(),
      wait === 0 ? RESET_RETRY_MS : wait,
    );
    return () => clearTimeout(timer);
  }, [quota, refreshQuota]);

  // 화면을 끄거나 앱을 뒤로 보내면 위의 두 타이머가 멈추거나 늦어진다. 돌아왔을 때 읽어 지난 확정과 채워진 한도를 바로 보인다.
  // 가까워서 건너뛴 때에도 타이머는 남아 있다.
  useEffect(() => {
    const visible = () => {
      if (document.visibilityState !== "visible") return;
      const { at, gapMs } = lastRead.current;
      if (Math.abs(Date.now() - at) < gapMs) return;
      void refreshQuota();
    };
    document.addEventListener("visibilitychange", visible);
    return () => document.removeEventListener("visibilitychange", visible);
  }, [refreshQuota]);

  // 선택을 저장하면 사용자 기본 범주가 바뀌어 다 쓴 뒤 이어 갈 범주가 달라질 수 있다. 다 썼을 때만 다시 읽는다.
  const exhausted = quota?.status === "EXHAUSTED";
  const applySaved = useCallback(
    (update: SetStateAction<ModelTiers | null>) => {
      setData(update);
      if (exhausted) void refreshQuota();
    },
    [exhausted, refreshQuota],
  );

  return { data, applySaved, refreshQuota };
}
