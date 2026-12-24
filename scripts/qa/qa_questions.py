#!/usr/bin/env python3
"""The Taverneiro asks a player on Discord whether what the QA saw was really a bug.

qa_questions.py watch                            looks at the last hours by itself and queues what is worth asking (timer)
qa_questions.py watch --dry --since 2026-12-24T12:00   shows what it would ask, queues nothing
qa_questions.py ask PLAYER "text" [--at 2026-12-24T13:00] [--finding 19]    queues one question written by hand
qa_questions.py answers [--since 2026-12-24T12:00]     what was asked and what the players said

The bot of the tavern (~/taverna-discord/entrevista.py) calls attach(), sends what is queued and writes down the answers.
Reads only the journal and the log of the server; needs nothing outside the standard library (discord.py is the bot's).
"""
import argparse, asyncio, datetime as dt, json, os, re, sys, uuid

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import qa_analyst as qa

HOME = os.path.expanduser("~/taverna-qa/perguntas")
SERVER = os.path.expanduser("~/mineserver")
PER_DAY = 2                         # questions the watcher may ask one player in 24 h; the ones by hand do not count
SAME_AGAIN = dt.timedelta(days=14)  # before asking one player about the same thing again
SETTLED = dt.timedelta(minutes=3)   # what happened has to be over
FRESH = dt.timedelta(hours=1)       # the watcher asks while it is remembered, and never piles up a backlog
STALE = dt.timedelta(hours=12)      # a question of the watcher that waited this long is not sent any more
LOGIN = re.compile(r"senha|password|login|registr|autentic|captcha", re.I)
BROKEN = re.compile(r"internal error|erro interno|ocorreu um erro|an error occurred", re.I)
PAGING = re.compile(r"glass_pane|voltar|próxim|anterior|página|fechar|^[-+<>«»←→\s\d]*$", re.I)
VANILLA = re.compile(r"You (raise|lower) your")
BY_DESIGN = re.compile(r"em combate|in combat", re.I)
PAUSE = dt.timedelta(minutes=2)
ANSWERS = {"bug": "🐛 Foi bug", "normal": "👍 Era suposto", "unsure": "🤷 Não me lembro"}


# ---------- what is worth asking ----------

def clean(text, limit=140):
    text = " ".join(qa.IP.sub("[ip]", re.sub("§.", "", text)).replace("`", "'").split())
    return text if len(text) <= limit else text[:limit - 1].rstrip() + "…"


def suspects(stay):
    """[(time, kind, key, question)] of one stay. Few and sure, since every one of them calls a player."""
    out = []
    hops = [e["t"] for e in stay if e["k"] == "teleport" and e.get("why") == "COMMAND"]
    told = [e for e in stay if e["k"] == "told" and e.get("via") == "chat"]
    for e in stay:
        if e["k"] == "minute" and (e.get("did") or {}).get("hurt:suffocation", 0) >= 5 \
                and not any(abs(e["t"] - t) <= PAUSE for t in hops):
            out.append((e["t"], "stuck", "stuck", "ficaste preso dentro de blocos e perdeste vida."))
    for e in told:
        if BROKEN.search(e["text"]):
            out.append((e["t"], "error", clean(e["text"]), f"o servidor respondeu-te «{clean(e['text'])}»."))
    refusals = {}
    for e in told:
        if qa.DENIED.search(e["text"]) and not (qa.ROUTINE.search(e["text"]) or LOGIN.search(e["text"]) or BY_DESIGN.search(e["text"])
                                                or BROKEN.search(e["text"])):
            times = refusals.setdefault(clean(e["text"]), [])
            times.append(e["t"])
            if len(times) >= 3 and times[-1] - times[-3] <= PAUSE:
                out.append((e["t"], "refused", clean(e["text"]),
                            f"tentaste várias vezes seguidas e o servidor respondeu sempre «{clean(e['text'])}»."))
                times.clear()
    run = []
    for e in stay + [{"k": "end", "t": stay[-1]["t"]}]:
        same = e["k"] == "click" and run and (e.get("title"), e.get("item")) == (run[0].get("title"), run[0].get("item"))
        if same:
            run.append(e)
            continue
        # A text or a screen drawn again means the click did something; only silence is strange.
        if e["k"] in ("minute", "lag") or e["k"] == "told" and VANILLA.match(e["text"]):
            continue
        if len(run) >= 4 and 2 <= (run[-1]["t"] - run[0]["t"]).total_seconds() <= 20 \
                and e["k"] in ("click", "menu-close", "end", "quit"):
            item, title = clean(run[0]["item"], 60), clean(run[0]["title"], 60)
            out.append((run[-1]["t"], "button", f"{title}/{item}",
                        f"clicaste {len(run)} vezes em «{item}», no menu «{title}», sem resposta nenhuma."))
        run = [e] if e["k"] == "click" and e.get("item") and not PAGING.search(e["item"]) else []
    return out


