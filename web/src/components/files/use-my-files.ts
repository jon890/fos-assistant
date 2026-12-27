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

export type FileListFilter = {
  kind: VaultKind | null;
  q: string;
  conversation: string | null;
  /** 고른 에이전트의 `key` 다 */
  agent: string | null;
};

const LOAD_FAILED = "내 파일을 불러오지 못했어요.";

/**
 * 「내 파일」 목록을 한 쪽씩 읽는다. 조건이 바뀌면 처음 쪽부터 다시 읽고, `loadMore` 는 다음 쪽을 뒤에 붙인다.
 *
 * <p>늦게 온 앞 조건의 응답은 버린다. 다음 쪽을 읽지 못하면 이미 읽은 줄은 그대로 두고 그 실패만 알린다.
 */
export function useMyFiles(
  filter: FileListFilter,
  /** 목록 응답이 올 때마다 부른다. 사진과 파일 목록이 용량 줄과 에이전트 고르기를 함께 쓴다 */
  onPage: (page: VaultList) => void,
) {
  const [items, setItems] = useState<VaultItem[] | null>(null);
  // 지금 줄을 읽은 종류다. 종류를 바꾸면 새 종류의 첫 쪽이 올 때까지 옛 종류의 줄을 그리지 않는다.
  const [loadedKind, setLoadedKind] = useState<VaultKind | null | undefined>(
    undefined,
  );
  const [nextCursor, setNextCursor] = useState<number | null>(null);
  const [failure, setFailure] = useState<string | null>(null);
  const [moreBusy, setMoreBusy] = useState(false);
  const [moreFailed, setMoreFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const generation = useRef(0);
  // 지금 보이는 쪽을 읽은 조건의 번호다. 조건을 바꿔 첫 쪽을 다시 읽는 동안에는 옛 조건의 커서로 다음 쪽을 읽지 않는다.
  const loaded = useRef(0);
  const { kind, q, conversation, agent } = filter;

  useEffect(() => {
    const current = ++generation.current;
    void (async () => {
      try {
        const response = await fetchVaultItems({
          kind,
          q,
          conversation,
          agent,
        });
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
        onPage(page);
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
  }, [kind, q, conversation, agent, attempt, onPage]);

  const loadMore = useCallback(async () => {
    const current = generation.current;
    if (nextCursor === null || moreBusy || loaded.current !== current) return;
    setMoreBusy(true);
    try {
      const response = await fetchVaultItems({
        kind,
        q,
        conversation,
        agent,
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
      onPage(page);
      setMoreFailed(false);
    } catch {
      if (current === generation.current) setMoreFailed(true);
    } finally {
      setMoreBusy(false);
    }
  }, [kind, q, conversation, agent, nextCursor, moreBusy, onPage]);

  /** 지운 줄을 뺀다. 이미 읽은 쪽은 그대로 둔다. */
  const drop = useCallback((ids: readonly number[]) => {
    setItems(
      (previous) => previous?.filter((item) => !ids.includes(item.id)) ?? null,
    );
  }, []);

  return {
    items: loadedKind === kind ? items : null,
    failure,
    nextCursor,
    hasMore: nextCursor !== null,
    moreBusy,
    moreFailed,
    loadMore,
    drop,
    retry: () => setAttempt((value) => value + 1),
  };
}

export type MyFilesList = ReturnType<typeof useMyFiles>;

/** 용량과 고를 수 있는 에이전트만 다시 읽는다. 읽지 못하면 null 이고 다음에 목록을 읽을 때 맞춰진다. */
export async function fetchSummary(): Promise<VaultList | null> {
  try {
    // 목록은 쓰지 않으므로 조건 없이 한 줄만 받는다. 낱말을 붙이면 서버가 제목을 모두 다시 푼다.
    const response = await fetchVaultItems({ limit: 1 });
    return response.ok ? ((await response.json()) as VaultList) : null;
  } catch {
    return null;
  }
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
