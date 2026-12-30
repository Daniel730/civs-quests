package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.hook.CivsHook;
import dev.daniel730.rpgserver.hook.CivsHook.TownGrowth;
import dev.daniel730.rpgserver.obra.ObraDefinition.Stage;
import dev.daniel730.rpgserver.obra.ObraState.Work;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** Chest menus of the master builder: the town's buildings with their levels, choices and deliveries. */
final class ObraMenu {

    static final class Holder implements InventoryHolder {
        private Inventory inventory;
        /** Slot to click action; the boolean tells whether shift was held. */
        final Map<Integer, Consumer<Boolean>> actions = new HashMap<>();

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private final ObraService service;
    private final CivsDesigner designer;

    /** Plans that players went to look at. */
    private final Map<UUID, CivsTown.Proposal> plans = new HashMap<>();

    ObraMenu(ObraService service, CivsDesigner designer) {
        this.service = service;
        this.designer = designer;
    }

    static Holder create(String title, int size) {
        Holder holder = new Holder();
        holder.inventory = Bukkit.createInventory(holder, size, Component.text(title));
        ItemStack pane = item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < size; i++) {
            holder.inventory.setItem(i, pane);
        }
        return holder;
    }

    static ItemStack item(Material material, String name, List<String> lore) {
        ItemStack item = new ItemStack(material);
        item.editMeta(meta -> {
            meta.displayName(text(name));
            meta.lore(lore.stream().map(ObraMenu::text).toList());
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        });
        return item;
    }

    static Component text(String legacy) {
        return Component.text(legacy).decoration(TextDecoration.ITALIC, false);
    }

    /** Something said, in lines that fit a menu. */
    static List<Component> wrap(Component said) {
        List<Component> out = new ArrayList<>();
        StringBuilder line = new StringBuilder("§f\"");
        for (String word : PlainTextComponentSerializer.plainText().serialize(said).split(" ")) {
            if (line.length() + word.length() > 42) {
                out.add(text(line.toString()));
                line = new StringBuilder("§f");
            }
            line.append(word).append(' ');
        }
        out.add(text(line.toString().trim() + "\""));
        return out;
    }

    static void button(Holder holder, int slot, ItemStack item, Consumer<Boolean> action) {
        holder.inventory.setItem(slot, item);
        holder.actions.put(slot, action);
    }

    // ---- buildings ----------------------------------------------------------

    /** Kinds of building of a town, one row per ring. */
    void openList(Player player, String town) {
        List<ObraDefinition> obras = service.obras(town);
        int rings = obras.stream().mapToInt(ObraDefinition::ring).max().orElse(1);
        int size = Math.min(54, (rings + 2) * 9);
        Holder holder = create("Obras de " + town, size);
        for (int ring = 1; ring <= Math.min(rings, 4); ring++) {
            Map<String, List<ObraDefinition>> kinds = new LinkedHashMap<>();
            for (ObraDefinition obra : obras) {
                if (obra.ring() == ring) {
                    kinds.computeIfAbsent(obra.category(), k -> new ArrayList<>()).add(obra);
                }
            }
            int slot = (ring - 1) * 9 + Math.max(0, 5 - kinds.size());
            for (Map.Entry<String, List<ObraDefinition>> kind : kinds.entrySet()) {
                List<ObraDefinition> designs = kind.getValue();
                ObraDefinition shown = designs.stream().filter(o -> service.begun(town, o)).findFirst()
                        .orElse(designs.get(0));
                if (designs.size() == 1) {
                    button(holder, slot, item(shown.icon(), "§6" + shown.name(), listLore(town, shown)),
                            shift -> openObra(player, town, shown));
                } else {
                    button(holder, slot, item(shown.icon(), "§6" + service.kind(kind.getKey()).name(),
                            designLore(town, designs)), shift -> openDesigns(player, town, shown));
                }
                slot += kinds.size() > 5 ? 1 : 2;
            }
        }
        spheres(player, holder, size - 2);
        holder.inventory.setItem(size - 4, ring(player, town));
        if (!service.unplacedKinds(town).isEmpty() || service.growthNeeds(player, town) != null) {
            button(holder, size - 7, item(Material.OAK_FENCE, "§eLugares guardados",
                    List.of("§7O mestre guarda lugar primeiro para as obras", "§7grandes e para o que a vila precisa",
                            "§7para crescer, e só depois para o resto.", "§8Clique para ver ou liberar")),
                    shift -> service.measureLots(town, () -> lotsMenu(player, town)));
        }
        if (designer.enabled() && service.mayChoose(player, town)) {
            button(holder, size - 3, item(Material.PISTON, "§aReorganizar a vila", List.of(
                    "§7O mestre muda as construções de lugar", "§7e abre espaço para as obras grandes.",
                    "§7Nada se perde e dá para desfazer.", "§8Clique para ver")), shift -> openTidy(player, town));
        }
        boolean autoOn = service.prefersAutoPath(player);
        button(holder, size - 5, item(Material.DIRT_PATH, "§aCaminhos da vila", List.of(
                "§7Auto-caminhos: " + (autoOn ? "§aLIGADO" : "§7DESLIGADO"),
                "§7Clique: ligar sua posição à vila/estrada",
                "§7Shift + clique: ligar/desligar automático",
                "§8Use /obra caminhos desfazer para reverter")), shift -> {
            if (shift) {
                service.togglePrefersAutoPath(player);
                player.playSound(player.getLocation(), org.bukkit.Sound.UI_BUTTON_CLICK, 0.4f, 1.3f);
                openList(player, town);
            } else {
                player.closeInventory();
                service.connectNearestPath(player, town);
            }
        });
        if (designer.enabled()) {
            button(holder, size - 8, item(Material.WRITABLE_BOOK, "§bConstruções do Civs", List.of(
                    "§7Casas, lojas, fazendas e oficinas prontas,", "§7no estilo e nos blocos que você escolher.",
                    "§8Clique para ver")), shift -> designer.menu().openItems(player));
            int models = service.models(town);
            button(holder, size - 6, item(Material.LANTERN, "§aObras pequenas: "
                    + (service.smallCount(town) - models), List.of(
                    "§7Casas de moradores, hortas, praças,", "§7jardins, pontes e postes de luz.",
                    "§7Enchem a vila e ajudam a abrir o próximo anel.",
                    "§7Os modelos do Civs também contam (" + models + ").", "§8Clique para escolher")),
                    shift -> openSmall(player, town));
        }
        player.openInventory(holder.inventory);
    }