def comebacks(stays):
    """Three quick returns in twenty minutes, none of them because the server stopped."""
    out, quits = [], {}
    for who, stay in stays:
        last = quits.get(who)
        if last and dt.timedelta(0) <= stay[0]["t"] - last[-1] <= PAUSE:
            if len(last) >= 3 and last[-1] - last[-3] <= dt.timedelta(minutes=20):
                out.append((who, (stay[0]["t"], "comeback", "comeback",
                                  "saíste e voltaste a entrar várias vezes seguidas. O jogo travou ou caiu?")))
                last.clear()
        elif last:
            last.clear()
        end = stay[-1]
        if end["k"] == "quit" and not any(e["k"] == "server-stop" for e in stay) and end.get("why") != "Server closed":
            quits.setdefault(who, []).append(end["t"])
        else:
            quits.pop(who, None)
    return out


def choose(found, asked, now):
    """What the watcher may still ask, oldest first. `asked`: records of before, sent or waiting."""
    out = []
    for who, (t, kind, key, text) in sorted(found, key=lambda f: f[1][0]):
        if not SETTLED <= now - t <= FRESH:
            continue
        mine = [a for a in asked + out if a["player"] == who]
        if any(a.get("key") == f"{kind}:{key}" and abs(t - qa.when(a["at"])) < SAME_AGAIN for a in mine):
            continue
        if sum(1 for a in mine if a.get("key") and now - qa.when(a["made"]) < dt.timedelta(days=1)) >= PER_DAY:
            continue
        out.append(record(who, text, t, now, key=f"{kind}:{key}"))
    return out


def record(player, text, at, now, key=None, finding=None):
    return {"id": uuid.uuid4().hex[:12], "player": player, "text": text, "at": at.isoformat(), "made": now.isoformat(),
            "key": key, "finding": finding}


# ---------- files: one waiting question each, and one list of the ones that were sent ----------

class Box:
    def __init__(self, home=HOME):
        self.queue, self.sent_file = os.path.join(home, "fila"), os.path.join(home, "feitas.json")
        os.makedirs(self.queue, mode=0o700, exist_ok=True)

    @staticmethod
    def write(path, data):
        with open(path + ".tmp", "w", encoding="utf-8") as f:
            json.dump(data, f, ensure_ascii=False, indent=1)
        os.replace(path + ".tmp", path)

    def add(self, question):
        self.write(os.path.join(self.queue, question["id"] + ".json"), question)

    def waiting(self):
        out = []
        for name in os.listdir(self.queue):
            if name.endswith(".json"):
                with open(os.path.join(self.queue, name), encoding="utf-8") as f:
                    out.append(json.load(f))
        return sorted(out, key=lambda q: q["made"])

    def done(self, question):
        os.remove(os.path.join(self.queue, question["id"] + ".json"))

    def sent(self):
        try:
            with open(self.sent_file, encoding="utf-8") as f:
                return json.load(f)
        except FileNotFoundError:
            return []

    def update(self, question):
        self.write(self.sent_file, [q for q in self.sent() if q["id"] != question["id"]] + [question])


# ---------- the bot ----------

