package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.obra.FriendBook.Bond;
import dev.daniel730.rpgserver.obra.FriendTales.Taste;
import dev.daniel730.rpgserver.obra.ObraMenu.Holder;
import dev.daniel730.rpgserver.obra.ObraPeople.Person;
import dev.daniel730.rpgserver.tracker.WaypointTrackerService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPortalEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.time.temporal.IsoFields;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static dev.daniel730.rpgserver.obra.ObraMenu.button;
import static dev.daniel730.rpgserver.obra.ObraMenu.item;
import static dev.daniel730.rpgserver.obra.ObraMenu.text;

/** Friendship with the towns' people: talks, presents, hearts and who walks along with a player. */
public final class FriendService implements Listener, TabExecutor {

    private static final int SIZE = 27;
    /** What these people do works anywhere, so they still do it while they walk with somebody. */
    private static final Set<String> PORTABLE = Set.of("ferreiro", "vendedor", "cozinheiro", "ajudante");
    private static final int LONGEST = 3; // times the usual minutes, when their own walk is still on

    /** Somebody of a town who left with a player. */
    private static final class Outing {
        private final Person person;
        private final FriendCompanion with;
        private TextDisplay note;
        private int walked;
        private int found;
        private boolean tired;

        private Outing(Person person, FriendCompanion with) {
            this.person = person;
            this.with = with;
        }
    }

    private final RpgServerPlugin plugin;
    private final ObraService service;
    private final ObraWatch watch;
    private final FriendTrips trips;
    private final NamespacedKey key;
    private final Map<UUID, FriendBook> books = new HashMap<>();
    private final Map<UUID, Outing> outings = new HashMap<>();
    private final Set<String> hinted = new HashSet<>();
    private FriendTales tales;
    private BukkitTask task;
    private long now;

    FriendService(RpgServerPlugin plugin, ObraService service, ObraWatch watch) {
        this.plugin = plugin;
        this.service = service;
        this.watch = watch;
        this.key = new NamespacedKey(plugin, "amizade");
        this.trips = new FriendTrips(plugin, service, this, watch);
    }

