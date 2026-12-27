package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook.TownSnapshot;
import dev.daniel730.rpgserver.obra.ObraPeople.Person;
import dev.daniel730.rpgserver.obra.ObraService.NpcPoi;
import dev.daniel730.rpgserver.obra.ObraService.TownBonuses;
import dev.daniel730.rpgserver.obra.ObraSiegeMath.SiegeReward;
import dev.daniel730.rpgserver.obra.ObraSiegeMath.WaveMob;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Firework;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityInteractEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** PvE siege events outside a town's walls: three escalating waves with rewards and block protection. */
final class ObraSiege implements Listener {

    private static final int DEFENDER_PADDING = 16;
    private static final int NEXT_WAVE_DELAY_SECONDS = 5;
    private static final int SPAWN_SPREAD = 3;
    private static final int MAX_DROPPED_EXP = 5;

    private static final class Siege {
        final String town;
        final String key;
        final World world;
        final Location center;
        final int radius;
        final Location spawnBase;
        final boolean hasWall;
        final int completedWorks;
        final BossBar bar;
        final Set<UUID> viewers = new HashSet<>();
        final Set<UUID> participants = new LinkedHashSet<>();
        final Set<UUID> activeDefenders = new LinkedHashSet<>();
        /** Tracked by UUID so chunk unloads never look like dead mobs. */
        final Set<UUID> aliveMobs = new HashSet<>();
        int waveIndex = -1;
        int waveTotalMobs;
        int nextWaveCountdown;
        int remainingSeconds = ObraSiegeMath.TIMEOUT_SECONDS;
        boolean ended;

        Siege(String town, String key, TownSnapshot snapshot, Location spawnBase, boolean hasWall,
              int completedWorks, BossBar bar) {
            this.town = town;
            this.key = key;
            this.world = snapshot.center().getWorld();
            this.center = snapshot.center().clone();
            this.radius = snapshot.radius();
            this.spawnBase = spawnBase.clone();
            this.hasWall = hasWall;
            this.completedWorks = completedWorks;
            this.bar = bar;
        }

        boolean inside(Location at) {
            if (at == null || !world.equals(at.getWorld())) {
                return false;
            }
            int limit = radius + DEFENDER_PADDING;
            return Math.max(Math.abs(at.getBlockX() - center.getBlockX()),
                    Math.abs(at.getBlockZ() - center.getBlockZ())) <= limit;
        }
    }

    private final RpgServerPlugin plugin;
    private final ObraService service;
    private final NamespacedKey siegeKey;
    private final File cooldownFile;
    private final Map<String, Siege> active = new HashMap<>();
    private final Map<String, Long> cooldowns = new HashMap<>();
    private BukkitTask task;

    ObraSiege(RpgServerPlugin plugin, ObraService service) {
        this.plugin = plugin;
        this.service = service;
        this.siegeKey = new NamespacedKey(plugin, "obra_siege");
        this.cooldownFile = new File(plugin.getDataFolder(), "obra-siege.yml");
    }

    void start() {
        loadCooldowns();
        purgeOrphanMobs();
    }

    void stop() {
        for (Siege siege : List.copyOf(active.values())) {
            endSiege(siege, false);
        }
        active.clear();
        if (task != null) {
            task.cancel();
            task = null;
        }
        purgeOrphanMobs();
        saveCooldowns();
    }

    boolean isActive(String townName) {
        return townName != null && active.containsKey(townKey(townName));
    }

    boolean owns(Entity entity) {
        return entity != null && entity.getPersistentDataContainer().has(siegeKey, PersistentDataType.STRING);
    }

