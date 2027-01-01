"use client";

import { useEffect, useRef, useState } from "react";
import {
  fetchEvalStartReceipt,
  fetchQualityEval,
  PUBLIC_ID,
  startQualityEval,
} from "./quality-api.ts";
import {
  evalReceipt,
  readEvalReceipt,
  startOutcome,
  type QualityEvalMessage,
} from "./quality-eval-outcome.ts";

type State = {
  requestId: string | null;
  message: QualityEvalMessage | null;
};

const UNKNOWN: QualityEvalMessage = {
  error: true,
  uncertain: true,
  text: "평가 시작 여부를 확인하지 못했어요. 다시 시작하지 말고 먼저 기록을 확인해 주세요.",
};

const STORAGE_ERROR: QualityEvalMessage = {
  error: true,
  uncertain: true,
  text: "평가 요청 번호를 안전하게 보관하지 못했어요. 다시 시작하지 말고 먼저 기록을 확인해 주세요.",
};

function storedId(key: string): string | null {
  const id = window.localStorage.getItem(key);
  if (id !== null && !PUBLIC_ID.test(id)) throw new Error("invalid receipt");
  return id;
}

async function reconcile(id: string): Promise<QualityEvalMessage> {
  try {
    const response = await fetchEvalStartReceipt(id);
    const receipt = response.ok
      ? evalReceipt(await response.json())
      : undefined;
    return receipt
      ? { error: false, text: "접수된 평가를 확인했어요.", receipt }
      : UNKNOWN;
  } catch {
    return UNKNOWN;
  }
}

async function restore(key: string): Promise<State> {
  try {
    const id = storedId(key);
    return { requestId: id, message: id ? await reconcile(id) : null };
  } catch {
    return { requestId: null, message: STORAGE_ERROR };
  }
}

/** 여러 탭이 함께 시작하지 않게 번호를 만드는 동안만 브라우저의 공통 잠금을 쥔다. */
function claim(key: string, replace: string | undefined) {
  return navigator.locks.request(key, () => {
    const previous = storedId(key);
    if (previous && previous !== replace) return { id: previous, send: false };
    const id = crypto.randomUUID();
    window.localStorage.setItem(key, id);
    if (storedId(key) !== id) throw new Error("receipt unavailable");
    return { id, send: true };
  });
}

function forgetRejected(key: string, id: string) {
  return navigator.locks.request(key, () => {
    if (storedId(key) === id) window.localStorage.removeItem(key);
  });
}

/** 요청 번호를 먼저 보관하고 응답을 잃어도 조회만 한다. 같은 관리자의 브라우저 탭과 두 화면에서 이어진다. */
export function useEvalStartReceipt(viewerId: number, resultPlace: string) {
  const key = `fos:quality-eval-start:${viewerId}`;
  const [state, setState] = useState<State | null>(null);
  const [busy, setBusy] = useState(false);
  const locked = useRef(false);
  const revision = useRef(0);

  useEffect(() => {
    let active = true;
    function hydrate() {
      const current = ++revision.current;
      void restore(key).then((next) => {
        if (active && revision.current === current) setState(next);
      });
    }
    function storageChanged(event: StorageEvent) {
      if (event.key !== key && event.key !== null) return;
      setState(null);
      hydrate();
    }
    hydrate();
    window.addEventListener("storage", storageChanged);
    return () => {
      active = false;
      window.removeEventListener("storage", storageChanged);
    };
  }, [key]);

  async function observe(id: string | null, message: QualityEvalMessage) {
    const current = ++revision.current;
    if (storedId(key) === id) {
      setState({ requestId: id, message });
    } else {
      const next = await restore(key);
      if (revision.current === current) setState(next);
    }
  }

  async function refresh() {
    if (locked.current || state === null) return;
    locked.current = true;
    setBusy(true);
    try {
      const id = storedId(key);
      if (!id) return;
      const receipt =
        state.requestId === id ? state.message?.receipt : undefined;
      if (receipt) {
        const observed = await readEvalReceipt(
          fetchQualityEval(receipt.publicId),
          receipt.publicId,
        );
        if (observed)
          await observe(id, {
            error: false,
            text: "접수된 평가를 확인했어요.",
            receipt: observed,
          });
      } else {
        await observe(id, await reconcile(id));
      }
    } catch {
      setState((previous) =>
        previous?.message?.receipt
          ? previous
          : { requestId: null, message: STORAGE_ERROR },
      );
    } finally {
      locked.current = false;
      setBusy(false);
    }
  }

  async function start(
    bundles: string[],
    tier: string | null,
    finishedPublicId?: string,
  ) {
    if (locked.current || state === null) return;
    locked.current = true;
    setBusy(true);
    try {
      const receipt = state.message?.receipt;
      const replace =
        receipt &&
        (receipt.status !== "RUNNING" || finishedPublicId === receipt.publicId)
          ? (state.requestId ?? undefined)
          : undefined;
      // 다른 탭이 먼저 만든 번호라면 그 번호만 조회하고 POST 하지 않는다.
      const { id, send } = await claim(key, replace);
      if (!send) {
        await observe(id, await reconcile(id));
        return;
      }
      const outcome = await startOutcome(
        startQualityEval(bundles, tier, id, viewerId),
        resultPlace,
      );
      if (outcome.error && !outcome.uncertain) {
        await forgetRejected(key, id);
        await observe(null, outcome);
        return;
      }
      await observe(id, outcome);
      if (outcome.receipt) {
        const observed = await readEvalReceipt(
          fetchQualityEval(outcome.receipt.publicId),
          outcome.receipt.publicId,
        );
        if (observed) await observe(id, { ...outcome, receipt: observed });
      } else {
        const recovered = await reconcile(id);
        if (recovered.receipt) await observe(id, recovered);
      }
    } catch {
      setState({ requestId: null, message: STORAGE_ERROR });
    } finally {
      locked.current = false;
      setBusy(false);
    }
  }

  return {
    ready: state !== null,
    message: state?.message ?? null,
    busy,
    start,
    refresh,
  };
}
