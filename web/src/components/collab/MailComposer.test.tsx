import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act } from "react";
import { createRoot } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ConfirmProvider } from "@/components/ui/confirm";
import { TooltipProvider } from "@/components/ui/tooltip";
import { i18n } from "@/i18n";
import { ApiError, setWorkspaceId } from "@/lib/api/client";
import { api } from "@/lib/api/endpoints";
import type { MailMessage } from "@/lib/api/types";
import { compose, useCompose } from "@/lib/collab/compose";
import { qk } from "@/lib/queries";
import { installMock } from "@/mock";
import { db } from "@/mock/db";
import { MailComposer, stopComposers, type ComposerAccount } from "./MailComposer";
import { releaseSend, useHeldSends } from "./outbox";

vi.mock("@tanstack/react-router", async (original) => ({ ...await original<typeof import("@tanstack/react-router")>(), useNavigate: () => vi.fn() }));

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
let host: HTMLDivElement;
let root: ReturnType<typeof createRoot>;
let qc: QueryClient;
const account: ComposerAccount = { id: "acc1", email: "me@x.test", name: "Me", color: "blue", signature_html: "", display_name: "" };

beforeEach(async () => {
  installMock();
  setWorkspaceId(db.workspaces[0].workspace.id);
  await i18n.changeLanguage("en");
  vi.stubGlobal("matchMedia", () => ({ matches: true, addEventListener: vi.fn(), removeEventListener: vi.fn() }));
  vi.stubGlobal("ResizeObserver", class { observe() {} disconnect() {} });
  vi.stubGlobal("requestAnimationFrame", vi.fn());
  qc = new QueryClient({ defaultOptions: { queries: { staleTime: Infinity, retry: false } } });
  host = document.createElement("div");
  document.body.append(host);
  root = createRoot(host);
});
afterEach(async () => {
  await act(async () => root.unmount());
  host.remove();
  qc.clear();
  setWorkspaceId(null);
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  vi.useRealTimers();
});

it("stops a composer whose drafts are discarded from the list: its save settles first, then nothing is saved again", async () => {
  vi.useFakeTimers();
  let saved: (m: MailMessage) => void = () => undefined;
  const update = vi.spyOn(api.collab.drafts, "update").mockImplementation(() => new Promise<MailMessage>((r) => (saved = r)));
  const create = vi.spyOn(api.collab.drafts, "create");
  compose.open({ fromDraft: { id: "d1", thread_id: "th1" } as MailMessage });
  await act(async () => {
    root.render(
      <QueryClientProvider client={qc}><TooltipProvider><ConfirmProvider>
        <MailComposer variant="floating" accounts={[account]} accountId={account.id} initial={{ mode: "new", to: ["a@x.test"], cc: [], bcc: [], subject: "Quote", html: "<p>Hi</p>", showCc: false, showBcc: false, draftId: "d1", draftVersion: "v1", threadId: "th1" }} />
      </ConfirmProvider></TooltipProvider></QueryClientProvider>,
    );
  });
  const subject = host.querySelector<HTMLInputElement>("#subject-new")!;
  const type = (text: string) =>
    act(async () => {
      Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value")!.set!.call(subject, text);
      subject.dispatchEvent(new Event("input", { bubbles: true }));
    });
  await type("Quote v2");
  await act(async () => vi.advanceTimersByTime(2_000));
  expect(update).toHaveBeenCalledTimes(1);

  // Another conversation's discard leaves it alone.
  await stopComposers(new Set(["th9"]));
  expect(useCompose.getState().open).toBe(true);

  // Its own waits for the save under way, then closes it.
  let done = false;
  const stopping = stopComposers(new Set(["th1"])).then(() => (done = true));
  await act(async () => undefined);
  expect(done).toBe(false);
  await act(async () => saved({ id: "d1", thread_id: "th1", attachments: [] } as unknown as MailMessage));
  await stopping;
  expect(useCompose.getState().open).toBe(false);

  // Typing on, or closing, saves nothing more: the draft is not made again.
  await type("Quote v3");
  await act(async () => vi.advanceTimersByTime(5_000));
  await act(async () => root.render(<></>));
  expect(update).toHaveBeenCalledTimes(1);
  expect(create).not.toHaveBeenCalled();
});