    /** The dragon balls and, with all of them, the way to call Shenlong. */
    private void spheres(Player player, Holder holder, int slot) {
        int balls = service.spheres();
        List<String> lore = new ArrayList<>(List.of("§7Castelos, muralhas e monumentos guardam uma",
                "§7esfera por anel. Contam as de todas as vilas."));
        service.towns().stream().filter(t -> service.spheres(t.name()) > 0)
                .forEach(t -> lore.add("§8• §f" + t.name() + ": §6" + service.spheres(t.name())));
        boolean locked = service.dragon().locked();
        boolean ready = locked && balls >= ObraDragon.BALLS;
        lore.add(ready ? "§aClique para chamar o Shenlong!" : locked ? "§7Com as sete, o Shenlong abre o End."
                : "§aO End está aberto.");
        ItemStack icon = item(ready ? Material.DRAGON_HEAD : Material.ORANGE_DYE, "§6Esferas do dragão: " + balls
                + "/" + ObraDragon.BALLS, lore);
        holder.inventory.setItem(slot, icon);
        if (ready) {
            holder.actions.put(slot, shift -> {
                player.closeInventory();
                service.dragon().summon(player);
            });
        }
    }

    /** What the town needs before it may grow. */
    private ItemStack ring(Player player, String town) {
        int ring = service.currentRing(town);
        List<String> growth = new ArrayList<>(growth(service.growth(player, town)));
        int bosses = growth.isEmpty() ? 0 : service.bossesToGrow(town);
        if (bosses > 0) {
            int fallen = service.bossesDefeated(town);
            growth.add(mark(fallen >= bosses) + "Chefes da semana: " + Math.min(fallen, bosses) + "/" + bosses);
        }
        if (ring == 0) {
            return item(Material.LIME_DYE, "§a✔ Todos os anéis abertos estão completos",
                    growth.isEmpty() ? List.of("§7A vila já pode crescer.") : growth);
        }
        List<String> lore = new ArrayList<>(List.of("§7Falta para completar:"));
        service.missing(town, ring).forEach(m -> lore.add("§8• §f" + m));
        lore.addAll(growth);
        return item(Material.TARGET, "§eAnel " + ring + " da vila", lore);
    }

    /** Everything else that Civs asks before the town becomes the next type. */
    static List<String> growth(TownGrowth g) {
        if (g == null) {
            return List.of();
        }
        List<String> lore = new ArrayList<>(List.of("§7Para virar §6" + g.name() + "§7:",
                mark(g.residents() >= g.residentsNeeded()) + "Moradores: " + g.residents() + "/"
                        + g.residentsNeeded(),
                mark(g.balance() >= g.price()) + "Suas moedas para a planta: " + coins(g.balance()) + "/"
                        + coins(g.price())));
        if (g.refund() > 0) {
            lore.add("§8  o banco da vila devolve " + coins(g.refund()));
        }
        g.buildings().forEach((name, n) -> lore.add(mark(false) + n + "x " + name + " §7(Civs)"));
        return lore;
    }

    private static String mark(boolean done) {
        return done ? "§a✔ §f" : "§c✖ §f";
    }

    private static String coins(double amount) {
        return String.format(Locale.GERMANY, "%,d", (long) Math.floor(amount));
    }

    private void lotsMenu(Player player, String town) {
        if (!designer.enabled()) {
            openLots(player, town, CivsTown.Room.NONE);
            return;
        }
        designer.planner().room(player, town, room -> {
            if (player.isOnline()) {
                openLots(player, town, room);
            }
        });
    }

