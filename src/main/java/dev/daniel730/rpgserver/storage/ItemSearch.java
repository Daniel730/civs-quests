package dev.daniel730.rpgserver.storage;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Finds items by what a player types: the id, the name someone gave the item, or everyday Portuguese. The server
 * only knows the English names, so the Portuguese ones come from a list of the words items are made of.
 */
final class ItemSearch {

    /** {@code id}: such as {@code oak_log}. {@code name}: given to the item, or empty. */
    record Entry(String id, String name) { }

    private static final Set<String> FILLER = Set.of("de", "do", "da", "dos", "das", "e", "com", "of");
    /** Portuguese word, singular and without accents, to the words of ids it may stand for. */
    private static final Map<String, Set<String>> WORDS = new HashMap<>();

    static {
        for (String line : """
                carvalho oak;escuro dark;abeto spruce;pinheiro spruce;betula birch;selva jungle;acacia acacia
                mangue mangrove;cerejeira cherry;cereja cherry;palido pale;carmesim crimson;distorcido warped
                bambu bamboo;tronco log stem;tora log stem;tabua planks;madeira log wood planks;descascado stripped
                graveto stick;vareta stick rod;laje slab;escada stairs ladder;cerca fence;portao gate;porta door
                alcapao trapdoor;botao button;placa sign plate;muda sapling propagule;folha leaves
                pedra stone;pedregulho cobblestone;ardosia deepslate;granito granite;diorito diorite;andesito andesite
                tufo tuff;calcita calcite;basalto basalt;obsidiana obsidian;arenito sandstone;tijolo brick bricks
                polido polished;liso smooth;musgoso mossy;rachado cracked;cinzelado chiseled;muro wall
                terra dirt;areia sand;cascalho gravel;argila clay;lama mud;neve snow;gelo ice;silex flint;vidro glass
                vidraca pane;concreto concrete;cimento powder;terracota terracotta;grama grass
                ferro iron;ouro gold golden;cobre copper;diamante diamond;esmeralda emerald;carvao coal charcoal
                lapis lapis;quartzo quartz;ametista amethyst;bruto raw;minerio ore;barra ingot bars;lingote ingot
                pepita nugget;fragmento shard scrap;bloco block;po dust powder;corante dye
                espada sword;machado axe;picareta pickaxe;pa shovel;enxada hoe;lanca spear;arco bow;besta crossbow
                flecha arrow;escudo shield;capacete helmet;peitoral chestplate;calca leggings;bota boots
                tesoura shears;balde bucket;agua water;leite milk;bussola compass;relogio clock;sela saddle
                laco lead;isqueiro steel;tocha torch;lanterna lantern;lampiao lantern;vela candle;fogueira campfire
                bau chest;barril barrel;fornalha furnace;bancada table;estante bookshelf;cama bed
                livro book;papel paper;mapa map;moldura frame;quadro painting;trilho rail;carrinho minecart;barco boat
                funil hopper;pistao piston;alavanca lever;repetidor repeater;comparador comparator
                trigo wheat;semente seeds;pao bread;cenoura carrot;batata potato;beterraba beetroot;maca apple
                melancia melon;abobora pumpkin;cacau cocoa;acucar sugar;cana cane;bolo cake;biscoito cookie;ovo egg
                torta pie;mel honey;favo honeycomb;cogumelo mushroom;cacto cactus;alga kelp;flor flower
                carne beef porkchop mutton chicken rabbit;bife beef;porco porkchop;frango chicken;carneiro mutton
                coelho rabbit;peixe cod salmon;bacalhau cod;salmao salmon;assado cooked baked;cozido cooked;cru raw
                podre rotten flesh;osso bone;farinha meal;linha string;teia cobweb;aranha spider;olho eye
                polvora gunpowder;perola pearl;couro leather;pena feather;la wool;tapete carpet;tinta ink;slime slime
                garrafa bottle;frasco bottle;pocao potion;vara rod;pesca fishing;experiencia experience;livro book
                encantado enchanted;etiqueta tag;branco white;preto black;vermelho red;azul blue;verde green
                amarelo yellow;laranja orange;rosa pink;roxo purple;marrom brown;cinza gray;claro light;ciano cyan
                """.strip().split("[;\n]")) {
            String[] words = line.strip().split(" ");
            WORDS.put(words[0], Set.of(Arrays.copyOfRange(words, 1, words.length)));
        }
    }

    private ItemSearch() {
    }

    /**
     * Positions of the entries that have every word typed. When some are nothing more than what was typed, only
     * those: "tábuas de carvalho" is oak planks, not dark oak ones.
     */
    static List<Integer> find(String typed, List<Entry> entries) {
        String plain = plain(typed);
        List<String> words = Arrays.stream(plain.split(" ")).filter(w -> !w.isEmpty() && !FILLER.contains(w)).toList();
        if (words.isEmpty()) {
            return List.of();
        }
        List<Integer> some = new ArrayList<>();
        List<Integer> exact = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            String name = plain(entries.get(i).name());
            List<String> id = List.of(plain(entries.get(i).id()).split(" "));
            if (plain.equals(name) || words.equals(id)) {
                exact.add(i);
            } else if (name.contains(plain) || words.stream().allMatch(w -> id.stream().anyMatch(t -> says(w, t)))) {
                some.add(i);
                if (name.isEmpty() && id.stream().allMatch(t -> words.stream().anyMatch(w -> means(w, t)))) {
                    exact.add(i);
                }
            }
        }
        return exact.isEmpty() ? some : exact;
    }

    /** Lower case, without accents, and with single spaces between words. */
    static String plain(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").strip();
    }

    /** Also takes the beginning of an English word. */
    private static boolean says(String typed, String word) {
        return typed.length() > 2 && word.startsWith(typed) || means(typed, word);
    }

    private static boolean means(String typed, String word) {
        return typed.equals(word) || forms(typed).anyMatch(f -> WORDS.getOrDefault(f, Set.of()).contains(word));
    }

    /** The word as it is and in the masculine singular: "douradas" and "vermelha" are written many ways. */
    private static Stream<String> forms(String word) {
        List<String> out = new ArrayList<>(List.of(word));
        String one = word;
        if (word.endsWith("oes") || word.endsWith("aes")) {
            one = word.substring(0, word.length() - 3) + "ao";
        } else if (word.endsWith("s")) {
            one = word.substring(0, word.length() - 1);
        }
        out.add(one);
        if (one.endsWith("a")) {
            out.add(one.substring(0, one.length() - 1) + "o");
        }
        if (one.endsWith("e")) {
            out.add(one.substring(0, one.length() - 1)); // flores, pás de cor
        }
        return out.stream();
    }

    /** Ids of what the word being typed may become, in English or in Portuguese. */
    static List<String> suggest(String typed, List<Entry> entries, int most) {
        String plain = plain(typed);
        Set<Integer> found = new TreeSet<>(find(typed, entries));
        for (int i = 0; i < entries.size(); i++) {
            String id = entries.get(i).id();
            if (id.startsWith(typed.toLowerCase(Locale.ROOT)) || WORDS.entrySet().stream()
                    .filter(w -> w.getKey().startsWith(plain))
                    .anyMatch(w -> Arrays.stream(id.split("_")).anyMatch(w.getValue()::contains))) {
                found.add(i);
            }
        }
        return found.stream().map(i -> entries.get(i).id()).distinct().limit(most).toList();
    }
}