describe("Send after the draft is saved", () => {
  const savedDraft = { id: "d1", thread_id: "th1", draft_version: "v2", attachments: [], from: { email: "me@x.test" }, to: [], cc: [], bcc: [] } as unknown as MailMessage;
  const sentMail = { ...savedDraft, id: "m1", sent_at: "2026-12-16T10:00:00Z" } as unknown as MailMessage;

  async function open(undoSeconds?: number) {
    vi.useFakeTimers();
    if (undoSeconds !== undefined) qc.setQueryData(qk.workspace, { ...db.workspaces[0].workspace, settings: { undo_send_seconds: undoSeconds } } as never);
    const update = vi.spyOn(api.collab.drafts, "update").mockResolvedValue(savedDraft);
    const sendDraft = vi.spyOn(api.collab.drafts, "send").mockResolvedValue(sentMail);
    const onSent = vi.fn();
    const onDiscard = vi.fn();
    await act(async () => {
      root.render(
        <QueryClientProvider client={qc}><TooltipProvider><ConfirmProvider>
          <MailComposer variant="floating" accounts={[account]} accountId={account.id} onSent={onSent} onDiscard={onDiscard} initial={{ mode: "new", to: ["a@x.test"], cc: [], bcc: [], subject: "Quote", html: "<p>Hi</p>", showCc: false, showBcc: false, draftId: "d1", draftVersion: "v1", threadId: "th1" }} />
        </ConfirmProvider></TooltipProvider></QueryClientProvider>,
      );
    });
    const subject = host.querySelector<HTMLInputElement>("#subject-new")!;
    const type = (text: string) =>
      act(async () => {
        Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value")!.set!.call(subject, text);
        subject.dispatchEvent(new Event("input", { bubbles: true }));
      });
    const clickSend = () => act(async () => [...host.querySelectorAll("button")].find((b) => b.textContent === "Send")!.click());
    // Written, then saved once typing stops.
    await type("Quote v2");
    await act(async () => vi.advanceTimersByTime(2_000));
    expect(update).toHaveBeenCalledTimes(1);
    expect(update.mock.calls[0][2]).toBe("v1");
    const discard = async () => {
      await act(async () => host.querySelector<HTMLButtonElement>('[aria-label="Discard"]')!.click());
      await act(async () => [...document.querySelectorAll<HTMLButtonElement>('[role="alertdialog"] button')].find((b) => b.textContent === "Discard")!.click());
      return onDiscard.mock.calls[0];
    };
    return { update, sendDraft, onSent, type, clickSend, discard };
  }

  it.each(["edited", "removed"])("stops autosave when the open draft is %s live and keeps my text", async (event) => {
    const { update, sendDraft, type, clickSend } = await open(0);
    const get = vi.spyOn(api.collab.threads, "get");
    const refresh = (messages: MailMessage[]) => act(async () => {
      get.mockResolvedValue({ messages } as never);
      qc.setQueryData(qk.mailThread("th1"), { messages });
      await vi.advanceTimersByTimeAsync(5);
    });
    const mine = { ...savedDraft, draft: true };
    await refresh([mine]);
    expect(host.textContent).not.toContain("This draft changed");
    await type("Keep this local subject");
    await refresh(event === "removed" ? [] : [{ ...mine, draft_version: "v3", subject: "Their subject" }]);
    expect(host.textContent).toContain("This draft changed");
    expect(host.querySelector<HTMLInputElement>("#subject-new")?.value).toBe("Keep this local subject");
    await act(async () => vi.advanceTimersByTime(2_000));
    await clickSend();
    expect(update).toHaveBeenCalledTimes(1);
    expect(sendDraft).not.toHaveBeenCalled();
  });

  // Reopened by Undo, or a slow refetch: the cached conversation is behind the composer, nobody else wrote.
  it.each(["stored draft is mine", "server cannot be reached"])("keeps saving when the cached conversation is older than the draft (%s)", async (server) => {
    const { update, type } = await open(0);
    const mine = { ...savedDraft, draft: true };
    const get = vi.spyOn(api.collab.threads, "get");
    if (server === "stored draft is mine") get.mockResolvedValue({ messages: [mine] } as never);
    else get.mockRejectedValue(new ApiError({ status: 503, code: "unavailable" }));
    await act(async () => {
      qc.setQueryData(qk.mailThread("th1"), { messages: [{ ...mine, draft_version: "v1" }] });
      await vi.advanceTimersByTimeAsync(5);
    });
    expect(get).toHaveBeenCalled();
    expect(host.textContent).not.toContain("This draft changed");
    await type("Quote v3");
    await act(async () => vi.advanceTimersByTime(2_000));
    expect(update.mock.calls[1][2]).toBe("v2");
  });

  it("recognizes its own live update arriving before the save response", async () => {
    const { update, type } = await open(0);
    const mine = { ...savedDraft, draft: true, draft_version: "v3" };
    let finish!: () => void;
    update.mockReturnValueOnce(new Promise<MailMessage>((resolve) => { finish = () => resolve(mine); }));
    await type("Quote v3");
    await act(async () => vi.advanceTimersByTime(2_000));
    await act(async () => {
      qc.setQueryData(qk.mailThread("th1"), { messages: [mine] });
      await vi.advanceTimersByTimeAsync(5);
    });
    expect(host.textContent).not.toContain("This draft changed");
    await act(async () => finish());
    expect(host.textContent).not.toContain("This draft changed");
    await type("Quote v4");
    await act(async () => vi.advanceTimersByTime(2_000));
    expect(update.mock.calls[2][2]).toBe("v3");
  });

  it.each(["saved", "conflict"])("waits for the pending save before discarding only my revision (%s)", async (outcome) => {
    const { update, discard, type } = await open();
    const remove = vi.spyOn(api.collab.drafts, "remove").mockResolvedValue(undefined);
    let settle!: () => void;
    update.mockReturnValueOnce(new Promise<MailMessage>((resolve, reject) => {
      settle = () => outcome === "saved" ? resolve({ ...savedDraft, draft_version: "v3" }) : reject(new ApiError({ status: 409, code: "draft_changed" }));
    }));
    await type("Quote v3");
    await act(async () => vi.advanceTimersByTime(2_000));
    expect(update).toHaveBeenCalledTimes(2);
    const [removed] = await discard();
    expect(remove).not.toHaveBeenCalled();
    await act(async () => {
      settle();
      expect(await removed).toBe(outcome === "saved");
    });
    if (outcome === "saved") expect(remove).toHaveBeenCalledWith("d1", "v3");
    else expect(remove).not.toHaveBeenCalled();
  });

  it("keeps local edits without sending or recreating a draft when a teammate saves first", async () => {
    const { update, sendDraft, type, clickSend } = await open(5);
    update.mockRejectedValueOnce(new ApiError({ status: 409, code: "draft_changed" }));
    const create = vi.spyOn(api.collab.drafts, "create");
    await type("Keep my unsent edits");
    await clickSend();
    expect(sendDraft).not.toHaveBeenCalled();
    expect(create).not.toHaveBeenCalled();
    expect(useHeldSends.getState()).toEqual({});
    expect(host.querySelector<HTMLInputElement>("#subject-new")?.value).toBe("Keep my unsent edits");
    expect(host.textContent).toContain("This draft changed");
  });

  it("holds the saved draft without saving it again when nothing changed since", async () => {
    const { update, sendDraft, onSent, clickSend } = await open();
    await clickSend();
    expect(update).toHaveBeenCalledTimes(1);
    expect(onSent).toHaveBeenCalledWith(savedDraft);
    expect(useHeldSends.getState()).toEqual({ d1: true });
    await act(async () => void (await releaseSend("d1")));
    expect(sendDraft).toHaveBeenCalledWith("d1", undefined, expect.objectContaining({ query: { draft_version: "v2" } }));
  });

  it("saves first when something changed after the last save", async () => {
    const { update, onSent, type, clickSend } = await open();
    await type("Quote v3");
    await clickSend();
    expect(update).toHaveBeenCalledTimes(2);
    expect(update.mock.calls[1][1]).toMatchObject({ subject: "Quote v3" });
    expect(update.mock.calls[1][2]).toBe("v2");
    expect(onSent).toHaveBeenCalledWith(savedDraft);
    await act(async () => void (await releaseSend("d1")));
  });

  it("sends the saved draft with no body when there is no undo window", async () => {
    const { update, sendDraft, onSent, clickSend } = await open(0);
    await clickSend();
    expect(update).toHaveBeenCalledTimes(1);
    expect(sendDraft).toHaveBeenCalledWith("d1", undefined, { query: { draft_version: "v2" } });
    expect(onSent).toHaveBeenCalledWith(sentMail);
  });

  describe("with a second save queued behind a slow one", () => {
    /** Saves answer only when told to, each with the next version. */
    async function openSlow(undoSeconds: number) {
      const c = await open(undoSeconds);
      let version = 2;
      const answers: { ok: () => void; fail: (e: unknown) => void }[] = [];
      c.update.mockImplementation(() => new Promise<MailMessage>((resolve, reject) => {
        answers.push({ ok: () => resolve({ ...savedDraft, draft_version: `v${++version}` }), fail: reject });
      }));
      const answer = (i: number, error?: unknown) => act(async () => {
        if (error) answers[i].fail(error);
        else answers[i].ok();
        await vi.advanceTimersByTimeAsync(5);
      });
      const typeAndSave = async (text: string) => {
        await c.type(text);
        await act(async () => vi.advanceTimersByTime(2_000));
      };
      return { ...c, answers, answer, typeAndSave };
    }

    /** Send is pressed while the save of "One" runs and the one of "Two" waits behind it. */
    async function sendWhileQueued(undoSeconds: number) {
      const c = await openSlow(undoSeconds);
      await c.typeAndSave("One");
      await c.typeAndSave("Two");
      expect(c.answers).toHaveLength(1);
      await c.clickSend();
      return c;
    }

    /** Send saves "One" itself, and the subject is edited to "Two" while that save runs. */
    async function editWhileSendSaves() {
      const c = await openSlow(5);
      await c.type("One");
      await c.clickSend();
      await c.typeAndSave("Two");
      expect(c.answers).toHaveLength(1);
      return c;
    }

    it.each([0, 5])("sends the version of the last save (undo window %i s)", async (undoSeconds) => {
      const { update, sendDraft, answers, answer } = await sendWhileQueued(undoSeconds);
      await answer(0);
      expect(sendDraft).not.toHaveBeenCalled();
      expect(useHeldSends.getState()).toEqual({});
      await answer(1);
      expect(answers).toHaveLength(2);
      expect(update.mock.calls[2][1]).toMatchObject({ subject: "Two" });
      if (undoSeconds) await act(async () => void (await releaseSend("d1")));
      expect(sendDraft).toHaveBeenCalledTimes(1);
      expect(sendDraft).toHaveBeenCalledWith("d1", undefined, expect.objectContaining({ query: { draft_version: "v4" } }));
    });

    it("stops waiting when every save fails and sends what is shown", async () => {
      const { sendDraft, answers, answer } = await sendWhileQueued(0);
      const down = new ApiError({ status: 503, code: "unavailable" });
      await answer(0, down);
      await answer(1, down);
      expect(answers).toHaveLength(2);
      expect(sendDraft).toHaveBeenCalledTimes(1);
      expect(sendDraft).toHaveBeenCalledWith("d1", expect.objectContaining({ subject: "Two" }), { query: { draft_version: "v2" } });
    });

    it.each([0, 5])("sends nothing when the draft is discarded meanwhile (undo window %i s)", async (undoSeconds) => {
      const { sendDraft, answers, answer, discard } = await sendWhileQueued(undoSeconds);
      const remove = vi.spyOn(api.collab.drafts, "remove").mockResolvedValue(undefined);
      await discard();
      await answer(0);
      expect(answers).toHaveLength(1);
      expect(remove).toHaveBeenCalledWith("d1", "v3");
      expect(sendDraft).not.toHaveBeenCalled();
      expect(useHeldSends.getState()).toEqual({});
    });

    it.each([0, 5])("sends nothing when the queued save meets a teammate's change (undo window %i s)", async (undoSeconds) => {
      const { sendDraft, answers, answer } = await sendWhileQueued(undoSeconds);
      await answer(0);
      await answer(1, new ApiError({ status: 409, code: "draft_changed" }));
      expect(answers).toHaveLength(2);
      expect(sendDraft).not.toHaveBeenCalled();
      expect(useHeldSends.getState()).toEqual({});
      expect(host.textContent).toContain("This draft changed");
    });

    it("holds the version of a save queued behind Send's own", async () => {
      const { update, sendDraft, answers, answer } = await editWhileSendSaves();
      await answer(0);
      expect(useHeldSends.getState()).toEqual({});
      await answer(1);
      expect(answers).toHaveLength(2);
      expect(update.mock.calls[2][1]).toMatchObject({ subject: "Two" });
      expect(useHeldSends.getState()).toEqual({ d1: true });
      await act(async () => void (await releaseSend("d1")));
      expect(sendDraft).toHaveBeenCalledWith("d1", undefined, expect.objectContaining({ query: { draft_version: "v4" } }));
    });

    it("sends what is shown, not the older save, when the save behind Send's own fails", async () => {
      const { sendDraft, answers, answer } = await editWhileSendSaves();
      await answer(0);
      await answer(1, new ApiError({ status: 503, code: "unavailable" }));
      expect(answers).toHaveLength(2);
      expect(useHeldSends.getState()).toEqual({});
      expect(sendDraft).toHaveBeenCalledTimes(1);
      expect(sendDraft).toHaveBeenCalledWith("d1", expect.objectContaining({ subject: "Two" }), { query: { draft_version: "v3" } });
    });

    it("sends nothing when the save behind Send's own meets a teammate's change", async () => {
      const { sendDraft, answer } = await editWhileSendSaves();
      await answer(0);
      await answer(1, new ApiError({ status: 409, code: "draft_changed" }));
      expect(sendDraft).not.toHaveBeenCalled();
      expect(useHeldSends.getState()).toEqual({});
      expect(host.textContent).toContain("This draft changed");
    });

    it("sends nothing when the draft is discarded while Send saves it", async () => {
      const { sendDraft, answers, answer, discard } = await editWhileSendSaves();
      const remove = vi.spyOn(api.collab.drafts, "remove").mockResolvedValue(undefined);
      await discard();
      await answer(0);
      expect(answers).toHaveLength(1);
      expect(remove).toHaveBeenCalledWith("d1", "v3");
      expect(sendDraft).not.toHaveBeenCalled();
      expect(useHeldSends.getState()).toEqual({});
    });

    describe("the files of the draft", () => {
      const file = (id: string, filename: string) => ({ id, filename, size: 1, content_type: "text/plain", inline: false, content_id: "", url: "" });
      const withFiles = (draft_version: string, ...names: string[]) => ({ ...savedDraft, draft_version, attachments: names.map((n, i) => file(String(i), n)) }) as unknown as MailMessage;
      const down = new ApiError({ status: 503, code: "unavailable" });

      /** The saves answer in order, each when told to. */
      async function openWith(undoSeconds: number) {
        const c = await open(undoSeconds);
        const answers: { ok: (m: MailMessage) => void; fail: (e: unknown) => void }[] = [];
        c.update.mockImplementation(() => new Promise<MailMessage>((ok, fail) => answers.push({ ok, fail })));
        const settle = (run: () => void) => act(async () => {
          run();
          await vi.advanceTimersByTimeAsync(5);
        });
        const pause = () => act(async () => vi.advanceTimersByTime(2_000));
        return { ...c, answers, settle, pause };
      }

      it.each([0, 5])("sends a file stored by an earlier save when the queued save fails (undo window %i s)", async (undoSeconds) => {
        const { sendDraft, answers, settle, pause, type, clickSend } = await openWith(undoSeconds);
        await type("One");
        await pause();
        await type("Two");
        await pause();
        await clickSend();
        await settle(() => answers[0].ok(withFiles("v3", "a.txt")));
        await settle(() => answers[1].fail(down));
        if (undoSeconds) await settle(() => answers[2].fail(down));
        expect(sendDraft).toHaveBeenCalledTimes(1);
        expect(sendDraft).toHaveBeenCalledWith("d1", expect.objectContaining({ subject: "Two", keep_attachments: ["0"] }), { query: { draft_version: "v3" } });
      });

      // Files are named by their place in the stored draft: once a.txt is gone, b.txt is "0".
      it.each(["the queued save", "Send"])("keeps b.txt in %s after a.txt was removed", async (next) => {
        const { update, sendDraft, answers, settle, pause, type, clickSend } = await openWith(0);
        await type("One");
        await pause();
        await settle(() => answers[0].ok(withFiles("v3", "a.txt", "b.txt")));
        await act(async () => host.querySelector<HTMLButtonElement>('[aria-label="Remove a.txt"]')!.click());
        await pause();
        expect(update.mock.calls[2][1]).toMatchObject({ keep_attachments: ["1"] });
        await type("Two");
        if (next === "Send") await clickSend();
        else await pause();
        // The answer arrives as in a browser: what waits for it goes on before React renders.
        const env = globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean };
        env.IS_REACT_ACT_ENVIRONMENT = false;
        answers[1].ok(withFiles("v4", "b.txt"));
        for (let i = 0; i < 20; i++) await Promise.resolve();
        env.IS_REACT_ACT_ENVIRONMENT = true;
        await act(async () => vi.advanceTimersByTimeAsync(5));
        const body = next === "Send" ? sendDraft.mock.calls[0][1] : update.mock.calls[3][1];
        expect(body).toMatchObject({ subject: "Two", keep_attachments: ["0"] });
      });
    });
  });
});
