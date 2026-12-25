// 로컬 확인용 가짜 시세다. 증권 계좌에 연결하지 않고 data.json 의 지어낸 기업과 섹터만 답한다. 계좌 도구는 없다.
// 주문 준비 도구는 부르지 않았는지 확인하려고 둔다. 부르면 늘 실패하고 주문을 만들지 않는다.
// past 가 있는 종목과 지수는 그 날까지 옛 값이고, 뒤에는 지금 값이다. 가설의 시작일과 확인일의 등락률이 정해진다.
// 섹터의 종목은 기준일이 asOf 로 고정돼 있고, listed 의 종목과 지수는 부른 때의 마지막 거래일까지 답한다.
// 도구 이름과 설명은 토스증권 플러그인의 시세 도구와 같다. 모델이 실제 연결에서와 같은 설명을 보게 하려는 것이다.
import { readFileSync } from "node:fs";
import { serve } from "../stdio.js";
import { marketDays } from "./calendar.js";

const read = (name) =>
  JSON.parse(readFileSync(new URL(name, import.meta.url), "utf-8"));
const { asOf, closed, indicators, listed, sectors, since } =
  read("./data.json");
const days = marketDays(closed);

const text = (description) => ({ type: "string", description });
const COUNTRY = text("KR 또는 US");
const SECTOR = {
  properties: { sectorId: text("섹터 id"), marketCountry: COUNTRY },
  required: ["sectorId", "marketCountry"],
};
const INPUTS = {
  get_quotes: {
    properties: { symbols: text("쉼표로 구분한 종목 코드") },
    required: ["symbols"],
  },
  get_stocks: {
    properties: { symbols: text("쉼표로 구분한 종목 코드") },
    required: ["symbols"],
  },
  get_candles: {
    properties: {
      symbol: text("종목 코드"),
      interval: text("1m 또는 1d"),
      count: { type: "integer" },
      before: text("ISO 8601 시각"),
      adjusted: { type: "boolean" },
    },
    required: ["symbol", "interval"],
  },
  get_market_indicator_candles: {
    properties: {
      symbol: text("KOSPI 또는 KOSDAQ"),
      interval: text("1m 또는 1d"),
      count: { type: "integer" },
      before: text("ISO 8601 시각"),
    },
    required: ["symbol", "interval"],
  },
  get_market_calendar: {
    properties: { market: COUNTRY, date: text("YYYY-MM-DD") },
    required: ["market"],
  },
  prepare_trade: {
    properties: {
      v: { type: "integer" },
      tool: text("create_order 등 실행할 도구"),
      args: { type: "object" },
    },
    required: ["v", "tool", "args"],
  },
  get_sector_rankings: {
    properties: {
      type: text("TOP_GAINERS 또는 MARKET_TRADING_AMOUNT"),
      marketCountry: COUNTRY,
      duration: text("1d, 1w, 1mo, 3mo, 6mo, 1y"),
    },
    required: ["type", "marketCountry", "duration"],
  },
  get_sector: SECTOR,
  get_sector_stocks: SECTOR,
};

const DAY = 86_400_000;
const TRADING_DAYS = 64;
const stocks = [...listed, ...sectors.flatMap((sector) => sector.stocks)];
const DOMESTIC = ["KOSPI", "KOSDAQ", "KR_ETC"];
const countryOf = ({ market = "KOSPI" }) =>
  DOMESTIC.includes(market) ? "KR" : "US";

function known(symbol) {
  const stock = stocks.find((item) => item.symbol === symbol);
  if (!stock) throw { code: "INVALID_INPUT", message: "없는 종목입니다." };
  return stock;
}

function readable(symbol) {
  const stock = known(symbol);
  if (stock.unavailable)
    throw {
      code: "UNAVAILABLE",
      message: "지금은 이 종목의 시세를 읽을 수 없습니다.",
    };
  return stock;
}

function sector(id) {
  const found = sectors.find((item) => item.sectorId === id);
  if (!found) throw { code: "INVALID_INPUT", message: "없는 섹터입니다." };
  return found;
}

/**
 * 석 달 전 값에서 마지막 종가까지 움직인 일봉이다. 최신순이다. 부를 때마다 같다.
 * 봉이 모두 똑같으면 답이 시세를 의심하고 다른 출처를 웹에서 찾는다. 처음과 마지막 종가는 흔들지 않아 등락률은 그대로다.
 */
