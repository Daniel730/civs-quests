package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraPeople.Person;
import org.bukkit.Location;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/** A party that takes the people out of their towns: who stays where, and who has already walked in. */
final class ObraParty {

    /** Whoever is seen for the first time after this is already inside. */
    private static final long LATE = 8 * 60_000L;

    private final List<Location> seats;
    private final Location gate;
    private final long began = System.currentTimeMillis();
    private final Set<String> came = new HashSet<>();
    /** Place of each guest by tag, so that nobody moves when somebody new comes to live in a town. */
    private final Map<String, Location> places = new HashMap<>();

    ObraParty(List<Location> seats, Location gate) {
        this.seats = List.copyOf(seats);
        this.gate = gate;
    }

    /** The same people with a place at the party; the guards stay at the walls, and so does who does not fit. */
    List<Person> seat(List<Person> everybody) {
        List<Person> out = new ArrayList<>();
        for (Person p : everybody) {
            if (!p.role().equals(ObraWalls.GUARD) && !places.containsKey(p.tag()) && places.size() < seats.size()) {
                places.put(p.tag(), seats.get(places.size()));
            }
            Location at = places.get(p.tag());
            out.add(at == null ? p : new Person(p.role(), p.town(), p.place(), p.name(), p.job(), p.profession(),
                    p.says(), p.outfit(), at.clone()));
        }
        return out;
    }

    int taken() {
        return places.size();
    }

    /** True once for each guest while the party is young: they come in through the gate. */
    boolean arrives(Person person) {
        return places.containsKey(person.tag()) && came.add(person.tag())
                && System.currentTimeMillis() - began < LATE;
    }

    Location gate() {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        return gate.clone().add(r.nextInt(-3, 4), 0, r.nextInt(-2, 4));
    }
}