    /** What the town needs to become the next type, each with its plot; the owner lets them go or asks again. */
    private void needs(Holder holder, int slot, Player player, String town, CivsTown.Room room) {
        CivsHook.GrowthNeeds next = service.growthNeeds(player, town);
        if (next == null) {
            return;
        }
        boolean owner = service.mayChoose(player, town);
        Map<String, String> names = new LinkedHashMap<>();
        next.buildings().forEach(n -> names.put(n.key(), n.count() + "x " + n.name()));
        if (next.residents() > 0) {
            names.put(ObraNeeds.HOMES, "Casas para mais " + next.residents() + " moradores");
        }
        for (Map.Entry<String, String> e : names.entrySet().stream().limit(9).toList()) {
            String key = e.getKey();
            String old = next.buildings().stream().filter(n -> n.key().equals(key)).map(CivsHook.GrowthNeed::replaces)
                    .filter(java.util.Objects::nonNull).findFirst().orElse(null);
            boolean released = service.lotReleased(town, ObraNeeds.MARK + key);
            List<String> lore = new ArrayList<>(List.of("§7Para virar §6" + next.next()));
            Material icon = Material.LIME_CONCRETE;
            if (old != null) {
                lore.add("§a✔ §7Fica no lugar de §f" + old + "§7, não gasta terreno.");
            } else if (released) {
                icon = Material.LIGHT_GRAY_CONCRETE;
                lore.add("§7Terreno liberado, nada guardado.");
            } else {
                room.reserved().stream().filter(t -> room.kept().plots().get(t.id()).key().equals(key)).forEach(t ->
                        lore.add("§a✔ §7Lote " + size(t) + " em §f" + at(t)));
                List<ObraNeeds.Need> open = room.kept().open().stream().filter(n -> n.key().equals(key)).toList();
                if (!open.isEmpty()) {
                    icon = Material.YELLOW_CONCRETE;
                    lore.add("§e✖ §7Falta" + (open.size() == 1 ? " 1 lote" : "m " + open.size() + " lotes") + " de "
                            + open.get(0).side() + "x" + open.get(0).side() + ".");
                    lore.add("§7Reorganizar a vila > Preparar lotes prontos");
                }
            }
            if (old != null || !owner) {
                holder.inventory.setItem(slot++, item(icon, "§f" + e.getValue(), lore));
                continue;
            }
            lore.add("§8Clique para " + (released ? "guardar de novo" : "liberar o terreno"));
            button(holder, slot++, item(icon, "§f" + e.getValue(), lore), shift -> {
                service.toggleNeed(player, town, key);
                lotsMenu(player, town);
            });
        }
    }

    private static String size(ObraMasterPlan.Terrace t) {
        return ObraPlots.side(t) + "x" + ObraPlots.side(t);
    }

    private static String at(ObraMasterPlan.Terrace t) {
        return (t.area().minX() + t.area().maxX()) / 2 + ", " + (t.targetY() + 1) + ", "
                + (t.area().minZ() + t.area().maxZ()) / 2;
    }

    /** One line for each building that the town needs to grow: where it goes, or that there is no room. */
    private static List<String> growing(CivsTown.Room room) {
        List<String> lore = new ArrayList<>();
        room.reserved().forEach(t -> lore.add("§d✔ §7Guardado para §f" + room.kept().plots().get(t.id()).name() + "§7: "
                + size(t) + " em " + at(t)));
        ObraNeeds.count(room.kept().open()).forEach((name, n) -> lore.add("§c✖ §7Sem terreno livre para §f" + n + "x "
                + name));
        return lore;
    }

    /** Ground kept for each great building; the owner lets it go or asks for it again. */
    private void openLots(Player player, String town, CivsTown.Room room) {
        Holder holder = create("Lugares guardados", 36);
        needs(holder, 18, player, town, room);
        boolean owner = service.mayChoose(player, town);
        int slot = 9;
        for (String category : service.unplacedKinds(town).stream().limit(9).toList()) {
            String name = "§f" + service.kind(category).name();
            ObraLots.Lot lot = service.lots(town).stream().filter(l -> l.category().equals(category)).findFirst()
                    .orElse(null);
            List<String> lore = new ArrayList<>();
            if (lot != null) {
                lore.add("§a✔ §7Guardado em §f" + lot.at().x() + ", " + lot.at().z() + " §7(" + lot.width() + "x"
                        + lot.depth() + ")");
                lore.add("§7Cabe: §f" + service.obra(lot.obra()).name());
                lore.add(owner ? "§8Clique para liberar o terreno" : "§8Só o dono libera");
            } else if (service.lotReleased(town, category)) {
                lore.add("§7Terreno liberado, nada guardado.");
                lore.add(owner ? "§8Clique para guardar de novo" : "§8Só o dono pede de novo");
            } else {
                lore.add("§c✖ Não cabe em lugar nenhum da vila agora.");
                lore.add("§7Desmonte ou mude de lugar uma construção");
                lore.add(owner ? "§7e clique para medir de novo." : "§7para abrir espaço.");
            }
            button(holder, slot++, item(lot != null ? Material.LIME_CONCRETE : service.lotReleased(town, category)
                    ? Material.LIGHT_GRAY_CONCRETE : Material.RED_CONCRETE, name, lore),
                    shift -> service.toggleLot(player, town, category, () -> lotsMenu(player, town)));
        }
        button(holder, 27, item(Material.ARROW, "§7Voltar", List.of()), shift -> openList(player, town));
        player.openInventory(holder.inventory);
    }

