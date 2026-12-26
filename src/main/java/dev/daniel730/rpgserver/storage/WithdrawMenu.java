package dev.daniel730.rpgserver.storage;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook.StorageTown;
import dev.daniel730.rpgserver.storage.ItemSearch.Entry;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Chest;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * /pegar: takes things from the chests of the town the player is in, without walking to them. The same chests that
 * the crafting tables use, so never more than the player could take by hand.
 */
public final class WithdrawMenu implements Listener, TabExecutor {

    private static final int PER_PAGE = 45;
    private static final int BACK = 45;
    private static final int FILTER = 49;
    private static final int NEXT = 53;
    private static final int SUGGESTIONS_MILLIS = 10_000;

    private final RpgServerPlugin plugin;
    private final VillageStorageService storage;
    private final Map<UUID, Suggestions> suggestions = new HashMap<>();

    /** Looking in every chest for each letter typed would be too much. */
    private record Suggestions(long until, List<Entry> entries) { }

    private static final class Holder implements InventoryHolder {
        private Inventory inventory;
        /** What was typed, or empty. */
        private String typed;
        private StorageCategory category;
        private int page;
        private List<ItemStack> shown = List.of();

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    public WithdrawMenu(RpgServerPlugin plugin, VillageStorageService storage) {
        this.plugin = plugin;
        this.storage = storage;
    }

    // ---- /pegar ---------------------------------------------------------------

    /** What was asked for. {@code amount}: 0 when not said. */
    record Request(String item, int amount) {

        static Request of(String[] args) {
            List<String> words = new ArrayList<>(List.of(args));
            int amount = 0;
            if (words.size() > 1) {
                int at = isAmount(words.getLast()) ? words.size() - 1 : isAmount(words.getFirst()) ? 0 : -1;
                if (at >= 0) {
                    String said = words.remove(at);
                    amount = said.equalsIgnoreCase("tudo") ? Integer.MAX_VALUE : Integer.parseInt(said);
                }
            }
            return new Request(String.join(" ", words), amount);
        }

        private static boolean isAmount(String word) {
            return word.matches("\\d{1,6}") || word.equalsIgnoreCase("tudo");
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Só dentro do jogo.");
            return true;
        }
        StorageTown town = storage.townOf(player);
        if (town == null) {
            return true;
        }
        storage.withWarehouses(town, () -> {
            if (canTake(player)) {
                answer(player, town, Request.of(args));
            }
        });
        return true;
    }

    private void answer(Player player, StorageTown town, Request request) {
        if (chests(player, town).isEmpty()) {
            player.sendMessage("§cNenhum armazém desta vila abre para você. §7Só dá para pegar dos baús do armazém e "
                    + "dos que têm uma placa como §fMadeira§7.");
            return;
        }
        Map<ItemStack, Integer> stock = stock(player, town);
        StorageCategory category = StorageCategory.fromSign(request.item());
        if (request.item().isEmpty() || category != null) {
            open(player, "", category);
            return;
        }
        List<ItemStack> kinds = matching(request.item(), stock);
        if (kinds.isEmpty()) {
            player.sendMessage("§cNão achei \"" + request.item().replace('§', ' ') + "\" no armazém da vila. "
                    + "§7Use §f/pegar§7 para ver tudo o que há.");
        } else if (kinds.size() > 1) {
            open(player, request.item(), null);
        } else {
            ItemStack kind = kinds.getFirst();
            take(player, town, kind, request.amount() == 0 ? kind.getMaxStackSize() : request.amount());
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!(sender instanceof Player player)) {
            return List.of();
        }
        if (args.length != 1) {
            return args.length == 2 ? List.of("1", "16", "64", "tudo").stream()
                    .filter(o -> o.startsWith(args[1])).toList() : List.of();
        }
        Suggestions known = suggestions.get(player.getUniqueId());
        if (known == null || known.until() < System.currentTimeMillis()) {
            StorageTown town = plugin.getCivsHook().storageTown(
                    plugin.getCivsHook().townNameAt(player.getLocation()));
            known = new Suggestions(System.currentTimeMillis() + SUGGESTIONS_MILLIS,
                    town == null ? List.of() : entries(sorted(stock(player, town))));
            suggestions.put(player.getUniqueId(), known);
        }
        return ItemSearch.suggest(args[0], known.entries(), 40);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        suggestions.remove(event.getPlayer().getUniqueId());
    }

    // ---- menu -----------------------------------------------------------------

