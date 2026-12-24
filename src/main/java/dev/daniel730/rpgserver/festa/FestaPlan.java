package dev.daniel730.rpgserver.festa;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

/** When the parties are, on the clock of {@link #LISBON}. */
record FestaPlan(List<LocalDateTime> parties, int minutes, LocalDateTime decorFrom, LocalDateTime decorUntil) {

    static final ZoneId LISBON = ZoneId.of("Europe/Lisbon");
    private static final ZoneId BRASILIA = ZoneId.of("America/Sao_Paulo");
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM");

    /** Malformed hours are left out. */
    static FestaPlan of(List<String> parties, int minutes, String from, String until) {
        List<LocalDateTime> read = new ArrayList<>();
        for (String raw : parties) {
            LocalDateTime at = time(raw);
            if (at != null) {
                read.add(at);
            }
        }
        read.sort(null);
        return new FestaPlan(List.copyOf(read), Math.max(1, minutes), time(from), time(until));
    }

    static LocalDateTime time(String raw) {
        try {
            return raw == null ? null : LocalDateTime.parse(raw.trim());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    boolean decorated(LocalDateTime now) {
        return decorFrom != null && decorUntil != null && !now.isBefore(decorFrom) && now.isBefore(decorUntil);
    }

    /** Start of the party that is on, or null. */
    LocalDateTime current(LocalDateTime now) {
        return parties.stream().filter(p -> !now.isBefore(p) && now.isBefore(p.plusMinutes(minutes))).findFirst()
                .orElse(null);
    }

    List<LocalDateTime> next(LocalDateTime now) {
        return parties.stream().filter(p -> p.isAfter(now)).toList();
    }

    /** Whole minutes until the next party, rounded up; -1 when there are no more. */
    long untilNext(LocalDateTime now) {
        List<LocalDateTime> next = next(now);
        return next.isEmpty() ? -1 : (Duration.between(now, next.getFirst()).toSeconds() + 59) / 60;
    }

    /** "hoje às 20:00 em Lisboa (17:00 em Brasília)"; the day comes again when it is another one in Brazil. */
    static String say(LocalDateTime at, LocalDateTime now) {
        String here = day(at, now);
        String there = day(brasilia(at), brasilia(now));
        return here + " às " + at.format(HOUR) + " em Lisboa (" + (there.equals(here) ? "" : there + " às ")
                + brasilia(at).format(HOUR) + " em Brasília)";
    }

    /** "20:00 em Lisboa, 17:00 em Brasília". */
    static String clock(LocalDateTime now) {
        return now.format(HOUR) + " em Lisboa, " + brasilia(now).format(HOUR) + " em Brasília";
    }

    private static LocalDateTime brasilia(LocalDateTime lisbon) {
        return lisbon.atZone(LISBON).withZoneSameInstant(BRASILIA).toLocalDateTime();
    }

    /** "hoje", "amanhã" or "26/12". */
    private static String day(LocalDateTime at, LocalDateTime now) {
        long days = at.toLocalDate().toEpochDay() - now.toLocalDate().toEpochDay();
        return days == 0 ? "hoje" : days == 1 ? "amanhã" : at.format(DAY);
    }
}
