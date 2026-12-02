package ua.kpi.comsys.vthreads;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;

public final class CompletableFutureFlightHotelAggregator
        implements FlightHotelAggregator, AutoCloseable {
    private static final int SCHEDULER_THREADS = 4;

    private final ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(
            SCHEDULER_THREADS, Thread.ofPlatform().name("provider-async-", 1).factory());
    private final List<TravelProvider> providers;

    public CompletableFutureFlightHotelAggregator() {
        this(SimulatedTravelProvider.defaults());
    }

    CompletableFutureFlightHotelAggregator(List<TravelProvider> providers) {
        this.providers = List.copyOf(providers);
        scheduler.setRemoveOnCancelPolicy(true);
    }

    @Override
    public AggregatedResult aggregateOffers(SearchQuery query) {
        CompletableFuture<AggregatedResult> pending = aggregateOffersAsync(query);
        try {
            return pending.get();
        } catch (InterruptedException failure) {
            pending.cancel(false);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for travel offers", failure);
        } catch (ExecutionException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException("Could not aggregate travel offers", cause);
        }
    }

    public CompletableFuture<AggregatedResult> aggregateOffersAsync(SearchQuery query) {
        long startedAt = System.nanoTime();
        FlightOffers.validate(query);

        List<CompletableFuture<List<TravelOffer>>> calls = new ArrayList<>(providers.size());
        List<CompletableFuture<List<TravelOffer>>> recovered = new ArrayList<>(providers.size());
        try {
            for (TravelProvider provider : providers) {
                CompletableFuture<List<TravelOffer>> call = provider.fetchAsync(query, scheduler);
                calls.add(call);
                recovered.add(call.exceptionally(FlightOffers::providerFailed));
            }
        } catch (RuntimeException | Error failure) {
            cancelCalls(calls);
            throw failure;
        }

        CompletableFuture<AggregatedResult> result = CompletableFuture
                .allOf(recovered.toArray(CompletableFuture<?>[]::new))
                .thenApply(ignored -> FlightOffers.aggregate(
                        query, recovered.stream().map(CompletableFuture::join).toList(), startedAt));
        result.whenComplete((value, failure) -> {
            if (result.isCancelled()) {
                cancelCalls(calls);
            }
        });
        return result;
    }

    private static void cancelCalls(List<CompletableFuture<List<TravelOffer>>> calls) {
        for (CompletableFuture<List<TravelOffer>> call : calls) {
            call.cancel(false);
        }
    }

    @Override
    public void close() {
        ProviderExecutors.close(scheduler);
    }
}
