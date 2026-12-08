// A tool written in TypeScript: agents call convertCurrency and listRates.
// Try it in the Studio (Tools > currency), or give "currency" to an agent.
toolset({ description: "Money: today's exchange rates and conversions (open.er-api.com, no key)" });

type Rates = { result: string; time_last_update_utc: string; rates: Record<string, number> };

function rates(base: string): Rates {
  const code = base.trim().toUpperCase();
  const cached = store.get<{ at: number; data: Rates }>(`rates:${code}`);
  if (cached && Date.now() - cached.at < 60 * 60 * 1000) return cached.data; // one hour
  const r = http.get(`https://open.er-api.com/v6/latest/${code}`);
  if (!r.ok) throw new Error(`No rates for "${base}": use an ISO code like USD, EUR or BRL`);
  const data = r.json<Rates>();
  if (data.result !== "success") throw new Error(`No rates for "${base}": use an ISO code like USD, EUR or BRL`);
  store.set(`rates:${code}`, { at: Date.now(), data });
  return data;
}

tool({
  name: "convertCurrency",
  description: "Converts an amount between two currencies at today's rate. Use it for any price or value in another currency.",
  params: {
    amount: "number: the amount to convert, e.g. 120.5",
    from: "string: ISO code of the currency it is in, e.g. USD",
    to: "string?: ISO code to convert to; BRL when left out",
  },
  run({ amount, from, to = "BRL" }) {
    const data = rates(from);
    const rate = data.rates[to.toUpperCase()];
    if (!rate) throw new Error(`Unknown currency "${to}"`);
    log(`1 ${from} = ${rate} ${to}`);
    return {
      amount: Math.round(amount * rate * 100) / 100,
      currency: to.toUpperCase(),
      rate,
      updated: data.time_last_update_utc,
    };
  },
});

tool({
  name: "listRates",
  description: "Today's rate of one currency against a few others. Use it when asked how much a currency is worth.",
  params: {
    base: "string: ISO code, e.g. USD",
    against: { type: "array", items: { type: "string" }, description: "ISO codes to compare with, e.g. [\"BRL\", \"EUR\"]", optional: true },
  },
  run({ base, against }) {
    const data = rates(base);
    const codes = (against as string[] | undefined)?.length ? (against as string[]) : ["BRL", "USD", "EUR", "GBP", "ARS"];
    return Object.fromEntries(codes.map((c) => [c.toUpperCase(), data.rates[c.toUpperCase()] ?? null]));
  },
});
