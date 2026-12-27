import type { ContractData } from "@/lib/control-plane-contract";

/**
 * 「내 프로필」 의 저장한 계좌 카드다. 계약은 `contracts/control-plane/platform/bank-account.yaml` 의 `/api/v1/me/accounts` 가 갖는다. 목록에는 번호의 뒤 네 자리만
 * 오고, 번호 전체는 {@link revealAccountNumber} 로만 받는다.
 */
export type SavedAccounts = ContractData<"/api/v1/me/accounts", "get">;
export type SavedAccount = SavedAccounts["accounts"][number];
type AccountNumber = ContractData<"/api/v1/me/accounts/{id}/number", "post">;

/** 더하고 고치는 본문의 바이트 상한이다. Control Plane 의 상한과 같다. */
export const ACCOUNT_BODY_LIMIT = 4 * 1024;
/** 한 사람이 저장하는 계좌 수의 상한이다. 스펙의 REQ1 이 정한다. */
export const MAX_ACCOUNTS = 10;
/** 예금주, 은행, 별명의 글자 상한이다. */
export const MAX_ACCOUNT_LABEL = 20;

/** 서버가 만든 계좌 id 의 모양이다. `..` 같은 값이 다른 경로를 가리키지 못하게 한다. */
export function isAccountId(value: string): boolean {
  return /^[0-9a-z]{1,32}$/i.test(value);
}

export const ACCOUNT_OWNERS = [
  { value: "SELF", label: "내 계좌" },
  { value: "FAMILY", label: "가족 계좌" },
  { value: "OTHER", label: "자주 보내는 곳" },
] as const satisfies readonly {
  value: SavedAccount["owner"];
  label: string;
}[];

/** 이 화면에서만 다르게 알리는 오류의 글이다. 그 밖의 까닭은 서버가 준 글을 쓴다. */
export const ACCOUNT_MESSAGES = {
  SAVED_ACCOUNT_UNAVAILABLE:
    "지금은 저장한 계좌를 열거나 바꿀 수 없어요. 잠시 뒤 다시 해 주세요.",
};

/**
 * 카드가 보일 모습이다.
 *
 * - `READY`: 보고 바꿀 수 있다
 * - `BROKEN`: 암호화 key 는 쓸 수 있는데 저장한 값을 읽지 못한다. 이때만 모두 지우기를 보인다. 목록은 읽히는데 번호만 풀리지 않은 것(`unreadable`)도 같다
 * - `LOCKED`: 암호화 key 를 쓸 수 없다. key 가 돌아오면 계좌도 살아나므로 지우라고 안내하지 않는다
 */
export function accountsState(
  { available, readable }: Pick<SavedAccounts, "available" | "readable">,
  unreadable: boolean,
): "READY" | "BROKEN" | "LOCKED" {
  if (!available) return "LOCKED";
  return readable && !unreadable ? "READY" : "BROKEN";
}

/** 주인 구분으로 묶는다. 계좌가 없는 묶음은 뺀다. */
export function accountGroups(accounts: readonly SavedAccount[]) {
  return ACCOUNT_OWNERS.map(({ value, label }) => ({
    owner: value,
    label,
    accounts: accounts.filter((account) => account.owner === value),
  })).filter((group) => group.accounts.length > 0);
}

/**
 * 양식에서 보낼 칸이다. 고칠 때는 바뀐 칸만 담고, 비워 둔 번호는 빼서 저장한 번호가 그대로 남는다. 예금주는 비워서 지울 수 있다. 번호 칸이 없는
 * 양식은 번호를 보내지 않는다.
 */
export function accountInput(
  form: FormData,
  saved: SavedAccount | null,
): Record<string, string> {
  const input: Record<string, string> = {};
  for (const name of ["owner", "holder", "bank", "nickname"] as const) {
    const value = String(form.get(name) ?? "").trim();
    if (saved === null || value !== saved[name]) input[name] = value;
  }
  const typed = form.get("number");
  const number = String(typed ?? "").trim();
  if (typed !== null && (saved === null || number !== ""))
    input.number = number;
  return input;
}

/** 이미 저장한 계좌에 번호만 넣는 양식에서 보낼 칸이다. */
export function numberInput(form: FormData): Record<string, string> {
  return { number: String(form.get("number") ?? "").trim() };
}

const PATH = "/api/me/accounts";
const JSON_HEADERS = { "Content-Type": "application/json" };

export function fetchSavedAccounts(): Promise<Response> {
  return fetch(PATH, { cache: "no-store" });
}

/** `id` 가 없으면 더하고 있으면 그 계좌의 온 칸만 고친다. */
export function saveAccount(
  id: string | null,
  input: Record<string, string>,
): Promise<Response> {
  return fetch(id === null ? PATH : `${PATH}/${id}`, {
    method: id === null ? "POST" : "PATCH",
    headers: JSON_HEADERS,
    body: JSON.stringify(input),
  });
}

export function deleteAccount(id: string): Promise<Response> {
  return fetch(`${PATH}/${id}`, { method: "DELETE" });
}

export function deleteAllAccounts(): Promise<Response> {
  return fetch(PATH, { method: "DELETE" });
}

export function revealAccountNumber(
  id: string,
  signal: AbortSignal,
): Promise<Response> {
  return fetch(`${PATH}/${id}/number`, {
    method: "POST",
    cache: "no-store",
    signal,
  });
}

/** 설정의 「저장한 계좌」 카드로 가는 주소다. */
export const SAVED_ACCOUNTS_PATH = "/settings/profile#saved-accounts-heading";

/** 번호 응답을 읽는다. 받은 쪽은 화면의 글자로만 옮기고 다른 곳에 두지 않는다. */
export async function readAccountNumber(response: Response): Promise<string> {
  return ((await response.json()) as AccountNumber).number;
}
