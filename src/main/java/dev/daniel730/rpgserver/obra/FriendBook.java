package dev.daniel730.rpgserver.obra;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What one player lived with each of the towns' people, by name, and the adventure that is on. Kept on the player. */
final class FriendBook {

    static final int PER_HEART = 100;
    static final int MOST_HEARTS = 10;
    private static final String CUT = "\t";
    private static final int FIELDS = 9;

    /** Days are "2026-12-24" and weeks "2026-W52"; empty is never. */
    static final class Bond {
        int points;
        String talked = "";
        String gifted = "";
        String helped = "";
        String walkDay = "";
        int walked;
        String treated = "";
        /** How many of their own stories were lived. */
        int story;
        boolean keepsake;

        int hearts() {
            return Math.clamp(points / PER_HEART, 0, MOST_HEARTS);
        }

        /** Points never go under zero nor over the last heart. Returns true when a heart was won. */
        boolean add(int amount) {
            int before = hearts();
            points = Math.clamp(points + amount, 0, PER_HEART * MOST_HEARTS);
            return hearts() > before;
        }

        /** One more minute together; false when today has no more to give. */
        boolean walk(String today, int most) {
            if (!walkDay.equals(today)) {
                walkDay = today;
                walked = 0;
            }
            return walked < most && ++walked > 0;
        }
    }

    enum Step { GO, BACK }

    /**
     * The adventure of the player. {@code story} is the place in the person's own stories, or -1; {@code tale} is the
     * title, which finds it in amizade.yml again. {@code to} is the name of who gets a letter, or empty.
     */
    record Trip(String person, String town, String tale, int story, Step step, String world, int x, int y, int z,
                String to, int coins) {

        /** Height not known yet, because nobody has been there. */
        static final int NOWHERE = Integer.MIN_VALUE;

        Trip step(Step next) {
            return new Trip(person, town, tale, story, next, world, x, y, z, to, coins);
        }

        Trip at(int nx, int ny, int nz) {
            return new Trip(person, town, tale, story, step, world, nx, ny, nz, to, coins);
        }

        String write() {
            return String.join(CUT, person, town, tale, "" + story, step.name(), world, "" + x, "" + y, "" + z, to,
                    "" + coins);
        }

        /** Null when it cannot be read. */
        static Trip read(String raw) {
            String[] p = raw == null ? new String[0] : raw.split(CUT, -1);
            try {
                return p.length != 11 ? null : new Trip(p[0], p[1], p[2], Integer.parseInt(p[3]), Step.valueOf(p[4]),
                        p[5], Integer.parseInt(p[6]), Integer.parseInt(p[7]), Integer.parseInt(p[8]), p[9],
                        Integer.parseInt(p[10]));
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
    }

    final Map<String, Bond> bonds = new LinkedHashMap<>();
    Trip trip;
    /** Adventures paid today. */
    String paidDay = "";
    int paid;

    Bond bond(String name) {
        return bonds.computeIfAbsent(name, n -> new Bond());
    }

    int hearts(String name) {
        Bond bond = bonds.get(name);
        return bond == null ? 0 : bond.hearts();
    }

    /** Coins for one more adventure today, or 0 when the day's share is over. */
    int pay(String today, int coins, int most) {
        if (!paidDay.equals(today)) {
            paidDay = today;
            paid = 0;
        }
        return paid++ < most ? coins : 0;
    }

    List<String> write() {
        List<String> out = new ArrayList<>();
        out.add("*" + CUT + paidDay + CUT + paid);
        if (trip != null) {
            out.add(">" + CUT + trip.write());
        }
        bonds.forEach((name, b) -> out.add(String.join(CUT, name, "" + b.points, b.talked, b.gifted, b.helped,
                b.walkDay + "=" + b.walked, b.treated, "" + b.story, "" + b.keepsake)));
        return out;
    }

    /** Lines that cannot be read are left out; the others are kept. */
    static FriendBook read(List<String> lines) {
        FriendBook book = new FriendBook();
        for (String line : lines) {
            String[] p = line.split(CUT, -1);
            try {
                if (p[0].equals("*")) {
                    book.paidDay = p[1];
                    book.paid = Integer.parseInt(p[2]);
                } else if (p[0].equals(">")) {
                    book.trip = Trip.read(String.join(CUT, Arrays.copyOfRange(p, 1, p.length)));
                } else if (p.length == FIELDS) {
                    Bond b = new Bond();
                    b.points = Integer.parseInt(p[1]);
                    b.talked = p[2];
                    b.gifted = p[3];
                    b.helped = p[4];
                    int cut = p[5].indexOf('=');
                    b.walkDay = p[5].substring(0, cut);
                    b.walked = Integer.parseInt(p[5].substring(cut + 1));
                    b.treated = p[6];
                    b.story = Integer.parseInt(p[7]);
                    b.keepsake = Boolean.parseBoolean(p[8]);
                    book.bonds.put(p[0], b);
                }
            } catch (NumberFormatException | IndexOutOfBoundsException e) {
                // a damaged line loses one person, not the whole book
            }
        }
        return book;
    }
}
