package ua.kpi.comsys.vthreads;

import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public final class ThreadPoolFlightHotelAggregator extends BlockingFlightHotelAggregator {
    public ThreadPoolFlightHotelAggregator() {
        this(10);
    }

    public ThreadPoolFlightHotelAggregator(int poolSize) {
        this(poolSize, SimulatedTravelProvider.defaults());
    }

    ThreadPoolFlightHotelAggregator(int poolSize, List<TravelProvider> providers) {
        super(new ThreadPoolExecutor(
                poolSize,
                poolSize,
                0L,
                TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(),
                Thread.ofPlatform().name("provider-pool-", 1).factory()), providers);
    }
}