    boolean startSiege(Player initiator, String townName) {
        if (initiator == null || townName == null || townName.isBlank()) {
            return false;
        }
        TownSnapshot snapshot = service.town(townName);
        if (snapshot == null || snapshot.center() == null || snapshot.center().getWorld() == null) {
            initiator.sendMessage("§cVila não encontrada: §f" + townName);
            return false;
        }
        boolean admin = initiator.hasPermission("rpg.admin");
        if (!service.mayChoose(initiator, snapshot.name()) && !admin) {
            initiator.sendMessage("§cApenas o dono da vila ou um administrador pode iniciar o cerco.");
            return false;
        }
        String key = townKey(snapshot.name());
        if (active.containsKey(key)) {
            initiator.sendMessage("§eJá existe um cerco em andamento em §f" + snapshot.name() + "§e.");
            return false;
        }
        long now = System.currentTimeMillis();
        long lastEnd = cooldowns.getOrDefault(key, 0L);
        if (!admin && ObraSiegeMath.isCooldownActive(lastEnd, now)) {
            long remaining = ObraSiegeMath.remainingCooldownSeconds(lastEnd, now);
            initiator.sendMessage("§eCerco em espera por §f" + ObraSiegeMath.formatDuration(remaining) + "§e.");
            return false;
        }
        List<Player> defenders = defendersIn(snapshot);
        if (defenders.isEmpty()) {
            initiator.sendMessage("§cÉ preciso pelo menos 1 defensor online dentro da vila para iniciar o cerco.");
            return false;
        }
        Location spawnBase = findSafeSpawn(snapshot);
        if (spawnBase == null) {
            initiator.sendMessage("§cNão foi possível encontrar um ponto seguro fora da vila para os invasores.");
            return false;
        }
        TownBonuses bonuses = service.townBonuses(snapshot.name());
        boolean hasWall = bonuses.hasWall();
        BossBar bar = BossBar.bossBar(
                Component.text("§cCerco em " + snapshot.name()),
                1f,
                BossBar.Color.RED,
                BossBar.Overlay.PROGRESS
        );
        Siege siege = new Siege(snapshot.name(), key, snapshot, spawnBase, hasWall, bonuses.completedWorks(), bar);
        for (Player defender : defenders) {
            siege.participants.add(defender.getUniqueId());
            siege.activeDefenders.add(defender.getUniqueId());
            showBar(siege, defender);
            if (!hasWall) {
                defender.sendMessage("§e⚠ Esta vila ainda não possui muralha! O cerco será iniciado mesmo assim.");
            }
        }
        active.put(key, siege);
        ensureTask();
        spawnWave(siege, 0);
        return true;
    }

    void sendStatus(Player player, String townName) {
        if (player == null || townName == null || townName.isBlank()) {
            return;
        }
        TownSnapshot snapshot = service.town(townName);
        if (snapshot == null || snapshot.center() == null || snapshot.center().getWorld() == null) {
            player.sendMessage("§cVila não encontrada: §f" + townName);
            return;
        }
        String key = townKey(snapshot.name());
        Siege siege = active.get(key);
        if (siege != null) {
            pruneDeadLoadedMobs(siege);
            player.sendMessage("§c⚔ Cerco ativo em §f" + siege.town + "§7 • Onda §f"
                    + (siege.waveIndex + 1) + "/" + ObraSiegeMath.TOTAL_WAVES
                    + "§7 • Inimigos: §c" + siege.aliveMobs.size()
                    + "§7 • Tempo: §e" + formatClock(siege.remainingSeconds));
            return;
        }
        long lastEnd = cooldowns.getOrDefault(key, 0L);
        long now = System.currentTimeMillis();
        if (ObraSiegeMath.isCooldownActive(lastEnd, now)) {
            player.sendMessage("§e⚔ Cerco de §f" + snapshot.name() + "§e em espera: §f"
                    + ObraSiegeMath.formatDuration(ObraSiegeMath.remainingCooldownSeconds(lastEnd, now)));
            return;
        }
        boolean hasWall = service.townBonuses(snapshot.name()).hasWall();
        player.sendMessage("§a⚔ Cerco de §f" + snapshot.name() + "§a pronto para iniciar! "
                + (hasWall ? "§7(Muralha ativa)" : "§e(Sem muralha)"));
    }

