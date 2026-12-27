import { useEffect, useRef, useState } from "react";
import {
  readAccountFailure,
  type AccountFailure,
} from "@/components/profile/account-failure";
import {
  deleteAccount,
  deleteAllAccounts,
  fetchSavedAccounts,
  saveAccount,
  type SavedAccount,
  type SavedAccounts,
} from "@/lib/saved-accounts";

const SEND_FAILED = "요청을 보내지 못했어요. 잠시 뒤 다시 해 주세요.";
const READ_FAILED = "저장한 계좌를 읽지 못했어요. 잠시 뒤 다시 해 주세요.";

/** 읽지 못했으면 null 이다. */
async function readAccounts(): Promise<SavedAccounts | null> {
  try {
    const response = await fetchSavedAccounts();
    return response.ok ? ((await response.json()) as SavedAccounts) : null;
  } catch {
    return null;
  }
}

/** 저장한 계좌의 목록과, 목록을 바꾸는 요청이다. 번호 전체는 다루지 않는다. */
export function useSavedAccounts() {
  const [view, setView] = useState<SavedAccounts | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  /** 서버가 번호를 풀지 못했다고 답했다. 목록은 요약만 풀어 읽힌다고 답하므로, 모두 지울 때까지 목록의 값으로 되돌리지 않는다 */
  const [unreadable, setUnreadable] = useState(false);
  /** 목록을 읽거나 바꿀 때마다 올린다. 읽는 사이 달라졌으면 그 답은 옛 목록이다 */
  const version = useRef(0);

  useEffect(() => {
    let cancelled = false;
    const started = ++version.current;
    void readAccounts().then((read) => {
      if (cancelled || started !== version.current) return;
      if (read) setView(read);
      else setError(READ_FAILED);
    });
    return () => {
      cancelled = true;
    };
  }, []);

  function clearNotices() {
    setError(null);
    setMessage(null);
  }

  /** 목록을 다시 읽는다. 읽는 사이 목록이 바뀌었으면 그 답을 버린다. 읽지 못했으면 거짓이고 있던 목록을 둔다. */
  async function refresh() {
    const started = ++version.current;
    const read = await readAccounts();
    if (started !== version.current) return true;
    if (read) setView(read);
    return read !== null;
  }

  async function reload() {
    setBusy(true);
    clearNotices();
    if (!(await refresh())) setError(READ_FAILED);
    setBusy(false);
  }

  /** 거절된 까닭을 보이고, 그사이 달라졌을 수 있는 목록을 다시 읽는다. */
  async function fail(failure: AccountFailure) {
    setMessage(null);
    // 번호를 풀지 못한 것은 카드의 안내가 알린다
    setError(failure.unreadable ? null : failure.message);
    if (failure.unreadable) setUnreadable(true);
    await refresh();
  }

  /** 바꾸는 요청을 보내고 됐으면 응답을 준다. */
  async function send(request: () => Promise<Response>) {
    if (busy) return null;
    setBusy(true);
    clearNotices();
    try {
      const response = await request();
      if (response.ok) return response;
      const failure = await readAccountFailure(response);
      // 입력이 틀린 것은 목록과 상관없다
      if (response.status === 400) setError(failure.message);
      else await fail(failure);
      return null;
    } catch {
      setError(SEND_FAILED);
      return null;
    } finally {
      setBusy(false);
    }
  }

  function showAccounts(
    change: (before: readonly SavedAccount[]) => readonly SavedAccount[],
  ) {
    version.current++;
    setView(
      (before) =>
        before && {
          ...before,
          accounts: change(before.accounts) as SavedAccounts["accounts"],
        },
    );
  }

  /** 더하거나 고치고 저장된 계좌를 준다. 못 했으면 null 이다. */
  async function save(id: string | null, input: Record<string, string>) {
    const response = await send(() => saveAccount(id, input));
    if (!response) return null;
    const saved = (await response.json()) as SavedAccount;
    showAccounts((before) =>
      id === null
        ? [...before, saved]
        : before.map((account) => (account.id === id ? saved : account)),
    );
    setMessage("저장했어요");
    return saved;
  }

  /** 하나나 모두를 지운다. 지웠으면 참이다. */
  async function remove(target: SavedAccount | "ALL") {
    const response = await send(() =>
      target === "ALL" ? deleteAllAccounts() : deleteAccount(target.id),
    );
    if (!response) return false;
    if (target === "ALL") {
      version.current++;
      setUnreadable(false);
      setView({ available: true, readable: true, accounts: [] });
    } else
      showAccounts((before) =>
        before.filter((account) => account.id !== target.id),
      );
    setMessage("지웠어요");
    return true;
  }

  return {
    view,
    unreadable,
    error,
    message,
    busy,
    clearNotices,
    reload,
    fail,
    save,
    remove,
  };
}
