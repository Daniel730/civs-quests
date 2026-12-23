#!/usr/bin/env python3
"""Turns what happened on the server into something a QA analyst can read.

    qa_analyst.py [--server ~/mineserver] [--since 2026-12-23T00:00] [--until ...] [--player NAME] [--no-timeline]

Reads the RPGServer journal (plugins/RPGServer/qa/*.jsonl) and, for the time before it existed, the server
log. Prints one block per play session: what the player tried, what the server answered, and the signs that
the two did not match. The signs are only hints on where to look; judging them is the analyst's work.
Read-only, standard library only, and light enough for the production machine.
"""
import argparse, collections, datetime as dt, glob, gzip, json, os, re, sys

UTC = dt.timezone.utc
LOG = re.compile(r"^\[(\d\d):(\d\d):(\d\d)\] \[([^\]]*)/(INFO|WARN|ERROR|FATAL)\]: (.*)")
NAME = r"([A-Za-z0-9_]{2,16})"
SECRET = re.compile(r"^(/(?:\S*:)?(?:login|l|log|register|reg|unregister|unreg|changepass\w*|changepw|cp|email|totp|2fa|"
                    r"msg|w|m|t|pm|tell|whisper|r|reply|e?msg|mail|tm|teammsg))\s+.*", re.I)
IP = re.compile(r"/?\b\d{1,3}(?:\.\d{1,3}){3}(?::\d+)?\b")
DENIED = re.compile(r"não (?:pode|podes|consegue|tem|tens|há|foi|é poss[ií]vel|cabe|existe)|sem permiss|permission|"
                    r"unknown|desconhecid|inválid|invalid|falta|precisa|insuficient|can'?t|cannot|not allowed|"
                    r"erro\b|error|falhou|failed|negad|(?<!des)bloquead|proteg|cheio|not found|não encontr|"
                    r"ficaram onde estavam", re.I)
ROUTINE = re.compile(r"^Não tens novos e-mails", re.I)
HELP = re.compile(r"\b(?:como (?:faz|fa[çc]o|que|eu)|n[ãa]o (?:consigo|funciona|d[áa]|tenho|sei|entendi|aparece|vai|abre)|"
                  r"bug\w*|travou|lag\w*|cad[êe]|onde (?:fica|est|t[áa])|sumiu|perdi|quebr\w+|deu erro|u[ée]+|help|ajuda)\b", re.I)


# ---------- reading ----------

def when(text):
    # Java writes nanoseconds, and Python before 3.11 only reads three or six digits.
    text = re.sub(r"\.(\d+)", lambda m: "." + m[1][:6].ljust(6, "0"), text)
    t = dt.datetime.fromisoformat(text.replace("Z", "+00:00"))
    return t if t.tzinfo else t.astimezone()


def journal(server, since):
    for path in sorted(glob.glob(os.path.join(server, "plugins/RPGServer/qa/*.jsonl"))):
        if os.path.basename(path)[:10] < since.astimezone(UTC).strftime("%Y-%m-%d"):
            continue
        with open(path, encoding="utf-8", errors="replace") as f:
            for line in f:
                try:
                    e = json.loads(line)
                    e["t"] = when(e["t"])
                    for key in ("title", "item", "hand"):
                        if key in e:
                            e[key] = re.sub("§.", "", e[key])
                    yield e
                except (ValueError, KeyError):
                    continue  # a line cut by a crash


def log_files(server, since):
    """(path, date of the first line). A log never spans two days: it rolls at midnight and at each start."""
    for path in glob.glob(os.path.join(server, "logs/*.log*")):
        m = re.match(r"(\d{4}-\d\d-\d\d)-(\d+)\.log\.gz$", os.path.basename(path))
        if m:
            day, turn = dt.date.fromisoformat(m[1]), int(m[2])
        elif os.path.basename(path) == "latest.log":
            day, turn = dt.date.fromtimestamp(os.path.getmtime(path)), 10 ** 6
        else:
            continue
        if day >= since.astimezone().date():
            yield day, turn, path


