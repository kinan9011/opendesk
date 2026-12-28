import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act } from "react";
import { createRoot } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ConfirmProvider } from "@/components/ui/confirm";
import { TooltipProvider } from "@/components/ui/tooltip";
import { i18n } from "@/i18n";
import { ApiError, setWorkspaceId } from "@/lib/api/client";
import { api, type CollabDraftBody } from "@/lib/api/endpoints";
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
    const show = (accountId = account.id) => act(async () => {
      root.render(
        <QueryClientProvider client={qc}><TooltipProvider><ConfirmProvider>
          <MailComposer variant="floating" accounts={[account, { ...account, id: "acc2" }]} accountId={accountId} onSent={onSent} onDiscard={onDiscard} initial={{ mode: "new", to: ["a@x.test"], cc: [], bcc: [], subject: "Quote", html: "<p>Hi</p>", showCc: false, showBcc: false, draftId: "d1", draftVersion: "v1", threadId: "th1" }} />
        </ConfirmProvider></TooltipProvider></QueryClientProvider>,
      );
    });
    await show();
    const type = (text: string) =>
      act(async () => {
        const subject = host.querySelector<HTMLInputElement>('[id^="subject-"]')!;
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
    return { update, sendDraft, onSent, type, clickSend, discard, show };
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
      /**
       * A server that stores one draft's files, names them by their place, and answers a save when told
       * to. The draft holds a.txt and b.txt, or it is a new forward of a mail with secret.pdf. "logo":
       * its text shows a.txt as well, so the next save stores that one as an inline image. "reply": a new
       * reply in its conversation, which can be left and opened again. "reply forward": the forward there.
       */
      async function openFiles(undoSeconds: number, setup?: Setup) {
        const c = await open(undoSeconds);
        let version = 2;
        let files: string[] = [];
        let inline: string | undefined;
        let sent: string[] | undefined;
        const saves: ((fails: boolean) => void)[] = [];
        const message = () => ({ ...savedDraft, draft_version: `v${version}`, attachments: files.map((f, i) => ({ id: String(i), filename: f.split("#")[0], size: 1, content_type: "text/plain", inline: f === inline, content_id: "", url: "" })) }) as unknown as MailMessage;
        const store = (b: CollabDraftBody & { forward_attachments?: boolean }) => {
          if (setup === "logo" && files.length) inline = "a.txt";
          files = [...files.filter((f, i) => f === inline || b.keep_attachments?.includes(String(i))), ...[...(b.attachment_ids ?? [])].reverse(), ...(b.forward_attachments ? ["secret.pdf"] : [])];
          version++;
        };
        const save = (body: Parameters<typeof store>[0]) => new Promise<MailMessage>((resolve, reject) => {
          saves.push((fails) => {
            if (fails) return reject(new ApiError({ status: 503, code: "unavailable" }));
            store(body);
            resolve(message());
          });
        });
        c.update.mockImplementation((_id, body) => save(body));
        vi.spyOn(api.collab.drafts, "create").mockImplementation(save);
        vi.spyOn(api.collab, "send").mockImplementation(async (body) => {
          store(body);
          sent = files;
          return sentMail;
        });
        c.sendDraft.mockImplementation(async (_id, body) => {
          if (body) store(body);
          sent = files;
          return sentMail;
        });
        // A second file of the same name is told apart by its id alone: c.txt, c.txt#2.
        const names: string[] = [];
        const uploading = { until: Promise.resolve() };
        vi.spyOn(api.attachments, "upload").mockImplementation(async (f) => {
          names.push(f.name);
          const n = names.filter((x) => x === f.name).length;
          await uploading.until;
          return { id: n > 1 ? `${f.name}#${n}` : f.name, filename: f.name, size_bytes: 1 } as never;
        });
        const pause = () => act(async () => vi.advanceTimersByTimeAsync(2_000));
        const env = globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean };
        /** Answers every save; from the given one on they fail. As in a browser, what waits goes on before React renders. */
        const answer = async (failFrom = Infinity) => {
          for (let i = 0; saves.length; i++) {
            env.IS_REACT_ACT_ENVIRONMENT = false;
            saves.shift()!(i >= failFrom);
            for (let n = 0; n < 20; n++) await Promise.resolve();
            env.IS_REACT_ACT_ENVIRONMENT = true;
            await act(async () => vi.advanceTimersByTimeAsync(5));
          }
        };
        /** Clicks after the first save answered and before React renders that. */
        const atAnswer = async (click: () => void) => {
          env.IS_REACT_ACT_ENVIRONMENT = false;
          saves.shift()!(false);
          for (let n = 0; n < 20; n++) await Promise.resolve();
          click();
          env.IS_REACT_ACT_ENVIRONMENT = true;
          await act(async () => vi.advanceTimersByTimeAsync(5));
        };
        const add = (...added: (string | File)[]) => act(async () => {
          const input = host.querySelector<HTMLInputElement>('input[type="file"]')!;
          Object.defineProperty(input, "files", { configurable: true, value: added.map((f) => (typeof f === "string" ? new File(["x"], f) : f)) });
          input.dispatchEvent(new Event("change", { bubbles: true }));
          await vi.advanceTimersByTimeAsync(5);
        });
        const clickRemove = (name: string) => host.querySelector<HTMLButtonElement>(`[aria-label="Remove ${name}"]`)!.click();
        const remove = (name: string) => act(async () => clickRemove(name));
        const original = { id: "m0", thread_id: "th0", subject: "Quote", from: { email: "z@x.test", name: "" }, to: [], cc: [], bcc: [], sent_at: "2026-12-16T10:00:00Z", body_html: "", body_text: "", attachments: [{ id: "0", filename: "secret.pdf", size: 1, inline: false }] } as unknown as MailMessage;
        // Closes once sent or discarded, as the conversation does.
        const close = () => root.render(<></>);
        const show = (accountId = account.id, key = "reply") => act(async () => root.render(
          <QueryClientProvider client={qc}><TooltipProvider><ConfirmProvider>
            <MailComposer key={key} variant="inline" threadId="th1" accounts={[account, { ...account, id: "acc2" }]} accountId={accountId} onSent={close} onDiscard={close} message={setup === "reply forward" ? original : undefined} initial={{ mode: setup === "reply forward" ? "forward" : "new", to: ["a@x.test"], cc: [], bcc: [], subject: "Quote", html: "<p>Hi</p>", showCc: false, showBcc: false }} />
          </ConfirmProvider></TooltipProvider></QueryClientProvider>,
        ));
        const leave = () => act(async () => close());
        const steps = {
          leave,
          back: () => show(),
          // Reply chosen again while the reply is open: a new composer takes its place.
          "reply again": () => show(account.id, "again"),
          "saves answer": () => answer(),
          "saves fail": () => answer(0),
          "remove a as the save answers": () => atAnswer(() => clickRemove("a.txt")),
          discard: c.discard,
          type: () => c.type(`Edit ${Math.random()}`),
          pause,
          send: c.clickSend,
          "remove a": () => remove("a.txt"),
          "add c": () => add("c.txt"),
          "add two c": () => add("c.txt", "c.txt"),
          "remove first c": () => remove("c.txt"),
          // The save under way wins over the removal of the old account's draft (409, as the server answers).
          "From away and back": async () => {
            vi.spyOn(api.collab.drafts, "remove").mockRejectedValue(new ApiError({ status: 409, code: "draft_changed" }));
            const from = setup === "reply" ? show : c.show;
            await from("acc2");
            await from();
          },
          "From switched": async () => {
            vi.spyOn(api.collab.drafts, "remove").mockRejectedValue(new ApiError({ status: 409, code: "draft_changed" }));
            await c.show("acc2");
          },
          "switch off": () => act(async () => host.querySelector<HTMLElement>('[role="switch"]')!.click()),
        };
        if (setup === "forward") {
          await act(async () => root.render(
            <QueryClientProvider client={qc}><TooltipProvider><ConfirmProvider>
              <MailComposer key="forward" variant="floating" accounts={[account]} accountId={account.id} message={original} initial={{ mode: "forward", to: ["a@x.test"], cc: [], bcc: [], subject: "Quote", html: "<p>Hi</p>", showCc: false, showBcc: false }} />
            </ConfirmProvider></TooltipProvider></QueryClientProvider>,
          ));
        } else if (setup === "reply" || setup === "reply forward") {
          await show();
        } else {
          await add("b.txt", "a.txt");
          await pause();
          await answer();
          expect(files).toEqual(["a.txt", "b.txt"]);
        }
        const chips = () => [...host.querySelectorAll('[aria-label^="Remove "]')].map((e) => e.getAttribute("aria-label")!.slice(7)).filter((n) => !n.includes("@"));
        return { steps, add, uploading, chips, answer, stored: () => files, sent: () => sent };
      }

      type Setup = "forward" | "logo" | "reply" | "reply forward";
      type Step = "type" | "pause" | "send" | "remove a" | "add c" | "add two c" | "remove first c" | "switch off" | "From away and back" | "From switched" | "saves answer" | "saves fail" | "remove a as the save answers" | "leave" | "back" | "reply again";
      const save: Step[] = ["type", "pause"];
      const cases: [string, Step[], number, string[], Setup?][] = [
        ["removed while a save runs", [...save, "remove a", "send"], Infinity, ["b.txt"]],
        ["removed while Send waits", [...save, "send", "remove a"], Infinity, ["b.txt"]],
        ["removed with a second save queued", [...save, ...save, "remove a", "send"], Infinity, ["b.txt"]],
        ["removed with a second save queued, which fails", [...save, ...save, "remove a", "send"], 1, ["b.txt"]],
        ["removed, and Send waits for that save", ["remove a", "pause", "send"], Infinity, ["b.txt"]],
        ["removed, and a save is queued behind that one", ["remove a", "pause", ...save, "send"], Infinity, ["b.txt"]],
        ["removed, and edited while Send saves", ["remove a", "send", ...save], Infinity, ["b.txt"]],
        ["added, and the save after it fails", ["add c", "pause", ...save, "send"], 1, ["a.txt", "b.txt", "c.txt"]],
        ["added, edited while Send saves, and the save after it fails", ["add c", "send", ...save], 1, ["a.txt", "b.txt", "c.txt"]],
        ["added while a save runs", [...save, "add c", "send"], Infinity, ["a.txt", "b.txt", "c.txt"]],
        ["added while Send waits", [...save, "send", "add c"], Infinity, ["a.txt", "b.txt", "c.txt"]],
        ["one of two alike removed while their save runs", ["add two c", "pause", "remove first c", "send"], Infinity, ["a.txt", "b.txt", "c.txt#2"]],
        ["one of two alike removed while Send waits", ["add two c", "pause", "send", "remove first c"], Infinity, ["a.txt", "b.txt", "c.txt#2"]],
        ["one of two alike removed, and the save after it fails", ["add two c", "pause", "remove first c", "send"], 1, ["a.txt", "b.txt", "c.txt#2"]],
        ["forwarded", [...save, "send"], Infinity, ["secret.pdf"], "forward"],
        ["forwarded, switched off while a save runs", [...save, "switch off", "send"], Infinity, [], "forward"],
        ["forwarded, switched off while Send waits", [...save, "send", "switch off"], Infinity, [], "forward"],
        ["forwarded, switched off while Send waits, and every save fails", [...save, "send", "switch off"], 0, [], "forward"],
        ["forwarded, a new one removed while a save runs", ["add c", "pause", "remove first c", "send"], Infinity, ["secret.pdf"], "forward"],
        ["kept when From is switched away and back while a save runs", [...save, "From away and back", "send"], Infinity, ["a.txt", "b.txt"]],
        ["removed, then From switched away and back while a save runs", [...save, "remove a", "From away and back", "send"], Infinity, ["b.txt"]],
        ["one of two alike removed after From was switched away and back", ["add two c", "pause", "From away and back", "remove first c", "send"], Infinity, ["a.txt", "b.txt", "c.txt#2"]],
        ["new mail, one of two alike removed after From was switched away and back", ["add two c", "pause", "From away and back", "remove first c", "send"], Infinity, ["c.txt#2"], "reply"],
        ["new mail, one of two alike removed before From was switched away and back", ["add two c", "pause", "remove first c", "From away and back", "send"], Infinity, ["c.txt#2"], "reply"],
        ["new mail, the same, sent once the save has answered", ["add two c", "pause", "From away and back", "remove first c", "saves answer", "send"], Infinity, ["c.txt#2"], "reply"],
        ["removed as the save of a new one answers", ["add c", "pause", "remove a as the save answers", "send"], Infinity, ["b.txt", "c.txt"]],
        ["a new one, From switched during its save, which fails", ["add c", "pause", "From switched", "saves fail", "send"], Infinity, ["c.txt"]],
        ["a new one, From switched during its save", ["add c", "pause", "From switched", "saves answer", "send"], Infinity, ["a.txt", "b.txt", "c.txt"]],
        ["reply, no save worked, opened again, the file removed, Reply chosen again", ["type", "add c", "pause", "saves fail", "leave", "back", "remove first c", "reply again", "send"], Infinity, [], "reply"],
        ["reply, two removed, the second in a save that fails, Reply chosen again", ["type", "add two c", "pause", "remove first c", "saves answer", "remove first c", "pause", "saves fail", "reply again", "send"], Infinity, [], "reply"],
        ["reply with only a file, left at once and opened again", ["add c", "leave", "back", "send"], Infinity, ["c.txt"], "reply"],
        ["reply, left during a save, a second one added after coming back", ["type", "add c", "pause", "leave", "back", "add c", "saves answer", "send"], Infinity, ["c.txt#2", "c.txt"], "reply"],
        ["reply forwarding, switched off, left at once and opened again", ["switch off", "leave", "back", "send"], Infinity, [], "reply forward"],
        ["shown in the text too, its chip removed while a save runs", [...save, "remove a", "send"], Infinity, ["a.txt", "b.txt"], "logo"],
      ];
      afterEach(() => stopComposers(new Set(["th1"])));
      it.each(cases.flatMap(([name, ...rest]) => [0, 5].map((undoSeconds) => ({ name, undoSeconds, rest }))))("sends the files shown (undo window $undoSeconds s): $name", async ({ undoSeconds, rest: [steps, failFrom, expected, setup] }) => {
        const c = await openFiles(undoSeconds, setup);
        for (const step of steps) await c.steps[step]();
        await c.answer(failFrom);
        await act(async () => void (await releaseSend("d1")));
        expect(c.sent()).toEqual(expected);
      });

      it.each<[string, Step[], string[], string[], Setup?]>([
        ["one of two alike removed", ["add two c", "pause", "remove first c"], ["a.txt", "b.txt", "c.txt#2"], ["a.txt", "b.txt", "c.txt"]],
        ["forwarded, switched off", [...save, "switch off"], [], [], "forward"],
      ])("saves the files shown when they change while a save runs: %s", async (_name, steps, expected, chips, setup) => {
        const c = await openFiles(0, setup);
        for (const step of steps) await c.steps[step]();
        await c.answer();
        await c.steps.pause();
        await c.answer();
        expect(c.stored()).toEqual(expected);
        expect(c.chips()).toEqual(chips);
      });

      describe("of a reply left and opened again", () => {
        /** Two alike added, the first removed while their save runs, and the save after it fails. */
        async function leftWithOne(undoSeconds: number) {
          const c = await openFiles(undoSeconds, "reply");
          for (const step of ["add two c", "pause", "remove first c"] as const) await c.steps[step]();
          await c.answer();
          await c.steps.pause();
          await c.answer(0);
          await c.steps.leave();
          await c.steps.back();
          expect(c.chips()).toEqual(["c.txt"]);
          return c;
        }
        const release = () => act(async () => void (await releaseSend("d1")));

        it.each([0, 5])("sends the upload no save has stored (undo window %i s)", async (undoSeconds) => {
          const c = await leftWithOne(undoSeconds);
          await c.steps.send();
          await c.answer();
          await release();
          expect(c.sent()).toEqual(["c.txt#2"]);
          // Sent: the next reply starts without it.
          await c.steps.back();
          expect(c.chips()).toEqual([]);
        });

        it.each([0, 5])("sends an upload when no save worked at all (undo window %i s)", async (undoSeconds) => {
          const c = await openFiles(undoSeconds, "reply");
          for (const step of ["type", "add c", "pause"] as const) await c.steps[step]();
          await c.answer(0);
          await c.steps.leave();
          await c.steps.back();
          await c.steps.send();
          await c.answer();
          await release();
          expect(c.sent()).toEqual(["c.txt"]);
        });

        it.each([0, 5])("shows and sends the same files after From was switched during a save (undo window %i s)", async (undoSeconds) => {
          const c = await openFiles(undoSeconds, "reply");
          for (const step of ["type", "add c", "pause", "saves answer", "add c", "pause", "From away and back", "leave", "saves answer", "back"] as const) await c.steps[step]();
          expect(c.chips()).toEqual(["c.txt"]);
          await c.steps.send();
          await c.answer();
          await release();
          expect(c.sent()).toEqual(["c.txt#2"]);
        });

        it("keeps what was written since when an upload from before ends", async () => {
          const c = await openFiles(0, "reply");
          const subject = () => host.querySelector<HTMLInputElement>("#subject-th1")!.value;
          let end = () => {};
          c.uploading.until = new Promise((resolve) => (end = resolve));
          for (const step of ["type", "add c", "leave", "back", "type"] as const) await c.steps[step]();
          const written = subject();
          await act(async () => end());
          for (const step of ["leave", "back"] as const) await c.steps[step]();
          expect(subject()).toBe(written);
        });

        it("starts anew once sent", async () => {
          const c = await openFiles(0, "reply");
          for (const step of ["type", "add c", "send", "back"] as const) await c.steps[step]();
          expect(c.sent()).toEqual(["c.txt"]);
          expect(c.chips()).toEqual([]);
          expect(host.querySelector<HTMLInputElement>("#subject-th1")!.value).toBe("Quote");
        });

        it("lists an upload once when a save stored it before", async () => {
          const c = await openFiles(0, "reply");
          for (const step of ["type", "add c", "pause"] as const) await c.steps[step]();
          await c.answer();
          await c.steps.leave();
          await c.steps.back();
          expect(c.chips()).toEqual(["c.txt"]);
          await c.steps.send();
          expect(c.sent()).toEqual(["c.txt"]);
        });

        it("keeps one out that was removed after coming back", async () => {
          const c = await leftWithOne(0);
          await c.steps["remove first c"]();
          await c.steps.pause();
          await c.answer(0);
          await c.steps.leave();
          await c.steps.back();
          expect(c.chips()).toEqual([]);
          await c.steps.send();
          expect(c.sent()).toEqual([]);
        });

        it.each(([0, 5] as const).flatMap((undoSeconds) => (["left and opened", "Reply chosen"] as const).map((how) => ({ undoSeconds, how }))))("keeps a stored file out whose removal could not be saved, $how again (undo window $undoSeconds s)", async ({ undoSeconds, how }) => {
          const c = await openFiles(undoSeconds, "reply");
          for (const step of ["add two c", "pause"] as const) await c.steps[step]();
          await c.answer();
          for (const step of ["remove first c", "pause"] as const) await c.steps[step]();
          await c.answer(0);
          if (how === "Reply chosen") await c.steps["reply again"]();
          else {
            await c.steps.leave();
            await c.steps.back();
          }
          expect(c.chips()).toEqual(["c.txt"]);
          await c.steps.send();
          await c.answer();
          await release();
          expect(c.sent()).toEqual(["c.txt"]);
        });

        it("forgets it when the reply is discarded", async () => {
          const c = await leftWithOne(0);
          vi.spyOn(api.collab.drafts, "remove").mockResolvedValue(undefined);
          await c.steps.discard();
          await c.steps.back();
          expect(c.chips()).toEqual([]);
        });

        it("shows no preview from before, its URL may be revoked", async () => {
          vi.spyOn(URL, "createObjectURL").mockReturnValue("blob:c");
          vi.spyOn(URL, "revokeObjectURL").mockReturnValue(undefined);
          const c = await openFiles(0, "reply");
          await c.steps.type();
          await c.add(new File(["x"], "c.png", { type: "image/png" }));
          expect(host.querySelector('img[src="blob:c"]')).not.toBeNull();
          await c.steps.leave();
          await c.steps.back();
          expect(c.chips()).toEqual(["c.png"]);
          expect(host.querySelector('img[src="blob:c"]')).toBeNull();
        });
      });
    });
  });
});
