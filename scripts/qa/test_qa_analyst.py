"""python3 -m unittest discover scripts/qa"""
import datetime as dt, gzip, json, os, sys, tempfile, unittest

sys.path.insert(0, os.path.dirname(__file__))
import qa_analyst as qa

START = dt.datetime(2026, 12, 23, 20, 0, tzinfo=dt.timezone.utc)


def ev(seconds, kind, **rest):
    return {"t": START + dt.timedelta(seconds=seconds), "p": "bruna", "k": kind, **rest}


def texts(stay, following=None):
    return [text for _, text in qa.signs(stay, following)]


class Signs(unittest.TestCase):
    def test_same_command_again_and_again(self):
        stay = [ev(i, "cmd", text="/cv toggleann", log=True) for i in range(4)]
        self.assertEqual(["insistiu 4x em `/cv toggleann`"], texts(stay))

    def test_silent_command_only_when_answers_are_recorded(self):
        self.assertEqual([], texts([ev(0, "cmd", text="/obra", log=True)]))
        self.assertEqual(["nenhuma resposta visível a `/obra`"], texts([ev(0, "cmd", text="/obra")]))
        self.assertEqual([], texts([ev(0, "cmd", text="/obra"), ev(1, "menu", title="Obras")]))

    def test_refusal_names_what_caused_it(self):
        stay = [ev(0, "click", item="Forja", title="Obras"),
                ev(1, "told", via="chat", text="Você não tem moedas para isso")]
        self.assertIn('depois de clicar em "Forja"', texts(stay)[0])

    def test_good_news_is_not_a_refusal_but_a_building_that_stayed_is(self):
        said = ["Não tens novos e-mails.", "[RPG] ✦ Perk desbloqueado: Cidadela",
                "Ficaram onde estavam: Moinho (já há algo construído no lugar novo)."]
        found = texts([ev(n, "told", via="chat", text=t) for n, t in enumerate(said)])
        self.assertEqual(1, sum("recusa" in t for t in found))
        self.assertTrue(any("Moinho" in t for t in found))

    def test_menu_closed_without_a_click(self):
        opened = ev(0, "menu", title="Vila")
        self.assertEqual(1, len(texts([opened, ev(4, "menu-close", why="PLAYER")])))
        self.assertEqual([], texts([opened, ev(2, "click", item="x", title="Vila"), ev(4, "menu-close", why="PLAYER")]))
        self.assertEqual([], texts([opened, ev(4, "menu-close", why="OPEN_NEW")]))

    def test_quick_return(self):
        stay = [ev(0, "join"), ev(100, "quit", why="DISCONNECTED")]
        self.assertEqual(["saiu e voltou em 8 s"], texts(stay, [ev(108, "join")]))
        self.assertEqual([], texts(stay, [ev(400, "join")]))


class Reading(unittest.TestCase):
    def test_time_with_any_number_of_digits(self):
        for digits in ("", ".5", ".123", ".123456", ".123456789"):
            self.assertEqual(START, qa.when(f"2026-12-23T20:00:00{digits}Z").replace(microsecond=0))

    def test_log_hides_passwords_and_addresses(self):
        self.assertEqual("/login [oculto]", qa.log_event("INFO", "bruna issued server command: /login abc")["text"])
        self.assertEqual("/msg [oculto]", qa.log_event("INFO", "bruna issued server command: /msg dan oi")["text"])
        self.assertEqual("/essentials:r [oculto]", qa.log_event("INFO", "bruna issued server command: /essentials:r oi")["text"])
        self.assertEqual("/pegar pedra", qa.log_event("INFO", "bruna issued server command: /pegar pedra")["text"])
        joined = qa.log_event("INFO", "bruna[/10.0.0.1:5] logged in with entity id 3 at ([minecraft:overworld]1.5, 64.0, -2.5)")
        self.assertEqual({"p": "bruna", "k": "join", "at": "1 64 -2"}, joined)

    def test_log_and_journal_become_one_story(self):
        with tempfile.TemporaryDirectory() as server:
            os.makedirs(server + "/logs")
            os.makedirs(server + "/plugins/RPGServer/qa")
            local = START.astimezone()
            with gzip.open(f"{server}/logs/{local:%Y-%m-%d}-1.log.gz", "wt") as f:
                f.write(f"[{local:%H:%M:%S}] [Server thread/INFO]: bruna issued server command: /obra\n")
                late = local + dt.timedelta(seconds=30)
                f.write(f"[{late:%H:%M:%S}] [Server thread/INFO]: bruna issued server command: /spec\n")
                f.write(f"[{late:%H:%M:%S}] [Server thread/ERROR]: Broke 12\n")
            with open(f"{server}/plugins/RPGServer/qa/2026-12-23.jsonl", "w") as f:
                f.write(json.dumps({"t": "2026-12-23T20:00:20.123456789Z", "p": "bruna", "k": "cmd", "text": "/spec"}) + "\n{\"t\":")
            events = qa.load(server, START, START + dt.timedelta(hours=1))
            self.assertEqual(["/obra", "/spec", "Broke 12"], [e["text"] for e in events])
            self.assertIn("erro no log 1x: Broke #", qa.report(events))

    def test_sessions_split_on_leave_and_restart(self):
        events = [ev(0, "join"), ev(5, "quit", why="x"), ev(9, "join"),
                  {"t": START + dt.timedelta(seconds=20), "k": "server-stop"}, ev(21, "quit", why="Server closed")]
        stays = qa.sessions(events)
        self.assertEqual([2, 3], [len(s) for _, s in stays])


if __name__ == "__main__":
    unittest.main()