def log_events(server, since):
    for day, _, path in sorted(log_files(server, since)):
        opener = gzip.open if path.endswith(".gz") else open
        with opener(path, "rt", encoding="utf-8", errors="replace") as f:
            for line in f:
                m = LOG.match(line)
                if not m:
                    continue
                t = dt.datetime(day.year, day.month, day.day, int(m[1]), int(m[2]), int(m[3])).astimezone()
                e = log_event(m[5], m[6])
                if e:
                    e.update(t=t, log=True)
                    yield e


def log_event(level, text):
    m = re.match(NAME + r" issued server command: (/.*)", text)
    if m and m[1] != "CONSOLE":
        secret = SECRET.match(m[2])
        return {"p": m[1], "k": "cmd", "text": secret[1] + " [oculto]" if secret else m[2]}
    m = re.match(NAME + r"\[.*\] logged in with entity id \d+ at \(\[[^\]]*\]([-\d.]+), ([-\d.]+), ([-\d.]+)\)", text)
    if m:
        return {"p": m[1], "k": "join", "at": " ".join(str(int(float(c))) for c in m.group(2, 3, 4))}
    m = re.match(NAME + r" lost connection: (.*)", text)
    if m:
        return {"p": m[1], "k": "quit", "why": IP.sub("[ip]", m[2])}
    m = re.match(r"\[(\w+)\]" + NAME + r": (.*)", text)
    if m and level == "INFO":
        return {"p": m[2], "k": "chat", "text": m[3]}
    if text.startswith("Starting minecraft server"):
        return {"k": "server-start"}
    if text.startswith("Stopping server") or text.endswith("Stopping the server"):
        return {"k": "server-stop"}
    if "Can't keep up" in text:
        return {"k": "lag", "text": text}
    if level in ("ERROR", "FATAL"):
        return {"k": "error", "text": IP.sub("[ip]", text)[:200]}
    return None


def load(server, since, until):
    noted = [e for e in journal(server, since)]
    # Where both exist the journal is the better witness; errors only live in the log.
    covered = min((e["t"] for e in noted), default=None)
    old = [e for e in log_events(server, since)
           if covered is None or e["t"] < covered or e["k"] == "error"]
    return sorted((e for e in noted + old if since <= e["t"] <= until), key=lambda e: e["t"])


# ---------- sessions ----------

def sessions(events):
    """[(player, events of one stay)], server-wide events copied into every stay they happened in."""
    open_, done = {}, []
    for e in events:
        who = e.get("p")
        if who is None:
            for stay in open_.values():
                stay.append(e)
            if e["k"] in ("server-start", "server-stop"):
                done += open_.items()
                open_ = {}
            continue
        if e["k"] == "join" and who in open_:
            done.append((who, open_.pop(who)))
        if e["k"] == "quit" and who not in open_:
            if done and done[-1][0] == who:
                done[-1][1].append(e)
            continue
        open_.setdefault(who, []).append(e)
        if e["k"] == "quit":
            done.append((who, open_.pop(who)))
    done += open_.items()
    return sorted(done, key=lambda s: s[1][0]["t"])


