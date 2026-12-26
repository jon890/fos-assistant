import { useSyncExternalStore } from "react";

/** 서버 없는 spec 에서 `next/navigation` 대신 쓴다. 주소의 검색어만 갖는다. */

const listeners = new Set<() => void>();
let search = new URLSearchParams();

export function setSearch(query: string) {
  search = new URLSearchParams(query);
  for (const listener of listeners) listener();
}

export const currentSearch = () => search.toString();

const router = {
  replace: (url: string) => setSearch(url.split("?")[1] ?? ""),
};

export const useRouter = () => router;
export const usePathname = () => "/chat";
export const useSearchParams = () =>
  useSyncExternalStore(
    (listener) => {
      listeners.add(listener);
      return () => void listeners.delete(listener);
    },
    () => search,
  );