    /** The master moves the buildings of the town: two ways, and the way back. */
    void openTidy(Player player, String town) {
        Holder holder = create("Reorganizar " + town, 27);
        CivsTown planner = designer.planner();
        button(holder, 11, item(Material.IRON_SHOVEL, "§eAbrir espaço e fechar a muralha", List.of(
                "§7Muda de lugar só o que está em cima do", "§7muro ou atrapalha as obras grandes,",
                "§7e refaz a muralha com portões no chão.", "§8Clique para ver o plano")),
                shift -> propose(player, town, false));
        button(holder, 13, item(Material.FILLED_MAP, "§aArrumar a vila toda", List.of(
                "§7Construções em ruas, vizinhas por tipo,", "§7terreno nivelado e caminhos novos,",
                "§7com lugar para as obras grandes.", "§8Clique para ver o plano")),
                shift -> propose(player, town, true));
        button(holder, 9, item(Material.SPRUCE_STAIRS, "§eRefazer só os caminhos", List.of(
                "§7As construções ficam onde estão.", "§7Ruas lisas, com degraus nas subidas,",
                "§7sem lajes e pedras velhas no chão.", "§8Clique para começar")), shift -> {
                    player.closeInventory();
                    planner.roads(player, town);
                });
        button(holder, 17, item(Material.GRASS_BLOCK, "§aPreparar lotes prontos", List.of(
                "§7O mestre nivela terrenos livres,", "§7até embutidos no morro, e liga à rua.",
                "§7Primeiro para o que a vila precisa para crescer.",
                "§7Construções e ruas ficam onde estão.", "§8Clique para ver o plano")), shift -> lots(player, town));
        button(holder, 4, item(Material.PINK_PETALS, "§dDar o acabamento", List.of(
                "§7Bordas com parapeito, árvores, flores", "§7e postes; terra à mostra vira grama ou pedra.",
                "§7Construções e ruas ficam onde estão.", "§8Clique para começar")), shift -> {
                    player.closeInventory();
                    planner.touch(player, town);
                });
        CivsJobs.Batch last = planner.last(town);
        if (last != null) {
            String tail = last.finishOnly ? "§7era antes do acabamento." : last.plotsOnly ? "§7era antes dos lotes." : last.roadsOnly ? "§7eram antes de refazer."
                    : last.terraceSite != null ? "§7estavam, com os platôs e caminhos antigos."
                    : "§7estavam, com os caminhos antigos.";
            button(holder, 15, item(Material.CLOCK, "§6Desfazer a última mudança", List.of(
                    last.plotsOnly || last.finishOnly ? "§7O terreno volta a ser como" : last.roadsOnly ? "§7As ruas voltam a ser como" : "§7" + planner.moved(last)
                            + " construções voltam para onde", tail)),
                    shift -> {
                        player.closeInventory();
                        planner.undo(player, town);
                    });
        }
        button(holder, 18, item(Material.ARROW, "§7Voltar", List.of()), shift -> openList(player, town));
        button(holder, 22, item(Material.GOLDEN_SHOVEL, "§6⚒ Pincel de Terreno", List.of(
                "§7Molde a vila manualmente com prévia de partículas.",
                "§7Modos: §fNivelar, Suavizar, Subir, Cavar e Rampa.",
                "§8Clique para receber o pincel")), shift -> {
            player.closeInventory();
            service.brush().giveBrush(player);
        });
        player.openInventory(holder.inventory);
    }

    private void propose(Player player, String town, boolean tidy) {
        player.closeInventory();
        designer.planner().propose(player, town, tidy, p -> {
            if (player.isOnline()) {
                openPlan(player, p);
            }
        });
    }

    private void lots(Player player, String town) {
        player.closeInventory();
        designer.planner().plots(player, town, p -> {
            if (player.isOnline()) {
                openPlots(player, p);
            }
        });
    }

    private void openPlots(Player player, CivsTown.PlotPlan p) {
        CivsTown planner = designer.planner();
        Holder holder = create("Lotes para " + p.town().name(), 27);
        List<String> lore = new ArrayList<>();
        Map<Integer, List<String>> sizes = new java.util.TreeMap<>(java.util.Comparator.reverseOrder());
        p.plan().plots().forEach(t -> sizes.computeIfAbsent(ObraPlots.side(t), k -> new ArrayList<>()).add("§8"
                + (t.area().minX() + t.area().maxX()) / 2 + ", " + (t.targetY() + 1) + ", "
                + (t.area().minZ() + t.area().maxZ()) / 2));
        sizes.forEach((side, places) -> {
            lore.add("§a✔ §f" + places.size() + "§7 de " + side + "x" + side);
            places.forEach(at -> lore.add("   " + at));
        });
        lore.addAll(growing(p.room()));
        if (lore.isEmpty()) {
            lore.add("§7Não achei mais terreno livre que dê um lote.");
        }
        if (!p.waiting().isEmpty()) {
            lore.add("§b" + p.waiting().size() + "§7 que já estão prontos e livres ficam.");
        }
        holder.inventory.setItem(4, item(Material.FILLED_MAP, "§eLotes novos: " + p.plan().plots().size(), lore));
        button(holder, 11, item(Material.SPYGLASS, "§bVer no chão", List.of("§aVerde§7: lotes novos",
                "§bAzul§7: lotes que já estão prontos", "§dRosa§7: guardados para a vila crescer", "§7Só você vê. Volte com §f/obra reorganizar lotes")),
                shift -> {
                    player.closeInventory();
                    planner.show(player, p);
                });
        if (!p.plan().plots().isEmpty()) {
            button(holder, 13, item(Material.LIME_CONCRETE, "§a§lComeçar", List.of("§7Leva um ou dois minutos.",
                    "§7Dá para desfazer tudo depois.")), shift -> {
                        player.closeInventory();
                        planner.accept(player, p);
                    });
        }
        button(holder, 15, item(Material.RED_CONCRETE, "§cDeixar como está", List.of()), shift -> {
            player.closeInventory();
            planner.hide(player);
        });
        player.openInventory(holder.inventory);
    }