    private void open(Player player, String typed, StorageCategory category) {
        Holder holder = new Holder();
        holder.typed = typed;
        holder.category = category;
        holder.inventory = Bukkit.createInventory(holder, PER_PAGE + 9, Component.text("Pegar do armazém"));
        render(player, holder);
        player.openInventory(holder.inventory);
    }

    private void render(Player player, Holder holder) {
        StorageTown town = plugin.getCivsHook().storageTown(
                plugin.getCivsHook().townNameAt(player.getLocation()));
        Map<ItemStack, Integer> stock = town == null ? Map.of() : stock(player, town);
        List<ItemStack> kinds = holder.typed.isEmpty() ? sorted(stock) : matching(holder.typed, stock);
        if (holder.category != null) {
            kinds = kinds.stream().filter(k -> StorageCategory.of(k.getType()) == holder.category).toList();
        }
        int pages = Math.max(1, (kinds.size() + PER_PAGE - 1) / PER_PAGE);
        holder.page = Math.clamp(holder.page, 0, pages - 1);
        holder.shown = List.copyOf(kinds.subList(holder.page * PER_PAGE,
                Math.min(kinds.size(), (holder.page + 1) * PER_PAGE)));
        holder.inventory.clear();
        for (int i = 0; i < holder.shown.size(); i++) {
            holder.inventory.setItem(i, icon(holder.shown.get(i), stock.get(holder.shown.get(i))));
        }
        if (holder.shown.isEmpty()) {
            holder.inventory.setItem(22, button(Material.BARRIER, "Nada aqui agora", ""));
        }
        if (holder.page > 0) {
            holder.inventory.setItem(BACK, button(Material.ARROW, "Página anterior", ""));
        }
        String filter = !holder.typed.isEmpty() ? "\"" + holder.typed + "\""
                : holder.category == null ? "Tudo" : holder.category.label();
        holder.inventory.setItem(FILTER, button(Material.HOPPER, "Mostrando: " + filter,
                holder.typed.isEmpty() ? "Clique para a próxima categoria" : "Clique para ver tudo"));
        if (holder.page < pages - 1) {
            holder.inventory.setItem(NEXT, button(Material.ARROW, "Próxima página",
                    (holder.page + 1) + " de " + pages));
        }
    }

    private static ItemStack icon(ItemStack kind, int amount) {
        ItemStack icon = kind.asQuantity(Math.min(amount, kind.getMaxStackSize()));
        icon.editMeta(meta -> {
            List<Component> lore = new ArrayList<>(meta.hasLore() ? meta.lore() : List.of());
            lore.add(line("No armazém: " + amount, NamedTextColor.GOLD));
            lore.add(line("Clique: " + (kind.getMaxStackSize() == 1 ? "pegar 1" : "pegar até "
                    + kind.getMaxStackSize()), NamedTextColor.YELLOW));
            lore.add(line("Botão direito: 1  •  Shift: tudo o que couber", NamedTextColor.GRAY));
            meta.lore(lore);
        });
        return icon;
    }

    private static ItemStack button(Material material, String name, String hint) {
        ItemStack button = new ItemStack(material);
        button.editMeta(meta -> {
            meta.itemName(Component.text(name, NamedTextColor.YELLOW));
            if (!hint.isEmpty()) {
                meta.lore(List.of(line(hint, NamedTextColor.GRAY)));
            }
        });
        return button;
    }

