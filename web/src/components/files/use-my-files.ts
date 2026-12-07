"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { describeFailure } from "@/components/error-message";
import {
  fetchVaultItem,
  fetchVaultItems,
  VAULT_ERRORS,
  type VaultItem,
  type VaultKind,
  type VaultList,
} from "@/lib/artifact-vault-api";

export type Usage = Omit<VaultList, "items" | "nextCursor">;

export type FileListFilter = {
  /** 거짓이면 읽지 않는다. 처음 보일 탭을 정하기 전에 목록 요청이 나가지 않게 한다 */
  enabled?: boolean;
  kind: VaultKind | null;
  q: string;
  conversation: string | null;
};

const LOAD_FAILED = "내 파일을 불러오지 못했어요.";

/**
 * 「내 파일」 목록을 한 쪽씩 읽는다. 조건이 바뀌면 처음 쪽부터 다시 읽고, `loadMore` 는 다음 쪽을 뒤에 붙인다.
 *
 * <p>늦게 온 앞 조건의 응답은 버린다. 다음 쪽을 읽지 못하면 이미 읽은 줄은 그대로 두고 그 실패만 알린다.
 */
export function useMyFiles(filter: FileListFilter) {
  const [items, setItems] = useState<VaultItem[] | null>(null);
  // 지금 줄을 읽은 종류다. 탭을 바꾸면 새 탭의 첫 쪽이 올 때까지 옛 탭의 줄을 새 탭의 모양으로 그리지 않는다.
  const [loadedKind, setLoadedKind] = useState<VaultKind | null | undefined>(
    undefined,
  );
  const [nextCursor, setNextCursor] = useState<number | null>(null);
  const [usage, setUsage] = useState<Usage | null>(null);
  const [failure, setFailure] = useState<string | null>(null);
  const [moreBusy, setMoreBusy] = useState(false);
  const [moreFailed, setMoreFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const generation = useRef(0);
  // 지금 보이는 쪽을 읽은 조건의 번호다. 조건을 바꿔 첫 쪽을 다시 읽는 동안에는 옛 조건의 커서로 다음 쪽을 읽지 않는다.
  const loaded = useRef(0);
  const { kind, q, conversation } = filter;
  const enabled = filter.enabled ?? true;

  useEffect(() => {
    if (!enabled) return;
    const current = ++generation.current;
    void (async () => {
      try {
        const response = await fetchVaultItems({ kind, q, conversation });
        if (current !== generation.current) return;
        if (!response.ok) {
          setFailure(await describeFailure(response, VAULT_ERRORS));
          setLoadedKind(kind);
          clear();
          return;
        }
        const page = (await response.json()) as VaultList;
        if (current !== generation.current) return;
        loaded.current = current;
        setLoadedKind(kind);
        setItems(page.items);
        setNextCursor(page.nextCursor);
        setUsage(page);
        setFailure(null);
        setMoreFailed(false);
      } catch {
        if (current !== generation.current) return;
        setFailure(LOAD_FAILED);
        setLoadedKind(kind);
        clear();
      }
    })();

    /** 새 조건의 첫 쪽을 읽지 못하면 옛 조건의 줄과 다음 쪽 커서를 지운다. 실패 안내 아래 옛 목록이 남지 않게 한다. */
    function clear() {
      setItems([]);
      setNextCursor(null);
    }
  }, [enabled, kind, q, conversation, attempt]);

  const loadMore = useCallback(async () => {
    const current = generation.current;
    if (nextCursor === null || moreBusy || loaded.current !== current) return;
    setMoreBusy(true);
    try {
      const response = await fetchVaultItems({
        kind,
        q,
        conversation,
        before: nextCursor,
      });
      if (current !== generation.current) return;
      if (!response.ok) {
        setMoreFailed(true);
        return;
      }
      const page = (await response.json()) as VaultList;
      if (current !== generation.current) return;
      setItems((previous) => [...(previous ?? []), ...page.items]);
      setNextCursor(page.nextCursor);
      setUsage(page);
      setMoreFailed(false);
    } catch {
      if (current === generation.current) setMoreFailed(true);
    } finally {
      setMoreBusy(false);
    }
  }, [kind, q, conversation, nextCursor, moreBusy]);

  /** 지운 줄을 빼고 용량만 다시 읽는다. 이미 읽은 쪽은 그대로 둔다. */
  const removed = useCallback(async (id: number) => {
    setItems((previous) => previous?.filter((item) => item.id !== id) ?? null);
    try {
      // 용량만 필요하므로 조건 없이 한 줄만 받는다. 낱말을 붙이면 서버가 제목을 모두 다시 푼다.
      const response = await fetchVaultItems({ limit: 1 });
      if (response.ok) setUsage((await response.json()) as VaultList);
    } catch {
      // 용량 줄만 늦게 바뀐다. 다음에 읽을 때 맞춰진다.
    }
  }, []);

  /** 여러 개 지우기의 결과를 반영한다. 지운 줄을 빼고 용량은 응답의 값으로 바꾼다. */
  const removedMany = useCallback((ids: readonly number[], next: Usage) => {
    setItems(
      (previous) => previous?.filter((item) => !ids.includes(item.id)) ?? null,
    );
    setUsage({
      usedBytes: next.usedBytes,
      quotaBytes: next.quotaBytes,
      full: next.full,
    });
  }, []);

  return {
    items: loadedKind === kind ? items : null,
    usage,
    failure,
    nextCursor,
    hasMore: nextCursor !== null,
    moreBusy,
    moreFailed,
    loadMore,
    removed,
    removedMany,
    retry: () => setAttempt((value) => value + 1),
  };
}

/** 대화의 「내 파일에서 보기」 가 가리킨 파일 하나를 읽어 미리보기로 연다. 첫 쪽에 없어도 연다. */
export function useLinkedItem(
  id: number,
  onFound: (item: VaultItem) => void,
  onFailed: (message: string) => void,
) {
  useEffect(() => {
    if (!Number.isInteger(id) || id <= 0) return;
    let active = true;
    void (async () => {
      try {
        const response = await fetchVaultItem(id);
        if (!active) return;
        if (response.ok) onFound((await response.json()) as VaultItem);
        else onFailed(await describeFailure(response, VAULT_ERRORS));
      } catch {
        if (active) onFailed("파일을 불러오지 못했어요.");
      }
    })();
    return () => {
      active = false;
    };
    // 주소의 번호가 바뀔 때만 다시 읽는다. 두 함수는 상태를 바꾸는 setter 다.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [id]);
}

/**
 * 목록 끝에 둔 요소가 화면에 들어오면 다음 쪽을 읽는다. 끝을 보는 기능이 없는 브라우저는 「더 보기」 단추를 쓴다.
 *
 * <p>쪽을 읽을 때마다(`cursor` 가 바뀔 때마다) 감시를 다시 건다. 읽은 뒤에도 끝이 화면 안에 있으면 그대로 이어 읽는다.
 */
export function useEndSentinel(
  cursor: number | null,
  loadMore: () => Promise<void>,
) {
  const target = useRef<HTMLDivElement>(null);
  const latest = useRef(loadMore);
  useEffect(() => {
    latest.current = loadMore;
  }, [loadMore]);
  useEffect(() => {
    const element = target.current;
    if (element === null || typeof IntersectionObserver === "undefined") return;
    const observer = new IntersectionObserver((entries) => {
      if (entries.some((entry) => entry.isIntersecting)) void latest.current();
    });
    observer.observe(element);
    return () => observer.disconnect();
  }, [cursor]);
  return target;
}
