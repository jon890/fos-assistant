// 가짜 시세의 거래일 계산이다. 평일은 모두 거래일이고 data.json 의 closed 에 적은 날(MM-DD)만 쉰다.
const DAY = 86_400_000;
const MARKETS = {
  KR: {
    zone: "Asia/Seoul",
    offsets: ["+09:00"],
    open: "09:00",
    close: "15:30",
  },
  US: {
    zone: "America/New_York",
    offsets: ["-04:00", "-05:00"],
    open: "09:30",
    close: "16:00",
  },
};

const localTime = (at, zone) =>
  new Intl.DateTimeFormat("sv-SE", {
    timeZone: zone,
    dateStyle: "short",
    timeStyle: "short",
  }).format(at);

/** 그 시장의 현지 날짜와 시각을 가리키는 순간이다. 서머타임이면 앞의 시차가 맞는다. */
function moment(country, day, time) {
  const { zone, offsets } = MARKETS[country];
  return offsets
    .map((offset) => Date.parse(`${day}T${time}:00${offset}`))
    .find((at) => localTime(at, zone) === `${day} ${time}`);
}

const kst = (at) =>
  `${new Date(at + 9 * 3_600_000).toISOString().slice(0, 19)}+09:00`;

const shift = (day, days) =>
  new Date(Date.parse(day) + days * DAY).toISOString().slice(0, 10);

export function marketDays(closed, clock = Date.now) {
  const trades = (day) =>
    ![0, 6].includes(new Date(day).getUTCDay()) &&
    !closed.includes(day.slice(5));
  const today = (country) =>
    localTime(clock(), MARKETS[country].zone).slice(0, 10);
  const next = (day, step) => {
    let found = shift(day, step);
    while (!trades(found)) found = shift(found, step);
    return found;
  };
  const session = (country, day) => {
    const regularMarket = trades(day)
      ? {
          startTime: kst(moment(country, day, MARKETS[country].open)),
          endTime: kst(moment(country, day, MARKETS[country].close)),
        }
      : null;
    if (country === "US") return { date: day, regularMarket };
    return { date: day, integrated: regularMarket && { regularMarket } };
  };
  return {
    /** 정규장이 끝난 마지막 거래일이다. */
    lastClosed(country) {
      const day = today(country);
      const ended =
        trades(day) && clock() >= moment(country, day, MARKETS[country].close);
      return ended ? day : next(day, -1);
    },
    /** 지금 정규장이 열려 있으면 오늘이다. 일봉의 맨 앞에 장중 봉이 오게 한다. */
    openDay(country) {
      const day = today(country);
      const at = clock();
      const open =
        trades(day) &&
        at >= moment(country, day, MARKETS[country].open) &&
        at < moment(country, day, MARKETS[country].close);
      return open ? day : null;
    },
    /** 첫날부터 마지막 날까지의 거래일이다. 최신순이다. */
    between(first, last) {
      const days = [];
      for (let day = last; day >= first; day = next(day, -1)) days.push(day);
      return days;
    },
    /** 일봉의 시각이다. 그 시장의 현지 날짜가 시작하는 때다. */
    startOf(country, day) {
      const at = moment(country, day, "00:00");
      const offset = MARKETS[country].offsets.find(
        (item) => Date.parse(`${day}T00:00:00${item}`) === at,
      );
      return `${day}T00:00:00${offset}`;
    },
    calendar(country, date = today(country)) {
      return {
        today: session(country, date),
        previousBusinessDay: session(country, next(date, -1)),
        nextBusinessDay: session(country, next(date, 1)),
      };
    },
  };
}