    private static Component line(String text, NamedTextColor color) {
        return Component.text(text, color).decoration(TextDecoration.ITALIC, false);
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder(false) instanceof Holder holder)) {
            return;
        }
        event.setCancelled(true);
        Player player = (Player) event.getWhoClicked();
        int slot = event.getRawSlot();
        int amount = switch (event.getClick()) {
            case LEFT, DOUBLE_CLICK -> 0;
            case RIGHT -> 1;
            case SHIFT_LEFT, SHIFT_RIGHT -> Integer.MAX_VALUE;
            default -> -1;
        };
        if (amount < 0 || !canTake(player)) {
            return;
        }
        if (slot >= 0 && slot < holder.shown.size()) {
            StorageTown town = storage.townOf(player);
            if (town != null) {
                ItemStack kind = holder.shown.get(slot);
                take(player, town, kind, amount == 0 ? kind.getMaxStackSize() : amount);
            }
        } else if (slot == BACK) {
            holder.page--;
        } else if (slot == NEXT) {
            holder.page++;
        } else if (slot == FILTER) {
            holder.category = holder.typed.isEmpty() ? nextCategory(player, holder.category) : null;
            holder.typed = "";
            holder.page = 0;
        } else {
            return;
        }
        render(player, holder);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder(false) instanceof Holder) {
            event.setCancelled(true);
        }
    }

    /** The next one that has something, or null after the last. */
    private StorageCategory nextCategory(Player player, StorageCategory now) {
        StorageTown town = plugin.getCivsHook().storageTown(
                plugin.getCivsHook().townNameAt(player.getLocation()));
        if (town == null) {
            return null;
        }
        var there = new HashSet<StorageCategory>();
        stock(player, town).keySet().forEach(k -> there.add(StorageCategory.of(k.getType())));
        return Arrays.stream(StorageCategory.values())
                .filter(c -> there.contains(c) && (now == null || c.compareTo(now) > 0)).findFirst().orElse(null);
    }

    // ---- items ----------------------------------------------------------------

    private static boolean canTake(Player player) {
        return player.isOnline() && !player.isDead();
    }

    private void take(Player player, StorageTown town, ItemStack kind, int amount) {
        int room = room(player.getInventory().getStorageContents(), kind);
        if (room == 0) {
            say(player, Component.text("Sua mochila está cheia", NamedTextColor.RED), false);
            return;
        }
        int wanted = Math.min(amount, room);
        int taken = wanted - storage.takeFrom(chests(player, town), kind, wanted, new HashSet<>());
        if (taken == 0) {
            say(player, Component.text("Acabou no armazém", NamedTextColor.RED), false);
            return;
        }
        player.getInventory().addItem(kind.asQuantity(taken)).values()
                .forEach(left -> player.getWorld().dropItem(player.getLocation(), left));
        String why = taken == amount || amount == Integer.MAX_VALUE ? ""
                : taken < wanted ? " (era tudo o que havia)" : " (só coube isso)";
        say(player, Component.textOfChildren(Component.text("Do armazém: " + taken + " "), kind.effectiveName(),
                Component.text(why)).colorIfAbsent(NamedTextColor.GOLD), true);
    }

    private static void say(Player player, Component text, boolean good) {
        player.sendActionBar(text);
        player.playSound(player.getLocation(), good ? Sound.ENTITY_ITEM_PICKUP : Sound.BLOCK_NOTE_BLOCK_BASS, 0.6f,
                good ? 1.2f : 0.8f);
    }

    private static int room(ItemStack[] pockets, ItemStack kind) {
        int room = 0;
        for (ItemStack stack : pockets) {
            if (!VillageCrafting.isThere(stack)) {
                room += kind.getMaxStackSize();
            } else if (stack.isSimilar(kind)) {
                room += Math.max(0, kind.getMaxStackSize() - stack.getAmount());
            }
        }
        return room;
    }

    private List<Chest> chests(Player player, StorageTown town) {
        return !town.people().contains(player.getUniqueId()) ? List.of()
                : storage.chestsToTakeFrom(player, town).stream().flatMap(f -> f.blocks().stream())
                .map(b -> (Chest) b.getState(false)).toList();
    }

    /** Civs items are left out: they have their own place and rules. */
    private Map<ItemStack, Integer> stock(Player player, StorageTown town) {
        Map<ItemStack, Integer> out = new LinkedHashMap<>();
        chests(player, town).forEach(c -> VillageCrafting.add(out, c.getBlockInventory().getContents()));
        out.keySet().removeIf(plugin.getCivsHook()::isCivsItem);
        return out;
    }

    private static List<ItemStack> sorted(Map<ItemStack, Integer> stock) {
        return stock.keySet().stream().sorted(Comparator
                .comparing((ItemStack k) -> StorageCategory.of(k.getType()))
                .thenComparing(k -> k.getType().name())).toList();
    }

    private static List<ItemStack> matching(String typed, Map<ItemStack, Integer> stock) {
        List<ItemStack> kinds = sorted(stock);
        return ItemSearch.find(typed, entries(kinds)).stream().map(kinds::get).toList();
    }

    private static List<Entry> entries(List<ItemStack> kinds) {
        return kinds.stream().map(k -> new Entry(k.getType().getKey().getKey(), givenName(k))).toList();
    }

    private static String givenName(ItemStack kind) {
        var meta = kind.getItemMeta();
        Component name = meta == null ? null : meta.hasDisplayName() ? meta.displayName()
                : meta.hasItemName() ? meta.itemName() : null;
        return name == null ? "" : PlainTextComponentSerializer.plainText().serialize(name);
    }
}
