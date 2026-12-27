package dev.daniel730.rpgserver.village;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.gui.PlayerHubHolder.HubClick;
import dev.daniel730.rpgserver.hook.CivsHook;
import dev.daniel730.rpgserver.obra.ObraService;
import dev.daniel730.rpgserver.world.AbandonmentService;
import dev.daniel730.rpgserver.world.WildVillageService;
import dev.daniel730.rpgserver.world.WorldEventService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Everything waiting to be done in a player's villages, for the "Avisos" tab of the hub. */
public final class VillageTasks {

    private static final int MAX_LINES = 5;

    private VillageTasks() {
    }

    public static List<VillageTask> of(RpgServerPlugin plugin, Player player) {
        List<VillageTask> out = new ArrayList<>();
        CivsHook civs = plugin.getCivsHook();
        if (civs != null) {
            civs.buildingNeeds(player).forEach(need -> out.add(building(need)));
            civs.townNeeds(player).forEach(need -> out.add(town(need)));
        }
        ObraService works = plugin.getObraService();
        if (works != null) {
            works.openWorks(player).forEach(work -> out.add(work(work)));
            works.unfinishedRings(player).forEach(ring -> out.add(new VillageTask(VillageTask.Kind.RING,
                    Material.SCAFFOLDING, "Anel " + ring.ring() + " de " + ring.town(),
                    list("Falta construir:", ring.missing().stream().map(m -> (Component) Component.text(m)).toList()),
                    HubClick.command("obra"), "ver as obras", null)));
        }
        int crate = plugin.getCivsDesigner() == null ? 0 : plugin.getCivsDesigner().crate(player);
        if (crate > 0) {
            out.add(new VillageTask(VillageTask.Kind.CRATE, Material.CHEST, "Caixa do Mestre",
                    List.of(gray(crate + (crate == 1 ? " item guardado" : " itens guardados") + " para você.")),
                    HubClick.command("obra caixa"), "receber", null));
        }
        WildVillageService wild = plugin.getWildVillageService();
        if (wild != null) {
            wild.notices(player).forEach(notice -> out.add(new VillageTask(VillageTask.Kind.TOWN,
                    notice.attacked() ? Material.IRON_SWORD : Material.GOLD_INGOT,
                    notice.name() + (notice.attacked() ? ": invasão" : ": tributo"),
                    List.of(gray(notice.attacked() ? "Outra vila quer tomar a sua vassala. Vá defendê-la."
                            : notice.coins() + " moedas esperam por você no sino.")),
                    HubClick.command(notice.attacked() ? "mundo desafiar" : "mundo tributo"),
                    notice.attacked() ? "defender" : "recolher", notice.at())));
        }
        AbandonmentService abandon = plugin.getAbandonmentService();
        if (abandon != null) {
            abandon.playerNotices(player).forEach(notice -> out.add(new VillageTask(VillageTask.Kind.TOWN,
                    notice.occupied() ? Material.IRON_AXE : Material.VINE,
                    notice.town() + (notice.occupied() ? ": ocupada por bandidos" : ": abandonada"),
                    List.of(gray(notice.occupied()
                            ? "Expulse os bandidos para retomar sua vila e ganhar recompensa."
                            : "Ninguém visita há " + String.format(Locale.ROOT, "%.0f", notice.idleDays())
                            + " dias. A natureza está tomando conta.")),
                    HubClick.command("mundo"), notice.occupied() ? "ver ocupação" : "ver no /mundo", notice.at())));
        }
        WorldEventService events = plugin.getWorldEventService();
        if (events != null) {
            events.activeNotices().forEach(notice -> out.add(new VillageTask(VillageTask.Kind.TOWN,
                    switch (notice.type()) {
                        case METEOR -> Material.MAGMA_BLOCK;
                        case TREASURE -> Material.CHEST;
                        case MERCHANT -> Material.EMERALD;
                        case HORDE -> Material.IRON_SWORD;
                        case BOSS -> Material.WITHER_SKELETON_SKULL;
                    },
                    notice.title(),
                    List.of(gray(notice.detail())),
                    HubClick.command("mundo"), "ver eventos", notice.at())));
        }
        out.sort(VillageTask.order(player.getLocation()));
        return List.copyOf(out);
    }