def attach(bot, discord, channel, account, box=None):
    """`channel()`: where to ask. `account(player)`: their Discord id, or None. Returns the hooks of the bot."""
    box = box or Box()
    bold = {"bug": discord.ButtonStyle.danger, "normal": discord.ButtonStyle.success,
            "unsure": discord.ButtonStyle.secondary}

    def find(question):
        return next((q for q in box.sent() if q["id"] == question), None)

    def body(q):
        text = (f"<@{q['discord']}> 🍺 O Taverneiro reparou numa coisa, <t:{int(qa.when(q['at']).timestamp())}:f>: "
                f"{q['text']}\n**Foi bug?**")
        if q.get("answer"):
            text += f"\n> {ANSWERS[q['answer']]}. Obrigado, fica anotado!"
        return text

    class Tell(discord.ui.Modal, title="Conta ao Taverneiro"):
        def __init__(self, question):
            super().__init__()
            self.question = question
            self.what = discord.ui.TextInput(label="O que esperavas que acontecesse?", max_length=500, required=False,
                                             style=discord.TextStyle.paragraph, placeholder="Podes deixar em branco.")
            self.add_item(self.what)

        async def on_submit(self, i):
            q = find(self.question)
            if q and self.what.value.strip():
                q["detail"] = self.what.value.strip()
                box.update(q)
            await i.response.send_message("Anotado, obrigado! 🍻", ephemeral=True)

    class Ask(discord.ui.View):
        def __init__(self, question):
            super().__init__(timeout=None)
            for answer, label in ANSWERS.items():
                b = discord.ui.Button(label=label[2:].strip(), emoji=label.split()[0], style=bold[answer],
                                      custom_id=f"qa:{answer}:{question}")
                b.callback = self.pick(question, answer)
                self.add_item(b)

        @staticmethod
        def pick(question, answer):
            async def picked(i):
                q = find(question)
                if not q or str(i.user.id) != q["discord"]:
                    return await i.response.send_message("Esta pergunta é para outro jogador. 🙂", ephemeral=True)
                q.update(answer=answer, answered=dt.datetime.now(qa.UTC).isoformat())
                box.update(q)
                if answer == "bug":
                    await i.response.send_modal(Tell(question))
                    await i.message.edit(content=body(q), view=None)
                else:
                    await i.response.edit_message(content=body(q), view=None)
            return picked

    async def send(q):
        who = account(q["player"])
        if not who or q.get("key") and dt.datetime.now(qa.UTC) - qa.when(q["at"]) > STALE:
            q["skipped"] = "stale" if who else "no Discord"
        else:
            q["discord"] = str(who)
            m = await channel().send(body(q), view=Ask(q["id"]), allowed_mentions=discord.AllowedMentions(
                everyone=False, roles=False, users=[discord.Object(int(who))]))
            q.update(message=str(m.id), url=m.jump_url, sent=dt.datetime.now(qa.UTC).isoformat())
        box.update(q)
        box.done(q)

    async def deliver():
        while True:
            for q in box.waiting():
                try:
                    if find(q["id"]):  # stopped between sending and clearing the queue
                        box.done(q)
                    else:
                        await send(q)
                except Exception as error:  # the next round tries again
                    print("qa question:", repr(error), flush=True)
            await asyncio.sleep(20)

    class Hooks:
        @staticmethod
        def start():
            """Once, inside the loop of the bot: the buttons of before a restart work again."""
            for q in box.sent():
                if q.get("message") and not q.get("answer"):
                    bot.add_view(Ask(q["id"]), message_id=int(q["message"]))
            Hooks.task = asyncio.create_task(deliver())

        @staticmethod
        def reply(msg):
            """Whether this message answers a question of ours; then it is written down and is not a new report."""
            to = str(msg.reference.message_id) if msg.reference else None
            q = next((q for q in box.sent() if to and q.get("message") == to), None)
            if not q:
                return False
            q.setdefault("replies", []).append({"by": msg.author.name, "same": str(msg.author.id) == q["discord"],
                                                "text": msg.content[:1000]})
            box.update(q)
            return True

    return Hooks


# ---------- commands ----------

def look(server, since, until):
    stays = qa.sessions(qa.load(server, since, until))
    return [(who, s) for who, stay in stays for s in suspects(stay)] + comebacks(stays)


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--home", default=HOME)
    sub = p.add_subparsers(dest="do", required=True)
    w = sub.add_parser("watch")
    w.add_argument("--server", default=SERVER)
    w.add_argument("--since")
    w.add_argument("--dry", action="store_true")
    a = sub.add_parser("ask")
    a.add_argument("player")
    a.add_argument("text")
    a.add_argument("--at")
    a.add_argument("--finding", type=int)
    r = sub.add_parser("answers")
    r.add_argument("--since")
    args = p.parse_args()
    now = dt.datetime.now(qa.UTC)
    if args.do == "watch":
        since = qa.when(args.since) if args.since else now - dt.timedelta(hours=6)
        found = look(args.server, since, now)
        if args.dry:
            for who, (t, kind, _, text) in sorted(found, key=lambda f: f[1][0]):
                print(f"{t.astimezone():%d/%m %H:%M} {who} [{kind}] {text}")
            return
        box = Box(args.home)
        for q in choose(found, box.sent() + box.waiting(), now):
            box.add(q)
            print("queued", q["player"], q["key"], flush=True)
    elif args.do == "ask":
        Box(args.home).add(record(args.player, args.text, qa.when(args.at) if args.at else now, now,
                                  finding=args.finding))
        print("queued")
    else:
        box = Box(args.home)
        since = qa.when(args.since) if args.since else now - dt.timedelta(days=7)
        for q in box.waiting() + [q for q in box.sent()
                                  if qa.when(q.get("answered") or q["made"]) >= since or q.get("replies")]:
            state = q.get("answer") or q.get("skipped") or ("no answer yet" if q.get("sent") else "waiting")
            print(f"{q['at'][:16]} {q['player']} [{state}]" + (f" finding {q['finding']}" if q.get("finding") else "")
                  + f": {q['text']}")
            if q.get("detail"):
                print("    expected:", " ".join(q["detail"].split()))
            for reply in q.get("replies", []):
                print(f"    {reply['by']}:", " ".join(reply["text"].split()))


if __name__ == "__main__":
    main()
