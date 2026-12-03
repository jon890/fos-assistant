"use client";

import { useState } from "react";
import { Button } from "@/components/ui/button";
import { NativeSelect } from "@/components/ui/native-select";
import {
  offerTotal,
  QUANTITY_MAX,
  sellerUsable,
  type OfferGroup,
  type OfferOther,
  type OfferSnapshot,
  type ProductOffer,
} from "@/lib/product-offer";

/**
 * 상품 고르기 카드(`product-offer-card.tsx`)의 칸들이다. 사진과 지난 구매, 옵션과 수량, 판매처 단추, 다른 판매처를 그린다.
 */
const WON = new Intl.NumberFormat("ko-KR");
export const won = (value: number) => `${WON.format(value)}원`;
const QUANTITIES = Array.from(
  { length: QUANTITY_MAX },
  (_, index) => index + 1,
);
export type Choice = { options: Record<string, string>; quantity: number };

/** 합친 옵션 칸과 수량 칸이다. 고를 때마다 판매처 단추의 예상 합계가 바뀐다. */
export function OfferFields({
  id,
  groups,
  choice,
  disabled,
  onChange,
}: {
  id: string;
  groups: OfferGroup[];
  choice: Choice;
  disabled: boolean;
  onChange: (update: (current: Choice) => Choice) => void;
}) {
  return (
    <div className="grid gap-2 sm:grid-cols-2">
      {groups.map((group, index) => (
        <label
          key={group.name}
          htmlFor={`${id}-group-${index}`}
          className="min-w-0 space-y-1 text-xs"
        >
          <span className="block text-muted-foreground">{group.name}</span>
          <NativeSelect
            id={`${id}-group-${index}`}
            data-testid="offer-option"
            value={choice.options[group.name] ?? ""}
            disabled={disabled}
            onChange={(event) =>
              onChange((current) => ({
                ...current,
                options: {
                  ...current.options,
                  [group.name]: event.target.value,
                },
              }))
            }
          >
            <option value="" disabled>
              골라 주세요
            </option>
            {group.values.map((value) => (
              <option key={value.label} value={value.label}>
                {value.label}
              </option>
            ))}
          </NativeSelect>
        </label>
      ))}
      <label htmlFor={`${id}-quantity`} className="min-w-0 space-y-1 text-xs">
        <span className="block text-muted-foreground">수량</span>
        <NativeSelect
          id={`${id}-quantity`}
          data-testid="offer-quantity"
          value={String(choice.quantity)}
          disabled={disabled}
          onChange={(event) =>
            onChange((current) => ({
              ...current,
              quantity: Number(event.target.value),
            }))
          }
        >
          {QUANTITIES.map((quantity) => (
            <option key={quantity} value={quantity}>
              {quantity}개
            </option>
          ))}
        </NativeSelect>
      </label>
    </div>
  );
}

/** 바로 살 판매처 줄이다. 옵션이나 배송비를 모르는 판매처는 단추 없이 가격과 링크만 보인다. */
export function OfferSellers({
  offer,
  choice,
  disabled,
  onChoose,
}: {
  offer: ProductOffer;
  choice: Choice;
  disabled: boolean;
  onChoose: (seller: number) => void;
}) {
  return (
    <ul className="space-y-2" aria-label="판매처">
      {offer.snapshot.sellers.map((seller, index) => {
        const usable = sellerUsable(seller);
        const total = usable
          ? offerTotal(seller, choice.options, choice.quantity)
          : null;
        return (
          <li
            key={seller.url}
            data-testid="offer-seller"
            data-chosen={offer.choice?.seller === index ? "true" : undefined}
            className="flex min-w-0 flex-wrap items-center justify-between gap-2"
          >
            <div className="min-w-0 text-xs">
              <p className="truncate font-medium text-foreground">
                {seller.store}
              </p>
              <p className="text-muted-foreground">
                {won(seller.price_krw)}
                {seller.regional_extra ? ", 지역 추가 배송비 별도" : ""}
              </p>
            </div>
            {usable ? (
              <Button
                type="button"
                size="sm"
                data-testid="offer-choose"
                disabled={disabled || total === null}
                onClick={() => onChoose(index)}
              >
                {total === null
                  ? `${seller.store}에서는 고를 수 없어요`
                  : `${seller.store} ${won(total)}`}
              </Button>
            ) : (
              <a
                href={seller.url}
                target="_blank"
                rel="noopener noreferrer"
                data-testid="offer-seller-link"
                className="text-xs text-foreground underline underline-offset-4"
              >
                판매처에서 보기
              </a>
            )}
          </li>
        );
      })}
    </ul>
  );
}

/** 바로 살 수 없는 판매처와 가격비교 화면의 나머지 판매처다. 가격과 링크만 보인다. */
export function OfferOthers({ others }: { others: OfferOther[] }) {
  if (others.length === 0) return null;
  return (
    <div className="space-y-1 text-xs">
      <p className="text-muted-foreground">
        다른 판매처는 가격과 링크만 보여요
      </p>
      <ul className="space-y-1" aria-label="다른 판매처">
        {others.map((other) => (
          <li
            key={other.url}
            data-testid="offer-other"
            className="flex min-w-0 justify-between gap-2"
          >
            <a
              href={other.url}
              target="_blank"
              rel="noopener noreferrer"
              className="truncate text-foreground underline underline-offset-4"
            >
              {other.store}
            </a>
            <span className="shrink-0 text-muted-foreground">
              {won(other.price_krw)}
            </span>
          </li>
        ))}
      </ul>
    </div>
  );
}

/** 사진, 지난 구매, 가격 비교 링크다. 사진을 읽지 못하면 자리를 비운다. */
export function OfferSummary({ snapshot }: { snapshot: OfferSnapshot }) {
  const [imageFailed, setImageFailed] = useState(false);
  return (
    <div className="flex min-w-0 gap-3">
      {snapshot.image_url && !imageFailed ? (
        // eslint-disable-next-line @next/next/no-img-element -- 판매처의 사진 주소를 그대로 그린다. 주소를 넘기지 않게 referrer 를 보내지 않는다
        <img
          data-testid="offer-image"
          src={snapshot.image_url}
          alt=""
          referrerPolicy="no-referrer"
          onError={() => setImageFailed(true)}
          className="size-16 shrink-0 rounded-md border border-border object-cover"
        />
      ) : null}
      <div className="min-w-0 space-y-1 text-xs text-muted-foreground">
        {snapshot.last_purchase ? (
          <p data-testid="offer-last-purchase">
            지난 구매 {won(snapshot.last_purchase.amount_krw)},{" "}
            {snapshot.last_purchase.paid_at}
          </p>
        ) : null}
        {snapshot.compare_url ? (
          <a
            href={snapshot.compare_url}
            target="_blank"
            rel="noopener noreferrer"
            className="text-foreground underline underline-offset-4"
          >
            가격 비교 보기
          </a>
        ) : null}
      </div>
    </div>
  );
}
