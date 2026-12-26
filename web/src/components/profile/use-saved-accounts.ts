import { useEffect, useState } from "react";
import { describeFailure } from "@/components/error-message";
import {
  ACCOUNT_MESSAGES,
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

  useEffect(() => {
    let cancelled = false;
    void readAccounts().then((read) => {
      if (cancelled) return;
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

  async function reload() {
    setBusy(true);
    clearNotices();
    const read = await readAccounts();
    if (read) setView(read);
    else setError(READ_FAILED);
    setBusy(false);
  }

  /** 거절된 까닭을 보이고, 그사이 달라졌을 수 있는 목록을 다시 읽는다. 읽지 못하면 있던 목록을 둔다. */
  async function fail(reason: string) {
    setMessage(null);
    setError(reason);
    const read = await readAccounts();
    if (read) setView(read);
  }

  /** 바꾸는 요청을 보내고 됐으면 응답을 준다. */
  async function send(request: () => Promise<Response>) {
    if (busy) return null;
    setBusy(true);
    clearNotices();
    try {
      const response = await request();
      if (response.ok) return response;
      const reason = await describeFailure(response, ACCOUNT_MESSAGES);
      // 입력이 틀린 것은 목록과 상관없다
      if (response.status === 400) setError(reason);
      else await fail(reason);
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
    if (target === "ALL")
      setView({ available: true, readable: true, accounts: [] });
    else
      showAccounts((before) =>
        before.filter((account) => account.id !== target.id),
      );
    setMessage("지웠어요");
    return true;
  }

  return {
    view,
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
