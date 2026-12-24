"""python3 -m unittest discover scripts/qa (the ones of the bot need discord.py)"""
import asyncio, datetime as dt, os, sys, tempfile, types, unittest
from unittest import mock

sys.path.insert(0, os.path.dirname(__file__))
import qa_questions as qq

try:
    import discord
except ImportError:
    discord = None

START = dt.datetime(2026, 12, 23, 20, 0, tzinfo=dt.timezone.utc)
LATER = START + dt.timedelta(minutes=30)


def ev(seconds, kind, **rest):
    return {"t": START + dt.timedelta(seconds=seconds), "p": "bruna", "k": kind, **rest}


def kinds(stay):
    return [kind for _, kind, _, _ in qq.suspects(stay)]


class Suspects(unittest.TestCase):
    def test_same_refusal_three_times(self):
        no = [ev(i, "told", via="chat", text="[Civs] Esta região esta protegida") for i in range(3)]
        self.assertEqual(["refused"], kinds(no))
        self.assertEqual([], kinds(no[:2]))

    def test_expected_refusals_call_nobody(self):
        for text in ("Senha errada, não podes entrar", "[Civs] Você não pode fazer isso em combate"):
            self.assertEqual([], kinds([ev(i, "told", via="chat", text=text) for i in range(4)]))

    def test_button_without_answer(self):
        clicks = [ev(i, "click", title="Lojas", item="Loja de Jade") for i in range(4)]
        self.assertEqual(["button"], kinds(clicks + [ev(9, "menu-close", why="PLAYER")]))
        answered = [e for c in clicks for e in (c, dict(c, k="told", via="notice", text="Moedas 100/500"))]
        self.assertEqual([], kinds(answered))
        redrawn = [e for c in clicks for e in (dict(c, k="menu"), c)]
        self.assertEqual([], kinds(redrawn))

    def test_turning_pages_is_no_bug(self):
        self.assertEqual([], kinds([ev(i, "click", title="Lojas", item="Próxima página") for i in range(6)]))

    def test_suffocation_but_not_after_a_command_teleport(self):
        stuck = ev(60, "minute", did={"hurt:suffocation": 20})
        self.assertEqual(["stuck"], kinds([stuck]))
        self.assertEqual([], kinds([ev(30, "teleport", why="COMMAND"), stuck]))

    def test_quick_returns_but_not_from_a_restart(self):
        stays = [("bruna", [ev(i * 100, "join"), ev(i * 100 + 60, "quit", why="Disconnected")]) for i in range(4)]
        self.assertEqual(["bruna"], [who for who, _ in qq.comebacks(stays)])
        for _, stay in stays:
            stay.insert(1, {"t": stay[0]["t"], "k": "server-stop"})
        self.assertEqual([], qq.comebacks(stays))

    def test_text_goes_out_without_ip_colours_or_code_marks(self):
        self.assertEqual("falhou em [ip] 'x'", qq.clean("§cfalhou  em 10.1.2.3 `x`"))


class Choose(unittest.TestCase):
    def found(self, *keys, who="bruna"):
        return [(who, (START, "refused", key, "texto")) for key in keys]

    def test_two_a_day_and_never_the_same_twice(self):
        first = qq.choose(self.found("a", "a", "b", "c"), [], LATER)
        self.assertEqual(["refused:a", "refused:b"], [q["key"] for q in first])
        self.assertEqual([], qq.choose(self.found("a", "d"), first, LATER))
        self.assertEqual(1, len(qq.choose(self.found("a", who="ana"), first, LATER)))

    def test_neither_too_fresh_nor_too_old(self):
        self.assertEqual([], qq.choose(self.found("a"), [], START + dt.timedelta(minutes=1)))
        self.assertEqual([], qq.choose(self.found("a"), [], START + dt.timedelta(hours=13)))


@unittest.skipUnless(discord, "discord.py is not installed")
class Bot(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.box = qq.Box(tempfile.mkdtemp())
        self.sent = mock.AsyncMock(return_value=types.SimpleNamespace(id=77, jump_url="https://discord/77"))
        self.bot = mock.Mock()
        self.accounts = {"bruna": "5"}
        self.hooks = qq.attach(self.bot, discord, lambda: types.SimpleNamespace(send=self.sent), self.accounts.get,
                               self.box)

    async def deliver(self, player="bruna"):
        now = dt.datetime.now(dt.timezone.utc)
        self.box.add(qq.record(player, "algo.", now, now, key="k", finding=3))
        self.hooks.start()
        await asyncio.sleep(0.05)
        self.hooks.task.cancel()
        return self.box.sent()[-1]

    def click(self, user):
        return types.SimpleNamespace(user=types.SimpleNamespace(id=user), response=mock.AsyncMock(),
                                     message=mock.AsyncMock())

    async def press(self, label, user):
        i = self.click(user)
        view = self.sent.call_args.kwargs["view"]
        await next(b for b in view.children if b.label == label).callback(i)
        return i

    async def test_tags_only_the_player(self):
        await self.deliver()
        self.assertIn("<@5>", self.sent.call_args.args[0])
        mentions = self.sent.call_args.kwargs["allowed_mentions"].to_dict()
        self.assertEqual(([], [5]), (mentions["parse"], mentions["users"]))
        self.assertEqual([], self.box.waiting())

    async def test_only_the_player_answers(self):
        await self.deliver()
        await self.press("Foi bug", 6)
        self.assertNotIn("answer", self.box.sent()[0])
        i = await self.press("Foi bug", 5)
        self.assertEqual("bug", self.box.sent()[0]["answer"])
        modal = i.response.send_modal.call_args.args[0]
        modal.what._value = "abrir a loja"
        await modal.on_submit(self.click(5))
        self.assertEqual("abrir a loja", self.box.sent()[0]["detail"])

    async def test_no_account_no_message(self):
        q = await self.deliver("ana")
        self.assertEqual("no Discord", q["skipped"])
        self.sent.assert_not_called()

    async def test_reply_is_an_answer_and_not_a_report(self):
        await self.deliver()
        msg = types.SimpleNamespace(reference=types.SimpleNamespace(message_id=77), content="sim, foi",
                                    author=types.SimpleNamespace(id=5, name="bru"))
        self.assertTrue(self.hooks.reply(msg))
        self.assertEqual("sim, foi", self.box.sent()[0]["replies"][0]["text"])
        msg.reference = None
        self.assertFalse(self.hooks.reply(msg))

    async def test_buttons_live_through_a_restart(self):
        await self.deliver()
        self.hooks.start()
        self.hooks.task.cancel()
        self.assertEqual(77, self.bot.add_view.call_args.kwargs["message_id"])


if __name__ == "__main__":
    unittest.main()
