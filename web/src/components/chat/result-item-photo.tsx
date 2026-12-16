"use client";

import { useState, type ReactNode } from "react";
import { cn } from "@/lib/utils";

/** 사진을 받을 저장된 답이다. 흐르는 답에는 아직 번호가 없어 주지 않는다 */
export type PhotoMessage = { conversationId: string; messageId: number };

/**
 * 결과 항목의 상품 사진이다(result-photo 스펙). 모델이 고른 주소를 직접 열지 않고 서버 경로로 받는다.
 * 휴대폰이 쇼핑몰에 직접 닿지 않게 하려는 것이다.
 *
 * 받는 동안은 회색 자리를 보이고, 받지 못하거나 보이는 기간이 지났으면 깨진 그림 대신 `fallback`(이모지 동그라미나 빈 것)을 보인다.
 */
export function ResultItemPhoto({
  url,
  message,
  fallback,
  small = false,
}: {
  url: string;
  message: PhotoMessage;
  fallback: ReactNode;
  small?: boolean;
}) {
  const [failed, setFailed] = useState(false);
  if (failed) return <>{fallback}</>;
  const src = `/api/chat/conversations/${message.conversationId}/messages/${message.messageId}/photo?url=${encodeURIComponent(url)}`;
  return (
    // eslint-disable-next-line @next/next/no-img-element -- 서버가 받아 둔 바깥 사진이라 이미지 최적화 경로를 거치지 않는다
    <img
      src={src}
      alt=""
      loading="lazy"
      decoding="async"
      data-testid="result-item-photo"
      onError={() => setFailed(true)}
      className={cn(
        "shrink-0 rounded-md bg-muted object-cover",
        small ? "size-12" : "size-14",
      )}
    />
  );
}
