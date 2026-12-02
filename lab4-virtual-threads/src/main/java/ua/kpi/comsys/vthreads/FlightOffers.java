package ua.kpi.comsys.vthreads;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

final class FlightOffers {
    private static final Pattern IATA_CODE = Pattern.compile("[A-Z]{3}");

    private FlightOffers() {}

    static void validate(SearchQuery query) {
        if (query == null) {
            throw new IllegalArgumentException("Search query must be provided");
        }
        validateIataCode(query.origin(), "Origin");
        validateIataCode(query.destination(), "Destination");
        if (query.origin().equals(query.destination())) {
            throw new IllegalArgumentException("Origin and destination must differ");
        }

        LocalDate today = LocalDate.now();
        LocalDate date = query.date();
        if (date == null || date.isBefore(today) || date.isAfter(today.plusYears(1))) {
            throw new IllegalArgumentException(
                    "Date must be between today and one year from today, inclusive");
        }
    }

    static AggregatedResult aggregate(
            SearchQuery query, List<List<TravelOffer>> providerOffers, long startedAt) {
        List<TravelOffer> offers = providerOffers.stream().flatMap(List::stream).toList();
        String traceId = "TRACE-FLIGHT-" + UUID.randomUUID();
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
        return new AggregatedResult(traceId, query, offers, elapsedMs);
    }

    static List<TravelOffer> providerFailed(Throwable failure) {
        Throwable cause = failure;
        while (cause instanceof CompletionException && cause.getCause() != null) {
            cause = cause.getCause();
        }
        if (cause instanceof RuntimeException) {
            return List.of();
        }
        if (cause instanceof Error error) {
            throw error;
        }
        throw new IllegalStateException("Provider call did not complete", cause);
    }

    private static void validateIataCode(String value, String field) {
        if (value == null || !IATA_CODE.matcher(value).matches()) {
            throw new IllegalArgumentException(field + " must be a three-letter uppercase IATA code");
        }
    }
}