    void openMenu(Player player, String townName) {
        if (player == null || townName == null || townName.isBlank()) {
            return;
        }
        TownSnapshot snapshot = service.town(townName);
        if (snapshot == null || snapshot.center() == null || snapshot.center().getWorld() == null) {
            player.sendMessage("§cVila não encontrada: §f" + townName);
            return;
        }
        String name = snapshot.name();
        String key = townKey(name);
        TownBonuses bonuses = service.townBonuses(name);
        boolean hasWall = bonuses.hasWall();
        boolean hasGuards = service.has(name, ObraWalls.GUARD);
        boolean hasTowers = service.has(name, ObraWalls.TOWER);
        int localTowers = countTowersNear(snapshot);
        int defenders = defendersIn(snapshot).size();
        SiegeReward reward = ObraSiegeMath.rewardFor(hasWall, Math.max(1, defenders), bonuses.completedWorks());

        ObraMenu.Holder holder = ObraMenu.create("Cerco da Muralha • " + name, 27);
        holder.getInventory().setItem(11, ObraMenu.item(Material.SHIELD, "§6Defesa da Vila", List.of(
                "§7Muralha: " + (hasWall ? "§aAtiva" : "§cAusente"),
                "§7Balistas/Torres: " + (hasTowers ? "§aAtivas §7(" + localTowers + ")" : "§7Inativas"),
                "§7Guardas: " + (hasGuards ? "§aAtivos" : "§7Inativos"),
                "§7Defensores na vila: §f" + defenders
        )));

        Siege current = active.get(key);
        long now = System.currentTimeMillis();
        long lastEnd = cooldowns.getOrDefault(key, 0L);
        boolean onCooldown = ObraSiegeMath.isCooldownActive(lastEnd, now);
        boolean canBypassCooldown = player.hasPermission("rpg.admin");
        boolean canManage = service.mayChoose(player, name) || canBypassCooldown;

        List<String> statusLore;
        Material statusIcon;
        if (current != null) {
            pruneDeadLoadedMobs(current);
            statusIcon = Material.IRON_SWORD;
            statusLore = List.of(
                    "§cCerco em andamento!",
                    "§7Onda: §f" + (current.waveIndex + 1) + "/" + ObraSiegeMath.TOTAL_WAVES,
                    "§7Inimigos vivos: §c" + current.aliveMobs.size(),
                    "§7Tempo restante: §e" + formatClock(current.remainingSeconds)
            );
        } else if (onCooldown) {
            statusIcon = Material.CLOCK;
            statusLore = List.of(
                    "§eEm espera (cooldown).",
                    "§7Próximo cerco em: §f"
                            + ObraSiegeMath.formatDuration(ObraSiegeMath.remainingCooldownSeconds(lastEnd, now))
            );
        } else {
            statusIcon = Material.BELL;
            statusLore = List.of(
                    "§aPronto para começar!",
                    "§7Ondas: §f" + ObraSiegeMath.TOTAL_WAVES,
                    "§7Limite: §f" + ObraSiegeMath.formatDuration(ObraSiegeMath.TIMEOUT_SECONDS)
            );
        }
        holder.getInventory().setItem(13, ObraMenu.item(statusIcon, "§eStatus do Cerco", statusLore));

        holder.getInventory().setItem(15, ObraMenu.item(Material.GOLD_INGOT, "§6Recompensa Esperada", List.of(
                "§7Moedas: §e" + reward.coins(),
                "§7XP bônus: §b" + reward.xpBonus(),
                "§7Item: §f" + reward.bonusAmount() + "x " + formatMaterial(reward.bonusItem()),
                "§8Entregue a todos os defensores na vitória"
        )));

        boolean startable = canManage && current == null && (!onCooldown || canBypassCooldown) && defenders >= 1;
        List<String> buttonLore = new ArrayList<>();
        if (startable) {
            if (!hasWall) {
                buttonLore.add("§eAviso: a vila ainda não tem muralha.");
            }
            buttonLore.add("§7Clique para tocar a trombeta e começar!");
        } else if (!canManage) {
            buttonLore.add("§cApenas o dono da vila ou admin pode iniciar.");
        } else if (current != null) {
            buttonLore.add("§cJá há um cerco ativo nesta vila.");
        } else if (onCooldown) {
            buttonLore.add("§eAguarde o fim do cooldown.");
        } else {
            buttonLore.add("§cÉ preciso 1 defensor online na vila.");
        }
        if (startable) {
            ObraMenu.button(holder, 22,
                    ObraMenu.item(Material.EMERALD_BLOCK, "§a§lIniciar Cerco!", buttonLore),
                    shift -> {
                        player.closeInventory();
                        startSiege(player, name);
                    });
        } else {
            holder.getInventory().setItem(22,
                    ObraMenu.item(Material.BARRIER, "§cIndisponível", buttonLore));
        }

        player.openInventory(holder.getInventory());
    }

    // ---- loop & waves -------------------------------------------------------

    private void ensureTask() {
        if (task == null) {
            task = Bukkit.getScheduler().runTaskTimer(plugin, this::tickAll, 20L, 20L);
        }
    }

    private void tickAll() {
        for (Siege siege : List.copyOf(active.values())) {
            tick(siege);
        }
        if (active.isEmpty() && task != null) {
            task.cancel();
            task = null;
        }
    }