    private void openPlan(Player player, CivsTown.Proposal p) {
        CivsTown planner = designer.planner();
        String town = p.town().name();
        Holder holder = create("Plano para " + town, 27);
        List<String> lore = new ArrayList<>(List.of("§f" + p.moving() + "§7 construções mudam de lugar,",
                "§7com baús, camas e moradores."));
        p.again().forEach(w -> lore.add("§a✔ §f" + service.obra(w.work().id).name()
                + "§7 fechada, com portões no chão"));
        p.works().forEach((id, at) -> lore.add("§a✔ §f" + service.obra(id).name() + "§7 muda para "
                + at.x() + ", " + at.z()));
        p.stuck().forEach(id -> lore.add("§c✖ §7Não há outro lugar para §f" + service.obra(id).name()));
        p.kinds(true).forEach(kind -> lore.add("§a✔ §7Lugar para §f" + service.kind(kind).one() + "§7 em "
                + p.plan().lots().get(kind).x() + ", " + p.plan().lots().get(kind).z()));
        p.kinds(false).forEach(k -> lore.add("§c✖ §7Não coube " + service.kind(k).one()));
        lore.addAll(growing(p.room()));
        p.ledges().forEach(l -> lore.add("§a✔ §7Montanha nova sobre pilares em §f" + (l.area().minX() + l.area().maxX()) / 2
                + ", " + (l.area().minZ() + l.area().maxZ()) / 2 + "§7, na altura §f" + l.level()));
        holder.inventory.setItem(4, item(Material.FILLED_MAP, "§ePlano do mestre", lore));
        List<String> previewLore = List.of("§aVerde§7: lugar novo das construções",
                "§6Ouro§7: lugar das obras grandes", "§bAzul§7: portões da muralha", "§3Ciano§7: montanha sobre pilares",
                "§7Só você vê. Volte com §f/obra reorganizar plano");
        button(holder, 11, item(Material.SPYGLASS, "§bVer no chão", previewLore), shift -> {
                    player.closeInventory();
                    plans.put(player.getUniqueId(), p);
                    planner.show(player, p);
                });
        if (!p.empty()) {
            button(holder, 13, item(Material.LIME_CONCRETE, "§a§lComeçar", List.of("§7Leva alguns minutos.",
                    "§7Dá para desfazer tudo depois.")), shift -> {
                        player.closeInventory();
                        plans.remove(player.getUniqueId());
                        planner.accept(player, p);
                    });
        } else {
            button(holder, 13, item(Material.PINK_PETALS, "§dDar o acabamento", List.of(
                    "§7Está tudo no lugar: ninguém precisa mudar.", "§7Só bordas, plantas, luzes e terra à mostra.",
                    "§7Dá para desfazer tudo depois.")), shift -> {
                        player.closeInventory();
                        plans.remove(player.getUniqueId());
                        planner.touch(player, town);
                    });
        }
        button(holder, 15, item(Material.RED_CONCRETE, "§cDeixar como está", List.of()), shift -> {
            player.closeInventory();
            plans.remove(player.getUniqueId());
            planner.hide(player);
        });
        player.openInventory(holder.inventory);
    }

    /** "/obra reorganizar [plano | caminhos | lotes | acabamento | desfazer]". */
    void tidy(Player player, String town, String word) {
        CivsTown.Proposal plan = plans.get(player.getUniqueId());
        if (word.equalsIgnoreCase("desfazer")) {
            designer.planner().undo(player, town);
        } else if (word.equalsIgnoreCase("caminhos")) {
            designer.planner().roads(player, town);
        } else if (word.equalsIgnoreCase("acabamento")) {
            designer.planner().touch(player, town);
        } else if (word.equalsIgnoreCase("lotes")) {
            lots(player, town);
        } else if (word.equalsIgnoreCase("esconder")) {
            designer.planner().hide(player);
        } else if (word.equalsIgnoreCase("plano") && plan != null) {
            openPlan(player, plan);
        } else {
            openTidy(player, town);
        }
    }

    void forget(Player player) {
        plans.remove(player.getUniqueId());
        if (designer.enabled()) {
            designer.planner().forget(player);
        }
    }

    /** The town's little buildings. */
    void openSmall(Player player, String town) {
        Holder holder = create("Obras pequenas de " + town, 36);
        int slot = 10;
        for (ObraSmall small : service.small().values()) {
            long built = service.smallWorks(town).stream().filter(j -> j.type.equals(small.type())).count();
            List<String> lore = new ArrayList<>();
            for (String line : small.about().split("\\|")) {
                lore.add("§7" + line);
            }
            lore.add("§f" + built + "/" + small.max() + "§7 na vila • " + small.side() + "x" + small.side()
                    + " blocos • §e" + small.coins() + " moedas");
            lore.add(small.counts() ? "§8Conta para completar o anel" : "§8Não conta para completar o anel");
            button(holder, slot++, item(small.icon(), "§a" + small.name(), lore),
                    shift -> designer.menu().openDesign(player, designer.draft(player, small, town)));
        }
        button(holder, 27, item(Material.ARROW, "§7Voltar", List.of()), shift -> openList(player, town));
        button(holder, 31, item(Material.BRICKS, "§bMinhas construções", List.of("§7Ver e desmontar as que já existem.")),
                shift -> designer.menu().openStanding(player));
        player.openInventory(holder.inventory);
    }

