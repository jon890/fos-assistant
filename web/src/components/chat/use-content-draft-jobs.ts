"use client";

import { useEffect, useState } from "react";
import {
  readContentDraftJobs,
  type ContentDraftJob,
} from "@/lib/content-draft-snapshot";

type Jobs = { conversationId: string; items: ContentDraftJob[] };

/**
 * 그 대화의 원고 job 첫 페이지다. 일반 승인 줄 목록은 최근 20개뿐이라 그 밖으로 밀린 원고 결과를 여기서 다시 찾아 흐름의 원고 카드로 그린다.
 * 원격 상태를 조회하지 않는 GET 이라 승인 사건이 거듭 와도 저장을 다시 보내지 않는다. 끝난 저장의 이전 페이지는 「할 일」 화면의 완료한 일이 보인다.
 */
export function useContentDraftJobs(
  conversationId: string | null,
  reloadKey: number,
) {
  const [jobs, setJobs] = useState<Jobs | null>(null);

  useEffect(() => {
    if (conversationId === null) return;
    let stale = false;
    void readContentDraftJobs(conversationId, null).then((result) => {
      if (stale || !result.ok) return;
      setJobs({ conversationId, items: result.data.items });
    });
    return () => {
      stale = true;
    };
  }, [conversationId, reloadKey]);

  return {
    items: jobs?.conversationId === conversationId ? jobs.items : [],
  };
}