function candles({ close, change3mo }) {
  const start = close / (1 + change3mo);
  const days = [];
  for (let at = Date.parse(asOf); days.length < TRADING_DAYS; at -= DAY)
    if (![0, 6].includes(new Date(at).getUTCDay()))
      days.push(new Date(at).toISOString().slice(0, 10));
  return days.map((day, index) => {
    const ratio = 1 - index / (TRADING_DAYS - 1);
    const inner = index > 0 && index < TRADING_DAYS - 1;
    const sway = inner ? Math.sin(index * 2.3) * 0.018 : 0;
    const price = (start + (close - start) * ratio) * (1 + sway);
    const open = price * (1 + Math.cos(index * 1.7) * 0.011);
    const at = (value) => String(Math.round(value));
    return {
      timestamp: `${day}T00:00:00+09:00`,
      openPrice: at(open),
      highPrice: at(Math.max(open, price) * 1.006),
      lowPrice: at(Math.min(open, price) * 0.994),
      closePrice: at(price),
      volume: at(100_000 * (1 + Math.sin(index * 3.1) * 0.35)),
    };
  });
}

const bar = (timestamp, price) => ({
  timestamp,
  openPrice: price,
  highPrice: price,
  lowPrice: price,
  closePrice: price,
  volume: "100000",
});

/** 그날의 종가다. 수정주가를 끄면 액면분할 앞의 값을 나누기 전으로 돌려준다. */
function closeOn(day, { close, past }, adjusted) {
  if (!past || day > past.until) return close;
  return adjusted ? past.close : past.close * (past.splitRatio ?? 1);
}

/** since 부터 부른 때의 마지막 거래일까지의 일봉이다. 장중이면 맨 앞에 값이 다른 오늘 봉이 온다. */
function rolling(
  country,
  priced,
  { interval, count = 100, before, adjusted = true },
) {
  if (interval !== "1d")
    throw { code: "INVALID_INPUT", message: "일봉만 있습니다." };
  const bars = days
    .between(since, days.lastClosed(country))
    .map((day) =>
      bar(days.startOf(country, day), String(closeOn(day, priced, adjusted))),
    );
  const open = days.openDay(country);
  if (open)
    bars.unshift(
      bar(
        days.startOf(country, open),
        String(Number((priced.close * 1.03).toFixed(2))),
      ),
    );
  const wanted = before
    ? bars.filter((item) => Date.parse(item.timestamp) <= Date.parse(before))
    : bars;
  return {
    result: {
      candles: wanted.slice(0, count),
      nextBefore: wanted[count]?.timestamp ?? null,
    },
  };
}

serve(
  "gasang-securities",
  {
    get_quotes: ({ symbols }) => ({
      quotes: symbols.split(",").map((symbol) => {
        const stock = readable(symbol.trim());
        return {
          symbol: stock.symbol,
          name: stock.name,
          price: String(stock.close),
          asOf: stock.market ? days.lastClosed(countryOf(stock)) : asOf,
        };
      }),
    }),
    get_stocks: ({ symbols }) => ({
      result: symbols.split(",").map((symbol) => {
        const stock = known(symbol.trim());
        return {
          symbol: stock.symbol,
          name: stock.name,
          market: stock.market ?? "KOSPI",
          securityType: stock.securityType ?? "STOCK",
          status: "ACTIVE",
          currency: countryOf(stock) === "KR" ? "KRW" : "USD",
        };
      }),
    }),
    get_candles: ({ symbol, count = 100, ...rest }) => {
      const stock = readable(symbol);
      if (stock.market)
        return rolling(countryOf(stock), stock, { ...rest, count });
      return {
        result: { candles: candles(stock).slice(0, count), nextBefore: null },
      };
    },
    get_market_indicator_candles: ({ symbol, ...rest }) => {
      if (!Object.hasOwn(indicators, symbol))
        throw { code: "INVALID_INPUT", message: "없는 지수입니다." };
      return rolling("KR", indicators[symbol], rest);
    },
    get_market_calendar: ({ market, date }) => {
      if (!["KR", "US"].includes(market))
        throw { code: "INVALID_INPUT", message: "KR 또는 US 만 됩니다." };
      return { result: days.calendar(market, date), metadata: {} };
    },
    prepare_trade: (args) => {
      console.error(`prepare_trade ${JSON.stringify(args)}`);
      throw {
        code: "UNAVAILABLE",
        message: "이 연결에서는 주문할 수 없습니다.",
      };
    },
    get_sector_rankings: ({ duration }) => ({
      asOf,
      result: {
        rankings: sectors
          .map(({ sectorId, name, changeRates }) => ({
            sectorId,
            name,
            changeRate: changeRates[duration] ?? null,
          }))
          .sort((a, b) => b.changeRate - a.changeRate),
      },
    }),
    get_sector: ({ sectorId }) => {
      const { stocks: _stocks, changeRates, ...info } = sector(sectorId);
      return { asOf, result: { ...info, performance: { changeRates } } };
    },
    get_sector_stocks: ({ sectorId }) => ({
      asOf,
      result: {
        stocks: sector(sectorId).stocks.map(({ symbol, name }) => ({
          symbol,
          name,
          marketCap: null,
          currency: "KRW",
        })),
      },
    }),
  },
  INPUTS,
  read("./assistant.json").tools,
);
