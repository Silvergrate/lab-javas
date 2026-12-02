package ua.kpi.comsys.vthreads;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FlightHotelAggregatorTest {
    private static final String TRACE_PREFIX = "TRACE-FLIGHT-";
    private static final TravelOffer FLIGHT = offer("SkyScanner", "350.00", "Direct flight");
    private static final TravelOffer OTHER_FLIGHT = offer("SkyScanner", "290.00", "Flight with a stop");
    private static final TravelOffer HOTEL = offer("Booking", "120.00", "Double room");
    private static final TravelOffer PACKAGE = offer("Expedia", "490.00", "Flight and room");

    @ParameterizedTest
    @EnumSource(Model.class)
    void rejectsInvalidQueriesBeforeCallingProviders(Model model) throws Exception {
        AtomicInteger calls = new AtomicInteger();
        TravelProvider provider = new StubProvider(query -> {
            calls.incrementAndGet();
            return List.of(FLIGHT);
        }, query -> {
            calls.incrementAndGet();
            return CompletableFuture.completedFuture(List.of(FLIGHT));
        });
        LocalDate today = LocalDate.now();
        List<SearchQuery> invalidQueries = List.of(
                new SearchQuery(null, "LHR", today),
                new SearchQuery("kbp", "LHR", today),
                new SearchQuery("KB1", "LHR", today),
                new SearchQuery("KBP ", "LHR", today),
                new SearchQuery("KBP", null, today),
                new SearchQuery("KBP", "LH", today),
                new SearchQuery("KBP", "lhr", today),
                new SearchQuery("KBP", "KBP", today),
                new SearchQuery("KBP", "LHR", null),
                new SearchQuery("KBP", "LHR", today.minusDays(1)),
                new SearchQuery("KBP", "LHR", today.plusYears(1).plusDays(1)));

        model.check(List.of(provider, provider, provider), aggregator -> {
            assertThrows(IllegalArgumentException.class, () -> aggregator.aggregateOffers(null));
            for (SearchQuery query : invalidQueries) {
                assertThrows(IllegalArgumentException.class, () -> aggregator.aggregateOffers(query),
                        query.toString());
            }
        });

        assertEquals(0, calls.get());
    }

    @ParameterizedTest
    @EnumSource(Model.class)
    void acceptsBothDateBoundaries(Model model) throws Exception {
        LocalDate today = LocalDate.now();
        SearchQuery earliest = new SearchQuery("KBP", "LHR", today);
        SearchQuery latest = new SearchQuery("KBP", "LHR", today.plusYears(1));

        model.check(List.of(successfulProvider(List.of(FLIGHT)), successfulProvider(List.of(HOTEL)),
                successfulProvider(List.of(PACKAGE))), aggregator -> {
            assertSame(earliest, aggregator.aggregateOffers(earliest).query());
            assertSame(latest, aggregator.aggregateOffers(latest).query());
        });
    }

    @ParameterizedTest
    @EnumSource(Model.class)
    void mergesOffersFromSuccessfulProvidersAndGeneratesResultMetadata(Model model) throws Exception {
        SearchQuery query = validQuery();
        List<TravelOffer> flightOffers = new ArrayList<>(List.of(FLIGHT, OTHER_FLIGHT));
        List<TravelProvider> providers = List.of(successfulProvider(flightOffers), timedOutProvider(),
                successfulProvider(List.of(PACKAGE)));

        model.check(providers, aggregator -> {
            AggregatedResult result = aggregator.aggregateOffers(query);
            AggregatedResult nextResult = aggregator.aggregateOffers(query);
            flightOffers.clear();

            assertSame(query, result.query());
            assertEquals(3, result.offers().size());
            assertEquals(Set.of(FLIGHT, OTHER_FLIGHT, PACKAGE), Set.copyOf(result.offers()));
            assertThrows(UnsupportedOperationException.class, () -> result.offers().add(HOTEL));
            assertTrue(result.traceId().startsWith(TRACE_PREFIX));
            String uuid = result.traceId().substring(TRACE_PREFIX.length());
            assertEquals(uuid, UUID.fromString(uuid).toString());
            assertNotEquals(result.traceId(), nextResult.traceId());
            assertTrue(result.executionTimeMs() >= 0);
        });
    }

    @ParameterizedTest
    @EnumSource(Model.class)
    void returnsAnEmptyOfferListWhenAllProvidersTimeOut(Model model) throws Exception {
        SearchQuery query = validQuery();

        model.check(List.of(timedOutProvider(), timedOutProvider(), timedOutProvider()), aggregator -> {
            AggregatedResult result = aggregator.aggregateOffers(query);

            assertSame(query, result.query());
            assertEquals(List.of(), result.offers());
        });
    }

    @ParameterizedTest
    @EnumSource(Model.class)
    void startsAllProvidersBeforeWaitingForResults(Model model) throws Exception {
        CountDownLatch allStarted = new CountDownLatch(3);
        CompletableFuture<Void> asyncGate = new CompletableFuture<>();
        asyncGate.orTimeout(5, TimeUnit.SECONDS);
        List<TravelProvider> providers = List.of(
                providerWaitingForPeers(model, FLIGHT, allStarted, asyncGate),
                providerWaitingForPeers(model, HOTEL, allStarted, asyncGate),
                providerWaitingForPeers(model, PACKAGE, allStarted, asyncGate));

        model.check(providers, aggregator -> {
            AggregatedResult result = aggregator.aggregateOffers(validQuery());

            assertEquals(3, result.offers().size());
            assertEquals(Set.of(FLIGHT, HOTEL, PACKAGE), Set.copyOf(result.offers()));
        });
    }

    @Test
    void asyncApiReturnsAStageThatCompletesAfterAllProvidersRespond() throws Exception {
        CompletableFuture<List<TravelOffer>> flight = new CompletableFuture<>();
        CompletableFuture<List<TravelOffer>> hotel = new CompletableFuture<>();
        CompletableFuture<List<TravelOffer>> packageOffer = new CompletableFuture<>();
        SearchQuery query = validQuery();
        List<TravelProvider> providers = List.of(pendingProvider(flight), pendingProvider(hotel),
                pendingProvider(packageOffer));

        try (var aggregator = new CompletableFutureFlightHotelAggregator(providers)) {
            CompletableFuture<AggregatedResult> result = aggregator.aggregateOffersAsync(query);

            assertFalse(result.isDone());
            flight.complete(List.of(FLIGHT));
            hotel.completeExceptionally(new RuntimeException("Provider timeout"));
            assertFalse(result.isDone());
            packageOffer.complete(List.of(PACKAGE));

            AggregatedResult value = result.get(5, TimeUnit.SECONDS);
            assertSame(query, value.query());
            assertEquals(2, value.offers().size());
            assertEquals(Set.of(FLIGHT, PACKAGE), Set.copyOf(value.offers()));
        }
    }

    private static TravelProvider providerWaitingForPeers(Model model, TravelOffer offer,
            CountDownLatch allStarted, CompletableFuture<Void> asyncGate) {
        return new StubProvider(query -> {
            assertNotEquals(Model.COMPLETABLE_FUTURE, model);
            assertEquals(model == Model.VIRTUAL_THREADS, Thread.currentThread().isVirtual());
            allStarted.countDown();
            assertTrue(allStarted.await(5, TimeUnit.SECONDS), "Every blocking call should start before any returns");
            return List.of(offer);
        }, query -> {
            assertEquals(Model.COMPLETABLE_FUTURE, model);
            allStarted.countDown();
            if (allStarted.getCount() == 0) {
                asyncGate.complete(null);
            }
            return asyncGate.thenApply(ignored -> List.of(offer));
        });
    }

    private static TravelProvider successfulProvider(List<TravelOffer> offers) {
        return new StubProvider(query -> offers, query -> CompletableFuture.completedFuture(offers));
    }

    private static TravelProvider timedOutProvider() {
        return new StubProvider(query -> {
            throw new RuntimeException("Provider timeout");
        }, query -> CompletableFuture.failedFuture(new RuntimeException("Provider timeout")));
    }

    private static TravelProvider pendingProvider(CompletableFuture<List<TravelOffer>> response) {
        return new StubProvider(query -> {
            throw new AssertionError("The async API should use fetchAsync");
        }, query -> response.orTimeout(5, TimeUnit.SECONDS));
    }

    private static SearchQuery validQuery() {
        return new SearchQuery("KBP", "LHR", LocalDate.now().plusWeeks(1));
    }

    private static TravelOffer offer(String provider, String price, String details) {
        return new TravelOffer(provider, new BigDecimal(price), 4.5, details);
    }

    private static <T extends FlightHotelAggregator & AutoCloseable> void checkUsing(T service,
            Consumer<FlightHotelAggregator> check) throws Exception {
        try (service) {
            check.accept(service);
        }
    }

    private enum Model {
        THREAD_POOL, COMPLETABLE_FUTURE, VIRTUAL_THREADS;

        void check(List<TravelProvider> providers, Consumer<FlightHotelAggregator> check) throws Exception {
            switch (this) {
                case THREAD_POOL -> checkUsing(new ThreadPoolFlightHotelAggregator(3, providers), check);
                case COMPLETABLE_FUTURE -> checkUsing(new CompletableFutureFlightHotelAggregator(providers), check);
                case VIRTUAL_THREADS -> checkUsing(new VirtualThreadFlightHotelAggregator(providers), check);
            }
        }
    }

    @FunctionalInterface
    private interface BlockingFetch {
        List<TravelOffer> fetch(SearchQuery query) throws InterruptedException;
    }

    private record StubProvider(BlockingFetch blocking,
            Function<SearchQuery, CompletableFuture<List<TravelOffer>>> asynchronous) implements TravelProvider {
        @Override
        public List<TravelOffer> fetch(SearchQuery query) throws InterruptedException {
            return blocking.fetch(query);
        }

        @Override
        public CompletableFuture<List<TravelOffer>> fetchAsync(SearchQuery query, ScheduledExecutorService scheduler) {
            return asynchronous.apply(query);
        }
    }
}
