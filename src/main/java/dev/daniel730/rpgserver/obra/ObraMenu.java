package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraDefinition.Stage;
import dev.daniel730.rpgserver.obra.ObraState.Work;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
        });
        return item;
    }

    static Component text(String legacy) {
        return Component.text(legacy).decoration(TextDecoration.ITALIC, false);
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
                ObraDefinition first = designs.get(0);
                if (designs.size() == 1) {
                    button(holder, slot, item(first.icon(), "§6" + first.name(), listLore(town, first)),
                            shift -> openObra(player, town, first));
                } else {
                    button(holder, slot, item(first.icon(), "§6" + categoryName(kind.getKey()),
                            List.of("§7" + designs.size() + " modelos para escolher", "§8Clique para ver")),
                            shift -> openDesigns(player, town, kind.getKey(), designs));
                }
                slot += kinds.size() > 5 ? 1 : 2;
            }
        }
        holder.inventory.setItem(size - 2, item(Material.ORANGE_DYE, "§6Esferas do dragão: " + service.spheres()
                + "/7", List.of("§7Algumas obras guardam uma esfera.", "§7Com as sete, o Shenlong abre o End.")));
        holder.inventory.setItem(size - 4, ring(town));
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

    /** What the town needs before it may grow. */
    private ItemStack ring(String town) {
        int ring = service.currentRing(town);
        if (ring == 0) {
            return item(Material.LIME_DYE, "§a✔ Todos os anéis abertos estão completos",
                    List.of("§7A vila já pode crescer."));
        }
        List<String> lore = new ArrayList<>(List.of("§7Falta para completar:"));
        service.missing(town, ring).forEach(m -> lore.add("§8• §f" + m));
        return item(Material.TARGET, "§eAnel " + ring + " da vila", lore);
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

    private String categoryName(String category) {
        return service.kind(category).name();
    }

    private void openDesigns(Player player, String town, String category, List<ObraDefinition> designs) {
        Holder holder = create(categoryName(category), 27);
        int slot = 9;
        for (ObraDefinition obra : designs.stream().limit(9).toList()) {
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
        lore.add(work.building ? "§6⚒ Em construção" : work.done >= obra.stages().size() ? "§aNo nível máximo"
                : !open ? "§c✖ Abre quando a vila crescer até este anel"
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
        if (open && work.untouched() && obra.fixedTown() == null) {
            renderChoices(player, town, obra, work, holder);
        } else {
            renderLevels(obra, level, holder);
        }
        if (!open && !whole) {
            holder.inventory.setItem(31, item(Material.BARRIER, "§cAinda fechada",
                    List.of("§7Abre quando a vila crescer até o anel " + obra.ring() + ".")));
        } else if (whole || work.building) {
            holder.inventory.setItem(31, item(work.building ? Material.SCAFFOLDING : Material.LIME_DYE,
                    work.building ? "§6Em construção, vá ver!" : "§aNo nível máximo",
                    obra.fixedTown() != null || obra.wall() ? List.of()
                            : List.of("§7Fica em " + work.x + ", " + work.z)));
        } else if (work.placed) {
            renderNeeds(player, town, obra, work, holder);
        } else {
            holder.inventory.setItem(40, item(Material.PAPER, "§eAs entregas abrem depois de escolher o "
                    + (obra.wall() ? "formato" : "lugar"), List.of()));
        }
        button(holder, 45, item(Material.ARROW, "§7Voltar", List.of()), shift -> openList(player, town));
        if (work.placed && !whole) {
            button(holder, 49, item(Material.SPYGLASS, "§bVer prévia no mundo", List.of(level == 0
                    ? "§7Mostra a obra pronta por 20 segundos, só para você."
                    : "§7Mostra o próximo nível por 20 segundos, só para você.")),
                    shift -> service.preview(player, work, obra));
        }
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
            holder.inventory.setItem(13, item(Material.BARRIER, "§cNenhum lugar livre desse tamanho",
                    List.of("§7Limpe um espaço de " + (shape.maxX() - shape.minX() + 1) + "x"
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
        int slot = 37;
        for (Map.Entry<String, Integer> need : stage.needs().entrySet()) {
            String key = need.getKey();
            int paid = work.paid.getOrDefault(key, 0);
            boolean done = paid >= need.getValue();
            List<String> lore = new ArrayList<>(List.of((done ? "§a" : "§f") + paid + "/" + need.getValue()));
            if (!done) {
                lore.add(switch (key) {
                    case ObraDefinition.COINS -> "§7Clique: 100 • Shift + clique: tudo o que falta";
                    case ObraDefinition.HUNT -> "§7Derrote monstros em qualquer lugar.";
                    default -> "§7Clique para entregar o que você tem.";
                });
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
