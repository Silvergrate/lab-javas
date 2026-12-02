package ua.kpi.comsys.vthreads;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;

interface TravelProvider {
    List<TravelOffer> fetch(SearchQuery query) throws InterruptedException;

    CompletableFuture<List<TravelOffer>> fetchAsync(
            SearchQuery query, ScheduledExecutorService scheduler);
}
