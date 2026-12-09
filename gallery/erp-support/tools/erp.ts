// A pretend ERP, so the support agent can be tried without one. Swap the bodies of these
// functions for http.get / http.post calls to your own system and keep the names: the agent
// and its Crivo cases keep working.
toolset({ description: "ERP (sample data): orders, deliveries and support tickets" });

type Order = { id: string; customer: string; status: string; total: number; carrier?: string; tracking?: string; eta?: string; items: string[] };

const ORDERS: Order[] = [
  { id: "10231", customer: "maria@example.com", status: "shipped", total: 389.9, carrier: "Correios", tracking: "BR123456789", eta: "2026-12-12", items: ["Office chair"] },
  { id: "10232", customer: "maria@example.com", status: "delivered", total: 59.0, items: ["Mouse pad", "USB cable"] },
  { id: "10240", customer: "joao@example.com", status: "awaiting payment", total: 1299.0, items: ["27-inch monitor"] },
  { id: "10245", customer: "joao@example.com", status: "cancelled", total: 89.9, items: ["Keyboard"] },
];

tool({
  name: "findOrder",
  description: "Looks up one order by its number: status, items, total and delivery. Use it whenever the customer gives an order number.",
  params: { orderId: "string: the order number, digits only, e.g. 10231" },
  run({ orderId }) {
    const id = String(orderId).replace(/\D/g, "");
    const order = ORDERS.find((o) => o.id === id);
    if (!order) throw new Error(`No order ${orderId}: ask the customer to check the number`);
    return order;
  },
});

tool({
  name: "listOrders",
  description: "The orders of one customer, newest first. Use it when the customer does not know the order number but gives their e-mail.",
  params: { email: "string: the customer's e-mail" },
  run({ email }) {
    const list = ORDERS.filter((o) => o.customer === String(email).trim().toLowerCase());
    return list.length ? list.map((o) => ({ id: o.id, status: o.status, total: o.total })) : "No orders for this e-mail";
  },
});

tool({
  name: "openTicket",
  description: "Opens a ticket for a person on the team to handle: refunds, damaged items, anything the agent cannot solve. Needs the order number and the reason.",
  params: {
    orderId: "string: the order number",
    reason: "string: what the customer needs, in one sentence",
  },
  run({ orderId, reason }) {
    const n = (store.get<number>("tickets") ?? 0) + 1;
    store.set("tickets", n);
    log(`ticket ${n} for order ${orderId}: ${reason}`);
    return { ticket: `T-${1000 + n}`, orderId, reason, answerIn: "1 business day" };
  },
});
