package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook.TownSnapshot;
import dev.daniel730.rpgserver.obra.TerrainBrushMath.BrushPlan;
import dev.daniel730.rpgserver.obra.TerrainBrushMath.Mode;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Player-controlled terrain brush inspired by Cities: Skylines and Astroneer (/obra pincel).
 * Works strictly inside towns where the player is owner/recruiter (or admin), never touches Civs
 * buildings/chests/spawn/NPCs/ores, balances excavated vs. filled blocks without duplication, and
 * keeps a 10-step undo stack per player.
 */
final class ObraBrush implements Listener {

    private static final int MAX_UNDO = 10;
    private static final long COOLDOWN_MS = 350L;
    private static final int RAYCAST_RANGE = 24;
    private static final int SURFACE_SEARCH_UP = 18;
    private static final int SURFACE_SEARCH_DOWN = 18;
    private static final int CAVE_ROOF_OFFSET = 8;

    private final RpgServerPlugin plugin;
    private final ObraService service;
    private final NamespacedKey brushKey;
    private final Map<UUID, BrushState> states = new HashMap<>();
    private BukkitTask previewTask;

    private record BlockPos(int x, int y, int z) {
    }

    private record BlockSnapshot(int x, int y, int z, BlockData data) {
    }

    private record UndoEntry(World world, String townName, List<BlockSnapshot> snapshots,
                             Map<Material, Integer> givenToPlayer,
                             Map<Material, Integer> takenFromPlayer) {
    }

    private static final class BrushState {
        Mode mode = Mode.NIVELAR;
        int radiusIndex = 1; // default radius 5
        BlockPos rampA;
        BlockPos rampB;
        long lastUseMs;
        final Deque<UndoEntry> undoStack = new ArrayDeque<>();

        int radius() {
            return TerrainBrushMath.RADII[radiusIndex];
        }
    }

    ObraBrush(RpgServerPlugin plugin, ObraService service) {
        this.plugin = plugin;
        this.service = service;
        this.brushKey = new NamespacedKey(plugin, "obra_brush");
    }

