import { cn } from "cn";
import { LINK_CLASS } from "@/lib/link-class";
import { Notice } from "@/components/ui/notice";
import type { CheckoutSummary } from "@/lib/checkout-summary";

const WON = new Intl.NumberFormat("ko-KR");
const won = (value: number | null) =>
  value === null ? "" : `${WON.format(value)}원`;

function Row({
  label,
  value,
  testId,
}: {
  label: string;
  value: string;
  testId?: string;
}) {
  // 값이 없는 줄은 이름표까지 그리지 않는다(ui-redesign 스펙 REQ10)
  if (value === "") return null;
  return (
    <div className="min-w-0" data-testid={testId}>
      <dt className="text-xs text-muted-foreground">{label}</dt>
      <dd className="whitespace-pre-wrap break-all">{value}</dd>
    </div>
  );
}

/**
 * 주문서 준비 승인 카드의 본문이다(ADR-20261113 / purchase-checkout). 모델이 낸 인자가 아니라 Control Plane 이 저장해 검증한 요약을
 * 글자 그대로 보인다. 배송지와 결제 수단 칸은 없다(spec DECISION8). 배송비는 무료 조건을 반영한 기본 배송비라 지역 추가 배송비가
 * 있든 없든 「지역 추가 배송비 별도」 를 적는다(spec DECISION29).
 * 무엇을 얼마에 사는지(상품 이름과 예상 합계)를 맨 위에 크게 두고 나머지 줄은 그 아래 작게 둔다(warm-companion 스펙 REQ6).
 * 요약을 열지 못한 줄은 부른 쪽이 이 블록을 그리지 않는다.
 */
export function CheckoutSummaryView({ summary }: { summary: CheckoutSummary }) {
  return (
    <div data-testid="approval-checkout" className="flex flex-col gap-3">
      <div className="flex min-w-0 flex-col gap-1">
        <p
          data-testid="approval-checkout-title"
          className="break-all text-base font-semibold"
        >
          {summary.title ?? ""}
        </p>
        {summary.expectedTotalKrw === null ? null : (
          <p className="flex flex-wrap items-baseline gap-2">
            <span className="text-xs text-muted-foreground">예상 합계</span>
            <span
              data-testid="approval-checkout-total"
              className="text-2xl font-bold tabular-nums"
            >
              {won(summary.expectedTotalKrw)}
            </span>
          </p>
        )}
      </div>
      <dl className="grid gap-2 rounded-md bg-muted px-3 py-2 text-sm sm:grid-cols-2">
        <Row label="판매처" value={summary.store ?? ""} />
        {summary.options.map((option, index) => (
          <Row
            key={`${option.name}:${index}`}
            label={`옵션 · ${option.name}`}
            value={option.value}
          />
        ))}
        <Row
          label="수량"
          value={summary.quantity === null ? "" : `${summary.quantity}개`}
        />
        <Row label="상품 금액" value={won(summary.itemAmountKrw)} />
        <Row
          label="배송비"
          value={`${won(summary.shippingFeeKrw)} (지역 추가 배송비 별도)`}
          testId="approval-checkout-shipping"
        />
      </dl>
      {summary.url ? (
        <a
          href={summary.url}
          target="_blank"
          rel="noopener noreferrer"
          className={cn(LINK_CLASS, "touch-area self-start text-sm")}
        >
          상품 화면 보기
        </a>
      ) : null}
      {/* 초록 띠는 구매 승인에만 붙는다. 금융 승인은 바로 실행되어 "결제는 직접" 이 사실이 아니다(warm-companion 스펙 DECISION22) */}
      <Notice variant="success" data-testid="approval-checkout-band">
        <p>
          <strong className="font-semibold">결제는 직접 해 주세요.</strong>{" "}
          승인하면 비서가 주문서까지 채워요. 결제는 주문서 탭에서 직접 해
          주세요. 주문서의 금액이 예상 합계보다 크면 넘기지 않고 알려 드려요.
        </p>
      </Notice>
    </div>
  );
}
