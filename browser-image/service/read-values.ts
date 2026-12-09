import financialDomains from "./financial-domains.json" with { type: "json" };

export { financialDomains };
export const limits = {
  MAX_TEXT: 20_000,
  MAX_ELEMENTS: 150,
  MAX_HUMAN_EXTRA: 30,
  MAX_PAYMENT_EXTRA: 10,
  MAX_REF: 9999,
  MAX_OPTIONS: 100,
  MAX_ALL_OPTIONS: 400,
} as const;