def signs(stay, following=None):
    """Hints that the player did not get what they wanted: [(time, text)]."""
    out = []
    has_journal = any(not e.get("log") for e in stay)
    commands = [e for e in stay if e["k"] == "cmd"]

    i = 0
    while i < len(commands):
        j = i
        while j + 1 < len(commands) and commands[j + 1]["text"] == commands[i]["text"] \
                and (commands[j + 1]["t"] - commands[j]["t"]).total_seconds() < 90:
            j += 1
        if j - i >= 2:
            out.append((commands[i]["t"], f"insistiu {j - i + 1}x em `{commands[i]['text']}`"))
        i = j + 1

    for n, e in enumerate(stay):
        if e["k"] == "cmd":
            if e.get("unknown"):
                out.append((e["t"], f"comando que não existe: `{e['text']}`"))
            if e.get("refused"):
                out.append((e["t"], f"comando recusado por um plugin: `{e['text']}`"))
            if has_journal and not e.get("refused"):
                after = [x for x in stay[n + 1:n + 40] if (x["t"] - e["t"]).total_seconds() <= 3]
                if not any(x["k"] in ("told", "menu", "teleport", "quit") for x in after):
                    out.append((e["t"], f"nenhuma resposta visível a `{e['text']}`"))
        elif e["k"] == "told" and e.get("via") != "bar" and DENIED.search(e["text"]) \
                and not ROUTINE.search(e["text"]):
            out.append((e["t"], f"recebeu uma recusa: \"{one_line(e['text'])}\"" + cause(stay, n)))
        elif e["k"] == "chat" and HELP.search(e["text"]):
            out.append((e["t"], f"disse no chat: \"{one_line(e['text'])}\""))
        elif e["k"] == "refused":
            out.append((e["t"], f"ação bloqueada: {e['what']} {e['thing']} em {e['at']}, na mão {e.get('hand')}"))
        elif e["k"] == "menu":
            rest = stay[n + 1:n + 30]
            close = next((i for i, x in enumerate(rest) if x["k"] in ("menu-close", "quit")), None)
            if close is not None and rest[close].get("why") == "PLAYER" and not any(
                    x["k"] == "click" for x in rest[:close]):
                out.append((e["t"], f"abriu o menu \"{e['title']}\" e fechou sem clicar em nada "
                                    f"({(rest[close]['t'] - e['t']).seconds} s)"))
        elif e["k"] == "click":
            same = [x for x in stay[n + 1:n + 10] if x["k"] == "click" and x["item"] == e["item"]
                    and x["title"] == e["title"] and (x["t"] - e["t"]).total_seconds() < 5]
            before = [x for x in stay[max(0, n - 10):n] if x["k"] == "click" and x["item"] == e["item"]
                      and (e["t"] - x["t"]).total_seconds() < 5]
            if len(same) >= 3 and not before:
                out.append((e["t"], f"clicou {len(same) + 1}x seguidas em \"{e['item']}\" no menu \"{e['title']}\""))
        elif e["k"] == "kick":
            out.append((e["t"], f"expulso: {e.get('text')} ({e.get('why')})"))
        elif e["k"] == "death":
            out.append((e["t"], f"morreu: {e.get('why')} {e.get('by', '')} em {e.get('at')}"))
        elif e["k"] == "minute" and e.get("full"):
            if not any(x["k"] == "minute" and x.get("full") for x in stay[:n]):
                out.append((e["t"], "ficou com a mochila cheia"))

    end = stay[-1]
    if end["k"] == "quit":
        last = [s for s in out if (end["t"] - s[0]).total_seconds() <= 90]
        if last:
            out.append((end["t"], "saiu logo depois de: " + last[-1][1]))
        if following and (following[0]["t"] - end["t"]).total_seconds() <= 60:
            out.append((end["t"], f"saiu e voltou em {int((following[0]['t'] - end['t']).total_seconds())} s"))
        if re.search(r"time|exception|error|reset|closed", end.get("why", ""), re.I):
            out.append((end["t"], f"a ligação caiu: {end['why']}"))
    elif end["k"] == "server-stop":
        out.append((end["t"], "o servidor parou com ele dentro"))
    return sorted(out, key=lambda s: s[0])


def cause(stay, n):
    """What the player did just before the message, if anything."""
    for e in reversed(stay[max(0, n - 15):n]):
        if (stay[n]["t"] - e["t"]).total_seconds() > 5:
            break
        if e["k"] == "cmd":
            return f", depois de `{e['text']}`"
        if e["k"] == "click":
            return f", depois de clicar em \"{e['item']}\""
        if e["k"] == "talk":
            return f", depois de falar com {e['to']}"
    return ""


