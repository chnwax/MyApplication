"""AnimeApp listy — odbiera listy wysyłane przez telefon w domowej sieci Wi-Fi.

Telefon (Ustawienia → Dane → "Wysyłaj listy na komputer") sam wysyła listy po każdej zmianie
i przy starcie aplikacji. Ten program tylko nasłuchuje — bez debugowania, bez kabla.

Protokół (druga strona: PcSync.kt w aplikacji):
  UDP 8767:  telefon -> "ANIMEAPP_DISCOVER 1",  PC -> "ANIMEAPP_PC 1 8766 <nazwa>"
  TCP 8766:  telefon -> "ANIMEAPP1\\n" + JSON,     PC -> "OK"
             (lokalnie: "ANIMEAPP_SHOW\\n" pokazuje okno już działającej instancji)

Uruchomienie z "--hidden" (autostart Windows) startuje bez okna; skrót na pulpicie je pokazuje.
"""
import json, os, queue, socket, sys, threading, time, tkinter as tk
from tkinter import messagebox

TCP_PORT, UDP_PORT = 8766, 8767
MAX_BYTES = 20 * 1024 * 1024
DIR = os.path.join(os.environ.get("APPDATA", "."), "AnimeAppLists")
CACHE = os.path.join(DIR, "last.json")
CONFIG = os.path.join(DIR, "config.json")
ORDER = [("GENERAL", "Ogólna"), ("ROMANCE", "Romans"), ("MANGA", "Manga"),
         ("WATCHLIST", "Watchlist"), ("READLIST", "Readlist")]
FLAT = {"WATCHLIST", "READLIST"}
LEGEND = ("Ocena przyjemności 1–10: 1 = wcale mi się nie podobało, 10 = podobało mi się "
          "maksymalnie. To osobiste odczucie z oglądania lub czytania, a nie obiektywna ocena "
          "ani ocena MAL.")


# ── Formatowanie (ten sam tekst co "Kopiuj wybrane listy…" na telefonie) ──────

def ordered(data, lt):
    """Wiersze listy jak na ekranie; tier z separatora powyżej (anime przed separatorem przy remisie)."""
    items = [i for i in data.get("items", []) if i.get("listType") == lt]
    seps = [s for s in data.get("separators", []) if s.get("listType") == lt]
    if not seps:
        return sorted(items, key=lambda i: i["position"])
    rows = [(i["position"], 0, i) for i in items] + [(s["position"], 1, s) for s in seps]
    out, tier = [], None
    for _, kind, r in sorted(rows, key=lambda t: (t[0], t[1])):
        if kind == 1:
            tier = r["label"]
        else:
            out.append(dict(r, tierLabel=tier))
    return out


def fmt(data, types):
    chosen = [(lt, t, ordered(data, lt)) for lt, t in ORDER if lt in types]
    chosen = [c for c in chosen if c[2]]
    if not chosen:
        return ""
    lines = []
    if any(lt not in FLAT for lt, _, _ in chosen):
        lines += [LEGEND, ""]
    for lt, title, items in chosen:
        rated = lt not in FLAT
        lines.append(f"=== {title} ===")
        for n, it in enumerate(items, 1):
            tier = f" ({it['tierLabel']})" if it.get("tierLabel") else ""
            enj = f"  [Ocena przyjemności: {it['enjoymentRating']}/10]" if rated and it.get("enjoymentRating") else ""
            sc = it.get("malScore")
            score = f"  [MAL: {sc:.2f}]".replace(".", ",") if isinstance(sc, (int, float)) else ""
            lines.append(f"{n}. {it['title']}{tier}{enj}{score}")
            note = (it.get("opinionNote") or "").strip() if rated else ""
            if note:
                lines.append(f"   Wyjaśnienie opinii: {note}")
        lines.append("")
    return "\n".join(lines).rstrip()


# ── Sieć ─────────────────────────────────────────────────────────────────────

def udp_responder():
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    s.bind(("0.0.0.0", UDP_PORT))
    reply = f"ANIMEAPP_PC 1 {TCP_PORT} {socket.gethostname()}".encode()
    while True:
        try:
            data, addr = s.recvfrom(512)
            if data.startswith(b"ANIMEAPP_DISCOVER 1"):
                s.sendto(reply, addr)
        except OSError:
            time.sleep(1)


def read_all(conn, first):
    chunks, total = [first], len(first)
    while True:
        b = conn.recv(65536)
        if not b:
            break
        total += len(b)
        if total > MAX_BYTES:
            raise ValueError("za duże")
        chunks.append(b)
    return b"".join(chunks)


def tcp_server(server, events):
    while True:
        conn, addr = server.accept()
        with conn:
            try:
                conn.settimeout(10)
                raw = read_all(conn, conn.recv(65536))
                if raw.startswith(b"ANIMEAPP_SHOW"):
                    events.put(("show", None))
                    continue
                if not raw.startswith(b"ANIMEAPP1\n"):
                    continue
                body = raw[len(b"ANIMEAPP1\n"):]
                data = json.loads(body.decode("utf-8"))
                if not isinstance(data, dict) or "items" not in data:
                    continue
                os.makedirs(DIR, exist_ok=True)
                tmp = CACHE + ".tmp"
                with open(tmp, "wb") as f:
                    f.write(body)
                os.replace(tmp, CACHE)
                conn.sendall(b"OK\n")
                events.put(("data", (data, addr[0])))
            except Exception:
                pass


