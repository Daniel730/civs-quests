package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook.Blueprint;
import dev.daniel730.rpgserver.obra.CivsCost.Bill;
import dev.daniel730.rpgserver.obra.CivsCost.Line;
import dev.daniel730.rpgserver.obra.CivsDesigner.Standing;
import dev.daniel730.rpgserver.obra.CivsJobs.Job;
import dev.daniel730.rpgserver.obra.ObraMenu.Holder;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.function.Function;

import static dev.daniel730.rpgserver.obra.ObraMenu.button;
import static dev.daniel730.rpgserver.obra.ObraMenu.create;
import static dev.daniel730.rpgserver.obra.ObraMenu.item;

/** Chest menus to design, pay for and take down the ready-made Civs buildings. */
final class CivsDesignMenu {

    private static final int[] STYLE_SLOTS = {10, 11, 12, 14, 15, 16, 19, 20, 21, 23, 24, 25};
    private static final int[] LOOK_SLOTS = {28, 29, 30, 31, 32, 33, 34, 37, 38, 39, 40, 41, 42, 43};

    private final RpgServerPlugin plugin;
    private final CivsDesigner designer;

    CivsDesignMenu(RpgServerPlugin plugin, CivsDesigner designer) {
        this.plugin = plugin;
        this.designer = designer;
    }

    /** Blueprints the player carries or has in their Civs store. */
    void openItems(Player player) {
        Holder holder = create("Construções prontas do Civs", 54);
        holder.getInventory().setItem(4, item(Material.WRITABLE_BOOK, "§6Construções prontas", List.of(
                "§7Compre a planta de uma construção do Civs,", "§7escolha o visual e o lugar, e o mestre constrói.",
                "§7Vale a que está com você ou em /plantas.",
                "§7Custa os blocos que o Civs pede, e o que", "§7faltar dá para pagar em moedas.",
                "§8Construir à mão continua igual.")));
        int slot = 9;
        for (Blueprint b : designer.available(player).stream().limit(36).toList()) {
            button(holder, slot++, item(b.icon(), "§e" + b.name(), List.of("§7" + size(b.radius()),
                    b.onlyReplaces() ? "§bToma o lugar de uma construção que já existe" : "§8Clique para desenhar")),
                    shift -> openBlueprint(player, b));
        }
        if (slot == 9) {
            button(holder, 22, item(Material.BARRIER, "§eVocê não tem plantas", List.of(
                    "§7Compre uma construção no menu do Civs", "§7e volte aqui.", "§8Clique para abrir o Civs")),
                    shift -> plugin.getCivsHook().openMainMenu(player));
        }
        button(holder, 48, item(Material.BRICKS, "§bMinhas construções", List.of(
                "§7Reforme com outro estilo, evolua", "§7ou desmonte as que já existem.")),
                shift -> openStanding(player));
        button(holder, 50, item(Material.EMERALD, "§aComprar plantas no Civs", List.of()),
                shift -> plugin.getCivsHook().openMainMenu(player));
        button(holder, 46, item(Material.MAP, "§eMinhas plantas", List.of(
                "§7Depósito só seu, que abre de qualquer lugar.")), shift ->
                        plugin.getCivsHook().openMenu(player, "blueprints"));
        if (designer.crate(player) > 0) {
            button(holder, 53, item(Material.CHEST, "§eGuardado para você", List.of(
                    "§7" + designer.crate(player) + " itens que não couberam", "§8Clique para receber")), shift -> {
                        designer.openCrate(player);
                        openItems(player);
                    });
        }
        player.openInventory(holder.getInventory());
    }

    private static String size(int radius) {
        return "Ocupa " + (radius * 2 + 1) + "x" + (radius * 2 + 1) + " blocos";
    }

    void openBlueprint(Player player, Blueprint blueprint) {
        if (blueprint.onlyReplaces()) {
            openReplaceable(player, blueprint);
        } else {
            openDesign(player, designer.draft(player, blueprint));
        }
    }

    /** Buildings that may give their place to this one. */
    private void openReplaceable(Player player, Blueprint blueprint) {
        Holder holder = create("Evoluir para " + blueprint.name(), 54);
        int slot = 9;
        for (Standing s : designer.standing(player, blueprint.replaces()).stream().limit(36).toList()) {
            button(holder, slot++, standing(player, s, "§8Clique para desenhar a nova no lugar dela"),
                    shift -> designer.replace(player, s.building(), blueprint, draft -> openDesign(player, draft)));
        }
        if (slot == 9) {
            holder.getInventory().setItem(22, item(Material.BARRIER, "§eNada para evoluir por perto", List.of(
                    "§7" + blueprint.name() + " toma o lugar de:", "§f" + String.join(", ", blueprint.replaces()
                            .stream().map(this::name).toList()), "§7Chegue perto dela e tente de novo.")));
        }
        button(holder, 45, back(), shift -> openItems(player));
        player.openInventory(holder.getInventory());
    }

