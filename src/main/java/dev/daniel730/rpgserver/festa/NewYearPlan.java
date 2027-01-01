package dev.daniel730.rpgserver.festa;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;

/** When the towns launch their fireworks, on the clock of {@link FestaPlan#LISBON}. */
record NewYearPlan(LocalDateTime from, LocalDateTime until, int every, List<LocalDateTime> midnights) {

    enum Show { NONE, SMALL, HOUR, MIDNIGHT }

    /** Malformed midnights are left out; without both dates there is never a show. */
    static NewYearPlan of(String from, String until, int every, List<String> midnights) {
        return new NewYearPlan(FestaPlan.time(from), FestaPlan.time(until), Math.clamp(every, 1, 60),
                midnights.stream().map(FestaPlan::time).filter(Objects::nonNull).toList());
    }

    boolean active(LocalDateTime now) {
        return from != null && until != null && !now.isBefore(from) && now.isBefore(until);
    }

    /** What starts in this minute. */
    Show at(LocalDateTime now) {
        if (!active(now)) {
            return Show.NONE;
        }
        if (midnights.contains(now.truncatedTo(ChronoUnit.MINUTES))) {
            return Show.MIDNIGHT;
        }
        return now.getMinute() == 0 ? Show.HOUR : now.getMinute() % every == 0 ? Show.SMALL : Show.NONE;
    }
}