    void start() {
        stop();
        try {
            tales = new FriendTales(new File(plugin.getDataFolder(), "amizade.yml"));
        } catch (IOException | InvalidConfigurationException | IllegalArgumentException e) {
            plugin.getLogger().warning("amizade.yml ilegível, a amizade fica desligada: " + e.getMessage());
            tales = null;
            return;
        }
        if (tales.enabled()) {
            task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 150L, FriendCompanion.STEP);
        }
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        List.copyOf(outings.keySet()).forEach(id -> end(id, false));
        trips.stop();
    }

    private boolean on() {
        return task != null;
    }

    FriendTales tales() {
        return tales;
    }

    // ---- the book of each player --------------------------------------------

    FriendBook book(Player player) {
        return books.computeIfAbsent(player.getUniqueId(), id -> FriendBook.read(player.getPersistentDataContainer()
                .getOrDefault(key, PersistentDataType.LIST.strings(), List.of())));
    }

    void save(Player player) {
        player.getPersistentDataContainer().set(key, PersistentDataType.LIST.strings(), book(player).write());
    }

    static String today() {
        return LocalDate.now().toString();
    }

    private static String week() {
        LocalDate day = LocalDate.now();
        return day.get(IsoFields.WEEK_BASED_YEAR) + "-W" + day.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR);
    }

    /** The guards look all the same and are many, so nobody can tell them apart. */
    static boolean befriends(Person person) {
        return !person.role().equals(ObraWalls.GUARD);
    }

    /** Adds friendship, tells about a new heart and saves. */
    void gain(Player player, Person person, int points) {
        boolean heart = book(player).bond(person.name()).add(points);
        save(player);
        if (!heart) {
            return;
        }
        int hearts = book(player).hearts(person.name());
        player.sendMessage("§d❤ Sua amizade com §f" + person.name() + "§d chegou a §f" + hearts + "§d "
                + (hearts == 1 ? "coração" : "corações") + "." + unlocked(person, hearts));
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.6f);
        LivingEntity body = body(player, person);
        if (body != null) {
            body.getWorld().spawnParticle(Particle.HEART, body.getEyeLocation().add(0, 0.4, 0), 6, 0.4, 0.3, 0.4);
        }
    }

    private String unlocked(Person person, int hearts) {
        if (hearts == tales.number("coracoes/seguir") && travels(person)) {
            return " §7Agora aceita andar com você.";
        }
        if (hearts == tales.number("coracoes/lembranca")) {
            return " §7Agora guarda um mimo para você toda semana.";
        }
        return hearts == tales.number("coracoes/melhor") ? " §7Vocês são melhores amigos!" : "";
    }

    private LivingEntity body(Player player, Person person) {
        Outing outing = outings.get(player.getUniqueId());
        return outing != null && outing.person.tag().equals(person.tag()) ? outing.with.body()
                : service.people().body(person.tag());
    }

    private static boolean travels(Person person) {
        return ObraPeople.travels(person);
    }

    // ---- words --------------------------------------------------------------

    /** {j} and {adora}, and what else the line may need. */
    private Map<String, Component> words(Player player, Person person, Map<String, Component> more) {
        Map<String, Component> out = new HashMap<>(more);
        out.put("j", Component.text(player.getName()));
        List<String> loves = tales.loves(person.name());
        out.put("adora", loves.isEmpty() ? Component.text("um presente") : ObraItems.name(pick(loves)));
        return out;
    }

    /** Over the head of this person, and in the chat of the player they talk to. */
    Component say(Player player, Person person, String line, Map<String, Component> more) {
        Component words = FriendTales.fill(line, words(player, person, more));
        player.sendMessage(Component.text(person.name() + ": ", NamedTextColor.GOLD)
                .append(words.colorIfAbsent(NamedTextColor.WHITE)));
        Outing outing = outings.values().stream().filter(o -> o.person.tag().equals(person.tag())).findFirst()
                .orElse(null);
        if (outing != null) {
            outing.with.say(words, 90);
        } else {
            watch.life().speak(person.tag(), words, 90);
        }
        return words;
    }

    private static <T> T pick(List<T> list) {
        return list.get(ThreadLocalRandom.current().nextInt(list.size()));
    }

    static String hearts(int hearts) {
        return "§c" + "❤".repeat(hearts) + "§8" + "❤".repeat(FriendBook.MOST_HEARTS - hearts);
    }

    // ---- talking ------------------------------------------------------------

    /**
     * A player clicked on somebody. True when it was for the friendship: they crouched, or an adventure ends here.
     */
    boolean click(Player player, Person person) {
        if (!on() || !befriends(person)) {
            return false;
        }
        if (trips.meets(player, person)) {
            return true;
        }
        if (player.isSneaking()) {
            open(player, person);
            return true;
        }
        if (hinted.add(player.getUniqueId() + person.name())) {
            plugin.getHudMessageService().show(player, Component.text("§7Agache e clique em §f" + person.name()
                    + "§7 para conversar"));
        }
        return false;
    }

    /** The button that leads from a person's shop to the person. */
    void door(Player player, Person person, Holder holder, int slot) {
        if (on() && befriends(person)) {
            button(holder, slot, item(Material.POPPY, "§dConversar com " + person.name(), List.of(
                    hearts(book(player).hearts(person.name())), "§7Presentes, passeios e aventuras.",
                    "§8Ou agache e clique na pessoa")), shift -> open(player, person));
        }
    }

    private void open(Player player, Person person) {
        FriendBook book = book(player);
        Bond bond = book.bond(person.name());
        boolean first = !bond.talked.equals(today());
        Component line = say(player, person, pick(tales.talk(person.name(), bond.hearts())), Map.of());
        if (first) {
            bond.talked = today();
            gain(player, person, tales.number("pontos/conversa"));
            treat(player, person, bond);
        }
        show(player, person, line);
    }

    /** What they saved for a good friend: something every week, and their own thing once, for the best one. */
    private void treat(Player player, Person person, Bond bond) {
        if (bond.hearts() >= tales.number("coracoes/melhor") && !bond.keepsake) {
            bond.keepsake = true;
            save(player);
            say(player, person, tales.best(), Map.of());
            ObraItems.give(player, keepsake(player, person));
        } else if (bond.hearts() >= tales.number("coracoes/lembranca") && !bond.treated.equals(week())) {
            bond.treated = week();
            save(player);
            List<String> treats = tales.strings("mimos/" + person.role());
            grant(player, treats.isEmpty() ? tales.strings("mimos/todos") : treats);
            player.sendMessage("§d❤ §f" + person.name() + "§7 guardou um mimo desta semana para você.");
        }
    }

    private static ItemStack keepsake(Player player, Person person) {
        String hand = person.outfit() == null ? "" : person.outfit().hand();
        ItemStack thing = hand.isEmpty() || hand.startsWith("#") ? null : ObraItems.stack(hand + ":1");
        ItemStack out = thing == null ? new ItemStack(Material.POPPY) : thing;
        out.editMeta(m -> {
            m.displayName(text("§dLembrança de " + person.name()));
            m.lore(List.of(text("§7Para " + player.getName() + ", de quem nunca"), text("§7vai esquecer da nossa amizade.")));
            m.setEnchantmentGlintOverride(true);
        });
        return out;
    }

    void grant(Player player, List<String> things) {
        for (String thing : things) {
            ItemStack stack = ObraItems.stack(thing);
            if (stack != null) {
                ObraItems.give(player, stack);
            }
        }
        player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.8f, 1.1f);
    }

    private void show(Player player, Person person, Component line) {
        Bond bond = book(player).bond(person.name());
        Holder holder = ObraMenu.create(person.name() + " • Amizade", SIZE);
        ItemStack face = service.people().head(person);
        face.editMeta(m -> {
            m.displayName(text("§6" + person.name()));
            m.lore(List.of(text(hearts(bond.hearts())), text("§7" + (bond.hearts() == FriendBook.MOST_HEARTS
                            ? "Melhores amigos" : bond.points % FriendBook.PER_HEART + "/" + FriendBook.PER_HEART
                            + " para o próximo coração")),
                    line.decoration(TextDecoration.ITALIC, true).color(NamedTextColor.WHITE)));
        });
        holder.getInventory().setItem(4, face);
        boolean gave = bond.gifted.equals(today());
        ItemStack gift = item(gave ? Material.LIME_DYE : Material.CHEST_MINECART, gave ? "§aPresente de hoje entregue"
                : "§eDar um presente", List.of());
        gift.editMeta(m -> m.lore(tastes(person, bond, gave)));
        button(holder, 10, gift, shift -> {
            if (!bond.gifted.equals(today())) {
                offerGift(player, person);
            }
        });
        trips.button(player, person, holder, 12);
        followButton(player, person, holder, bond);
        boolean here = outings.values().stream().noneMatch(o -> o.person.tag().equals(person.tag()));
        if (here || PORTABLE.contains(person.role())) {
            button(holder, 16, item(Material.BELL, "§e" + person.job(), List.of("§7O que " + person.name()
                    + " faz pela vila.")), shift -> {
                        player.closeInventory();
                        service.serve(player, person);
                    });
        }
        player.openInventory(holder.getInventory());
    }

    private List<Component> tastes(Person person, Bond bond, boolean gave) {
        List<Component> out = new ArrayList<>();
        out.add(text(gave ? "§7Amanhã você pode dar outro." : "§7Um por dia. Escolha algo da sua mochila."));
        if (bond.hearts() == 0) {
            out.add(text("§8Com 1 coração você descobre o que adora."));
            return out;
        }
        Component loves = text("§7Adora: ");
        for (String one : tales.loves(person.name())) {
            loves = loves.append(ObraItems.name(one).color(NamedTextColor.LIGHT_PURPLE)).append(text("§7. "));
        }
        out.add(loves);
        return out;
    }

    // ---- presents -----------------------------------------------------------

    private void offerGift(Player player, Person person) {
        Holder holder = ObraMenu.create("Presente para " + person.name(), 9);
        holder.getInventory().setItem(4, item(Material.CHEST_MINECART, "§eClique em algo da sua mochila",
                List.of("§7Entrega uma unidade.", "§8Itens com nome ou encanto não contam.")));
        for (int slot = 9; slot < 9 + 36; slot++) {
            int raw = slot;
            holder.actions.put(slot, shift -> {
                ItemStack stack = player.getOpenInventory().getItem(raw);
                if (stack == null || stack.isEmpty()) {
                    return;
                }
                if (stack.hasItemMeta()) {
                    player.sendMessage("§eIsso é especial demais para dar. Escolha algo simples.");
                    return;
                }
                Material gift = stack.getType();
                stack.setAmount(stack.getAmount() - 1);
                player.closeInventory();
                give(player, person, gift);
            });
        }
        player.openInventory(holder.getInventory());
    }

    private void give(Player player, Person person, Material gift) {
        Bond bond = book(player).bond(person.name());
        bond.gifted = today();
        Taste taste = tales.taste(person.name(), gift);
        String how = FriendTales.key(taste);
        say(player, person, pick(tales.strings("todos/presente/" + how)),
                Map.of("coisa", Component.translatable(gift.translationKey())));
        LivingEntity body = body(player, person);
        if (body != null) {
            body.getWorld().spawnParticle(taste == Taste.DETESTA ? Particle.ANGRY_VILLAGER
                            : taste == Taste.ADORA ? Particle.HEART : Particle.HAPPY_VILLAGER,
                    body.getEyeLocation().add(0, 0.4, 0), 5, 0.3, 0.2, 0.3);
            body.swingMainHand();
        }
        player.playSound(player.getLocation(), taste == Taste.DETESTA ? Sound.ENTITY_VILLAGER_NO
                : Sound.ENTITY_VILLAGER_YES, 0.8f, 1f);
        gain(player, person, tales.number("pontos/" + how));
    }

    // ---- walking together ---------------------------------------------------

    private void followButton(Player player, Person person, Holder holder, Bond bond) {
        if (!travels(person)) {
            return;
        }
        Outing outing = outings.get(player.getUniqueId());
        if (outing != null && outing.person.tag().equals(person.tag())) {
            button(holder, 14, item(Material.OAK_DOOR, "§ePode ir para casa", List.of("§7Volta já para o posto.")),
                    shift -> {
                        player.closeInventory();
                        end(player.getUniqueId(), true);
                    });
            return;
        }
        int needed = tales.number("coracoes/seguir");
        if (bond.hearts() < needed && !trips.walksWith(player, person)) {
            holder.getInventory().setItem(14, item(Material.LEATHER_BOOTS, "§8Vem comigo",
                    List.of("§7Precisa de " + needed + " corações.")));
            return;
        }
        boolean fights = watch.life().temper(person) == LifePlan.Temper.FIGHT;
        button(holder, 14, item(Material.LEATHER_BOOTS, "§aVem comigo", List.of(
                "§7Segue você por " + tales.number("companhia/minutos") + " minutos, em qualquer lugar.",
                fights ? "§7Luta ao seu lado." : "§7Não luta, mas acha coisas pelo caminho.",
                "§7A amizade cresce enquanto andam juntos.")), shift -> {
                    player.closeInventory();
                    follow(player, person);
                });
    }

    /** True when this person is walking with this player. */
    boolean with(Player player, String name) {
        Outing outing = outings.get(player.getUniqueId());
        return outing != null && outing.person.name().equals(name) && outing.with.valid();
    }

    /** Leaves the post to walk with the player; tells the player when it cannot be. */
    boolean follow(Player player, Person person) {
        String no = null;
        if (service.party() != null) {
            no = "Agora não, a festa está boa demais!";
        } else if (outings.values().stream().anyMatch(o -> o.person.tag().equals(person.tag()))) {
            no = "Já estou andando com outra pessoa.";
        }
        LivingEntity body = service.people().body(person.tag());
        Location from = body != null ? body.getLocation() : FriendCompanion.beside(player.getLocation());
        if (no == null && (from == null || !from.getWorld().equals(player.getWorld()))) {
            no = "Me espere na vila, eu já vou.";
        }
        if (no != null) {
            say(player, person, no, Map.of());
            return false;
        }
        end(player.getUniqueId(), true);
        double strength = watch.life().temper(person) != LifePlan.Temper.FIGHT ? 0
                : Math.min(watch.life().blow(person), tales.number("companhia/golpe")
                + book(player).hearts(person.name()) * 0.5);
        service.people().away(person.tag(), true);
        service.ensureNpcs();
        if (!FriendCompanion.stands(from.getBlock())) {
            Location beside = FriendCompanion.beside(player.getLocation());
            from = beside == null ? from : beside; // out of bed, or from behind a counter
        }
        outings.put(player.getUniqueId(), new Outing(person, new FriendCompanion(watch, player,
                service.people().traveller(person, from), strength)));
        say(player, person, pick(tales.strings("todos/segue")), Map.of());
        return true;
    }

    /** Back at the post. {@code told} says goodbye. */
    private void end(UUID id, boolean told) {
        Outing outing = outings.get(id);
        if (outing == null) {
            return;
        }
        if (told) {
            say(outing.with.player(), outing.person, pick(tales.strings("todos/tchau")), Map.of());
        }
        outings.remove(id);
        outing.with.remove();
        if (outing.note != null) {
            outing.note.remove();
        }
        service.people().away(outing.person.tag(), false);
        if (on() && service.world() != null) {
            service.ensureNpcs();
        }
    }

    private void tick() {
        now += FriendCompanion.STEP;
        for (UUID id : List.copyOf(outings.keySet())) {
            Outing outing = outings.get(id);
            if (!outing.with.valid() || service.party() != null) {
                end(id, service.party() != null);
                continue;
            }
            outing.with.tick();
            if (now % 20 == 0) {
                second(outing);
            }
        }
        trips.tick(now);
    }

    private void second(Outing outing) {
        Location post = outing.person.at();
        if ((outing.note == null || !outing.note.isValid())
                && post.getWorld().isChunkLoaded(post.getBlockX() >> 4, post.getBlockZ() >> 4)) {
            outing.note = FriendCompanion.bubble(post.clone().add(0, 1.6, 0), Component.text(outing.person.name()
                    + " saiu com " + outing.with.player().getName() + "."));
        }
        if (now % 1200 == 0) {
            minute(outing);
        }
    }

    private void minute(Outing outing) {
        Player player = outing.with.player();
        Person person = outing.person;
        int most = tales.number("companhia/minutos");
        long gone = outing.with.minutes();
        if (gone >= most * (trips.walksWith(player, person) ? LONGEST : 1)) {
            end(player.getUniqueId(), true);
            return;
        }
        if (gone >= most - 3 && !outing.tired) {
            outing.tired = true;
            say(player, person, pick(tales.strings("todos/cansa")), Map.of());
        }
        if (player.getIdleDuration().toMinutes() >= 2) {
            return; // nobody makes friends by standing around
        }
        if (book(player).bond(person.name()).walk(today(), tales.number("pontos/passeio-maximo"))) {
            gain(player, person, 1);
        }
        if (!outing.with.fights() && ++outing.walked % Math.max(1, tales.number("companhia/achado")) == 0
                && outing.found < tales.number("companhia/achados-maximo")) {
            outing.found++;
            say(player, person, pick(tales.strings("todos/acha")), Map.of());
            grant(player, List.of(pick(tales.strings("achados"))));
        }
    }

    // ---- events -------------------------------------------------------------

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onClick(PlayerInteractEntityEvent event) {
        for (Outing outing : outings.values()) {
            if (outing.with.is(event.getRightClicked())) {
                event.setCancelled(true);
                if (event.getHand() == EquipmentSlot.HAND && !trips.meets(event.getPlayer(), outing.person)) {
                    open(event.getPlayer(), outing.person);
                }
                return;
            }
        }
        if (trips.owns(event.getRightClicked())) {
            event.setCancelled(true);
        }
    }

    private boolean ours(Entity entity) {
        return outings.values().stream().anyMatch(o -> o.with.is(entity)) || trips.owns(entity);
    }

    /** Monsters look for the players, not for who walks with them. */
    @EventHandler(ignoreCancelled = true)
    public void onTarget(EntityTargetEvent event) {
        if (event.getTarget() != null && ours(event.getTarget())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPortal(EntityPortalEvent event) {
        if (ours(event.getEntity())) {
            event.setCancelled(true); // they follow the player to the other side
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        end(id, false);
        trips.quit(event.getPlayer());
        books.remove(id);
        hinted.removeIf(h -> h.startsWith(id.toString()));
    }

    // ---- /amigos ------------------------------------------------------------

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("recarregar") && sender.hasPermission("rpg.admin")) {
            start();
            sender.sendMessage(on() ? "§aamizade.yml recarregado." : "§camizade.yml desligado ou com erro; veja o log.");
        } else if (!(sender instanceof Player player)) {
            sender.sendMessage("Só para jogadores.");
        } else if (!on()) {
            player.sendMessage("§eA amizade com os moradores está desligada.");
        } else {
            list(player);
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        return args.length == 1 && sender.hasPermission("rpg.admin") ? List.of("recarregar") : List.of();
    }

    /** Somebody with this name, first in this town. Null when they do not live anywhere now. */
    Person find(String name, String town) {
        Collection<Person> all = service.people().all();
        return all.stream().filter(p -> p.name().equals(name) && p.town().equals(town)).findFirst().orElseGet(() ->
                all.stream().filter(p -> p.name().equals(name)).findFirst().orElse(null));
    }

    private void list(Player player) {
        FriendBook book = book(player);
        Holder holder = ObraMenu.create("Amigos", 54);
        trips.current(player, holder, 4);
        List<String> names = book.bonds.keySet().stream()
                .sorted((a, b) -> book.bonds.get(b).points - book.bonds.get(a).points).limit(45).toList();
        if (names.isEmpty()) {
            holder.getInventory().setItem(22, item(Material.POPPY, "§dNenhum amigo ainda", List.of(
                    "§7Agache e clique em quem mora", "§7ou trabalha na vila para conversar.")));
        }
        int slot = 9;
        for (String name : names) {
            Person person = find(name, "");
            Bond bond = book.bonds.get(name);
            List<String> lore = new ArrayList<>(List.of(hearts(bond.hearts())));
            if (person == null) {
                holder.getInventory().setItem(slot++, item(Material.SKELETON_SKULL, "§7" + name,
                        List.of(hearts(bond.hearts()), "§8Não mora em nenhuma vila agora.")));
                continue;
            }
            lore.add("§7" + person.job() + " em " + person.town());
            lore.add((bond.talked.equals(today()) ? "§a✔" : "§8○") + " §7conversa  "
                    + (bond.gifted.equals(today()) ? "§a✔" : "§8○") + " §7presente  "
                    + (bond.helped.equals(today()) ? "§a✔" : "§8○") + " §7aventura");
            lore.add("§8Clique para uma trilha até lá");
            ItemStack face = service.people().head(person);
            face.editMeta(m -> {
                m.displayName(text("§6" + name));
                m.lore(lore.stream().map(ObraMenu::text).toList());
            });
            button(holder, slot++, face, shift -> {
                player.closeInventory();
                player.performCommand(WaypointTrackerService.trackCommand(name, person.at()));
            });
        }
        player.openInventory(holder.getInventory());
    }
}
