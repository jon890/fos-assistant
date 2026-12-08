"use client";

import { useState } from "react";
import { Minus, Plus } from "lucide-react";
import { Button } from "@/components/ui/button";
import { OFFER_QUANTITY_MAX } from "@/lib/product-offer";

/** 상품 고르기 카드의 수량 칸과 상품 사진이다. `product-offer-card.tsx` 가 쓴다 */

export function Quantity({
  value,
  disabled,
  onChange,
}: {
  value: number;
  disabled: boolean;
  onChange: (value: number) => void;
}) {
  return (
    <div className="min-w-0 space-y-1 text-xs">
      <span className="block text-muted-foreground">수량</span>
      <div className="flex items-center gap-2">
        <Button
          type="button"
          variant="outline"
          size="icon-sm"
          aria-label="수량 줄이기"
          disabled={disabled || value <= 1}
          onClick={() => onChange(value - 1)}
        >
          <Minus aria-hidden="true" />
        </Button>
        <span
          data-testid="product-offer-quantity"
          className="min-w-6 text-center text-sm tabular-nums"
        >
          {value}
        </span>
        <Button
          type="button"
          variant="outline"
          size="icon-sm"
          aria-label="수량 늘리기"
          disabled={disabled || value >= OFFER_QUANTITY_MAX}
          onClick={() => onChange(value + 1)}
        >
          <Plus aria-hidden="true" />
        </Button>
      </div>
    </div>
  );
}

/** 사진은 보낸 곳을 알리지 않고 읽는다. 읽지 못하면 자리를 비운다. */
export function OfferImage({ url }: { url: string | null }) {
  const [broken, setBroken] = useState(false);
  if (url === null || broken) return null;
  return (
    // eslint-disable-next-line @next/next/no-img-element -- 판매처 사진은 바깥 주소라 이미지 최적화 경로를 거치지 않는다
    <img
      src={url}
      alt=""
      referrerPolicy="no-referrer"
      data-testid="product-offer-image"
      className="size-16 shrink-0 rounded-md object-cover"
      onError={() => setBroken(true)}
    />
  );
}