    void start() {
        stop();
        previewTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickPreview, 8L, 8L);
    }

    void stop() {
        if (previewTask != null) {
            previewTask.cancel();
            previewTask = null;
        }
    }

    private BrushState state(Player player) {
        return states.computeIfAbsent(player.getUniqueId(), k -> new BrushState());
    }

    ItemStack createBrushItem() {
        ItemStack item = new ItemStack(Material.GOLDEN_SHOVEL);
        item.editMeta(meta -> {
            meta.displayName(ObraMenu.text("§6⚒ Pincel de Terreno do Mestre"));
            meta.lore(List.of(
                    ObraMenu.text("§7Molde o terreno da sua vila com facilidade."),
                    ObraMenu.text("§eClique direito: §fAplicar pincel (ou marcar rampa)"),
                    ObraMenu.text("§eShift + Direito: §fTrocar modo"),
                    ObraMenu.text("§eShift + Esquerdo: §fTrocar raio (3 / 5 / 7)"),
                    ObraMenu.text("§8Use /obra pincel desfazer para reverter.")
            ));
            meta.setUnbreakable(true);
            meta.addItemFlags(ItemFlag.HIDE_UNBREAKABLE, ItemFlag.HIDE_ATTRIBUTES);
            meta.getPersistentDataContainer().set(brushKey, PersistentDataType.BYTE, (byte) 1);
        });
        return item;
    }

    boolean isBrush(ItemStack stack) {
        if (stack == null || stack.getType() != Material.GOLDEN_SHOVEL || !stack.hasItemMeta()) {
            return false;
        }
        Byte tag = stack.getItemMeta().getPersistentDataContainer().get(brushKey, PersistentDataType.BYTE);
        return tag != null && tag == (byte) 1;
    }

    void giveBrush(Player player) {
        BrushState st = state(player);
        for (ItemStack stack : player.getInventory().getStorageContents()) {
            if (isBrush(stack)) {
                player.sendMessage("§a⚒ Você já tem o Pincel do Mestre! §7Modo: §f" + st.mode.label()
                        + " §7| Raio: §f" + st.radius() + " §8(Shift+Dir muda modo, Shift+Esq muda raio)");
                sendHud(player, st);
                return;
            }
        }
        ItemStack brush = createBrushItem();
        if (service.designer() != null && service.designer().enabled()) {
            service.designer().give(player.getUniqueId(), List.of(brush));
        } else {
            ObraItems.give(player, brush);
        }
        player.playSound(player.getLocation(), Sound.ITEM_ARMOR_EQUIP_GOLD, 0.7f, 1.1f);
        player.sendMessage("§a⚒ Pincel de Terreno entregue! §7Segure-o dentro da sua vila para ver o contorno.");
        sendHud(player, st);
    }

    void setMode(Player player, String raw) {
        BrushState st = state(player);
        if (raw == null || raw.isBlank()) {
            st.mode = st.mode.next();
        } else {
            Mode parsed = Mode.fromName(raw);
            if (parsed == null) {
                player.sendMessage("§eModo inválido. Use: §fnivelar, suavizar, subir, cavar, rampa");
                return;
            }
            st.mode = parsed;
        }
        st.rampA = null;
        st.rampB = null;
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.25f);
        player.sendMessage("§a⚒ Modo: §f" + st.mode.label() + " §7— " + st.mode.description());
        sendHud(player, st);
    }

    void setRadius(Player player, String raw) {
        BrushState st = state(player);
        if (raw == null || raw.isBlank()) {
            st.radiusIndex = (st.radiusIndex + 1) % TerrainBrushMath.RADII.length;
        } else {
            int idx = -1;
            try {
                int wanted = Integer.parseInt(raw.trim());
                for (int i = 0; i < TerrainBrushMath.RADII.length; i++) {
                    if (TerrainBrushMath.RADII[i] == wanted) {
                        idx = i;
                        break;
                    }
                }
            } catch (NumberFormatException ignored) {
                // handled below
            }
            if (idx < 0) {
                player.sendMessage("§eRaio inválido. Use: §f3, 5 ou 7");
                return;
            }
            st.radiusIndex = idx;
        }
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.4f);
        player.sendMessage("§a⚒ Raio do pincel: §f" + st.radius() + " blocos");
        sendHud(player, st);
    }

    void cancelRamp(Player player) {
        BrushState st = state(player);
        if (st.rampA == null && st.rampB == null) {
            player.sendMessage("§eNenhuma rampa em marcação.");
            return;
        }
        st.rampA = null;
        st.rampB = null;
        player.sendMessage("§7Marcação de rampa cancelada.");
        sendHud(player, st);
    }

    void undo(Player player) {
        BrushState st = state(player);
        UndoEntry entry = st.undoStack.peekFirst();
        if (entry == null) {
            player.sendMessage("§eNada para desfazer.");
            return;
        }
        boolean creative = player.getGameMode() == GameMode.CREATIVE;
        if (!creative && !entry.givenToPlayer.isEmpty()) {
            List<Inventory> chests = ObraStorage.ownedInventories(plugin, player, List.of());
            for (Map.Entry<Material, Integer> req : entry.givenToPlayer.entrySet()) {
                int need = req.getValue();
                if (need <= 0) {
                    continue;
                }
                int have = countPlain(player.getInventory().getStorageContents(), req.getKey())
                        + countPlainInInventories(chests, req.getKey());
                if (have < need) {
                    player.sendMessage("§ePara desfazer sem duplicar itens, tenha pelo menos §f"
                            + need + "x " + req.getKey().name()
                            + "§e no inventário ou baús da vila (você tem " + have + ").");
                    return;
                }
            }
            ObraStorage.takePlainFromInventories(player, chests, entry.givenToPlayer);
        }

        st.undoStack.removeFirst();
        List<BlockSnapshot> snaps = entry.snapshots;
        for (int i = snaps.size() - 1; i >= 0; i--) {
            BlockSnapshot s = snaps.get(i);
            entry.world.getBlockAt(s.x, s.y, s.z).setBlockData(s.data, false);
        }
        if (!creative && !entry.takenFromPlayer.isEmpty()) {
            List<ItemStack> refund = toItemStacks(entry.takenFromPlayer);
            if (service.designer() != null && service.designer().enabled()) {
                service.designer().give(player.getUniqueId(), refund);
            } else {
                refund.forEach(stack -> ObraItems.give(player, stack));
            }
        }
        player.playSound(player.getLocation(), Sound.BLOCK_GRAVEL_BREAK, 0.7f, 0.9f);
        player.sendMessage("§a↩ Última pincelada desfeita (§f" + snaps.size() + "§a blocos restaurados).");
    }

    // ---- events -------------------------------------------------------------

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBreak(BlockBreakEvent event) {
        if (isBrush(event.getPlayer().getInventory().getItemInMainHand())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        ItemStack item = event.getItem();
        if (!isBrush(item)) {
            return;
        }
        Action action = event.getAction();
        Player player = event.getPlayer();
        event.setCancelled(true);

        if (player.isSneaking() && (action == Action.RIGHT_CLICK_AIR || action == Action.RIGHT_CLICK_BLOCK)) {
            setMode(player, null);
            return;
        }
        if (player.isSneaking() && (action == Action.LEFT_CLICK_AIR || action == Action.LEFT_CLICK_BLOCK)) {
            setRadius(player, null);
            return;
        }
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }

        BrushState st = state(player);
        long now = System.currentTimeMillis();
        if (now - st.lastUseMs < COOLDOWN_MS) {
            return;
        }
        st.lastUseMs = now;

        Block hit = event.getClickedBlock() != null ? event.getClickedBlock() : player.getTargetBlockExact(RAYCAST_RANGE);
        if (hit == null) {
            player.sendMessage("§eMire em um bloco dentro da sua vila.");
            return;
        }
        String townName = authorizedTownAt(player, hit.getLocation());
        if (townName == null) {
            player.sendMessage("§cO Pincel de Terreno só funciona dentro de uma vila onde você é dono ou recrutador.");
            return;
        }
        TownSnapshot town = service.town(townName);
        if (town == null) {
            player.sendMessage("§cNão consegui ler os limites da vila " + townName + ".");
            return;
        }

        if (st.mode == Mode.RAMPA) {
            handleRampClick(player, st, town, hit);
        } else {
            applyDisk(player, st, town, hit);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        states.remove(event.getPlayer().getUniqueId());
    }

    // ---- brush execution ----------------------------------------------------

    private void handleRampClick(Player player, BrushState st, TownSnapshot town, Block hit) {
        BlockPos clicked = new BlockPos(hit.getX(), hit.getY(), hit.getZ());
        if (st.rampA == null) {
            st.rampA = clicked;
            st.rampB = null;
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.6f, 1.2f);
            player.sendMessage("§ePonto A marcado (§f" + clicked.x + ", " + clicked.y + ", " + clicked.z
                    + "§e). Mire no Ponto B e clique direito.");
            sendHud(player, st);
            return;
        }
        if (st.rampB == null) {
            double len = Math.hypot(clicked.x - st.rampA.x, clicked.z - st.rampA.z);
            if (len < 1.0 || len > TerrainBrushMath.MAX_RAMP_LENGTH) {
                player.sendMessage("§eA rampa precisa ter entre 1 e " + TerrainBrushMath.MAX_RAMP_LENGTH + " blocos.");
                return;
            }
            st.rampB = clicked;
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.6f, 1.5f);
            player.sendMessage("§aPrévia da rampa pronta! Clique direito de novo para construir ou §f/obra pincel cancelar§a.");
            sendHud(player, st);
            return;
        }

        BlockPos a = st.rampA;
        BlockPos b = st.rampB;
        int minX = Math.min(a.x, b.x) - TerrainBrushMath.RAMP_HALF_WIDTH - 2;
        int maxX = Math.max(a.x, b.x) + TerrainBrushMath.RAMP_HALF_WIDTH + 2;
        int minZ = Math.min(a.z, b.z) - TerrainBrushMath.RAMP_HALF_WIDTH - 2;
        int maxZ = Math.max(a.z, b.z) + TerrainBrushMath.RAMP_HALF_WIDTH + 2;
        int hintY = (a.y + b.y) / 2;

        World world = hit.getWorld();
        Map<Long, Integer> surfaces = scanSurfaces(world, minX, maxX, minZ, maxZ, hintY);
        Set<Long> protectedCols = collectProtectedCols(world, town, minX, maxX, minZ, maxZ);
        BrushPlan plan = TerrainBrushMath.planRamp(a.x, a.y, a.z, b.x, b.y, b.z,
                surfaces, protectedCols, col -> isInsideTown(town, col));

        if (plan.isEmpty()) {
            player.sendMessage("§eNenhum bloco disponível para construir a rampa (área protegida ou fora da vila).");
            return;
        }
        if (applyPlan(player, world, town.name(), plan, Mode.RAMPA)) {
            st.rampA = null;
            st.rampB = null;
            sendHud(player, st);
        }
    }

    private void applyDisk(Player player, BrushState st, TownSnapshot town, Block hit) {
        int r = st.radius();
        int minX = hit.getX() - r - 1;
        int maxX = hit.getX() + r + 1;
        int minZ = hit.getZ() - r - 1;
        int maxZ = hit.getZ() + r + 1;
        World world = hit.getWorld();

        Map<Long, Integer> surfaces = scanSurfaces(world, minX, maxX, minZ, maxZ, hit.getY());
        Set<Long> protectedCols = collectProtectedCols(world, town, minX, maxX, minZ, maxZ);
        BrushPlan plan = TerrainBrushMath.planDisk(st.mode, hit.getX(), hit.getZ(), hit.getY(), r,
                surfaces, protectedCols, col -> isInsideTown(town, col));

        if (plan.isEmpty()) {
            player.sendMessage("§7Nada para alterar aqui (já nivelado ou área protegida).");
            return;
        }
        applyPlan(player, world, town.name(), plan, st.mode);
    }

    private record PlannedChange(int x, int y, int z, BlockData oldData, Material newType, boolean countsAsFill,
                                 boolean excavated, Material dropType) {
    }

    private boolean applyPlan(Player player, World world, String townName, BrushPlan plan, Mode mode) {
        List<PlannedChange> changes = new ArrayList<>();
        Map<Material, Integer> excavatedDrops = new EnumMap<>(Material.class);
        int neededFill = 0;

        for (Map.Entry<Long, Integer> e : plan.targetY().entrySet()) {
            long col = e.getKey();
            int x = ObraTerraform.columnX(col);
            int z = ObraTerraform.columnZ(col);
            int targetY = e.getValue();
            int origY = plan.originalY().get(col);
            boolean isRamp = plan.rampCols().contains(col);
            boolean isRetaining = plan.retainingCols().contains(col);

            if (targetY < origY) {
                int topClear = Math.min(world.getMaxHeight() - 2,
                        origY + (isRamp ? TerrainBrushMath.RAMP_HEADROOM : 2));
                for (int y = targetY + 1; y <= topClear; y++) {
                    Block b = world.getBlockAt(x, y, z);
                    Material m = b.getType();
                    if (m.isAir() || isProtectedBlock(b)) {
                        continue;
                    }
                    if (!TerrainBrushMath.isNaturalTerrainName(m.name())) {
                        continue;
                    }
                    Material drop = resolveDrop(m);
                    changes.add(new PlannedChange(x, y, z, b.getBlockData().clone(), Material.AIR, false, true, drop));
                    if (drop != null) {
                        excavatedDrops.merge(drop, 1, Integer::sum);
                    }
                }
                Block cap = world.getBlockAt(x, targetY, z);
                if (!isProtectedBlock(cap) && TerrainBrushMath.isNaturalTerrainName(cap.getType().name())) {
                    Material capType = isRamp ? rampFloorMaterial(x, targetY, z)
                            : naturalTopMaterial(world, x, targetY, z, cap.getType());
                    if (cap.getType() != capType) {
                        changes.add(new PlannedChange(x, targetY, z, cap.getBlockData().clone(), capType, false, false, null));
                    }
                }
            } else if (targetY > origY) {
                int startY = origY + 1;
                for (int y = startY; y <= targetY; y++) {
                    Block b = world.getBlockAt(x, y, z);
                    if (isProtectedBlock(b)) {
                        continue;
                    }
                    Material fillType;
                    if (isRamp) {
                        if (isRetaining) {
                            fillType = rampRetainingMaterial(x, y, z, startY, targetY);
                        } else if (y == targetY) {
                            fillType = rampFloorMaterial(x, y, z);
                        } else {
                            fillType = (y >= targetY - 1) ? Material.COBBLESTONE : Material.STONE;
                        }
                    } else if (y == targetY) {
                        fillType = naturalTopMaterial(world, x, y, z, world.getBlockAt(x, origY, z).getType());
                    } else if (y >= targetY - 2) {
                        fillType = Material.DIRT;
                    } else {
                        fillType = naturalSubsoilMaterial(x, y, z);
                    }
                    boolean wasEmpty = b.getType().isAir() || !b.getType().isSolid();
                    changes.add(new PlannedChange(x, y, z, b.getBlockData().clone(), fillType, wasEmpty, false, null));
                    if (wasEmpty) {
                        neededFill++;
                    }
                }
                if (isRamp && isRetaining && targetY - origY >= 3) {
                    Block rail = world.getBlockAt(x, targetY + 1, z);
                    if (rail.getType().isAir() && !isProtectedBlock(rail)) {
                        changes.add(new PlannedChange(x, targetY + 1, z, rail.getBlockData().clone(),
                                Material.COBBLESTONE_WALL, true, false, null));
                        neededFill++;
                    }
                }
            } else if (isRamp) {
                Block cap = world.getBlockAt(x, targetY, z);
                if (!isProtectedBlock(cap) && TerrainBrushMath.isNaturalTerrainName(cap.getType().name())) {
                    Material floor = rampFloorMaterial(x, targetY, z);
                    if (cap.getType() != floor) {
                        changes.add(new PlannedChange(x, targetY, z, cap.getBlockData().clone(), floor, false, false, null));
                    }
                }
            }

            if (isRamp) {
                int headTop = Math.min(world.getMaxHeight() - 2, targetY + TerrainBrushMath.RAMP_HEADROOM);
                for (int y = targetY + 1; y <= headTop; y++) {
                    if (isRetaining && targetY - origY >= 3 && y == targetY + 1) {
                        continue;
                    }
                    Block b = world.getBlockAt(x, y, z);
                    if (b.getType().isAir() || isProtectedBlock(b)
                            || !TerrainBrushMath.isNaturalTerrainName(b.getType().name())) {
                        continue;
                    }
                    Material drop = resolveDrop(b.getType());
                    changes.add(new PlannedChange(x, y, z, b.getBlockData().clone(), Material.AIR, false, true, drop));
                    if (drop != null) {
                        excavatedDrops.merge(drop, 1, Integer::sum);
                    }
                }
            }
        }

        if (changes.isEmpty()) {
            player.sendMessage("§7Nada para alterar aqui (blocos protegidos ou já ajustados).");
            return false;
        }

        boolean creative = player.getGameMode() == GameMode.CREATIVE;
        Map<Material, Integer> netExcavated = new EnumMap<>(excavatedDrops);
        Map<Material, Integer> takenFromPlayer = new EnumMap<>(Material.class);

        if (!creative && neededFill > 0) {
            int leftToFill = neededFill;
            for (Material m : new ArrayList<>(netExcavated.keySet())) {
                if (leftToFill <= 0) {
                    break;
                }
                if (!TerrainBrushMath.isFillMaterialName(m.name())) {
                    continue;
                }
                int avail = netExcavated.get(m);
                int used = Math.min(avail, leftToFill);
                leftToFill -= used;
                if (avail - used <= 0) {
                    netExcavated.remove(m);
                } else {
                    netExcavated.put(m, avail - used);
                }
            }
            if (leftToFill > 0) {
                List<Inventory> chests = ObraStorage.ownedInventories(plugin, player, List.of());
                int availableFill = countFillMaterials(player.getInventory().getStorageContents())
                        + countFillInInventories(chests);
                if (availableFill < leftToFill) {
                    int missing = leftToFill - availableFill;
                    player.sendMessage("§eFaltam §f" + missing
                            + "§e blocos de terra/pedra no seu inventário ou baús da vila para este aterro.");
                    return false;
                }
                takenFromPlayer = consumeFillMaterials(player, chests, leftToFill);
            }
        }

        List<BlockSnapshot> snapshots = new ArrayList<>(changes.size());
        Set<Long> editedCols = new HashSet<>();
        for (PlannedChange c : changes) {
            snapshots.add(new BlockSnapshot(c.x, c.y, c.z, c.oldData));
            Block b = world.getBlockAt(c.x, c.y, c.z);
            b.setType(c.newType, false);
            editedCols.add(ObraTerraform.columnKey(c.x, c.z));
        }
        for (long col : editedCols) {
            service.terrainHistory().recordPlayerEdit(townName,
                    ObraTerraform.columnX(col), ObraTerraform.columnZ(col));
        }

        Map<Material, Integer> givenToPlayer = new EnumMap<>(Material.class);
        if (!creative && !netExcavated.isEmpty()) {
            givenToPlayer.putAll(netExcavated);
            List<ItemStack> drops = toItemStacks(netExcavated);
            if (service.designer() != null && service.designer().enabled()) {
                service.designer().give(player.getUniqueId(), drops);
            } else {
                drops.forEach(stack -> ObraItems.give(player, stack));
            }
        }

        BrushState st = state(player);
        st.undoStack.addFirst(new UndoEntry(world, townName, snapshots, givenToPlayer, takenFromPlayer));
        while (st.undoStack.size() > MAX_UNDO) {
            st.undoStack.removeLast();
        }

        player.playSound(player.getLocation(),
                mode == Mode.RAMPA ? Sound.BLOCK_STONE_PLACE : Sound.BLOCK_GRAVEL_PLACE, 0.7f, 1.0f);
        player.sendActionBar(Component.text("§a+" + snapshots.size() + " blocos alterados §7| /obra pincel desfazer"));
        return true;
    }

    // ---- preview HUD --------------------------------------------------------

    private void tickPreview() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (!isBrush(player.getInventory().getItemInMainHand())) {
                continue;
            }
            BrushState st = state(player);
            sendHud(player, st);

            Block hit = player.getTargetBlockExact(RAYCAST_RANGE);
            if (hit == null || authorizedTownAt(player, hit.getLocation()) == null) {
                continue;
            }
            if (st.mode == Mode.RAMPA && st.rampA != null) {
                BlockPos end = st.rampB != null ? st.rampB : new BlockPos(hit.getX(), hit.getY(), hit.getZ());
                spawnRampPreview(player, st.rampA, end);
            } else {
                spawnDiskPreview(player, hit.getLocation(), st.radius(), modeColor(st.mode));
            }
        }
    }

    private void sendHud(Player player, BrushState st) {
        String extra = "";
        if (st.mode == Mode.RAMPA) {
            if (st.rampA == null) {
                extra = " §7| Clique: Ponto A";
            } else if (st.rampB == null) {
                extra = " §e| A(" + st.rampA.x + "," + st.rampA.y + "," + st.rampA.z + ") → Clique: Ponto B";
            } else {
                extra = " §a| Clique: Confirmar rampa";
            }
        }
        player.sendActionBar(Component.text("§6[Pincel] §f" + st.mode.label()
                + " §7| Raio: §f" + st.radius()
                + extra
                + " §8| Shift+Dir modo • Shift+Esq raio"));
    }

    private static Color modeColor(Mode mode) {
        return switch (mode) {
            case NIVELAR -> Color.LIME;
            case SUAVIZAR -> Color.AQUA;
            case SUBIR -> Color.YELLOW;
            case CAVAR -> Color.ORANGE;
            case RAMPA -> Color.fromRGB(255, 215, 0);
        };
    }

    private static void spawnDiskPreview(Player player, Location center, int radius, Color color) {
        Particle.DustOptions dust = new Particle.DustOptions(color, 1.15f);
        double circumference = 2.0 * Math.PI * radius;
        int points = Math.min(28, Math.max(12, (int) Math.round(circumference / 1.2)));
        double cx = center.getBlockX() + 0.5;
        double cz = center.getBlockZ() + 0.5;
        double y = center.getBlockY() + 1.15;
        for (int i = 0; i < points; i++) {
            double angle = (2.0 * Math.PI * i) / points;
            player.spawnParticle(Particle.DUST,
                    cx + Math.cos(angle) * radius, y, cz + Math.sin(angle) * radius,
                    1, 0, 0, 0, 0, dust);
        }
    }

    private static void spawnRampPreview(Player player, BlockPos a, BlockPos b) {
        Particle.DustOptions dust = new Particle.DustOptions(Color.fromRGB(255, 215, 0), 1.15f);
        double dx = b.x - a.x;
        double dz = b.z - a.z;
        double len = Math.hypot(dx, dz);
        if (len < 0.5) {
            player.spawnParticle(Particle.DUST, a.x + 0.5, a.y + 1.2, a.z + 0.5, 1, 0, 0, 0, 0, dust);
            return;
        }
        double px = -dz / len;
        double pz = dx / len;
        int steps = Math.min(20, Math.max(4, (int) Math.round(len / 1.5)));
        for (int i = 0; i <= steps; i++) {
            double t = (double) i / steps;
            double x = a.x + dx * t + 0.5;
            double y = a.y + (b.y - a.y) * t + 1.15;
            double z = a.z + dz * t + 0.5;
            for (int w = -TerrainBrushMath.RAMP_HALF_WIDTH; w <= TerrainBrushMath.RAMP_HALF_WIDTH; w += 2) {
                player.spawnParticle(Particle.DUST, x + px * w, y, z + pz * w, 1, 0, 0, 0, 0, dust);
            }
        }
    }

    // ---- safety & terrain scanning ------------------------------------------

    private String authorizedTownAt(Player player, Location loc) {
        World obraWorld = service.world();
        if (obraWorld == null || loc.getWorld() == null || !loc.getWorld().equals(obraWorld)) {
            return null;
        }
        String town = plugin.getCivsHook().townNameAt(loc);
        if (town == null) {
            return null;
        }
        if (player.hasPermission("rpg.admin") || plugin.getCivsHook().isTownOwnerOrRecruiterAt(player, loc)) {
            return town;
        }
        return null;
    }

    private static boolean isInsideTown(TownSnapshot town, long col) {
        int x = ObraTerraform.columnX(col);
        int z = ObraTerraform.columnZ(col);
        int cx = town.center().getBlockX();
        int cz = town.center().getBlockZ();
        int maxDist = Math.max(1, town.radius() - 1);
        return Math.max(Math.abs(x - cx), Math.abs(z - cz)) <= maxDist;
    }

    private Set<Long> collectProtectedCols(World world, TownSnapshot town,
                                           int minX, int maxX, int minZ, int maxZ) {
        Set<Long> blocked = new HashSet<>();
        for (int[] rect : plugin.getCivsHook().regionRects(world)) {
            int rMinX = rect[0] - 1;
            int rMinZ = rect[1] - 1;
            int rMaxX = rect[2] + 1;
            int rMaxZ = rect[3] + 1;
            if (rMaxX < minX || rMinX > maxX || rMaxZ < minZ || rMinZ > maxZ) {
                continue;
            }
            for (int x = Math.max(minX, rMinX); x <= Math.min(maxX, rMaxX); x++) {
                for (int z = Math.max(minZ, rMinZ); z <= Math.min(maxZ, rMaxZ); z++) {
                    blocked.add(ObraTerraform.columnKey(x, z));
                }
            }
        }
        int cx = town.center().getBlockX();
        int cz = town.center().getBlockZ();
        addSquare(blocked, cx, cz, 4, minX, maxX, minZ, maxZ);
        for (ObraService.NpcPoi poi : service.townNpcPois(town.name(), world, cx, cz, town.radius())) {
            if (poi.at() != null) {
                addSquare(blocked, poi.at().getBlockX(), poi.at().getBlockZ(),
                        Math.max(3, poi.reserveRadius()), minX, maxX, minZ, maxZ);
            }
        }
        return blocked;
    }

    private static void addSquare(Set<Long> out, int cx, int cz, int radius,
                                  int minX, int maxX, int minZ, int maxZ) {
        for (int x = Math.max(minX, cx - radius); x <= Math.min(maxX, cx + radius); x++) {
            for (int z = Math.max(minZ, cz - radius); z <= Math.min(maxZ, cz + radius); z++) {
                out.add(ObraTerraform.columnKey(x, z));
            }
        }
    }

    private boolean isProtectedBlock(Block b) {
        Material m = b.getType();
        if (m == Material.BEDROCK || m == Material.WATER || m == Material.LAVA) {
            return true;
        }
        if (b.getState() instanceof TileState) {
            return true;
        }
        if (service.built(b) != null) {
            return true;
        }
        return service.designer() != null && service.designer().built(b) != null;
    }

    private static Map<Long, Integer> scanSurfaces(World world, int minX, int maxX, int minZ, int maxZ, int hintY) {
        Map<Long, Integer> map = new HashMap<>();
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                int y = findSurfaceY(world, x, z, hintY);
                if (y != Integer.MIN_VALUE) {
                    map.put(ObraTerraform.columnKey(x, z), y);
                }
            }
        }
        return map;
    }

    /**
     * Local surface lookup that respects cave/ravine roofs (e.g. Kingdomshow lower terrace):
     * if solid rock sits 8+ blocks overhead, search downward from {@code hintY + 6} instead of
     * climbing to the mountain top.
     */
    private static int findSurfaceY(World world, int x, int z, int hintY) {
        int maxY = world.getMaxHeight() - 2;
        int minY = world.getMinHeight() + 2;
        boolean hasRoof = false;
        int roofCheckEnd = Math.min(maxY, hintY + 14);
        for (int y = hintY + CAVE_ROOF_OFFSET; y <= roofCheckEnd; y++) {
            Material m = world.getBlockAt(x, y, z).getType();
            if (isGroundSolid(m)) {
                hasRoof = true;
                break;
            }
        }
        int startY = Math.min(maxY, hintY + (hasRoof ? 6 : SURFACE_SEARCH_UP));
        int endY = Math.max(minY, hintY - SURFACE_SEARCH_DOWN);
        for (int y = startY; y >= endY; y--) {
            Material m = world.getBlockAt(x, y, z).getType();
            if (isGroundSolid(m)) {
                return y;
            }
        }
        return Integer.MIN_VALUE;
    }

    private static boolean isGroundSolid(Material m) {
        return m.isSolid() && !Tag.LEAVES.isTagged(m) && !Tag.LOGS.isTagged(m);
    }

    private static Material resolveDrop(Material m) {
        String dropName = TerrainBrushMath.excavatedDropName(m.name());
        return dropName == null ? null : Material.matchMaterial(dropName);
    }

    private static Material naturalTopMaterial(World world, int x, int y, int z, Material existing) {
        int sky = world.getBlockAt(x, y + 1, z).getLightFromSky();
        boolean rockFace = existing == Material.STONE || existing == Material.ANDESITE
                || existing == Material.DIORITE || existing == Material.GRANITE
                || existing == Material.DEEPSLATE || existing == Material.TUFF;
        if (sky < 6 && rockFace) {
            return Material.STONE;
        }
        return sky >= 6 ? Material.GRASS_BLOCK : Material.DIRT;
    }

    private static Material naturalSubsoilMaterial(int x, int y, int z) {
        return switch (Math.floorMod(x * 31 + y * 17 + z * 13, 6)) {
            case 0 -> Material.TUFF;
            case 1 -> Material.ANDESITE;
            default -> Material.STONE;
        };
    }

    private static Material rampFloorMaterial(int x, int y, int z) {
        return switch (Math.floorMod(x * 31 + y * 17 + z * 13, 5)) {
            case 0 -> Material.ANDESITE;
            case 1, 2 -> Material.COBBLESTONE;
            default -> Material.STONE_BRICKS;
        };
    }

    private static Material rampRetainingMaterial(int x, int y, int z, int bottomY, int topY) {
        if (y == bottomY) {
            return Material.COBBLESTONE;
        }
        if (y == topY) {
            return Material.STONE_BRICKS;
        }
        return Math.floorMod(x * 31 + y * 17 + z * 13, 4) == 0 ? Material.COBBLESTONE : Material.STONE_BRICKS;
    }

    // ---- inventory economy helpers ------------------------------------------

    private static int countPlain(ItemStack[] contents, Material target) {
        int sum = 0;
        for (ItemStack s : contents) {
            if (s != null && !s.isEmpty() && !s.hasItemMeta() && s.getType() == target) {
                sum += s.getAmount();
            }
        }
        return sum;
    }

    private static int countPlainInInventories(List<Inventory> chests, Material target) {
        int sum = 0;
        for (Inventory inv : chests) {
            sum += countPlain(inv.getContents(), target);
        }
        return sum;
    }

    private static int countFillMaterials(ItemStack[] contents) {
        int sum = 0;
        for (ItemStack s : contents) {
            if (s != null && !s.isEmpty() && !s.hasItemMeta()
                    && TerrainBrushMath.isFillMaterialName(s.getType().name())) {
                sum += s.getAmount();
            }
        }
        return sum;
    }

    private static int countFillInInventories(List<Inventory> chests) {
        int sum = 0;
        for (Inventory inv : chests) {
            sum += countFillMaterials(inv.getContents());
        }
        return sum;
    }

    private static Map<Material, Integer> consumeFillMaterials(Player player, List<Inventory> chests, int amount) {
        Map<Material, Integer> taken = new EnumMap<>(Material.class);
        int left = amount;
        ItemStack[] inv = player.getInventory().getStorageContents();
        int fromInv = takeFillFromArray(inv, left, taken);
        if (fromInv > 0) {
            player.getInventory().setStorageContents(inv);
            left -= fromInv;
        }
        for (Inventory chest : chests) {
            if (left <= 0) {
                break;
            }
            ItemStack[] contents = chest.getContents();
            int got = takeFillFromArray(contents, left, taken);
            if (got > 0) {
                chest.setContents(contents);
                left -= got;
            }
        }
        return taken;
    }

    private static int takeFillFromArray(ItemStack[] contents, int limit, Map<Material, Integer> taken) {
        int removed = 0;
        for (int i = 0; i < contents.length && removed < limit; i++) {
            ItemStack s = contents[i];
            if (s == null || s.isEmpty() || s.hasItemMeta()
                    || !TerrainBrushMath.isFillMaterialName(s.getType().name())) {
                continue;
            }
            int take = Math.min(s.getAmount(), limit - removed);
            taken.merge(s.getType(), take, Integer::sum);
            int next = s.getAmount() - take;
            contents[i] = next <= 0 ? null : s;
            if (next > 0) {
                s.setAmount(next);
            }
            removed += take;
        }
        return removed;
    }

    private static List<ItemStack> toItemStacks(Map<Material, Integer> counts) {
        List<ItemStack> out = new ArrayList<>();
        for (Map.Entry<Material, Integer> e : counts.entrySet()) {
            int rem = e.getValue();
            int max = e.getKey().getMaxStackSize();
            while (rem > 0) {
                int n = Math.min(max, rem);
                out.add(new ItemStack(e.getKey(), n));
                rem -= n;
            }
        }
        return out;
    }
}
