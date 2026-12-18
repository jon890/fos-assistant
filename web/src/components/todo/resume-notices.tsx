"use client";

import {
  createContext,
  useContext,
  useMemo,
  useState,
  type ReactNode,
} from "react";

/**
 * 대기 카드의 「이어 하기」 가 받은 문구다. `settled` 면 이미 풀린 일이라 단추를 다시 켜지 않는다. `resumeKey` 는 누른 열쇠다. 같은 카드가 다시
 * 멈춰 새 열쇠가 오면 이 문구는 지난 일의 것이라 보이지 않는다
 */
export type ResumeNotice = {
  text: string;
  settled: boolean;
  resumeKey: string;
};

type ResumeNotices = {
  of(key: string): ResumeNotice | null;
  set(key: string, notice: ResumeNotice | null): void;
};

const NONE: ResumeNotices = { of: () => null, set: () => undefined };

const ResumeNoticesContext = createContext<ResumeNotices>(NONE);

/**
 * 「이어 하기」 문구를 보드가 카드 열쇠마다 쥔다(task-catalog spec REQ33). 누른 뒤 보드를 다시 읽으면 이어 하기 열쇠가 없어지거나 카드가 진행
 * 중 열로 옮겨 카드가 다시 그려지므로, 문구를 카드 안 상태에 두면 사라진다. 대기와 진행 중 열의 같은 열쇠 카드가 같은 문구를 보인다
 */
export function ResumeNoticesProvider({ children }: { children: ReactNode }) {
  const [notices, setNotices] = useState<Record<string, ResumeNotice>>({});
  const value = useMemo<ResumeNotices>(
    () => ({
      of: (key) => notices[key] ?? null,
      set: (key, notice) =>
        setNotices((current) => {
          const next = { ...current };
          if (notice === null) delete next[key];
          else next[key] = notice;
          return next;
        }),
    }),
    [notices],
  );
  return (
    <ResumeNoticesContext.Provider value={value}>
      {children}
    </ResumeNoticesContext.Provider>
  );
}

export function useResumeNotices(): ResumeNotices {
  return useContext(ResumeNoticesContext);
}