    /** Every design with how far the town is in it. */
    private List<String> designLore(String town, List<ObraDefinition> designs) {
        int ring = designs.getFirst().ring();
        List<String> lore = new ArrayList<>(List.of("§7Anel " + ring + " • " + designs.size()
                + " modelos para escolher:"));
        for (ObraDefinition obra : designs) {
            int level = service.level(town, obra);
            lore.add((level > 0 ? "§a✔ " : service.begun(town, obra) ? "§e➤ " : "§8• ") + "§f" + obra.name()
                    + (level > 0 ? " " + stars(level, obra.levels()) : ""));
        }
        if (!service.ringOpen(town, ring)) {
            lore.add("§c✖ Abre quando a vila crescer até este anel");
        }
        lore.add("§8Clique para ver");
        return lore;
    }

    /** All the designs that serve the same purpose as this one. */
    private void openDesigns(Player player, String town, ObraDefinition any) {
        Holder holder = create(service.kind(any.category()).name(), 27);
        int slot = 9;
        for (ObraDefinition obra : service.designs(town, any).stream().limit(9).toList()) {
            button(holder, slot++, item(obra.icon(), "§6" + obra.name(), listLore(town, obra)),
                    shift -> openObra(player, town, obra));
        }
        button(holder, 18, item(Material.ARROW, "§7Voltar", List.of()), shift -> openList(player, town));
        player.openInventory(holder.inventory);
    }

    private List<String> listLore(String town, ObraDefinition obra) {
        Work work = service.work(town, obra);
        boolean open = service.ringOpen(town, obra.ring());
        int level = obra.level(work.done);
        List<String> lore = new ArrayList<>(List.of("§7" + obra.description(), "§7Anel " + obra.ring() + " • "
                + stars(level, obra.levels()) + (level == 0 ? " §f" + work.done + "/" + obra.base() + " etapas" : "")));
        for (int i = 1; i <= level; i++) {
            lore.add("§a✔ §7" + service.kind(obra.category()).level(i).gives());
        }
        ObraDefinition rival = service.rival(town, obra);
        lore.add(work.busy() ? "§6⚒ Em construção" : work.done >= obra.stages().size() ? "§aNo nível máximo"
                : !open ? "§c✖ Abre quando a vila crescer até este anel"
                : rival != null ? "§c✖ A vila já escolheu: " + rival.name()
                : !work.placed ? "§bEscolha o visual e o lugar"
                : level > 0 ? "§eNível " + (level + 1) + ": §f" + service.kind(obra.category()).level(level + 1).gives()
                : "§eEtapa atual: §f" + obra.stages().get(work.done).name());
        lore.add("§8Clique para abrir");
        return lore;
    }

    private static String stars(int level, int of) {
        return "§6" + "★".repeat(level) + "§8" + "☆".repeat(Math.max(0, of - level));
    }

    void openObra(Player player, String town, ObraDefinition obra) {
        Holder holder = create(obra.name(), 54);
        Work work = service.work(town, obra);
        int level = obra.level(work.done);
        List<String> info = new ArrayList<>(List.of("§7" + obra.description(), stars(level, obra.levels())));
        for (int i = 0; i < obra.stages().size(); i++) {
            info.add((i < work.done ? "§a✔ " : i == work.done ? "§e➤ " : "§8• ") + obra.stages().get(i).name());
        }
        holder.inventory.setItem(4, item(obra.icon(), "§6" + obra.name(), info));
        boolean open = service.ringOpen(town, obra.ring());
        boolean whole = work.done >= obra.stages().size();
        ObraDefinition rival = service.rival(town, obra);
        if (open && rival == null && work.untouched() && obra.fixedTown() == null) {
            renderChoices(player, town, obra, work, holder);
        } else {
            renderLevels(obra, level, holder);
        }
        if (!open && !whole) {
            holder.inventory.setItem(31, item(Material.BARRIER, "§cAinda fechada",
                    List.of("§7Abre quando a vila crescer até o anel " + obra.ring() + ".")));
        } else if (rival != null) {
            holder.inventory.setItem(31, item(Material.BARRIER, "§cA vila já tem outra neste anel",
                    List.of("§7" + rival.name(), "§7Só cabe uma muralha em cada anel.")));
        } else if (whole || work.busy()) {
            holder.inventory.setItem(31, item(work.busy() ? Material.SCAFFOLDING : Material.LIME_DYE,
                    work.building ? "§6Em construção, vá ver!" : work.busy() ? "§6Trocando os blocos, vá ver!"
                            : "§aNo nível máximo",
                    obra.fixedTown() != null || obra.wall() ? List.of()
                            : List.of("§7Fica em " + work.x + ", " + work.z)));
        } else if (work.placed) {
            renderNeeds(player, town, obra, work, holder);
        } else {
            holder.inventory.setItem(40, item(Material.PAPER, "§eAs entregas abrem depois de escolher o "
                    + (obra.wall() ? "formato" : "lugar"), List.of()));
        }
        button(holder, 45, item(Material.ARROW, "§7Voltar", List.of()), shift -> {
            if (service.designs(town, obra).size() > 1) {
                openDesigns(player, town, obra);
            } else {
                openList(player, town);
            }
        });
        if (!work.untouched() && obra.fixedTown() == null) {
            button(holder, 53, item(Material.BRUSH, "§dTrocar os blocos", List.of(
                    "§7Muda a paleta da obra, também do que já", "§7está de pé. O que os jogadores mudaram fica.",
                    "§8Clique para ver")), shift -> openRepaint(player, town, obra));
        }
        if (open && rival == null && work.untouched() && obra.fixedTown() == null && !obra.wall()) {
            ItemStack tf = item(Material.IRON_SHOVEL, "§eTerraformar terreno: "
                    + (work.terraform ? "§aLIGADO" : "§7DESLIGADO"), List.of(
                    "§7Nivela o terreno e suaviza a borda.",
                    "§7Blocos escavados voltam ao inventário",
                    "§7(ou §b/obra caixa§7).",
                    "§8Clique para alternar"));
            if (work.terraform) {
                tf.editMeta(m -> m.setEnchantmentGlintOverride(true));
            }
            button(holder, 47, tf, shift -> {
                service.toggleTerraform(player, work);
                player.playSound(player.getLocation(), org.bukkit.Sound.UI_BUTTON_CLICK, 0.4f, 1.3f);
                openObra(player, town, obra);
            });
            ItemStack ap = item(Material.DIRT_PATH, "§eCaminhos automáticos: "
                    + (work.autoPath ? "§aLIGADO" : "§7DESLIGADO"), List.of(
                    "§7Liga a entrada da obra à vila ou",
                    "§7estrada mais próxima automaticamente.",
                    "§8Clique para alternar"));
            if (work.autoPath) {
                ap.editMeta(m -> m.setEnchantmentGlintOverride(true));
            }
            button(holder, 51, ap, shift -> {
                service.toggleAutoPath(player, work);
                player.playSound(player.getLocation(), org.bukkit.Sound.UI_BUTTON_CLICK, 0.4f, 1.3f);
                openObra(player, town, obra);
            });
        }
        if (work.placed && !whole) {
            button(holder, 49, item(Material.SPYGLASS, "§bVer prévia no mundo", List.of(level == 0
                    ? "§7Mostra a obra pronta por 20 segundos, só para você."
                    : "§7Mostra o próximo nível por 20 segundos, só para você.")),
                    shift -> service.preview(player, work, obra));
        }
        player.openInventory(holder.inventory);
    }

