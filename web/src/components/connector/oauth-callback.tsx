"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useRef, useState } from "react";
import { Notice } from "@/components/ui/notice";
import {
  OAUTH_REASON_PARAM,
  OAUTH_RESULT_PARAM,
  announceCardOAuth,
  completeOAuth,
  oauthOutcomeMessage,
  takeCardOAuth,
} from "@/lib/connection-oauth";

type Query = Parameters<typeof completeOAuth>[0];

/**
 * 돌아온 검색어로 연결을 마친다. 결과는 그 플러그인의 연결 화면이 까닭과 「다시 시도」 로 보인다(스펙 DECISION20).
 * 상태 값을 믿을 수 없어 어느 플러그인인지 모르면 이 자리에서 까닭을 보인다.
 *
 * <p>대화의 연결 카드가 새 창으로 시작한 연결이면 연결 화면으로 가지 않고 카드에 결과를 알린 뒤 이 창을 닫는다
 * (`docs/features/browser/in-chat-login/design.md` 의 「PR5 연결 칸을 대화에서 받기」). 창을 닫지 못하면 대화로 돌아가라고 보인다.
 */
export function OAuthCallback({ query }: { query: Query }) {
  const router = useRouter();
  const sent = useRef(false);
  const [message, setMessage] = useState<string | null>(null);
  /** 카드가 연 창이 닫히지 않았을 때 보일 글이다. */
  const [cardDone, setCardDone] = useState<string | null>(null);

  useEffect(() => {
    // 코드는 한 번만 쓸 수 있다. 개발 모드의 두 번 실행에도 한 번만 보낸다.
    if (sent.current) return;
    sent.current = true;
    void completeOAuth(query).then((result) => {
      if (!result.ok) return setMessage(result.message);
      const { outcome, connectorId, authorizeUrl, reason } = result.data;
      if (outcome === "REAUTHORIZE" && authorizeUrl) {
        window.location.assign(authorizeUrl);
        return;
      }
      if (!connectorId) {
        return setMessage(
          oauthOutcomeMessage(outcome, reason, null) ??
            "연결을 마치지 못했어요.",
        );
      }
      if (takeCardOAuth(connectorId)) {
        announceCardOAuth({ connectorId, outcome, reason });
        window.close();
        setCardDone(
          outcome === "CONNECTED"
            ? "연결했어요. 이 창을 닫고 대화로 돌아가 주세요."
            : (oauthOutcomeMessage(outcome, reason, null) ??
                "연결을 마치지 못했어요. 대화로 돌아가 주세요."),
        );
        return;
      }
      const params = new URLSearchParams({ [OAUTH_RESULT_PARAM]: outcome });
      if (reason) params.set(OAUTH_REASON_PARAM, reason);
      router.replace(`/connections/${connectorId}?${params.toString()}`);
    });
  }, [query, router]);

  return (
    <div
      className="mx-auto w-full max-w-2xl space-y-3"
      data-testid="oauth-callback"
    >
      {cardDone !== null ? (
        <p className="text-sm" data-testid="oauth-callback-card">
          {cardDone}
        </p>
      ) : message === null ? (
        <p className="text-sm text-muted-foreground">연결을 마치는 중…</p>
      ) : (
        <>
          <Notice variant="error" role="alert">
            {message}
          </Notice>
          <Link
            href="/connections"
            className="touch-area text-sm text-foreground underline underline-offset-4"
          >
            외부 서비스 연결로 돌아가기
          </Link>
        </>
      )}
    </div>
  );
}