    private void tick(Siege siege) {
        if (siege.ended) {
            return;
        }
        siege.remainingSeconds--;
        if (siege.remainingSeconds <= 0) {
            for (Player player : onlineParticipants(siege)) {
                player.sendMessage("§c⚔ Tempo esgotado! O cerco em §f" + siege.town + "§c foi encerrado sem recompensa.");
            }
            endSiege(siege, false);
            return;
        }
        for (Player player : siege.world.getPlayers()) {
            boolean inside = siege.inside(player.getLocation());
            if (inside) {
                siege.participants.add(player.getUniqueId());
                if (!player.isDead()) {
                    siege.activeDefenders.add(player.getUniqueId());
                }
                showBar(siege, player);
            } else if (siege.viewers.remove(player.getUniqueId())) {
                player.hideBossBar(siege.bar);
            }
        }
        pruneDeadLoadedMobs(siege);
        if (siege.nextWaveCountdown > 0) {
            siege.nextWaveCountdown--;
            updateBar(siege);
            if (siege.nextWaveCountdown == 0) {
                spawnWave(siege, siege.waveIndex + 1);
            }
            return;
        }
        if (siege.aliveMobs.isEmpty()) {
            checkWaveAdvance(siege);
            return;
        }
        for (UUID mobId : List.copyOf(siege.aliveMobs)) {
            Entity loaded = Bukkit.getEntity(mobId);
            if (loaded instanceof Mob mob && mob.isValid() && !isValidTarget(siege, mob.getTarget())) {
                LivingEntity next = nearestTarget(siege, mob.getLocation());
                if (next != null) {
                    mob.setTarget(next);
                }
            }
        }
        updateBar(siege);
    }

    private void spawnWave(Siege siege, int waveIndex) {
        siege.waveIndex = waveIndex;
        int defenderCount = Math.max(1, onlineDefendersCount(siege));
        List<WaveMob> specs = ObraSiegeMath.waveSpec(waveIndex, defenderCount, siege.hasWall);
        int spawned = 0;
        for (WaveMob spec : specs) {
            for (int i = 0; i < spec.count(); i++) {
                LivingEntity mob = spawnMob(siege, spec, spawned);
                if (mob != null) {
                    siege.aliveMobs.add(mob.getUniqueId());
                    spawned++;
                }
            }
        }
        siege.waveTotalMobs = Math.max(1, spawned);
        if (spawned == 0) {
            plugin.getLogger().warning("ObraSiege: nenhum mob pôde ser spawnado na onda " + (waveIndex + 1)
                    + " de " + siege.town);
            endSiege(siege, false);
            return;
        }
        String subtitle = "§fOnda " + (waveIndex + 1) + "/" + ObraSiegeMath.TOTAL_WAVES
                + " • " + spawned + " invasores";
        for (Player player : onlineParticipants(siege)) {
            showBar(siege, player);
            player.showTitle(Title.title(Component.text("§c⚔ Cerco na Muralha!"), Component.text(subtitle)));
            player.playSound(player.getLocation(), Sound.EVENT_RAID_HORN, 1f, 1f);
        }
        updateBar(siege);
    }

