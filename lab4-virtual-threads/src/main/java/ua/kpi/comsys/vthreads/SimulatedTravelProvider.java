package ua.kpi.comsys.vthreads;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

record SimulatedTravelProvider(String name) implements TravelProvider {
    static List<TravelProvider> defaults() {
        return List.of(
                new SimulatedTravelProvider("SkyScanner"),
                new SimulatedTravelProvider("Booking"),
                new SimulatedTravelProvider("Expedia"));
    }

    @Override
    public List<TravelOffer> fetch(SearchQuery query) throws InterruptedException {
        Thread.sleep(delayMs());
        return createOffers(query);
    }

    @Override
    public CompletableFuture<List<TravelOffer>> fetchAsync(
            SearchQuery query, ScheduledExecutorService scheduler) {
        CompletableFuture<List<TravelOffer>> result = new CompletableFuture<>();
        ScheduledFuture<?> scheduled = scheduler.schedule(() -> {
            try {
                result.complete(createOffers(query));
            } catch (Throwable failure) {
                result.completeExceptionally(failure);
            }
        }, delayMs(), TimeUnit.MILLISECONDS);
        result.whenComplete((offers, failure) -> {
            if (result.isCancelled()) {
                scheduled.cancel(false);
            }
        });
        return result;
    }

    private static int delayMs() {
        return ThreadLocalRandom.current().nextInt(200, 801);
    }

    private List<TravelOffer> createOffers(SearchQuery query) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        if (random.nextInt(100) < 15) {
            throw new RuntimeException("Provider timeout");
        }

        int offerCount = random.nextInt(1, 4);
        List<TravelOffer> offers = new ArrayList<>(offerCount);
        for (int index = 1; index <= offerCount; index++) {
            BigDecimal price = BigDecimal.valueOf(random.nextInt(5_000, 250_001), 2);
            double rating = random.nextInt(10, 51) / 10.0;
            String details = "%s–%s on %s, offer %d"
                    .formatted(query.origin(), query.destination(), query.date(), index);
            offers.add(new TravelOffer(name, price, rating, details));
        }
        return offers;
    }
}