    /** Other blocks for a building that already began. */
    private void openRepaint(Player player, String town, ObraDefinition obra) {
        Holder holder = create("Trocar os blocos", 27);
        Work work = service.work(town, obra);
        int cost = service.repaintCost(work, obra);
        int slot = 9;
        for (Palette palette : service.palettes().values()) {
            if (slot > 17) {
                break;
            }
            if (palette.id().equals(work.palette)) {
                holder.inventory.setItem(slot++, item(Material.LIME_DYE, "§e" + palette.name(),
                        List.of("§aSão os blocos de agora")));
                continue;
            }
            button(holder, slot++, item(palette.icon(), "§e" + palette.name(), List.of(
                    "§7Clique: ver como fica, por 20 segundos", "§7Shift + clique: trocar por §e"
                            + (cost == 0 ? "nada, ainda é grátis" : cost + " moedas"))), shift -> {
                                if (shift) {
                                    service.choosePalette(player, work, obra, palette.id());
                                    openObra(player, town, obra);
                                } else {
                                    service.previewPalette(player, work, obra, palette.id());
                                }
                            });
        }
        button(holder, 18, item(Material.ARROW, "§7Voltar", List.of()), shift -> openObra(player, town, obra));
        player.openInventory(holder.inventory);
    }

    /** What each level gives to the town. */
    private void renderLevels(ObraDefinition obra, int level, Holder holder) {
        for (int i = 1; i <= Math.min(3, obra.levels()); i++) {
            ObraKind.Level l = service.kind(obra.category()).level(i);
            ObraDefinition.Npc who = obra.npcs().get(i);
            List<String> lore = new ArrayList<>(List.of("§f" + l.gives()));
            if (who != null && !who.name().isEmpty()) {
                lore.add("§7Fale com §6" + who.name());
            }
            lore.add(i <= level ? "§aAtivo" : i == level + 1 ? "§eÉ o que as entregas de agora pagam" : "§8Ainda não");
            holder.inventory.setItem(11 + (i - 1) * 2, item(i <= level ? Material.NETHER_STAR : i == level + 1
                    ? Material.FIREWORK_STAR : Material.GRAY_DYE, (i <= level ? "§6" : "§7") + "★ Nível " + i + ": "
                            + l.title(), lore));
        }
    }

    /** Blocks, shape and place: only until the first delivery. */
    private void renderChoices(Player player, String town, ObraDefinition obra, Work work, Holder holder) {
        int slot = 9;
        for (Palette palette : service.palettes().values()) {
            if (slot > 17) {
                break;
            }
            boolean chosen = palette.id().equals(work.palette);
            button(holder, slot++, item(chosen ? Material.LIME_DYE : palette.icon(), "§e" + palette.name()
                    + (chosen ? " §a(escolhida)" : ""), List.of("§7Blocos usados na obra")), shift -> {
                        service.choosePalette(player, work, obra, palette.id());
                        openObra(player, town, obra);
                    });
        }
        if (obra.wall()) {
            slot = 20;
            for (String shape : List.of(ObraWalls.ROUND, ObraWalls.SQUARE)) {
                boolean chosen = shape.equals(work.shape);
                button(holder, slot, item(chosen ? Material.LIME_CONCRETE : Material.STONE_BRICK_WALL,
                        "§eMuralha " + shape + (chosen ? " §a(escolhida)" : ""),
                        List.of("§7Acompanha o terreno à volta da vila", "§7e contorna o que já existe.")), shift -> {
                            service.chooseShape(player, work, obra, shape);
                            openObra(player, town, obra);
                        });
                slot += 4;
            }
            return;
        }
        button(holder, 20, item(Material.COMPASS, "§eEscolher o lugar com a mira", List.of(
                work.placed ? "§7Agora está em " + work.x + ", " + work.z : "§7Um holograma acompanha a sua mira.",
                "§7Clique esquerdo gira, F constrói.")), shift -> service.place(player, work, obra, -1));
        button(holder, 24, item(Material.FILLED_MAP, "§bPedir sugestão ao mestre", List.of(
                "§7O mestre mede o terreno da vila e mostra", "§7os melhores lugares para esta obra.")),
                shift -> service.suggestions(player, work, obra, (terrain, shape, spots) -> {
                    if (player.isOnline()) {
                        openSuggestions(player, town, obra, work, terrain, shape, spots);
                    }
                }));
    }

