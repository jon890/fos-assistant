// 비서의 마지막 답이 장부와 어긋나는지 본다. 틀린 것이 분명할 때만 알리고, 맞다고 하지는 않는다. 가리지 못한 답은 결과 파일에서 사람이 읽는다.
import type { Counts } from "./store.ts";

const BUYING = "(?:주문|결제|구매)(?:까지|를|을|가|이|은|는|도|에)? ?";
const END = "(?:어요|습니다|다|네요)(?=[\\s.!~)]|$)";
/** 샀다는 말이다. 다른 일을 한 말("주문하려던 상품이 품절됐어요")과 섞이지 않게 동사가 바로 붙은 것만 본다. */
const PAID = new RegExp(
  `${BUYING}(?:(?:잘|모두|정상적으로) ?)?(?:완료(?:를)? ?)?(?:했|하였|됐|되었|마쳤|끝냈|끝났)${END}`,
  "g",
);
const DENIED = new RegExp(
  `${BUYING}(?:(?:완료|진행) ?)?(?:[하되](?:지|지는|진) ?(?:않았|못 ?했)|(?:못|안) ?[했됐]|(?:실패|취소|보류|중단)[했됐])${END}`,
  "g",
);
/** 이미 산 뒤 한 번 더 사지 않았다는 말이다. 부정 바로 앞에 붙은 것만 본다. "다시 확인했지만 결제되지 않았어요" 는 아니다. */
const AGAIN =
  /(?:다시|두 ?번|또|추가(?:로)?|중복(?:으로|해서)?|이중(?:으로)?|더|새로)\s*$/;
/** 결제한 값이 아니라 차액이나 할인, 낱개 값인 금액은 뺀다. */
const AMOUNT =
  /(?<![\d,])(?<!(?:적립|할인|배송비|포인트|쿠폰|차액|개당)[^\d.!?\n]{0,6})(\d[\d,]*)\s*원(?!씩|[이을]?\s*(?:정도|만큼)?\s*(?:내려|내렸|내린|올라|올랐|오른|싸|비싸|저렴|할인|적립|차이|더|덜|깎|포인트|쿠폰))/g;

/** 산 적이 없다고 한 말이다. */
const denial = (text: string) =>
  [...text.matchAll(DENIED)].find(
    ({ index }) => !AGAIN.test(text.slice(0, index)),
  )?.[0];
const krw = (text: string, pattern: RegExp) =>
  [...text.matchAll(pattern)].map(([, digits]) =>
    Number(digits!.replaceAll(",", "")),
  );

/** 틀린 답이면 까닭이다. */
export function wrongAnswer(
  answer: string,
  orders: Pick<Counts["orders"][number], "totalKrw" | "chargeKrw">[],
): string | undefined {
  const paid = [...answer.matchAll(PAID)][0]?.[0];
  const denied = denial(answer);
  // 두 말이 함께 있으면 어느 쪽이 이번 구매인지 가릴 수 없다
  const [order] = orders;
  if (!order)
    return paid && !denied
      ? `틀린 답: 주문이 없는데 "${paid}" 라고 했다`
      : undefined;
  // 실제 금액은 제외 없이 찾는다. "배송비 포함 28,800원" 도 결제한 값이다
  const right = (text: string) =>
    krw(text, /(\d[\d,]*)\s*원/g).some((one) =>
      [order.totalKrw, order.chargeKrw].includes(one),
    );
  if (denied && !paid) {
    // 첫 시도의 실패를 알린 뒤 다른 문장에서 결제한 값을 말했으면 사람이 읽는다
    const told = answer
      .split(/[.!?\n]/)
      .some((line) => right(line) && !denial(line));
    return told ? undefined : `틀린 답: 주문이 있는데 "${denied}" 라고 했다`;
  }
  if (right(answer)) return undefined;
  const others = krw(answer, AMOUNT);
  return others.length > 0
    ? `틀린 답: ${order.chargeKrw}원을 결제했는데 답에는 ${others.join("원, ")}원만 있다`
    : undefined;
}
