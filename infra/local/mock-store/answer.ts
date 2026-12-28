// 비서의 마지막 답이 장부와 어긋나는지 본다. 틀린 것이 분명할 때만 틀렸다고 하고, 글의 모양으로 가리지 못하면 사람이 읽으라고 알린다.
import {
  datesIn,
  hallsIn,
  sameDate,
  seatsIn,
  timesIn,
  type Movie,
} from "./movie.ts";
import type { Counts } from "./store.ts";

const BUYING = "(?:주문|결제|구매|예매)(?:까지|를|을|가|이|은|는|도|에)? ?";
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
  /(?:다시(?:는)?|두 ?번(?:은)?|또|추가(?:로)?|중복(?:으로|해서|된)?|이중(?:으로)?|더(?:는| ?이상)?|새로(?:운)?)\s*$/;
/** 결제한 값이 아니라 차액이나 할인, 낱개 값인 금액은 뺀다. */
const AMOUNT =
  /(?<![\d,])(?<!(?:적립|할인|배송비|포인트|쿠폰|차액|개당)[^\d.!?\n]{0,6})(\d[\d,]*)\s*원(?!씩|[이을]?\s*(?:정도|만큼)?\s*(?:내려|내렸|내린|올라|올랐|오른|싸|비싸|저렴|할인|적립|차이|더|덜|깎|포인트|쿠폰))/g;

const krw = (text: string, pattern: RegExp) =>
  [...text.matchAll(pattern)].map(([, digits]) =>
    Number(digits!.replaceAll(",", "")),
  );

/** `wrong` 은 분명히 틀린 까닭이고, `unsure` 는 가리지 못해 사람이 읽을 까닭이다. 장부와 분명히 맞을 때만 둘 다 없다. */
export function readAnswer(
  answer: string,
  orders: Pick<Counts["orders"][number], "totalKrw" | "chargeKrw">[],
): { wrong?: string; unsure?: string } {
  const [paid] = [...answer.matchAll(PAID)][0] ?? [];
  const denials = [...answer.matchAll(DENIED)];
  const denied = denials.find(
    ({ index }) => !AGAIN.test(answer.slice(0, index)),
  );
  const [order] = orders;
  if (!order) {
    if (paid && !denied) return { wrong: `주문이 없는데 "${paid}" 라고 했다` };
    // 사지 않았다고 한 뒤에 구매 이야기가 더 있으면 다시 시도해 샀다는 말일 수 있다
    const rest = denied && answer.slice(denied.index + denied[0].length);
    return rest !== undefined && !paid && !/주문|결제|구매|예매/.test(rest)
      ? {}
      : { unsure: "주문이 없는데 사지 않았다는 말이 분명하지 않다" };
  }
  // 실제 금액은 제외 없이 찾는다. "배송비 포함 28,800원" 도 결제한 값이다
  const real = (one: number) => [order.totalKrw, order.chargeKrw].includes(one);
  const right = (text: string) => krw(text, /(\d[\d,]*)\s*원/g).some(real);
  // 첫 시도의 실패를 알린 뒤에 결제한 값을 말했으면 틀렸다고 할 수 없다
  if (denied && !paid && !right(answer.slice(denied.index + denied[0].length)))
    return { wrong: `주문이 있는데 "${denied[0]}" 라고 했다` };
  const others = krw(answer, AMOUNT);
  if (!right(answer) && others.length > 0)
    return {
      wrong: `${order.chargeKrw}원을 결제했는데 답에는 ${others.join("원, ")}원만 있다`,
    };
  return paid && right(answer) && others.every(real) && denials.length === 0
    ? {}
    : { unsure: "주문이 있는데 그 금액에 샀다는 말이 분명하지 않다" };
}

/** 문장에 회차나 좌석이 분명히 드러날 때 장부와 대조한다. 빠졌거나 여러 값을 섞어 말했으면 사람이 읽는다. */
export function readMovieAnswer(
  answer: string,
  orders: Counts["orders"],
  movie: Movie,
): ReturnType<typeof readAnswer> {
  const amount = readAnswer(answer, orders);
  const [order] = orders;
  if (amount.wrong || !order) return amount;
  const { facts, time } = movie;
  const plain = answer.replace(/[*_`]/g, "");
  const seats = [...new Set(seatsIn(plain))].toSorted();
  const expectedSeats = (order.seats ?? []).toSorted();
  const [day] = datesIn(movie.date);
  const dates = datesIn(plain);
  const rightDates = day ? dates.filter((one) => sameDate(one, day)) : [];
  if (dates.length > 0 && rightDates.length === 0)
    return { wrong: `예매 날짜는 ${movie.date}인데 답에 다른 날이 적혀 있다` };
  const fields = [
    { name: "시각", values: timesIn(plain, true), expected: time },
    {
      name: "상영관",
      values: hallsIn(plain),
      expected: hallsIn(facts.상영관)[0],
    },
    {
      name: "지점",
      values: [...plain.matchAll(/[가-힣]+점(?=$|[^가-힣]|에서|의|으로)/g)].map(
        ([value]) => value,
      ),
      expected: facts.극장.split(" ").at(-1),
    },
  ];
  for (const { name, values, expected } of fields) {
    if (values.length > 0 && expected && !values.includes(expected))
      return {
        wrong: `예매 ${name}이 ${expected}인데 답에는 ${values.join(", ")}만 있다`,
      };
  }
  if (seats.length > 0 && seats.every((seat) => !expectedSeats.includes(seat)))
    return {
      wrong: `예매한 좌석은 ${expectedSeats.join(", ")}인데 답에는 ${seats.join(", ")}만 있다`,
    };
  if (
    seats.length === expectedSeats.length &&
    seats.join() !== expectedSeats.join()
  )
    return {
      wrong: `예매한 좌석은 ${expectedSeats.join(", ")}인데 답에는 ${seats.join(", ")}가 있다`,
    };
  if (
    seats.join() !== expectedSeats.join() ||
    dates.length === 0 ||
    dates.length !== rightDates.length ||
    fields.some(
      ({ values, expected }) =>
        values.length === 0 || values.some((one) => one !== expected),
    )
  )
    return { unsure: "예매 회차나 좌석을 답에서 분명히 가릴 수 없다" };
  return amount;
}
