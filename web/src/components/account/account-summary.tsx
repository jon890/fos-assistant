/** 계좌 하나를 알아볼 이름표와 뒤 네 자리다. 「내 프로필」 과 대화의 계좌 카드가 함께 쓴다. 모르는 칸은 그리지 않는다. */
export function AccountSummary({
  account,
}: {
  account: Record<"nickname" | "bank" | "last4" | "holder", string | null>;
}) {
  const details = [
    account.bank,
    account.last4 && `뒤 네 자리 ${account.last4}`,
    account.holder && `예금주 ${account.holder}`,
  ].filter(Boolean);
  return (
    <div>
      <p className="font-medium break-all">{account.nickname}</p>
      <p className="text-sm break-all text-muted-foreground">
        {details.join(" · ")}
      </p>
    </div>
  );
}
