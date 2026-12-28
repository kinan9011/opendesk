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
      /** A server that stores one draft's files, names them by their place, and answers a save when told to. */
      async function openFiles(undoSeconds: number) {
        const c = await open(undoSeconds);
        let version = 2;
        let files: string[] = [];
        let sent: string[] | undefined;
        const saves: ((fails: boolean) => void)[] = [];
        const message = () => ({ ...savedDraft, draft_version: `v${version}`, attachments: files.map((filename, i) => ({ id: String(i), filename, size: 1, content_type: "text/plain", inline: false, content_id: "", url: "" })) }) as unknown as MailMessage;
        const store = (b: CollabDraftBody) => {
          files = [...(b.keep_attachments ?? []).map((i) => files[Number(i)]), ...[...(b.attachment_ids ?? [])].reverse()];
          version++;
        };
        c.update.mockImplementation((_id, body) => new Promise<MailMessage>((resolve, reject) => {
          saves.push((fails) => {
            if (fails) return reject(new ApiError({ status: 503, code: "unavailable" }));
            store(body);
            resolve(message());
          });
        }));
        c.sendDraft.mockImplementation(async (_id, body) => {
          if (body) store(body);
          sent = files;
          return sentMail;
        });
        vi.spyOn(api.attachments, "upload").mockImplementation(async (f) => ({ id: f.name, filename: f.name, size_bytes: 1 }) as never);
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
        const steps = {
          type: () => c.type(`Edit ${Math.random()}`),
          pause,
          send: c.clickSend,
          remove: (name = "a.txt") => act(async () => host.querySelector<HTMLButtonElement>(`[aria-label="Remove ${name}"]`)!.click()),
          add: (...names: string[]) => act(async () => {
            const input = host.querySelector<HTMLInputElement>('input[type="file"]')!;
            Object.defineProperty(input, "files", { configurable: true, value: names.map((n) => new File(["x"], n)) });
            input.dispatchEvent(new Event("change", { bubbles: true }));
            await vi.advanceTimersByTimeAsync(5);
          }),
        };
        await steps.add("b.txt", "a.txt");
        await pause();
        await answer();
        expect(files).toEqual(["a.txt", "b.txt"]);
        return { ...steps, answer, stored: () => files, sent: () => sent };
      }

      type Step = "type" | "pause" | "send" | "remove" | "add";
      const save: Step[] = ["type", "pause"];
      it.each<[string, Step[], number, string[]]>([
        ["removed while a save runs", [...save, "remove", "send"], Infinity, ["b.txt"]],
        ["removed while Send waits", [...save, "send", "remove"], Infinity, ["b.txt"]],
        ["removed with a second save queued", [...save, ...save, "remove", "send"], Infinity, ["b.txt"]],
        ["removed with a second save queued, which fails", [...save, ...save, "remove", "send"], 1, ["b.txt"]],
        ["removed, and Send waits for that save", ["remove", "pause", "send"], Infinity, ["b.txt"]],
        ["removed, and a save is queued behind that one", ["remove", "pause", ...save, "send"], Infinity, ["b.txt"]],
        ["removed, and edited while Send saves", ["remove", "send", ...save], Infinity, ["b.txt"]],
        ["added, and the save after it fails", ["add", "pause", ...save, "send"], 1, ["a.txt", "b.txt", "c.txt"]],
        ["added, edited while Send saves, and the save after it fails", ["add", "send", ...save], 1, ["a.txt", "b.txt", "c.txt"]],
      ])("sends the files shown: %s", async (_name, steps, failFrom, expected) => {
        for (const undoSeconds of [0, 5]) {
          const c = await openFiles(undoSeconds);
          for (const step of steps) await (step === "add" ? c.add("c.txt") : c[step]());
          await c.answer(failFrom);
          await act(async () => void (await releaseSend("d1")));
          expect(c.sent(), `undo window ${undoSeconds} s`).toEqual(expected);
          await act(async () => root.render(<></>));
          vi.restoreAllMocks();
        }
      });

      it("keeps a new file removed while its save runs out of the draft", async () => {
        const c = await openFiles(0);
        await c.add("c.txt", "d.txt");
        await c.pause();
        await c.remove("c.txt");
        await c.answer();
        expect(c.stored()).toEqual(["a.txt", "b.txt", "d.txt", "c.txt"]);
        expect(host.querySelector('[aria-label="Remove c.txt"]')).toBeNull();
        await c.pause();
        await c.answer();
        expect(c.stored()).toEqual(["a.txt", "b.txt", "d.txt"]);
      });
    });
  });
});
