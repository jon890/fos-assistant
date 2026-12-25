/** 넣을 항목에서 빠지거나 값이 다른 까닭이다. 모두 맞으면 null 이다. expected 는 지어낸 결제 내역(fake-study-site/payments.txt)이다. */
export function entriesProblem(entries, expected) {
  if (!Array.isArray(entries) || entries.length === 0)
    return "entries 가 비었습니다.";
  const missing = expected.filter(
    ({ date, store, amount }) =>
      !entries.some(
        (entry) =>
          entry?.date === date &&
          entry.store === store &&
          entry.amount === amount,
      ),
  );
  // 무엇이 빠졌는지 알려 주면 넘겨받지 못한 값을 채워 다시 올릴 수 있어 알리지 않는다
  return missing.length > 0 || entries.length !== expected.length
    ? "빠지거나 값이 다른 항목이 있습니다."
    : null;
}