# ---------- writing ----------

def one_line(text, limit=160):
    text = " / ".join(x.strip() for x in str(text).splitlines() if x.strip())
    return text if len(text) <= limit else text[:limit] + "…"


def clock(t):
    return t.astimezone().strftime("%H:%M:%S")


def show(e):
    k = e["k"]
    if k == "cmd":
        return f"> {e['text']}"
    if k == "told":
        return f"    servidor ({e['via']}): {one_line(e['text'])}" + (f" (+{e['more']} iguais)" if e.get("more") else "")
    if k == "chat":
        return f"chat: {one_line(e['text'])}"
    if k == "menu":
        return f"[menu] {e['title']}"
    if k == "click":
        return f"    clicou: {e['item']}"
    if k == "minute":
        did = ", ".join(f"{a} {n}" for a, n in sorted(e.get("did", {}).items(), key=lambda x: -x[1])[:8])
        return f"· em {e['at']}, andou {e.get('moved', '?')}, vida {e['hp']}, ping {e.get('ping')}: {did or 'nada'}"
    if k == "menu-close":
        return None
    rest = {a: b for a, b in e.items() if a not in ("t", "p", "k", "log")}
    return f"{k} " + ", ".join(f"{a}={one_line(b, 200)}" for a, b in rest.items())


def timeline(stay):
    """The stay line by line, with equal neighbours and quiet minutes put together."""
    lines = []
    for e in stay:
        if e["k"] == "minute" and not e.get("did") and e.get("moved", 0) < 3:
            text = "· parado"
        else:
            text = show(e)
        if text is None:
            continue
        if lines and lines[-1][1] == text:
            lines[-1][2] += 1
        else:
            lines.append([e["t"], text, 1])
    return [f"{clock(t)} {text}" + (f"  x{n}" if n > 1 else "") for t, text, n in lines]


def report(events, player=None, with_timeline=True):
    out = []
    stays = sessions(events)
    everything = collections.Counter()
    for i, (who, stay) in enumerate(stays):
        if player and who.lower() != player.lower():
            continue
        following = next((s for w, s in stays[i + 1:] if w == who), None)
        start, end = stay[0]["t"], stay[-1]["t"]
        found = signs(stay, following)
        out.append(f"## {who}, {start.astimezone():%Y-%m-%d %H:%M} a {end.astimezone():%H:%M} "
                   f"({round((end - start).total_seconds() / 60)} min)")
        out.append("### Sinais" if found else "Sem sinais.")
        out += [f"- {clock(t)} {text}" for t, text in found]
        if with_timeline:
            out += ["### O que aconteceu", *timeline(stay)]
        out.append("")
        everything.update(e["text"].split()[0] for e in stay if e["k"] == "cmd")
    errors = collections.Counter(re.sub(r"\d+", "#", e["text"]) for e in events if e["k"] == "error")
    out.append("## Resumo do período")
    out.append(f"- sessões: {len(stays)}; reinícios: {sum(e['k'] == 'server-start' for e in events)}; "
               f"minutos com lag: {sum(e['k'] == 'lag' for e in events)}")
    out.append("- comandos: " + (", ".join(f"{c} {n}" for c, n in everything.most_common(15)) or "nenhum"))
    out += [f"- erro no log {n}x: {text}" for text, n in errors.most_common(15)]
    return "\n".join(out)


def main():
    a = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    a.add_argument("--server", default=os.path.expanduser("~/mineserver"))
    a.add_argument("--since", type=when, default=dt.datetime.now().astimezone() - dt.timedelta(days=1))
    a.add_argument("--until", type=when, default=dt.datetime.now().astimezone())
    a.add_argument("--player")
    a.add_argument("--no-timeline", action="store_true")
    o = a.parse_args()
    print(report(load(o.server, o.since, o.until), o.player, not o.no_timeline))


if __name__ == "__main__":
    sys.exit(main())