    private void checkWaveAdvance(Siege siege) {
        if (siege.ended || siege.nextWaveCountdown > 0) {
            return;
        }
        pruneDeadLoadedMobs(siege);
        if (!siege.aliveMobs.isEmpty()) {
            return;
        }
        if (siege.waveIndex + 1 >= ObraSiegeMath.TOTAL_WAVES) {
            victory(siege);
            return;
        }
        siege.nextWaveCountdown = NEXT_WAVE_DELAY_SECONDS;
        for (Player player : onlineParticipants(siege)) {
            player.showTitle(Title.title(
                    Component.text("§aOnda " + (siege.waveIndex + 1) + " defendida!"),
                    Component.text("§fPróxima onda em " + NEXT_WAVE_DELAY_SECONDS + "s")
            ));
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.3f);
        }
        updateBar(siege);
    }

    private void victory(Siege siege) {
        List<Player> winners = eligibleWinners(siege);
        int teamSize = Math.max(1, winners.size());
        SiegeReward reward = ObraSiegeMath.rewardFor(siege.hasWall, teamSize, siege.completedWorks);
        Material bonusMaterial = Material.matchMaterial(reward.bonusItem());
        for (Player player : winners) {
            boolean paidCoins = false;
            if (plugin.getVaultHook().isEnabled() && reward.coins() > 0) {
                paidCoins = plugin.getVaultHook().deposit(player, reward.coins());
                if (!paidCoins) {
                    plugin.getLogger().warning("ObraSiege: falha ao depositar " + reward.coins()
                            + " moedas para " + player.getName() + " em " + siege.town);
                }
            }
            if (reward.xpBonus() > 0) {
                player.giveExp(reward.xpBonus());
            }
            if (bonusMaterial != null && bonusMaterial.isItem() && reward.bonusAmount() > 0) {
                ObraItems.give(player, new ItemStack(bonusMaterial, reward.bonusAmount()));
            }
            String coinText = paidCoins ? "+" + reward.coins() + " moedas • " : "";
            player.showTitle(Title.title(
                    Component.text("§6★ Cerco Vencido! ★"),
                    Component.text("§f" + coinText + "+" + reward.xpBonus() + " XP")
            ));
            player.sendMessage("§a⚔ Vitória em §f" + siege.town + "§a! Recompensa: "
                    + (paidCoins ? "§e" + reward.coins() + " moedas§a, " : "")
                    + "§b" + reward.xpBonus() + " XP§a e §f" + reward.bonusAmount() + "x "
                    + formatMaterial(reward.bonusItem()) + "§a.");
            player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
            launchFirework(player.getLocation().add(0, 1, 0));
        }
        cooldowns.put(siege.key, System.currentTimeMillis());
        saveCooldowns();
        endSiege(siege, true);
    }

    private void pruneDeadLoadedMobs(Siege siege) {
        siege.aliveMobs.removeIf(id -> {
            Entity entity = Bukkit.getEntity(id);
            return entity != null && entity.isDead();
        });
    }

    private List<Player> eligibleWinners(Siege siege) {
        List<Player> out = new ArrayList<>();
        for (UUID id : siege.activeDefenders) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && player.isOnline() && siege.world.equals(player.getWorld())
                    && siege.inside(player.getLocation())) {
                out.add(player);
            }
        }
        return out;
    }

    private void endSiege(Siege siege, boolean won) {
        if (siege.ended) {
            return;
        }
        siege.ended = true;
        active.remove(siege.key);
        for (UUID id : List.copyOf(siege.viewers)) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                player.hideBossBar(siege.bar);
            }
        }
        siege.viewers.clear();
        for (UUID mobId : List.copyOf(siege.aliveMobs)) {
            Entity loaded = Bukkit.getEntity(mobId);
            if (loaded != null) {
                loaded.remove();
            }
        }
        siege.aliveMobs.clear();
        for (Entity entity : List.copyOf(siege.world.getEntities())) {
            if (siege.key.equals(entity.getPersistentDataContainer().get(siegeKey, PersistentDataType.STRING))) {
                entity.remove();
            }
        }
        if (!won && siege.remainingSeconds > 0) {
            for (Player player : onlineParticipants(siege)) {
                player.sendMessage("§7⚔ O cerco em §f" + siege.town + "§7 foi encerrado.");
            }
        }
    }

    // ---- spawning & mobs ----------------------------------------------------

    private LivingEntity spawnMob(Siege siege, WaveMob spec, int index) {
        EntityType entityType;
        try {
            entityType = EntityType.valueOf(spec.entityTypeName().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            plugin.getLogger().warning("ObraSiege: tipo de mob inválido: " + spec.entityTypeName());
            return null;
        }
        Class<? extends Entity> entityClass = entityType.getEntityClass();
        if (entityClass == null || !Mob.class.isAssignableFrom(entityClass)) {
            return null;
        }
        double angle = index * 1.1;
        int offsetX = (int) Math.round(Math.cos(angle) * SPAWN_SPREAD);
        int offsetZ = (int) Math.round(Math.sin(angle) * SPAWN_SPREAD);
        Location at = safeColumn(siege.world, siege.spawnBase.getBlockX() + offsetX,
                siege.spawnBase.getBlockZ() + offsetZ);
        if (at == null) {
            at = siege.spawnBase.clone();
        }
        at.setDirection(siege.center.toVector().subtract(at.toVector()));
        Mob mob = siege.world.spawn(at, entityClass.asSubclass(Mob.class),
                m -> dressMob(m, siege, spec), SpawnReason.SPAWNER);
        if (!mob.isValid()) {
            return null;
        }
        LivingEntity target = nearestTarget(siege, mob.getLocation());
        if (target != null) {
            mob.setTarget(target);
        }
        return mob;
    }

    private void dressMob(Mob mob, Siege siege, WaveMob spec) {
        mob.getPersistentDataContainer().set(siegeKey, PersistentDataType.STRING, siege.key);
        mob.setPersistent(false);
        mob.setRemoveWhenFarAway(false);
        mob.setCanPickupItems(false);
        if (mob instanceof Ageable ageable) {
            ageable.setAdult();
        }
        AttributeInstance maxHealth = mob.getAttribute(Attribute.MAX_HEALTH);
        if (maxHealth != null && spec.healthMultiplier() > 0 && spec.healthMultiplier() != 1.0) {
            double newMax = Math.max(1.0, maxHealth.getBaseValue() * spec.healthMultiplier());
            maxHealth.setBaseValue(newMax);
            mob.setHealth(newMax);
        }
        AttributeInstance followRange = mob.getAttribute(Attribute.FOLLOW_RANGE);
        if (followRange != null) {
            followRange.setBaseValue(Math.max(followRange.getBaseValue(), siege.radius + 32));
        }
        if (spec.armored()) {
            EntityEquipment eq = mob.getEquipment();
            if (eq != null) {
                eq.setHelmet(new ItemStack(Material.IRON_HELMET));
                eq.setChestplate(new ItemStack(Material.IRON_CHESTPLATE));
                eq.setLeggings(new ItemStack(Material.CHAINMAIL_LEGGINGS));
                eq.setBoots(new ItemStack(Material.IRON_BOOTS));
                for (EquipmentSlot slot : List.of(EquipmentSlot.HAND, EquipmentSlot.HEAD,
                        EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
                    eq.setDropChance(slot, 0f);
                }
            }
        }
        String label = switch (spec.entityTypeName().toUpperCase(Locale.ROOT)) {
            case "RAVAGER" -> "§4§lDestruidor do Cerco";
            case "WITHER_SKELETON" -> "§4§lCapitão do Cerco";
            case "VINDICATOR" -> "§cSaqueador Vingador";
            case "PILLAGER" -> "§cArqueiro do Cerco";
            default -> "§cInvasor do Cerco";
        };
        mob.customName(Component.text(label));
        mob.setCustomNameVisible(true);
    }

    private Location findSafeSpawn(TownSnapshot snapshot) {
        World world = snapshot.center().getWorld();
        int cx = snapshot.center().getBlockX();
        int cz = snapshot.center().getBlockZ();
        int radius = snapshot.radius();

        List<NpcPoi> pois = service.townNpcPois(snapshot.name(), world, cx, cz, radius);
        double avgDx = 0;
        double avgDz = 0;
        if (!pois.isEmpty()) {
            for (NpcPoi poi : pois) {
                if (poi.at() != null) {
                    avgDx += poi.at().getBlockX() - cx;
                    avgDz += poi.at().getBlockZ() - cz;
                }
            }
            avgDx /= pois.size();
            avgDz /= pois.size();
        }
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        double finalAvgDx = avgDx;
        double finalAvgDz = avgDz;
        List<int[]> ordered = new ArrayList<>(List.of(dirs));
        if (!pois.isEmpty()) {
            // Prefere o lado mais próximo de um POI/portão, mas sempre fora do raio da vila.
            ordered.sort((a, b) -> Double.compare(
                    b[0] * finalAvgDx + b[1] * finalAvgDz,
                    a[0] * finalAvgDx + a[1] * finalAvgDz
            ));
        }
        // Prefer already-loaded chunks to avoid synchronous chunk loads on the main thread.
        for (boolean onlyLoaded : new boolean[]{true, false}) {
            for (int extra : new int[]{6, 8, 10, 12}) {
                int dist = radius + extra;
                for (int[] dir : ordered) {
                    int x = cx + dir[0] * dist;
                    int z = cz + dir[1] * dist;
                    if (onlyLoaded && !world.isChunkLoaded(x >> 4, z >> 4)) {
                        continue;
                    }
                    Location candidate = safeColumn(world, x, z);
                    if (candidate != null) {
                        return candidate;
                    }
                }
            }
        }
        return null;
    }

    private Location safeColumn(World world, int x, int z) {
        int y = world.getHighestBlockYAt(x, z);
        if (y <= world.getMinHeight() + 1 || y >= world.getMaxHeight() - 3) {
            return null;
        }
        Block ground = world.getBlockAt(x, y, z);
        Material mat = ground.getType();
        if (!mat.isSolid() || mat == Material.LAVA || mat == Material.WATER || mat == Material.MAGMA_BLOCK
                || mat == Material.CACTUS || mat == Material.FIRE || mat == Material.CAMPFIRE
                || mat == Material.SOUL_CAMPFIRE) {
            return null;
        }
        if (!world.getBlockAt(x, y + 1, z).isPassable() || !world.getBlockAt(x, y + 2, z).isPassable()) {
            return null;
        }
        return new Location(world, x + 0.5, y + 1.0, z + 0.5);
    }

    // ---- targets & helpers --------------------------------------------------

    private List<Player> defendersIn(TownSnapshot snapshot) {
        World world = snapshot.center().getWorld();
        int cx = snapshot.center().getBlockX();
        int cz = snapshot.center().getBlockZ();
        int limit = snapshot.radius() + DEFENDER_PADDING;
        List<Player> out = new ArrayList<>();
        for (Player player : world.getPlayers()) {
            if (!player.isDead()
                    && Math.max(Math.abs(player.getLocation().getBlockX() - cx),
                    Math.abs(player.getLocation().getBlockZ() - cz)) <= limit) {
                out.add(player);
            }
        }
        return out;
    }

    private int onlineDefendersCount(Siege siege) {
        int count = 0;
        for (Player player : siege.world.getPlayers()) {
            if (!player.isDead() && siege.inside(player.getLocation())) {
                count++;
            }
        }
        return count;
    }

    private List<Player> onlineParticipants(Siege siege) {
        List<Player> out = new ArrayList<>();
        for (UUID id : siege.participants) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && player.isOnline()) {
                out.add(player);
            }
        }
        return out;
    }

    private boolean isValidTarget(Siege siege, LivingEntity target) {
        if (target == null || !target.isValid() || target.isDead()) {
            return false;
        }
        if (target instanceof Player player) {
            return siege.inside(player.getLocation());
        }
        return isGuardOf(siege, target);
    }

    private boolean isGuardOf(Siege siege, LivingEntity entity) {
        for (Person person : service.people().all()) {
            if (person.town().equalsIgnoreCase(siege.town) && person.role().equals(ObraWalls.GUARD)) {
                LivingEntity body = service.people().body(person.tag());
                if (body != null && body.getUniqueId().equals(entity.getUniqueId())) {
                    return true;
                }
            }
        }
        return false;
    }

    private LivingEntity nearestTarget(Siege siege, Location from) {
        LivingEntity best = null;
        double bestDist = Double.MAX_VALUE;
        for (Player player : siege.world.getPlayers()) {
            if (!player.isDead() && siege.inside(player.getLocation())) {
                double d = player.getLocation().distanceSquared(from);
                if (d < bestDist) {
                    bestDist = d;
                    best = player;
                }
            }
        }
        if (best != null) {
            return best;
        }
        for (Person person : service.people().all()) {
            if (person.town().equalsIgnoreCase(siege.town) && person.role().equals(ObraWalls.GUARD)) {
                LivingEntity body = service.people().body(person.tag());
                if (body != null && body.isValid()) {
                    double d = body.getLocation().distanceSquared(from);
                    if (d < bestDist) {
                        bestDist = d;
                        best = body;
                    }
                }
            }
        }
        return best;
    }

    private int countTowersNear(TownSnapshot snapshot) {
        int limit = snapshot.radius() + 12;
        int cx = snapshot.center().getBlockX();
        int cz = snapshot.center().getBlockZ();
        int count = 0;
        for (Location tower : service.towers()) {
            if (tower.getWorld().equals(snapshot.center().getWorld())
                    && Math.abs(tower.getBlockX() - cx) <= limit
                    && Math.abs(tower.getBlockZ() - cz) <= limit) {
                count++;
            }
        }
        return count;
    }

    private void showBar(Siege siege, Player player) {
        if (siege.viewers.add(player.getUniqueId())) {
            player.showBossBar(siege.bar);
        }
    }

    private void updateBar(Siege siege) {
        if (siege.nextWaveCountdown > 0) {
            siege.bar.name(Component.text("§eCerco em " + siege.town
                    + " • Próxima onda em " + siege.nextWaveCountdown + "s"
                    + " • " + formatClock(siege.remainingSeconds)));
            siege.bar.color(BossBar.Color.YELLOW);
            siege.bar.progress(Math.clamp(siege.nextWaveCountdown / (float) NEXT_WAVE_DELAY_SECONDS, 0f, 1f));
            return;
        }
        int alive = siege.aliveMobs.size();
        float progress = Math.clamp(alive / (float) Math.max(1, siege.waveTotalMobs), 0f, 1f);
        siege.bar.name(Component.text("§cCerco em " + siege.town
                + " • Onda " + (siege.waveIndex + 1) + "/" + ObraSiegeMath.TOTAL_WAVES
                + " • " + alive + (alive == 1 ? " inimigo" : " inimigos")
                + " • " + formatClock(siege.remainingSeconds)));
        siege.bar.color(BossBar.Color.RED);
        siege.bar.progress(progress);
    }

    private void launchFirework(Location at) {
        Firework rocket = at.getWorld().spawn(at, Firework.class);
        rocket.getPersistentDataContainer().set(siegeKey, PersistentDataType.STRING, "firework");
        var meta = rocket.getFireworkMeta();
        meta.addEffect(FireworkEffect.builder()
                .withColor(Color.ORANGE, Color.YELLOW)
                .with(FireworkEffect.Type.STAR)
                .build());
        meta.setPower(1);
        rocket.setFireworkMeta(meta);
    }

    private void purgeOrphanMobs() {
        if (Bukkit.getServer() == null) {
            return;
        }
        World world = service.world();
        if (world == null) {
            return;
        }
        for (Entity entity : List.copyOf(world.getEntities())) {
            if (owns(entity)) {
                entity.remove();
            }
        }
    }

    private void loadCooldowns() {
        cooldowns.clear();
        if (!cooldownFile.isFile()) {
            return;
        }
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().pathSeparator('/');
        try {
            yaml.load(cooldownFile);
        } catch (IOException | org.bukkit.configuration.InvalidConfigurationException e) {
            plugin.getLogger().warning("Falha ao ler obra-siege.yml: " + e.getMessage());
            return;
        }
        for (String key : yaml.getKeys(false)) {
            long value = yaml.getLong(key, 0L);
            if (value > 0L) {
                cooldowns.put(key.toLowerCase(Locale.ROOT), value);
            }
        }
    }

    private void saveCooldowns() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().pathSeparator('/');
        long now = System.currentTimeMillis();
        for (Map.Entry<String, Long> entry : cooldowns.entrySet()) {
            if (ObraSiegeMath.isCooldownActive(entry.getValue(), now)) {
                yaml.set(entry.getKey(), entry.getValue());
            }
        }
        File parent = cooldownFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            plugin.getLogger().warning("Não foi possível criar diretório para obra-siege.yml");
            return;
        }
        File tmp = new File(parent, cooldownFile.getName() + ".tmp");
        byte[] bytes = yaml.saveToString().getBytes(StandardCharsets.UTF_8);
        try {
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(bytes);
                out.flush();
                out.getFD().sync();
            }
            try {
                Files.move(tmp.toPath(), cooldownFile.toPath(),
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp.toPath(), cooldownFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Falha ao salvar obra-siege.yml: " + e.getMessage());
        }
    }

    private Siege siegeOf(Entity entity) {
        if (entity == null) {
            return null;
        }
        String key = entity.getPersistentDataContainer().get(siegeKey, PersistentDataType.STRING);
        return key == null ? null : active.get(key);
    }

    private static String townKey(String townName) {
        return townName.trim().toLowerCase(Locale.ROOT);
    }

    private static String formatClock(int totalSeconds) {
        int safe = Math.max(0, totalSeconds);
        return String.format(Locale.ROOT, "%d:%02d", safe / 60, safe % 60);
    }

    private static String formatMaterial(String materialName) {
        return materialName == null ? "" : materialName.replace('_', ' ').toLowerCase(Locale.ROOT);
    }

    // ---- safety listeners ---------------------------------------------------

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent event) {
        if (owns(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChangeBlock(EntityChangeBlockEvent event) {
        if (owns(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteract(EntityInteractEvent event) {
        if (owns(event.getEntity()) && event.getBlock().getType() == Material.FARMLAND) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        Entity damager = event.getDamager();
        Entity directSource = damager instanceof Projectile p && p.getShooter() instanceof Entity shooter
                ? shooter : damager;
        if (damager instanceof Firework && owns(damager)) {
            event.setCancelled(true);
            return;
        }
        if (owns(event.getEntity()) && owns(directSource)) {
            event.setCancelled(true);
            return;
        }
        if (directSource instanceof Player player) {
            Siege siege = siegeOf(event.getEntity());
            if (siege != null) {
                siege.activeDefenders.add(player.getUniqueId());
                siege.participants.add(player.getUniqueId());
            }
        }
    }

    @EventHandler
    public void onChunkLoad(ChunkLoadEvent event) {
        World world = service.world();
        if (world == null || !world.equals(event.getWorld())) {
            return;
        }
        for (Entity entity : event.getChunk().getEntities()) {
            String key = entity.getPersistentDataContainer().get(siegeKey, PersistentDataType.STRING);
            if (key == null || "firework".equals(key)) {
                continue;
            }
            Siege siege = active.get(key);
            if (siege == null || !siege.aliveMobs.contains(entity.getUniqueId())) {
                entity.remove();
            }
        }
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onDeath(EntityDeathEvent event) {
        if (!owns(event.getEntity())) {
            return;
        }
        event.getDrops().clear();
        event.setDroppedExp(Math.min(event.getDroppedExp(), MAX_DROPPED_EXP));
        Siege siege = siegeOf(event.getEntity());
        if (siege != null) {
            siege.aliveMobs.remove(event.getEntity().getUniqueId());
            checkWaveAdvance(siege);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onTarget(EntityTargetLivingEntityEvent event) {
        Siege siege = siegeOf(event.getEntity());
        if (siege == null) {
            return;
        }
        LivingEntity target = event.getTarget();
        if (isValidTarget(siege, target)) {
            return;
        }
        LivingEntity next = nearestTarget(siege, event.getEntity().getLocation());
        if (next != null) {
            event.setTarget(next);
        } else {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        for (Siege siege : active.values()) {
            if (siege.viewers.remove(id)) {
                event.getPlayer().hideBossBar(siege.bar);
            }
        }
    }
}