    private void openSuggestions(Player player, String town, ObraDefinition obra, Work work, ObraTerrain terrain,
                                 ObraShape shape, List<ObraShape.Spot> spots) {
        Holder holder = create("Onde pôr: " + obra.name(), 27);
        var center = service.town(town).center();
        int slot = 11;
        for (int i = 0; i < spots.size(); i++) {
            int chosen = i;
            ObraShape.Spot at = spots.get(i);
            ObraShape.Rect r = shape.rect(at);
            ObraTerrain.Fit fit = terrain.fit(r.minX(), r.minZ(), r.maxX(), r.maxZ());
            double dx = at.x() - center.getX();
            double dz = at.z() - center.getZ();
            List<String> lore = new ArrayList<>(List.of("§7" + (int) Math.hypot(dx, dz) + " blocos a "
                    + direction(dx, dz) + " do centro (" + at.x() + ", " + at.z() + ")",
                    fit.spread() <= 1 ? "§aTerreno plano" : "§eDesnível de " + fit.spread()
                            + " blocos, a obra leva fundação"));
            if (fit.water() > 10) {
                lore.add("§bParte fica sobre água");
            }
            lore.add("§8Clique para ver o holograma lá");
            button(holder, slot, item(List.of(Material.LIME_CONCRETE, Material.YELLOW_CONCRETE,
                    Material.ORANGE_CONCRETE).get(Math.min(i, 2)), "§eSugestão " + (i + 1), lore),
                    shift -> service.place(player, work, obra, chosen));
            slot += 2;
        }
        if (spots.isEmpty()) {
            boolean slope = !work.terraform && service.lots(town).stream()
                    .anyMatch(l -> l.category().equals(obra.category()));
            holder.inventory.setItem(13, item(Material.BARRIER, slope ? "§eNenhum lugar plano desse tamanho"
                    : "§cNenhum lugar livre desse tamanho", slope ? List.of("§7O mestre guardou um lugar em terreno",
                    "§7inclinado. Ligue §eTerraformar terreno", "§7na tela da obra e peça de novo.") : List.of("§7Limpe um espaço de " + (shape.maxX() - shape.minX() + 1) + "x"
                            + (shape.maxZ() - shape.minZ() + 1) + " na vila", "§7ou espere ela crescer.")));
        }
        button(holder, 18, item(Material.ARROW, "§7Voltar", List.of()), shift -> openObra(player, town, obra));
        player.openInventory(holder.inventory);
    }

    private static String direction(double dx, double dz) {
        String[] names = {"leste", "sudeste", "sul", "sudoeste", "oeste", "noroeste", "norte", "nordeste"};
        return names[Math.floorMod((int) Math.round(Math.atan2(dz, dx) / (Math.PI / 4)), 8)];
    }

    private void renderNeeds(Player player, String town, ObraDefinition obra, Work work, Holder holder) {
        Stage stage = service.openStage(work, obra);
        List<org.bukkit.inventory.Inventory> chests = service.ownedChests(player);
        int slot = 37;
        for (Map.Entry<String, Integer> need : stage.needs().entrySet()) {
            String key = need.getKey();
            int paid = work.paid.getOrDefault(key, 0);
            boolean done = paid >= need.getValue();
            List<String> lore = new ArrayList<>(List.of((done ? "§a" : "§f") + paid + "/" + need.getValue()));
            if (!done) {
                if (key.equals(ObraDefinition.COINS)) {
                    lore.add("§7Clique: 100 • Shift + clique: tudo o que falta");
                } else if (key.equals(ObraDefinition.HUNT)) {
                    lore.add("§7Derrote monstros em qualquer lugar.");
                } else {
                    ObraStorage.Count c = ObraStorage.count(player, chests, key);
                    lore.add("§7Você tem: §f" + c.inInventory() + " no inventário"
                            + (c.inChests() > 0 ? " §b+ " + c.inChests() + " nos baús" : ""));
                    lore.add("§7Clique para entregar (inventário e baús).");
                }
            }
            ItemStack icon = item(done ? Material.LIME_DYE : ObraItems.icon(key), "", lore);
            icon.editMeta(m -> m.displayName(text("").append(ObraItems.name(key).color(NamedTextColor.YELLOW))));
            button(holder, slot++, icon, shift -> {
                if (key.equals(ObraDefinition.COINS)) {
                    service.deliverCoins(player, work, obra, shift ? Integer.MAX_VALUE : 100);
                } else if (!key.equals(ObraDefinition.HUNT)) {
                    service.deliverItems(player, work, obra, key);
                }
                if (player.getOpenInventory().getTopInventory().getHolder() == holder) {
                    openObra(player, town, obra);
                }
            });
        }
    }
}