    private static VillageTask building(CivsHook.BuildingNeed need) {
        List<Component> lines = new ArrayList<>();
        switch (need.reason()) {
            case BLOCKS -> lines.addAll(list("Blocos que faltam:", wanted(need.missing())));
            case NO_CHEST -> lines.add(gray("O baú principal sumiu. Coloque um baú no lugar dele."));
            case SUPPLIES -> {
                lines.addAll(list("Coloque no baú principal:", wanted(need.missing())));
                if (!need.instead().isEmpty()) {
                    lines.add(gray("Também serve: ").append(Component.join(JoinConfiguration.commas(true),
                            wanted(need.instead()))));
                }
            }
            case OUTPUT_FULL -> lines.add(gray("O baú de saída está cheio. Esvazie para voltar a produzir."));
            case POWER -> lines.add(gray("A vila está sem energia para ela."));
            case UNSEEN -> {
                lines.add(gray("Estava parada na última vez que rodou."));
                lines.addAll(list("Para funcionar, usa:", wanted(need.missing())));
                lines.add(gray("Se já tem, veja se o baú de saída está cheio."));
            }
        }
        return new VillageTask(need.reason() == StopReason.BLOCKS ? VillageTask.Kind.BROKEN : VillageTask.Kind.STOPPED,
                need.icon(), need.name(), lines, HubClick.civsMenu("region?region=" + need.id()), "abrir a construção",
                need.at());
    }

    static VillageTask town(CivsHook.TownNeed need) {
        return switch (need.kind()) {
            case POWER -> new VillageTask(VillageTask.Kind.TOWN, Material.REDSTONE_LAMP, need.town() + ": pouca energia",
                    List.of(gray("Energia: " + need.has() + " de " + need.of() + "."),
                            gray("Construa ou abasteça quem gera energia.")),
                    HubClick.civsMenu("shop?parent=utilities"), "ver construções", null);
            case HOUSING -> new VillageTask(VillageTask.Kind.TOWN, Material.RED_BED, need.town() + ": sem casas livres",
                    List.of(gray("Moradores: " + need.has() + " de " + need.of() + "."),
                            gray("Construa casas de NPC para aumentar habitação e moradores.")),
                    HubClick.civsMenu("shop?parent=npchousing"), "ver casas", null);
            case VOTE -> new VillageTask(VillageTask.Kind.TOWN, Material.PAPER, need.town() + ": falta o seu voto",
                    List.of(gray("Escolha quem deve cuidar da vila.")),
                    HubClick.civsMenu("people?town=" + need.town()), "votar", null);
        };
    }

    private static VillageTask work(ObraService.WorkTask work) {
        return new VillageTask(VillageTask.Kind.WORK, work.icon(), work.name(),
                list(work.town() + " • " + work.stage() + ". Falta entregar:", work.missing()),
                HubClick.command("obra"), "entregar", work.location());
    }

    static List<Component> wanted(List<CivsHook.Wanted> items) {
        return items.stream().map(w -> {
            Component name = w.customName() != null && !w.customName().isBlank()
                    ? Component.text(w.customName())
                    : Component.translatable(w.item().translationKey());
            return (Component) name.append(Component.text(w.amount() > 1 ? " x" + w.amount() : ""));
        }).toList();
    }

    /** A header and its first entries, saying how many were left out. */
    static List<Component> list(String header, List<Component> entries) {
        if (entries.isEmpty()) {
            return List.of();
        }
        List<Component> out = new ArrayList<>();
        out.add(gray(header));
        int shown = entries.size() > MAX_LINES ? MAX_LINES - 1 : entries.size();
        entries.subList(0, shown).forEach(e -> out.add(Component.text("• ", NamedTextColor.WHITE).append(e)));
        if (shown < entries.size()) {
            out.add(gray("e mais " + (entries.size() - shown)));
        }
        return out;
    }

    private static Component gray(String text) {
        return Component.text(text, NamedTextColor.GRAY);
    }
}