# ── Okno ─────────────────────────────────────────────────────────────────────

class App:
    BG, CARD, FG, MUTED, ACCENT = "#141210", "#1f1c19", "#ece6dd", "#9a9088", "#BFA070"

    def __init__(self, root, events, hidden):
        self.root, self.events, self.data = root, events, None
        self.cfg = self._load_cfg()
        root.title("AnimeApp — listy z telefonu")
        root.configure(bg=self.BG)
        root.geometry("900x720")
        root.protocol("WM_DELETE_WINDOW", root.withdraw)   # zamknięcie chowa okno, serwer działa
        top = tk.Frame(root, bg=self.BG); top.pack(fill="x", padx=12, pady=8)
        self.boxes = tk.Frame(top, bg=self.BG); self.boxes.pack(side="left")
        btns = tk.Frame(top, bg=self.BG); btns.pack(side="right")
        tk.Button(btns, text="Kopiuj zaznaczone", command=self.copy, bg=self.ACCENT, fg=self.BG,
                  relief="flat", padx=12, pady=5).pack(fill="x", pady=2)
        tk.Button(btns, text="Zakończ program", command=root.destroy, bg=self.CARD, fg=self.MUTED,
                  relief="flat", padx=12, pady=3).pack(fill="x", pady=2)
        self.status = tk.Label(root, bg=self.BG, fg=self.MUTED, anchor="w")
        self.status.pack(fill="x", padx=12)
        self.text = tk.Text(root, wrap="word", bg=self.CARD, fg=self.FG, insertbackground=self.FG,
                            relief="flat", padx=8, pady=6)
        self.text.pack(fill="both", expand=True, padx=12, pady=(4, 12))
        self.vars = {}
        if os.path.exists(CACHE):
            try:
                with open(CACHE, encoding="utf-8") as f:
                    self.set_data(json.load(f), None, time.localtime(os.path.getmtime(CACHE)))
            except Exception:
                pass
        if self.data is None:
            self.status.config(text="Czekam na telefon… Włącz w aplikacji: Ustawienia → Dane → "
                                    "„Wysyłaj listy na komputer”.")
        if hidden:
            root.withdraw()
        root.after(300, self.poll)

    def _load_cfg(self):
        try:
            with open(CONFIG, encoding="utf-8") as f:
                return json.load(f)
        except Exception:
            return {"selected": [lt for lt, _ in ORDER if lt not in FLAT]}

    def _save_cfg(self):
        os.makedirs(DIR, exist_ok=True)
        self.cfg["selected"] = self.selected()
        with open(CONFIG, "w", encoding="utf-8") as f:
            json.dump(self.cfg, f)

    def poll(self):
        try:
            while True:
                kind, payload = self.events.get_nowait()
                if kind == "show":
                    self.show()
                elif kind == "data":
                    data, ip = payload
                    self.set_data(data, ip, time.localtime())
        except queue.Empty:
            pass
        self.root.after(300, self.poll)

    def show(self):
        self.root.deiconify(); self.root.lift(); self.root.focus_force()

    def set_data(self, data, ip, when):
        self.data = data
        for w in self.boxes.winfo_children():
            w.destroy()
        chosen = set(self.cfg.get("selected", []))
        for lt, title in ORDER:
            n = len([i for i in data.get("items", []) if i.get("listType") == lt])
            v = self.vars.get(lt) or tk.BooleanVar(value=lt in chosen)
            self.vars[lt] = v
            tk.Checkbutton(self.boxes, text=f"{title} ({n})", variable=v, command=self.changed,
                           bg=self.BG, fg=self.FG, selectcolor=self.CARD, activebackground=self.BG,
                           activeforeground=self.ACCENT).pack(side="left")
        src = f" z telefonu {ip}" if ip else " (zapisany stan)"
        self.status.config(text=f"Aktualne{src} — {time.strftime('%d.%m %H:%M:%S', when)}. "
                                "Odświeża się samo po każdej zmianie na telefonie.")
        self.preview()

    def selected(self):
        return [lt for lt, v in self.vars.items() if v.get()]

    def changed(self):
        self._save_cfg(); self.preview()

    def preview(self):
        self.text.delete("1.0", "end")
        if self.data:
            self.text.insert("1.0", fmt(self.data, self.selected()))

    def copy(self):
        s = self.text.get("1.0", "end").strip()
        if not s:
            messagebox.showinfo("AnimeApp", "Nic nie zaznaczono."); return
        self.root.clipboard_clear(); self.root.clipboard_append(s); self.root.update()
        self.status.config(text="Skopiowano do schowka ✓")


def main():
    hidden = "--hidden" in sys.argv
    server = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    try:
        server.bind(("0.0.0.0", TCP_PORT))
    except OSError:
        # Już działa (np. z autostartu) — poproś tamtą instancję o pokazanie okna.
        if not hidden:
            try:
                with socket.create_connection(("127.0.0.1", TCP_PORT), timeout=2) as c:
                    c.sendall(b"ANIMEAPP_SHOW\n")
            except OSError:
                pass
        return
    server.listen(5)
    events = queue.Queue()
    threading.Thread(target=tcp_server, args=(server, events), daemon=True).start()
    threading.Thread(target=udp_responder, daemon=True).start()
    root = tk.Tk()
    App(root, events, hidden)
    root.mainloop()


if __name__ == "__main__":
    main()