    private String name(String type) {
        Blueprint b = plugin.getCivsHook().blueprint(type, null);
        return b == null ? type.replace('_', ' ') : b.name();
    }

    private static ItemStack back() {
        return item(Material.ARROW, "§7Voltar", List.of());
    }

    private static Material material(String name) {
        Material m = Material.matchMaterial(name.toUpperCase(Locale.ROOT));
        return m == null || !m.isItem() ? Material.PAPER : m;
    }

    private static ItemStack chosen(ItemStack item, boolean chosen) {
        if (chosen) {
            item.editMeta(meta -> meta.setEnchantmentGlintOverride(true));
        }
        return item;
    }

    // ---- design -------------------------------------------------------------

    void openDesign(Player player, CivsDraft draft) {
        Holder holder = create(draft.blueprint.name(), 54);
        CivsLook look = designer.looks().get(draft.look);
        String color = CivsLook.COLOR_NAMES.get(CivsLook.COLORS.indexOf(draft.color));
        holder.getInventory().setItem(4, item(draft.blueprint.icon(), "§6" + draft.blueprint.name(), List.of(
                "§7Estilo: §f" + draft.style.title, "§7Blocos: §f" + look.name() + "§7 com §f" + color,
                "§7Planta: §fnº " + Math.floorMod(draft.plan(), 1000), "§7" + size(draft.spec.radius()) + ", "
                        + draft.blocks() + " no total")));
        for (int i = 0; i < CivsStyle.values().length; i++) {
            CivsStyle style = CivsStyle.values()[i];
            boolean chosen = style == draft.style;
            button(holder, STYLE_SLOTS[i], chosen(item(material(style.icon), "§e" + style.title
                    + (chosen ? " §a(escolhido)" : ""), List.of("§7" + style.about)), chosen), change(player, draft,
                            () -> draft.choose(style, draft.look, draft.color)));
        }
        int slot = 0;
        for (CivsLook l : designer.looks().values()) {
            if (slot == LOOK_SLOTS.length) {
                break;
            }
            boolean chosen = l.id().equals(draft.look);
            button(holder, LOOK_SLOTS[slot++], chosen(item(material(l.icon()), "§b" + l.name()
                    + (chosen ? " §a(escolhida)" : ""), List.of("§7Paleta de blocos")), chosen), change(player, draft,
                            () -> draft.choose(draft.style, l.id(), draft.color)));
        }
        button(holder, 45, back(), shift -> {
            if (draft.small == null) {
                openItems(player);
            } else {
                player.performCommand("obra pequenas");
            }
        });
        button(holder, 46, item(material(draft.color + "_wool"), "§dCor: §f" + color, List.of(
                "§7Tecidos, vidros e bandeiras", "§8Clique para trocar")), shift -> openColors(player, draft));
        button(holder, 47, item(Material.FILLED_MAP, "§eOutra planta", List.of("§7Mesmo estilo, outro desenho",
                "§7Clique: próxima • Shift: anterior")), shift -> change(player, draft, () ->
                        draft.turnPage(shift ? -1 : 1)).accept(shift));
        button(holder, 48, item(Material.FIREWORK_ROCKET, "§6Surpreenda-me", List.of(
                "§7Sorteia estilo, blocos, cor e planta")), change(player, draft, () ->
                        draft.surprise(ThreadLocalRandom.current())));
        button(holder, 49, terraformButton(draft.terraform), shift -> {
            draft.terraform = !draft.terraform;
            designer.setPrefersTerraform(player, draft.terraform);
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.4f, 1.3f);
            openDesign(player, draft);
        });
        button(holder, 50, item(Material.CHEST, "§eMaterial e preço", List.of()), shift -> openBill(player, draft));
        button(holder, 51, autoPathButton(draft.autoPath), shift -> {
            draft.autoPath = !draft.autoPath;
            designer.setPrefersAutoPath(player, draft.autoPath);
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.4f, 1.3f);
            openDesign(player, draft);
        });
        if (draft.old == null) {
            button(holder, 52, item(Material.COMPASS, "§bPedir sugestão ao mestre", List.of(
                    "§7Mostra o holograma no melhor lugar livre")), shift -> designer.place(player, draft, true));
        }
        button(holder, 53, item(Material.LIME_CONCRETE, draft.old == null ? "§aVer e escolher o lugar"
                : "§aVer no lugar da antiga", List.of("§7Um holograma aparece só para você.",
                "§7Lá também dá para trocar de planta.")), shift -> designer.place(player, draft, false));
        player.openInventory(holder.getInventory());
    }

    private static ItemStack terraformButton(boolean on) {
        return chosen(item(Material.IRON_SHOVEL, "§eTerraformar terreno: " + (on ? "§aLIGADO" : "§7DESLIGADO"), List.of(
                "§7Nivela o terreno e suaviza a borda",
                "§7para evitar desnível na construção.",
                "§7Os blocos escavados voltam para você",
                "§7(ou ficam em §b/obra caixa§7).",
                "§8Clique para alternar")), on);
    }

    private static ItemStack autoPathButton(boolean on) {
        return chosen(item(Material.DIRT_PATH, "§eCaminhos automáticos: " + (on ? "§aLIGADO" : "§7DESLIGADO"), List.of(
                "§7Liga a entrada às construções ou",
                "§7estradas próximas automaticamente.",
                "§7Dá para desfazer com §f/obra caminhos desfazer§7.",
                "§8Clique para alternar")), on);
    }

    private Consumer<Boolean> change(Player player, CivsDraft draft, Runnable change) {
        return shift -> {
            change.run();
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.4f, 1.3f);
            openDesign(player, draft);
        };
    }

    private void openColors(Player player, CivsDraft draft) {
        Holder holder = create("Cor dos tecidos e vidros", 27);
        for (int i = 0; i < CivsLook.COLORS.size(); i++) {
            String color = CivsLook.COLORS.get(i);
            button(holder, i < 8 ? i : i + 1, chosen(item(material(color + "_wool"), "§f" + CivsLook.COLOR_NAMES.get(i),
                    List.of()), color.equals(draft.color)), change(player, draft,
                            () -> draft.choose(draft.style, draft.look, color)));
        }
        button(holder, 18, back(), shift -> openDesign(player, draft));
        player.openInventory(holder.getInventory());
    }

    // ---- payment ------------------------------------------------------------

    /** Material and coins; builds when the place is already chosen. */
    void openBill(Player player, CivsDraft draft) {
        Holder holder = create("Material: " + draft.blueprint.name(), 54);
        Bill bill = designer.bill(player, draft);
        int coins = designer.coins(draft, bill);
        int slot = 9;
        for (Line line : bill.lines().stream().limit(36).toList()) {
            int missing = line.wanted() - line.have();
            List<String> lore = new ArrayList<>(List.of((missing == 0 ? "§a" : "§f") + line.have() + "/"
                    + line.wanted() + "§7 no inventário e baús"));
            if (line.items().size() > 1) {
                lore.add("§7Serve qualquer um de " + line.items().size() + " tipos");
            }
            if (missing > 0) {
                lore.add(line.payable() ? "§eFaltam " + missing + ": §6" + line.coins() + " moedas"
                        : "§cFaltam " + missing + ", e estes têm de ser entregues");
            }
            ItemStack icon = item(line.icon(), "§e" + pretty(line.icon()), lore);
            icon.setAmount(Math.clamp(line.wanted(), 1, icon.getMaxStackSize()));
            holder.getInventory().setItem(slot++, icon);
        }
        if (draft.old != null) {
            holder.getInventory().setItem(4, item(Material.BRICKS, "§bA construção antiga sai do lugar", List.of(
                    "§7Os blocos dela contam no pagamento.", "§7O que sobrar e o que está nos baús volta",
                    "§7para você quando a nova ficar pronta.")));
        }
        double balance = plugin.getVaultHook().getBalance(player);
        boolean ready = bill.covered() && balance >= coins;
        button(holder, 48, terraformButton(draft.terraform), shift -> {
            draft.terraform = !draft.terraform;
            designer.setPrefersTerraform(player, draft.terraform);
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.4f, 1.3f);
            openBill(player, draft);
        });
        button(holder, 51, autoPathButton(draft.autoPath), shift -> {
            draft.autoPath = !draft.autoPath;
            designer.setPrefersAutoPath(player, draft.autoPath);
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.4f, 1.3f);
            openBill(player, draft);
        });
        holder.getInventory().setItem(49, item(Material.GOLD_NUGGET, coins == 0 ? "§aSem custo em moedas"
                : "§6" + coins + " moedas", List.of("§7Você tem " + (int) balance + ".",
                draft.reform() ? "§7Inclui " + designer.config().getInt("reform-price", 50) + " da reforma."
                        : "§7Traga os blocos para pagar menos.")));
        button(holder, 45, back(), shift -> openDesign(player, draft));
        if (draft.spot == null) {
            button(holder, 53, item(Material.COMPASS, "§aVer e escolher o lugar", List.of()),
                    shift -> designer.place(player, draft, false));
        } else {
            button(holder, 47, item(Material.COMPASS, "§eMudar o lugar", List.of()),
                    shift -> designer.place(player, draft, false));
            button(holder, 53, item(ready ? Material.LIME_CONCRETE : Material.RED_CONCRETE, ready ? "§a§lConstruir"
                    : bill.covered() ? "§cFaltam moedas" : "§cFaltam blocos", List.of("§7Fica em " + draft.spot.x()
                            + ", " + draft.spot.z(), "§7Leva o material acima" + (coins > 0 ? " e as moedas." : "."))),
                    shift -> {
                        String refusal = designer.order(player, draft);
                        if (refusal == null) {
                            player.closeInventory();
                            player.playSound(player.getLocation(), Sound.BLOCK_ANVIL_USE, 0.7f, 1.2f);
                        } else {
                            player.sendMessage("§cNão deu para construir: " + refusal + ".");
                            openBill(player, draft);
                        }
                    });
        }
        player.openInventory(holder.getInventory());
    }

    private static String pretty(Material m) {
        String name = m.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    // ---- standing buildings -------------------------------------------------

    private ItemStack standing(Player player, Standing s, String hint) {
        Job job = s.job();
        Location at = s.building() == null ? CivsDesigner.mark(job) : s.building().at();
        ObraSmall small = job == null ? null : designer.small(job);
        Blueprint b = blueprint(player, s);
        return item(b == null ? Material.BRICKS : b.icon(), "§e" + name(player, s), List.of(
                "§7Em " + at.getBlockX() + ", " + at.getBlockZ() + ", a " + (int) at.distance(player.getLocation())
                        + " blocos", small != null ? "§aObra pequena de " + job.town
                                : s.building() == null ? "§cO Civs já não conta com ela"
                                : job != null ? "§bConstrução pronta" : "§7Feita à mão", hint));
    }

    void openStanding(Player player) {
        openStanding(player, designer.standing(player, null));
    }

    private void openStanding(Player player, List<Standing> all) {
        Holder holder = create("Minhas construções por perto", 54);
        int slot = 0;
        for (Standing s : all.stream().limit(45).toList()) {
            button(holder, slot++, standing(player, s, "§8Clique para reformar, mudar de lugar ou desmontar"),
                    shift -> openBuilding(player, s));
        }
        if (slot == 0) {
            holder.getInventory().setItem(22, item(Material.BARRIER, "§eNenhuma construção sua por perto", List.of()));
        }
        button(holder, 45, back(), shift -> openItems(player));
        player.openInventory(holder.getInventory());
    }

    /** "/obra desmontar abrigo": straight to the one with that name, or a list of only those. */
    void openDismantle(Player player, String name) {
        List<Standing> all = designer.standing(player, null);
        List<Standing> named = named(all, s -> List.of(name(player, s), // what they read, what it was built as and its id
                s.job() == null ? "" : s.job().name, s.building() == null ? s.job().type : s.building().key()), name);
        if (named.isEmpty()) {
            player.sendMessage("§eNenhuma construção sua chamada \"" + name + "\" a menos de " + CivsDesigner.NEARBY
                    + " blocos." + (all.isEmpty() ? "" : " §7Estas são as que estão por perto."));
            openStanding(player, all);
        } else if (named.size() > 1) {
            openStanding(player, named);
        } else if (named.getFirst().job() != null) {
            openDismantle(player, named.getFirst().job());
        } else {
            openBuilding(player, named.getFirst());
        }
    }

    /** Names a player may finish typing after "/obra desmontar". */
    List<String> names(Player player) {
        return designer.standing(player, null).stream().map(s -> name(player, s).toLowerCase(Locale.ROOT)).distinct()
                .toList();
    }

    /** Those called exactly that, or else those with it in their name. Case and accents do not matter. */
    static <T> List<T> named(List<T> all, Function<T, List<String>> names, String wanted) {
        String text = bare(wanted);
        List<T> exact = all.stream().filter(t -> names.apply(t).stream().anyMatch(n -> bare(n).equals(text))).toList();
        return !exact.isEmpty() ? exact
                : all.stream().filter(t -> names.apply(t).stream().anyMatch(n -> bare(n).contains(text))).toList();
    }

    private static String bare(String name) {
        return Normalizer.normalize(name.replaceAll("§.", ""), Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).strip();
    }

    private String name(Player player, Standing s) {
        Blueprint b = blueprint(player, s);
        return b == null ? s.job() == null ? s.building().key() : s.job().name : b.name();
    }

    private Blueprint blueprint(Player player, Standing s) {
        ObraSmall small = s.job() == null ? null : designer.small(s.job());
        return small != null ? small.blueprint() : plugin.getCivsHook().blueprint(
                s.building() == null ? s.job().type : s.building().key(), player);
    }

    private void openBuilding(Player player, Standing s) {
        Blueprint b = s.building() == null ? null : plugin.getCivsHook().blueprint(s.building().key(), player);
        Holder holder = create(b == null ? s.job().name : b.name(), 27);
        holder.getInventory().setItem(4, standing(player, s, ""));
        if (CivsDesigner.supported(b)) {
            button(holder, 10, item(Material.PAINTING, "§bReformar", List.of("§7Mesma construção com outro estilo,",
                    "§7blocos, cor e planta.")), shift ->
                            designer.replace(player, s.building(), b, draft -> openDesign(player, draft)));
        }
        Blueprint next = s.building() == null ? null : designer.available(player).stream().filter(c ->
                !c.replaces().isEmpty() && designer.standing(player, c.replaces()).stream().anyMatch(o ->
                        o.building().at().equals(s.building().at()))).findFirst().orElse(null);
        if (next != null) {
            button(holder, 12, item(next.icon(), "§6Evoluir para " + next.name(), List.of(
                    "§7Usa a planta que você já tem.")), shift ->
                            designer.replace(player, s.building(), next, draft -> openDesign(player, draft)));
        }
        if (s.job() != null && (s.building() != null || designer.small(s.job()) != null)) {
            button(holder, 14, item(Material.PISTON, "§aMudar de lugar", List.of("§7Leva a construção inteira, com baús,",
                    "§7camas, moradores e o que você mudou.", "§7Dá para desfazer.")), shift -> {
                        player.closeInventory();
                        designer.planner().choose(player, s.job());
                    });
        }
        if (s.job() == null && s.building() != null) {
            button(holder, 14, item(Material.PISTON, "§aMudar de lugar", List.of("§7Leva o que você construiu à mão,",
                    "§7com o que passa da área dela.", "§7Dá para desfazer.")), shift -> {
                        player.closeInventory();
                        designer.planner().choose(player, s.building());
                    });
        }
        if (s.job() != null) {
            button(holder, 16, item(Material.TNT, "§cDesmontar", List.of("§7Tira a construção e devolve tudo o que",
                    "§7foi pago, mais o que está nos baús.")), shift -> openDismantle(player, s.job()));
        } else {
            holder.getInventory().setItem(16, item(Material.BARRIER, "§eDesmontar é à mão", List.of(
                    "§7Esta foi feita à mão, então o mestre não",
                    "§7sabe o que foi pago nem o que havia antes.",
                    "§7Quebre o bloco do Civs em §f" + s.building().at().getBlockX() + ", "
                            + s.building().at().getBlockY() + ", " + s.building().at().getBlockZ(),
                    "§7para receber a planta, e depois o resto.")));
        }
        button(holder, 18, back(), shift -> openStanding(player));
        player.openInventory(holder.getInventory());
    }

    /** Last question before a ready-made building comes down. */
    void openDismantle(Player player, Job job) {
        Holder holder = create("Desmontar " + job.name + "?", 27);
        holder.getInventory().setItem(13, item(Material.CHEST, "§eVolta para quem pagou", List.of(
                "§7" + job.paid.stream().mapToInt(ItemStack::getAmount).sum() + " itens"
                        + (job.coins > 0 ? " e " + (int) job.coins + " moedas" : ""), "§7e o conteúdo dos baús.")));
        button(holder, 11, item(Material.LIME_CONCRETE, "§aManter", List.of()), shift -> player.closeInventory());
        button(holder, 15, item(Material.RED_CONCRETE, "§cDesmontar agora", List.of("§7O terreno volta a ser o que era.")),
                shift -> {
                    player.closeInventory();
                    String refusal = designer.dismantle(player, job);
                    player.sendMessage(refusal == null ? "§6⚒ Desmontando " + job.name + "..."
                            : "§cNão dá para desmontar: " + refusal + ".");
                });
        player.openInventory(holder.getInventory());
    }
}
