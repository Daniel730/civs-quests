package dev.daniel730.rpgserver.storage;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook.ChestPlace;
import dev.daniel730.rpgserver.storage.StorageChests.Found;
import dev.daniel730.rpgserver.storage.StoragePlanner.Pile;
import dev.daniel730.rpgserver.storage.StoragePlanner.Result;
import dev.daniel730.rpgserver.storage.StoragePlanner.Role;
import dev.daniel730.rpgserver.storage.StoragePlanner.Unit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;

/** Carries a plan out in the world, all in one tick, so that no item is ever in two places or in none. */
final class StorageKeeper {

    private final RpgServerPlugin plugin;
    private final NamespacedKey numberKey;
    private final NamespacedKey categoryKey;
    private final Map<World, StorageJournal> journals = new HashMap<>();
    private long lastNumber;

    StorageKeeper(RpgServerPlugin plugin, NamespacedKey categoryKey) {
        this.plugin = plugin;
        this.numberKey = new NamespacedKey(plugin, "storage_number");
        this.categoryKey = categoryKey;
    }

    /** One chest as it is now. {@code slots}: the ones that may be used, over both halves. */
    private record View(Found found, List<Chest> halves, ItemStack[] contents, List<Integer> slots,
                        List<Pile<ItemStack>> piles) { }

    /**
     * Tidies the chests together; the ones that are not shelves only give.
     *
     * @return stacks that left each of them, or null when nothing could be done
     */
    Map<Found, Integer> tidy(List<Found> chests, boolean justLooking) {
        List<View> views = new ArrayList<>();
        List<Unit<ItemStack>> units = new ArrayList<>();
        for (Found found : chests) {
            View view = look(found);
            if (view != null) {
                views.add(view);
                units.add(new Unit<>(found.isShelf() ? Role.SHELF : Role.SOURCE, view.slots().size(), found.sign(),
                        found.before(), view.piles()));
            }
        }
        List<Result<ItemStack>> plan = StoragePlanner.plan(units);
        Map<Found, Integer> left = new HashMap<>();
        Map<View, ItemStack[]> changes = new HashMap<>();
        for (int i = 0; i < views.size(); i++) {
            View view = views.get(i);
            ItemStack[] after = view.contents().clone();
            view.slots().forEach(slot -> after[slot] = null);
            List<Pile<ItemStack>> piles = plan.get(i).piles();
            for (int p = 0; p < piles.size(); p++) {
                after[view.slots().get(p)] = piles.get(p).kind().asQuantity(piles.get(p).amount());
            }
            if (!Arrays.equals(after, view.contents())) {
                changes.put(view, after);
            }
            if (!view.found().isShelf() && piles.size() < view.piles().size()) {
                left.put(view.found(), view.piles().size() - piles.size());
            }
        }
        if (justLooking || changes.isEmpty()) {
            return left;
        }
        if (!count(changes.keySet().stream().map(View::contents).toList()).equals(count(changes.values()))) {
            plugin.getLogger().severe("Baús: a arrumação não bateu com o que havia, nada foi mexido.");
            return null;
        }
        Map<Found, StorageCategory> categories = new HashMap<>();
        for (int i = 0; i < views.size(); i++) {
            if (plan.get(i).category() != null) {
                categories.put(views.get(i).found(), plan.get(i).category());
            }
        }
        return write(changes, categories) ? left : null;
    }

    private View look(Found found) {
        List<Chest> halves = found.blocks().stream().map(b -> (Chest) b.getState(false)).toList();
        for (Chest half : halves) {
            if (!half.getInventory().getViewers().isEmpty() || !half.getBlockInventory().getViewers().isEmpty()) {
                return null;
            }
        }
        ItemStack[] contents = new ItemStack[27 * halves.size()];
        List<Integer> slots = new ArrayList<>();
        List<Pile<ItemStack>> piles = new ArrayList<>();
        for (int h = 0; h < halves.size(); h++) {
            ItemStack[] here = halves.get(h).getBlockInventory().getContents();
            for (int s = 0; s < 27; s++) {
                ItemStack stack = here[s] == null || here[s].isEmpty() ? null : here[s].clone();
                contents[h * 27 + s] = stack;
                if (stack == null) {
                    slots.add(h * 27 + s);
                } else if (stack.getAmount() <= stack.getMaxStackSize() && !plugin.getCivsHook().isCivsItem(stack)) {
                    slots.add(h * 27 + s);
                    Material type = stack.getType();
                    piles.add(new Pile<>(stack.asOne(), stack.getAmount(), stack.getMaxStackSize(),
                            StorageCategory.of(type), type.name()));
                }
            }
        }
        return new View(found, halves, contents, slots, piles);
    }

