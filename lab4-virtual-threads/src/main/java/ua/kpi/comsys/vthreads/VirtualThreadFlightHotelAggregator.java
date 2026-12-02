package ua.kpi.comsys.vthreads;

import java.util.List;
import java.util.concurrent.Executors;

public final class VirtualThreadFlightHotelAggregator extends BlockingFlightHotelAggregator {
    public VirtualThreadFlightHotelAggregator() {
        this(SimulatedTravelProvider.defaults());
    }

    VirtualThreadFlightHotelAggregator(List<TravelProvider> providers) {
        super(Executors.newVirtualThreadPerTaskExecutor(), providers);
    }
}
