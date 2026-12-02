package ua.kpi.comsys.vthreads;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

abstract class BlockingFlightHotelAggregator implements FlightHotelAggregator, AutoCloseable {
    private final ExecutorService executor;
    private final List<TravelProvider> providers;

    BlockingFlightHotelAggregator(ExecutorService executor, List<TravelProvider> providers) {
        this.executor = executor;
        this.providers = List.copyOf(providers);
    }

    @Override
    public AggregatedResult aggregateOffers(SearchQuery query) {
        long startedAt = System.nanoTime();
        FlightOffers.validate(query);

        List<Future<List<TravelOffer>>> pending = new ArrayList<>(providers.size());
        try {
            for (TravelProvider provider : providers) {
                pending.add(executor.submit(() -> provider.fetch(query)));
            }

            List<List<TravelOffer>> providerOffers = new ArrayList<>(providers.size());
            for (Future<List<TravelOffer>> future : pending) {
                try {
                    providerOffers.add(future.get());
                } catch (ExecutionException failure) {
                    providerOffers.add(FlightOffers.providerFailed(failure.getCause()));
                }
            }
            return FlightOffers.aggregate(query, providerOffers, startedAt);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for travel offers", failure);
        } finally {
            for (Future<List<TravelOffer>> future : pending) {
                if (!future.isDone()) {
                    future.cancel(true);
                }
            }
        }
    }

    @Override
    public void close() {
        ProviderExecutors.close(executor);
    }
}
