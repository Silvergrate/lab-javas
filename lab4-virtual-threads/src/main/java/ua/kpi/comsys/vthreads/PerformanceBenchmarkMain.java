package ua.kpi.comsys.vthreads;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

public final class PerformanceBenchmarkMain {
    private static final int WARMUP_REQUESTS = 1_000;
    private static final int MEASURED_REQUESTS = 10_000;
    private static final int PLATFORM_POOL_SIZE = 192;
    private static final int HEAP_SAMPLE_INTERVAL_MS = 20;

    private PerformanceBenchmarkMain() {
    }

    public static void main(String[] args) throws InterruptedException {
        LocalDate travelDate = LocalDate.now().plusMonths(1);
        List<SearchQuery> workload = List.of(
                new SearchQuery("KBP", "LHR", travelDate),
                new SearchQuery("LHR", "JFK", travelDate),
                new SearchQuery("CDG", "FRA", travelDate));
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        System.out.printf(Locale.ROOT,
                "Java %s. Warm-up: %,d requests. Measured: %,d requests per model.%n",
                Runtime.version(), WARMUP_REQUESTS, MEASURED_REQUESTS);

        BenchmarkResult platform;
        try (var service = new ThreadPoolFlightHotelAggregator(PLATFORM_POOL_SIZE)) {
            platform = measure("ThreadPool (" + PLATFORM_POOL_SIZE + ")", service, workload, threads);
        }

        BenchmarkResult async;
        try (var service = new CompletableFutureFlightHotelAggregator()) {
            async = measure("CompletableFuture", service, workload, threads);
        }

        BenchmarkResult virtual;
        try (var service = new VirtualThreadFlightHotelAggregator()) {
            virtual = measure("Virtual Threads", service, workload, threads);
        }

        System.out.printf("%n%-19s %9s %11s %10s %10s %10s %10s %10s %10s %10s%n",
                "Model", "Total (s)", "Ops/s", "p50 (ms)", "p95 (ms)", "p99 (ms)",
                "Threads", "Peak thr.", "Heap MiB", "Peak MiB");
        List.of(platform, async, virtual).forEach(BenchmarkResult::print);
        System.out.println("Threads and heap are JVM-wide. Columns show baseline and measured peak.");
    }

    private static BenchmarkResult measure(
            String model,
            FlightHotelAggregator service,
            List<SearchQuery> workload,
            ThreadMXBean threads) throws InterruptedException {
        System.out.println(model + ": warming up...");
        try (ExecutorService clients = Executors.newVirtualThreadPerTaskExecutor()) {
            executeRequests(service, clients, workload, WARMUP_REQUESTS);
            System.out.println(model + ": measuring...");

            threads.resetPeakThreadCount();
            int baselineThreads = threads.getThreadCount();
            long baselineHeap = usedHeapBytes();
            var peakHeap = new AtomicLong(baselineHeap);
            Thread sampler = Thread.startVirtualThread(() -> sampleHeap(peakHeap));
            long[] latencies;
            long elapsed;
            int peakThreads;
            try {
                long start = System.nanoTime();
                latencies = executeRequests(service, clients, workload, MEASURED_REQUESTS);
                elapsed = System.nanoTime() - start;
                peakThreads = threads.getPeakThreadCount();
                peakHeap.accumulateAndGet(usedHeapBytes(), Math::max);
            } finally {
                sampler.interrupt();
                sampler.join();
            }

            Arrays.sort(latencies);
            return new BenchmarkResult(model, elapsed / 1_000_000_000.0,
                    percentileMs(latencies, 50), percentileMs(latencies, 95), percentileMs(latencies, 99),
                    baselineThreads, peakThreads, baselineHeap, peakHeap.get());
        }
    }

    private static long[] executeRequests(
            FlightHotelAggregator service,
            ExecutorService clients,
            List<SearchQuery> workload,
            int requestCount) {
        long[] latencies = new long[requestCount];
        var requests = new CompletableFuture<?>[requestCount];
        for (int i = 0; i < requestCount; i++) {
            int index = i;
            SearchQuery query = workload.get(i % workload.size());
            long submittedAt = System.nanoTime();
            requests[i] = CompletableFuture.runAsync(() -> {
                service.aggregateOffers(query);
                latencies[index] = System.nanoTime() - submittedAt;
            }, clients);
        }
        CompletableFuture.allOf(requests).join();
        return latencies;
    }

    private static void sampleHeap(AtomicLong peakHeap) {
        while (!Thread.currentThread().isInterrupted()) {
            peakHeap.accumulateAndGet(usedHeapBytes(), Math::max);
            try {
                Thread.sleep(HEAP_SAMPLE_INTERVAL_MS);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static long usedHeapBytes() {
        Runtime runtime = Runtime.getRuntime();
        return runtime.totalMemory() - runtime.freeMemory();
    }

    private static double percentileMs(long[] sortedLatencies, int percentile) {
        int rank = (percentile * sortedLatencies.length + 99) / 100;
        return sortedLatencies[rank - 1] / 1_000_000.0;
    }

    private record BenchmarkResult(
            String model,
            double seconds,
            double p50Ms,
            double p95Ms,
            double p99Ms,
            int baselineThreads,
            int peakThreads,
            long baselineHeapBytes,
            long peakHeapBytes) {
        private void print() {
            double bytesPerMiB = 1024.0 * 1024;
            System.out.printf(Locale.ROOT,
                    "%-19s %9.3f %11.2f %10.3f %10.3f %10.3f %10d %10d %10.2f %10.2f%n",
                    model, seconds, MEASURED_REQUESTS / seconds, p50Ms, p95Ms, p99Ms,
                    baselineThreads, peakThreads, baselineHeapBytes / bytesPerMiB, peakHeapBytes / bytesPerMiB);
        }
    }
}
