import { describe, expect, it } from "vitest";
import { ticketAlias } from "./teams";
import type { Mailbox } from "@/lib/api/types";

const m = { email: "support@acme.test", aliases: ["sales@acme.test", "billing@acme.test"] } as Mailbox;

describe("ticketAlias", () => {
  it("follows the address the customer wrote to", () => {
    expect(ticketAlias(m, { received_at: "Billing@acme.test" })).toBe("billing@acme.test");
  });
  it("prefers the alias an agent chose", () => {
    expect(ticketAlias(m, { received_at: "billing@acme.test", reply_alias: "sales@acme.test" })).toBe("sales@acme.test");
  });
  it("answers as the address itself when it was chosen", () => {
    expect(ticketAlias(m, { received_at: "billing@acme.test", reply_alias: "" })).toBeNull();
  });
  it("ignores an alias the mailbox no longer has", () => {
    expect(ticketAlias(m, { received_at: "x@acme.test", reply_alias: "gone@acme.test" })).toBeNull();
  });
});