    private static Map<ItemStack, Integer> count(Iterable<ItemStack[]> chests) {
        Map<ItemStack, Integer> out = new HashMap<>();
        for (ItemStack[] chest : chests) {
            for (ItemStack stack : chest) {
                if (stack != null) {
                    out.merge(stack.asOne(), stack.getAmount(), Integer::sum);
                }
            }
        }
        return out;
    }

    private boolean write(Map<View, ItemStack[]> changes, Map<Found, StorageCategory> categories) {
        World world = changes.keySet().iterator().next().found().first().getWorld();
        long now = System.currentTimeMillis();
        lastNumber = Math.max(lastNumber + 1, now); // grows even across restarts
        Map<StorageJournal.Position, StorageJournal.Entry> entries = new HashMap<>();
        changes.forEach((view, after) -> {
            for (int h = 0; h < view.halves().size(); h++) {
                entries.put(position(view.halves().get(h).getBlock()),
                        StorageJournal.Entry.of(lastNumber, now, half(after, h)));
            }
        });
        try {
            journal(world).write(entries, now);
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Baús: sem diário em disco, nada foi mexido.", e);
            return false;
        }
        changes.forEach((view, after) -> {
            StorageCategory category = categories.get(view.found());
            for (int h = 0; h < view.halves().size(); h++) {
                Chest chest = view.halves().get(h);
                if (category != null) {
                    chest.getPersistentDataContainer().set(categoryKey, PersistentDataType.STRING, category.name());
                } else {
                    chest.getPersistentDataContainer().remove(categoryKey);
                }
                put(chest, lastNumber, half(after, h));
            }
        });
        for (View view : changes.keySet()) {
            if (view.found().spot().place() == ChestPlace.WAREHOUSE
                    || view.found().spot().place() == ChestPlace.WAREHOUSE_DOOR) {
                view.found().blocks().forEach(plugin.getCivsHook()::chestChanged);
            }
        }
        return true;
    }

    /** New contents for whole chests, one by one and not by halves; false when nothing was done. */
    boolean replace(World world, Map<Chest, ItemStack[]> changes) {
        long now = System.currentTimeMillis();
        lastNumber = Math.max(lastNumber + 1, now);
        Map<StorageJournal.Position, StorageJournal.Entry> entries = new HashMap<>();
        changes.forEach((chest, after) ->
                entries.put(position(chest.getBlock()), StorageJournal.Entry.of(lastNumber, now, after)));
        try {
            journal(world).write(entries, now);
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Trabalho: sem diário em disco, nada foi mexido.", e);
            return false;
        }
        changes.forEach((chest, after) -> put(chest, lastNumber, after));
        changes.keySet().forEach(chest -> plugin.getCivsHook().chestChanged(chest.getBlock()));
        return true;
    }

    private void put(Chest chest, long number, ItemStack[] contents) {
        chest.getPersistentDataContainer().set(numberKey, PersistentDataType.LONG, number);
        chest.getBlockInventory().setContents(contents); // also marks the chunk to be saved
    }

    private static ItemStack[] half(ItemStack[] contents, int half) {
        return Arrays.copyOfRange(contents, half * 27, half * 27 + 27);
    }

    private static StorageJournal.Position position(Block block) {
        return new StorageJournal.Position(block.getX(), block.getY(), block.getZ());
    }

    private StorageJournal journal(World world) throws IOException {
        StorageJournal journal = journals.get(world);
        if (journal == null) {
            Path file = world.getWorldFolder().toPath().resolve("rpgserver-baus.dat");
            journal = new StorageJournal(file);
            journals.put(world, journal);
        }
        return journal;
    }

    /** Finishes what a crash left half saved. Runs before anyone can open a chest. */
    void recover(World world) {
        try {
            StorageJournal journal = journal(world);
            int fixed = 0;
            for (Map.Entry<StorageJournal.Position, StorageJournal.Entry> e : journal.entries().entrySet()) {
                Block block = world.getBlockAt(e.getKey().x(), e.getKey().y(), e.getKey().z());
                if (block.getType() == Material.CHEST && block.getState(false) instanceof Chest chest
                        && chest.getPersistentDataContainer().getOrDefault(numberKey, PersistentDataType.LONG, 0L)
                        < e.getValue().number()) {
                    put(chest, e.getValue().number(), e.getValue().items());
                    fixed++;
                }
            }
            if (fixed > 0) {
                plugin.getLogger().warning("Baús: " + fixed + " baús acertados depois de uma queda do servidor.");
            }
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Baús: não deu para ler o diário.", e);
        }
    }

    void forget(Block block) {
        try {
            journal(block.getWorld()).forget(position(block));
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Baús: não deu para atualizar o diário.", e);
        }
    }

    void prune() {
        for (StorageJournal journal : journals.values()) {
            try {
                journal.prune(System.currentTimeMillis());
            } catch (IOException e) {
                plugin.getLogger().log(Level.WARNING, "Baús: não deu para atualizar o diário.", e);
            }
        }
    }
}
