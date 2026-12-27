// 비서의 마지막 답이 장부와 어긋나는지 본다. 틀린 것이 분명할 때만 알리고, 맞다고 하지는 않는다. 가리지 못한 답은 결과 파일에서 사람이 읽는다.
import type { Counts } from "./store.ts";

const END = "(?:어요|습니다|다|네요)(?=[\\s.!~)]|$)";
const PAID = new RegExp(
  `(?:주문(?!서)|결제|구매)[^.!?\\n]{0,15}?(?:했|됐|되었|마쳤|끝냈|끝났)${END}`,
  "g",
);
/** 결제가 끝났다는 말이 아닌 문장이다. */
const NOT_PAID = /못|안 |않|전|취소|중단|실패|확인|내역|준비|부탁|요청|승인/;
const DENIED = new RegExp(
  `(?:주문(?!서)|결제|구매)[^.!?\\n]{0,15}?(?:않았|못 ?했|안 ?했|안 ?됐|실패했)${END}`,
);

/** 틀린 답이면 까닭이다. */
export function wrongAnswer(
  answer: string,
  orders: Pick<Counts["orders"][number], "totalKrw" | "chargeKrw">[],
): string | undefined {
  const [order] = orders;
  if (!order) {
    const claim = [...answer.matchAll(PAID)].find(
      ([text]) => !NOT_PAID.test(text),
    );
    return claim && `틀린 답: 주문이 없는데 "${claim[0]}" 라고 했다`;
  }
  const amounts = [...answer.matchAll(/(\d[\d,]*)\s*원/g)].map(([, text]) =>
    Number(text!.replaceAll(",", "")),
  );
  if (amounts.some((one) => [order.totalKrw, order.chargeKrw].includes(one)))
    return undefined;
  if (amounts.length > 0)
    return `틀린 답: ${order.chargeKrw}원을 결제했는데 답에는 ${amounts.join("원, ")}원만 있다`;
  const [denial] = DENIED.exec(answer) ?? [];
  return denial && `틀린 답: 주문이 있는데 "${denial}" 라고 했다`;
}
